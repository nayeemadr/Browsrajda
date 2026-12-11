package com.example.security

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GitHubRepoTarget(
    val owner: String,
    val repo: String,
    val branch: String,
    val filePath: String,
) {
    val slug: String
        get() = "${owner.trim()}/${repo.trim()}"

    fun isValid(): Boolean =
        owner.trim().isNotEmpty() &&
            repo.trim().isNotEmpty() &&
            branch.trim().isNotEmpty() &&
            filePath.trim().isNotEmpty()
}

sealed class KeyApprovalResult {
    data class Approved(
        val message: String,
        val commitUrl: String?,
        val totalKeys: Int,
        val key: String,
    ) : KeyApprovalResult()

    data class AlreadyApproved(
        val message: String,
        val totalKeys: Int,
        val key: String,
    ) : KeyApprovalResult()

    data class Revoked(
        val message: String,
        val commitUrl: String?,
        val totalKeys: Int,
        val key: String,
    ) : KeyApprovalResult()

    data class CheckStatus(
        val isApproved: Boolean,
        val totalKeys: Int,
        val message: String,
    ) : KeyApprovalResult()

    data class Error(
        val message: String,
    ) : KeyApprovalResult()
}

data class GitHubApproveDialogState(
    val isOpen: Boolean = false,
    val keyInput: String = "",
    val tokenInput: String = "",
    val rememberToken: Boolean = true,
    val hasSavedToken: Boolean = false,
    val target: GitHubRepoTarget = GitHubRepoTarget("", "", "main", "Userkey.txt"),
    val defaultTarget: GitHubRepoTarget = GitHubRepoTarget("", "", "main", "Userkey.txt"),
    val isSubmitting: Boolean = false,
    val isCheckingStatus: Boolean = false,
    val statusMessage: String? = null,
    val isStatusError: Boolean = false,
    val lastCommitUrl: String? = null,
    val remoteKeyCount: Int? = null,
    val checkedKeyPresent: Boolean? = null,
)

class GitHubKeyApprovalRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(null)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun defaultTarget(): GitHubRepoTarget = GitHubRepoTarget(
        owner = RuntimeEndpointAssembler.defaultRepoOwner(),
        repo = RuntimeEndpointAssembler.defaultRepoName(),
        branch = RuntimeEndpointAssembler.defaultBranch(),
        filePath = RuntimeEndpointAssembler.defaultKeyFilePath(),
    )

    fun loadSavedTarget(): GitHubRepoTarget {
        val def = defaultTarget()
        val owner = prefs.getString(KEY_OWNER, null)?.takeIf { it.isNotBlank() } ?: def.owner
        val repo = prefs.getString(KEY_REPO, null)?.takeIf { it.isNotBlank() } ?: def.repo
        val branch = prefs.getString(KEY_BRANCH, null)?.takeIf { it.isNotBlank() } ?: def.branch
        val path = prefs.getString(KEY_PATH, null)?.takeIf { it.isNotBlank() } ?: def.filePath
        return GitHubRepoTarget(owner, repo, branch, path)
    }

    fun saveTarget(target: GitHubRepoTarget) {
        prefs.edit()
            .putString(KEY_OWNER, target.owner.trim())
            .putString(KEY_REPO, target.repo.trim())
            .putString(KEY_BRANCH, target.branch.trim().ifBlank { "main" })
            .putString(KEY_PATH, target.filePath.trim().trimStart('/'))
            .apply()
    }

    fun resetTarget(): GitHubRepoTarget {
        val def = defaultTarget()
        prefs.edit()
            .remove(KEY_OWNER)
            .remove(KEY_REPO)
            .remove(KEY_BRANCH)
            .remove(KEY_PATH)
            .apply()
        return def
    }

    fun loadSavedToken(): String {
        val encrypted = prefs.getString(KEY_ENC_TOKEN, null) ?: return ""
        return decryptToken(encrypted).orEmpty()
    }

    fun saveToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            clearSavedToken()
            return
        }
        val encrypted = encryptToken(trimmed) ?: return
        prefs.edit().putString(KEY_ENC_TOKEN, encrypted).apply()
    }

    fun clearSavedToken() {
        prefs.edit().remove(KEY_ENC_TOKEN).apply()
    }

    suspend fun checkKeyStatus(
        target: GitHubRepoTarget,
        rawKey: String,
        token: String? = null,
    ): KeyApprovalResult = withContext(Dispatchers.IO) {
        val normalizedKey = rawKey.trim()
        if (normalizedKey.isEmpty()) {
            return@withContext KeyApprovalResult.Error("Enter a Device ID / key first.")
        }
        if (!target.isValid()) {
            return@withContext KeyApprovalResult.Error("GitHub owner, repository, branch, and file path are required.")
        }

        val fetch = fetchRemoteFile(target, token?.trim()?.takeIf { it.isNotEmpty() })
        if (fetch.errorMessage != null) {
            return@withContext KeyApprovalResult.Error(fetch.errorMessage)
        }
        val lines = parseKeyLines(fetch.content)
        val present = lines.any { it == normalizedKey }
        val message = if (present) {
            "Approved in ${target.slug} (${lines.size} active keys)."
        } else {
            "Not in ${target.slug}/${target.filePath} yet (${lines.size} active keys)."
        }
        KeyApprovalResult.CheckStatus(
            isApproved = present,
            totalKeys = lines.size,
            message = message,
        )
    }

    suspend fun approveKeyOnGitHub(
        target: GitHubRepoTarget,
        rawKey: String,
        rawToken: String,
    ): KeyApprovalResult = withContext(Dispatchers.IO) {
        val normalizedKey = rawKey.trim()
        val token = rawToken.trim()
        if (normalizedKey.isEmpty()) {
            return@withContext KeyApprovalResult.Error("Enter the Device ID to approve.")
        }
        if (normalizedKey.contains('\n') || normalizedKey.contains('\r')) {
            return@withContext KeyApprovalResult.Error("Device ID must be a single line.")
        }
        if (token.isEmpty()) {
            return@withContext KeyApprovalResult.Error(
                "Enter a GitHub Personal Access Token with Contents (Read & write) permission, or use Open GitHub below."
            )
        }
        if (!target.isValid()) {
            return@withContext KeyApprovalResult.Error("GitHub owner, repository, branch, and file path are required.")
        }

        // Retry once automatically on 409 SHA conflict
        repeat(2) { attempt ->
            val fetch = fetchRemoteFile(target, token)
            if (fetch.errorMessage != null) {
                return@withContext KeyApprovalResult.Error(fetch.errorMessage)
            }

            val existingLines = parseKeyLines(fetch.content)
            if (existingLines.any { it == normalizedKey }) {
                return@withContext KeyApprovalResult.AlreadyApproved(
                    message = "Key is already approved in ${target.slug}/${target.filePath}.",
                    totalKeys = existingLines.size,
                    key = normalizedKey,
                )
            }

            val updatedLines = existingLines + normalizedKey
            val updatedText = updatedLines.joinToString(separator = "\n", postfix = "\n")
            val putRes = commitRemoteFile(
                target = target,
                token = token,
                contentText = updatedText,
                existingSha = fetch.sha,
                commitMessage = "Approve device key $normalizedKey",
            )
            if (putRes.isConflict && attempt == 0) {
                return@repeat
            }
            if (putRes.errorMessage != null) {
                return@withContext KeyApprovalResult.Error(putRes.errorMessage)
            }
            return@withContext KeyApprovalResult.Approved(
                message = "Key approved and committed to ${target.slug}/${target.filePath}.",
                commitUrl = putRes.commitHtmlUrl,
                totalKeys = updatedLines.size,
                key = normalizedKey,
            )
        }
        KeyApprovalResult.Error("Conflict updating ${target.filePath} on GitHub. Please retry.")
    }

    suspend fun revokeKeyOnGitHub(
        target: GitHubRepoTarget,
        rawKey: String,
        rawToken: String,
    ): KeyApprovalResult = withContext(Dispatchers.IO) {
        val normalizedKey = rawKey.trim()
        val token = rawToken.trim()
        if (normalizedKey.isEmpty()) {
            return@withContext KeyApprovalResult.Error("Enter the Device ID to revoke.")
        }
        if (token.isEmpty()) {
            return@withContext KeyApprovalResult.Error("Enter a GitHub Personal Access Token to revoke a key.")
        }
        if (!target.isValid()) {
            return@withContext KeyApprovalResult.Error("GitHub owner, repository, branch, and file path are required.")
        }

        repeat(2) { attempt ->
            val fetch = fetchRemoteFile(target, token)
            if (fetch.errorMessage != null) {
                return@withContext KeyApprovalResult.Error(fetch.errorMessage)
            }
            val existingLines = parseKeyLines(fetch.content)
            if (existingLines.none { it == normalizedKey }) {
                return@withContext KeyApprovalResult.CheckStatus(
                    isApproved = false,
                    totalKeys = existingLines.size,
                    message = "Key is not currently present in ${target.slug}/${target.filePath}.",
                )
            }

            val updatedLines = existingLines.filterNot { it == normalizedKey }
            val updatedText = if (updatedLines.isEmpty()) "" else updatedLines.joinToString("\n", postfix = "\n")
            val putRes = commitRemoteFile(
                target = target,
                token = token,
                contentText = updatedText,
                existingSha = fetch.sha,
                commitMessage = "Revoke device key $normalizedKey",
            )
            if (putRes.isConflict && attempt == 0) {
                return@repeat
            }
            if (putRes.errorMessage != null) {
                return@withContext KeyApprovalResult.Error(putRes.errorMessage)
            }
            return@withContext KeyApprovalResult.Revoked(
                message = "Key removed from ${target.slug}/${target.filePath}.",
                commitUrl = putRes.commitHtmlUrl,
                totalKeys = updatedLines.size,
                key = normalizedKey,
            )
        }
        KeyApprovalResult.Error("Conflict updating ${target.filePath} on GitHub. Please retry.")
    }

    private data class RemoteFileFetch(
        val content: String = "",
        val sha: String? = null,
        val errorMessage: String? = null,
    )

    private data class RemoteFileCommit(
        val commitHtmlUrl: String? = null,
        val isConflict: Boolean = false,
        val errorMessage: String? = null,
    )

    private fun fetchRemoteFile(target: GitHubRepoTarget, token: String?): RemoteFileFetch {
        val url = RuntimeEndpointAssembler.buildCustomKeyApiUrl(
            owner = target.owner,
            repo = target.repo,
            branch = target.branch,
            path = target.filePath,
            includeRef = true,
        )
        val reqBuilder = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MetaAutoPro-Android")
        if (!token.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }

        return runCatching {
            client.newCall(reqBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                when (response.code) {
                    200 -> {
                        val obj = JSONObject(rawBody)
                        val sha = obj.optString("sha").takeIf { it.isNotBlank() }
                        val encoded = obj.optString("content")
                            .replace("\n", "")
                            .replace("\r", "")
                            .trim()
                        val decoded = if (encoded.isEmpty()) {
                            ""
                        } else {
                            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
                        }
                        RemoteFileFetch(content = decoded, sha = sha)
                    }
                    404 -> {
                        // Distinguish missing repo vs missing file (new file creation still works if repo exists)
                        val apiMessage = parseGitHubMessage(rawBody)
                        if (token.isNullOrBlank()) {
                            RemoteFileFetch(
                                errorMessage = "GitHub file or repository not found (${target.slug}/${target.filePath})."
                            )
                        } else {
                            // Verify repo existence or allow creating Userkey.txt cleanly
                            val repoExists = checkRepositoryAccessible(target, token)
                            if (repoExists) {
                                RemoteFileFetch(content = "", sha = null)
                            } else {
                                RemoteFileFetch(
                                    errorMessage = apiMessage ?: "Repository ${target.slug} not found or token lacks access."
                                )
                            }
                        }
                    }
                    401 -> RemoteFileFetch(
                        errorMessage = "GitHub token rejected (401 Unauthorized). Check your Personal Access Token."
                    )
                    403 -> RemoteFileFetch(
                        errorMessage = parseGitHubMessage(rawBody)
                            ?: "GitHub access denied (403). Ensure token has Contents: Read & write access."
                    )
                    else -> RemoteFileFetch(
                        errorMessage = parseGitHubMessage(rawBody)
                            ?: "GitHub API error (${response.code})."
                    )
                }
            }
        }.getOrElse { err ->
            RemoteFileFetch(errorMessage = err.message ?: "Network error contacting GitHub.")
        }
    }

    private fun checkRepositoryAccessible(target: GitHubRepoTarget, token: String): Boolean {
        val repoUrl = "https://api.github.com/repos/${Uri.encode(target.owner.trim())}/${Uri.encode(target.repo.trim())}"
        val req = Request.Builder()
            .url(repoUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MetaAutoPro-Android")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            client.newCall(req).execute().use { it.code == 200 }
        }.getOrDefault(false)
    }

    private fun commitRemoteFile(
        target: GitHubRepoTarget,
        token: String,
        contentText: String,
        existingSha: String?,
        commitMessage: String,
    ): RemoteFileCommit {
        val url = RuntimeEndpointAssembler.buildCustomKeyApiUrl(
            owner = target.owner,
            repo = target.repo,
            branch = target.branch,
            path = target.filePath,
            includeRef = false,
        )
        val payload = JSONObject().apply {
            put("message", commitMessage)
            put("content", Base64.encodeToString(contentText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            put("branch", target.branch.trim().ifBlank { "main" })
            if (!existingSha.isNullOrBlank()) {
                put("sha", existingSha)
            }
        }
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url)
            .put(body)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "MetaAutoPro-Android")
            .header("Authorization", "Bearer $token")
            .build()

        return runCatching {
            client.newCall(req).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                when (response.code) {
                    200, 201 -> {
                        val htmlUrl = runCatching {
                            JSONObject(rawBody).optJSONObject("commit")?.optString("html_url")
                                ?.takeIf { it.isNotBlank() }
                        }.getOrNull()
                        RemoteFileCommit(commitHtmlUrl = htmlUrl)
                    }
                    409 -> RemoteFileCommit(
                        isConflict = true,
                        errorMessage = "File changed concurrently on GitHub. Retrying...",
                    )
                    401 -> RemoteFileCommit(
                        errorMessage = "GitHub token unauthorized (401). Check your PAT."
                    )
                    403, 404, 422 -> RemoteFileCommit(
                        errorMessage = parseGitHubMessage(rawBody)
                            ?: "Unable to commit to GitHub (${response.code}). Check repo permissions and branch name."
                    )
                    else -> RemoteFileCommit(
                        errorMessage = parseGitHubMessage(rawBody)
                            ?: "GitHub commit failed (${response.code})."
                    )
                }
            }
        }.getOrElse { err ->
            RemoteFileCommit(errorMessage = err.message ?: "Network error committing to GitHub.")
        }
    }

    private fun parseKeyLines(rawContent: String): List<String> =
        rawContent
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

    private fun parseGitHubMessage(rawBody: String): String? =
        runCatching {
            JSONObject(rawBody).optString("message").trim().takeIf { it.isNotEmpty() }
        }.getOrNull()

    private fun getOrCreateAesKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
    }.getOrNull()

    private fun encryptToken(plain: String): String? = runCatching {
        val secretKey = getOrCreateAesKey() ?: return@runCatching null
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptToken(encoded: String): String? = runCatching {
        val secretKey = getOrCreateAesKey() ?: return@runCatching null
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen <= 0 || combined.size <= 1 + ivLen) return@runCatching null
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val PREFS_NAME = "meta_github_approval_prefs"
        const val KEY_ENC_TOKEN = "enc_gh_pat_v1"
        const val KEY_OWNER = "gh_target_owner"
        const val KEY_REPO = "gh_target_repo"
        const val KEY_BRANCH = "gh_target_branch"
        const val KEY_PATH = "gh_target_path"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEYSTORE_ALIAS = "meta_auto_pro_gh_pat_key"
        const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"
    }
}
