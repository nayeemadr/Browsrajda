package com.example.security

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RemoteFetchResult(
    val code: Int,
    val body: String?,
    val error: Throwable? = null
)

interface RemoteLicenseTransport {
    suspend fun fetchText(url: String, isGitHubApi: Boolean): RemoteFetchResult
}

class OkHttpLicenseTransport : RemoteLicenseTransport {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(null)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override suspend fun fetchText(url: String, isGitHubApi: Boolean): RemoteFetchResult =
        withContext(Dispatchers.IO) {
            val result = runCatching {
                val requestBuilder = Request.Builder()
                    .url(url)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache")
                if (isGitHubApi) {
                    requestBuilder.header("Accept", "application/json")
                }
                client.newCall(requestBuilder.build()).execute().use { response ->
                    RemoteFetchResult(
                        code = response.code,
                        body = response.body?.string()
                    )
                }
            }
            result.getOrElse { err ->
                RemoteFetchResult(code = -1, body = null, error = err)
            }
        }
}

class LicenseGateRepository(
    private val identityProvider: DeviceIdentityProvider,
    private val integrityChecker: IntegrityChecker,
    private val transport: RemoteLicenseTransport = OkHttpLicenseTransport()
) {
    fun currentDeviceHwid(): String = identityProvider.getPermanentHwid()

    suspend fun verifyLiveAccess(): GateUiState {
        val hwid = identityProvider.getPermanentHwid()

        when (val updateOutcome = checkForceUpdateLive()) {
            is UpdateFetchOutcome.Required -> {
                return GateUiState.ForceUpdate(hwid, updateOutcome.info)
            }
            is UpdateFetchOutcome.Error -> {
                return GateUiState.Locked(
                    hwid = hwid,
                    reason = LockReason.OFFLINE_OR_ERROR,
                    detailMessage = "Unable to verify service status online. Connect to the internet and retry."
                )
            }
            UpdateFetchOutcome.NotRequired -> Unit
        }

        val integrity = withContext(Dispatchers.IO) {
            integrityChecker.verifyEnvironment()
        }
        if (!integrity.isClean) {
            return GateUiState.Locked(
                hwid = hwid,
                reason = LockReason.TAMPERED,
                detailMessage = integrity.failureReason ?: "Security verification failed on this device."
            )
        }

        val keyText = fetchUserKeysLive() ?: return GateUiState.Locked(
            hwid = hwid,
            reason = LockReason.OFFLINE_OR_ERROR,
            detailMessage = "Unable to verify license online. Connect to the internet and retry."
        )

        val matched = keyText.lineSequence()
            .map { it.trim() }
            .any { it.isNotEmpty() && it == hwid }

        return if (matched) {
            GateUiState.Unlocked(hwid, System.currentTimeMillis())
        } else {
            GateUiState.Locked(
                hwid = hwid,
                reason = LockReason.UNREGISTERED,
                detailMessage = "This device is not registered in the license list yet."
            )
        }
    }

    private sealed class UpdateFetchOutcome {
        data class Required(val info: ForceUpdateInfo) : UpdateFetchOutcome()
        data object NotRequired : UpdateFetchOutcome()
        data object Error : UpdateFetchOutcome()
    }

    private suspend fun checkForceUpdateLive(): UpdateFetchOutcome {
        val fallbackTelegram = RuntimeEndpointAssembler.buildTelegramFallbackUrl()
        val apiUrl = RuntimeEndpointAssembler.buildUpdateApiUrl()
        val apiRes = transport.fetchText(apiUrl, isGitHubApi = true)

        val rawJson: String? = when {
            apiRes.code == 200 && !apiRes.body.isNullOrBlank() -> {
                decodeGitHubContentPayload(apiRes.body)
            }
            apiRes.code == 404 -> {
                val rawUrl = RuntimeEndpointAssembler.buildUpdateRawUrl(System.currentTimeMillis())
                val rawRes = transport.fetchText(rawUrl, isGitHubApi = false)
                when {
                    rawRes.code == 404 -> return UpdateFetchOutcome.NotRequired
                    rawRes.code == 200 && !rawRes.body.isNullOrBlank() -> rawRes.body
                    else -> return UpdateFetchOutcome.NotRequired
                }
            }
            else -> {
                val rawUrl = RuntimeEndpointAssembler.buildUpdateRawUrl(System.currentTimeMillis())
                val rawRes = transport.fetchText(rawUrl, isGitHubApi = false)
                when {
                    rawRes.code == 404 -> return UpdateFetchOutcome.NotRequired
                    rawRes.code == 200 && !rawRes.body.isNullOrBlank() -> rawRes.body
                    else -> return UpdateFetchOutcome.Error
                }
            }
        }

        if (rawJson.isNullOrBlank()) {
            return UpdateFetchOutcome.NotRequired
        }

        val parsed = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return UpdateFetchOutcome.NotRequired

        if (!parsed.optBoolean("updateEnabled", false)) {
            return UpdateFetchOutcome.NotRequired
        }

        val telegramUrl = parsed.optString("telegramChannelUrl").trim().ifBlank { fallbackTelegram }
        val version = parsed.optString("version").trim().ifBlank { "Latest" }
        val title = parsed.optString("title").trim().ifBlank { "Update Required" }
        val message = parsed.optString("message").trim().ifBlank {
            "A mandatory update has been published. Join our Telegram channel for the latest release."
        }
        val forceJoin = parsed.optBoolean("forceJoinTelegram", true)
        val updatedAt = parsed.optString("updatedAt").trim()

        return UpdateFetchOutcome.Required(
            ForceUpdateInfo(
                updateEnabled = true,
                version = version,
                title = title,
                message = message,
                telegramChannelUrl = telegramUrl,
                forceJoinTelegram = forceJoin,
                updatedAt = updatedAt
            )
        )
    }

    private suspend fun fetchUserKeysLive(): String? {
        val apiUrl = RuntimeEndpointAssembler.buildKeyApiUrl()
        val apiRes = transport.fetchText(apiUrl, isGitHubApi = true)
        if (apiRes.code == 200 && !apiRes.body.isNullOrBlank()) {
            decodeGitHubContentPayload(apiRes.body)?.let { return it }
        }

        val rawUrl = RuntimeEndpointAssembler.buildKeyRawUrl(System.currentTimeMillis())
        val rawRes = transport.fetchText(rawUrl, isGitHubApi = false)
        return if (rawRes.code == 200) rawRes.body else null
    }

    internal fun decodeGitHubContentPayload(apiJson: String): String? {
        val obj = runCatching { JSONObject(apiJson) }.getOrNull() ?: return null
        val contentB64 = obj.optString("content")
            .replace("\n", "")
            .replace("\r", "")
            .trim()
        if (contentB64.isEmpty()) return null

        val encoding = obj.optString("encoding", "base64")
        if (!encoding.equals("base64", ignoreCase = true)) {
            return contentB64
        }
        return runCatching {
            String(Base64.decode(contentB64, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
    }
}
