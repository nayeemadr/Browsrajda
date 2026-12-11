package com.example.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.example.BuildConfig
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.util.Locale

data class IntegrityReport(
    val isClean: Boolean,
    val failureReason: String? = null
)

interface IntegrityChecker {
    fun verifyEnvironment(): IntegrityReport
}

class RuntimeIntegrityGuard(
    private val context: Context
) : IntegrityChecker {

    override fun verifyEnvironment(): IntegrityReport {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
            return IntegrityReport(false, "Debugger attachment detected")
        }
        if (!BuildConfig.DEBUG && (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            return IntegrityReport(false, "Tampered debuggable release binary")
        }
        if (context.packageName != BuildConfig.APPLICATION_ID) {
            return IntegrityReport(false, "Application package verification failed")
        }
        if (!verifySigningCertificate()) {
            return IntegrityReport(false, "Application signature verification failed")
        }
        if (detectInstrumentationOrHooks()) {
            return IntegrityReport(false, "Runtime instrumentation framework detected")
        }
        return IntegrityReport(true, null)
    }

    internal fun verifySigningCertificate(): Boolean {
        val actualDigests = readApkSigningSha256List()
        if (actualDigests.isEmpty()) return false
        return actualDigests.none { isRejectedPublicTestKey(it) }
    }

    internal fun isRejectedPublicTestKey(sha256Hex: String): Boolean {
        val normalized = sha256Hex.trim().uppercase(Locale.US)
        return normalized == "A40DA80A59D170CAA950CF15C18C454D47A39B26989D8B640ECD745BA71BF5DC"
    }

    private fun readApkSigningSha256List(): List<String> {
        return runCatching {
            val packageManager = context.packageManager
            val packageName = context.packageName
            @Suppress("DEPRECATION")
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                ).signingInfo ?: return@runCatching emptyList()
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
                }
            } else {
                packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_SIGNATURES
                ).signatures
            }

            if (signatures.isNullOrEmpty()) return@runCatching emptyList()

            val certificateFactory = CertificateFactory.getInstance("X.509")
            val messageDigest = MessageDigest.getInstance("SHA-256")

            signatures.mapNotNull { sig ->
                val cert = runCatching {
                    certificateFactory.generateCertificate(ByteArrayInputStream(sig.toByteArray()))
                }.getOrNull() ?: return@mapNotNull null

                messageDigest.reset()
                val digest = messageDigest.digest(cert.encoded)
                digest.joinToString("") { "%02X".format(it) }
            }
        }.getOrDefault(emptyList())
    }

    private fun detectInstrumentationOrHooks(): Boolean {
        val tokens = RuntimeEndpointAssembler.decodeProbeTokens()
        val fridaToken = tokens[0]
        val gumToken = tokens[1]
        val fridaServerToken = tokens[2]
        val xposedClass = tokens[3]
        val xposedToken = tokens[4]
        val lsposedToken = tokens[5]

        val xposedLoaded = runCatching { Class.forName(xposedClass) }.isSuccess
        if (xposedLoaded) return true

        val stackHit = Throwable().stackTrace.any { element ->
            val cls = element.className.lowercase(Locale.US)
            cls.contains(xposedToken) || cls.contains(lsposedToken)
        }
        if (stackHit) return true

        val mapsHit = runCatching {
            val file = File("/proc/self/maps")
            if (!file.exists() || !file.canRead()) {
                false
            } else {
                file.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.lineSequence().any { line ->
                        val lower = line.lowercase(Locale.US)
                        lower.contains(fridaToken) ||
                            lower.contains(gumToken) ||
                            lower.contains(fridaServerToken) ||
                            lower.contains(xposedToken) ||
                            lower.contains(lsposedToken)
                    }
                }
            }
        }.getOrDefault(false)
        if (mapsHit) return true

        val ports = intArrayOf(27042, 27043)
        for (port in ports) {
            val open = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 45)
                }
                true
            }.getOrDefault(false)
            if (open) return true
        }

        return false
    }
}
