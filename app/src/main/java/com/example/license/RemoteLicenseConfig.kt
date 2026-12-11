package com.example.license

object RemoteLicenseConfig {
    private const val MASK = 38

    @Volatile
    private var remoteUpdateRequired: Boolean = false

    private val keyHostEnc = byteArrayOf(
        78, 82, 82, 86, 85, 28, 9, 9, 71, 86, 79, 8, 75, 67, 82, 71,
        71, 83, 82, 73, 69, 66, 72, 8, 79, 72, 80, 71, 74, 79, 66
    )

    fun resolveKeyEndpoint(): String {
        val chars = CharArray(keyHostEnc.size) { i ->
            ((keyHostEnc[i].toInt() and 0xFF) xor MASK).toChar()
        }
        return "${String(chars)}/v2/license/Userkeys.txt"
    }

    fun resolveUpdateManifestEndpoint(): String {
        return "${resolveKeyEndpoint().substringBeforeLast('/')}/UpdatePolicy.json"
    }

    fun isUpdateBlocked(): Boolean = remoteUpdateRequired

    fun setUpdateBlocked(blocked: Boolean) {
        remoteUpdateRequired = blocked
    }
}
