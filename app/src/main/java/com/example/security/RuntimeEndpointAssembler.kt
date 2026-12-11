package com.example.security

import com.example.engine.RuntimeAssetSegments
import com.example.model.NetProtocolTokens
import com.example.storage.RemoteStorageNodes
import com.example.ui.theme.DisplayChannelTokens
import java.util.Arrays

object RuntimeEndpointAssembler {

    fun buildKeyApiUrl(): String = buildGitHubApiUrl(RuntimeAssetSegments.keyDocSegment())

    fun buildKeyRawUrl(timestampMs: Long): String =
        buildGitHubRawUrl(RuntimeAssetSegments.keyDocSegment(), timestampMs)

    fun buildUpdateApiUrl(): String = buildGitHubApiUrl(RemoteStorageNodes.updateDocSegment())

    fun buildUpdateRawUrl(timestampMs: Long): String =
        buildGitHubRawUrl(RemoteStorageNodes.updateDocSegment(), timestampMs)

    fun buildTelegramFallbackUrl(): String {
        val bytes = DisplayChannelTokens.updateChannelSegment()
        return try {
            String(bytes, Charsets.UTF_8)
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun decodeExpectedCertHex(): String {
        val bytes = RuntimeAssetSegments.certFingerprintBytes()
        return try {
            String(bytes, Charsets.UTF_8)
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun decodeProbeTokens(): List<String> {
        val rawList = listOf(
            RuntimeAssetSegments.probeF1(),
            RuntimeAssetSegments.probeF2(),
            RuntimeAssetSegments.probeF3(),
            RuntimeAssetSegments.probeX1(),
            RuntimeAssetSegments.probeX2(),
            RuntimeAssetSegments.probeX3()
        )
        return try {
            rawList.map { String(it, Charsets.UTF_8) }
        } finally {
            rawList.forEach { Arrays.fill(it, 0.toByte()) }
        }
    }

    fun defaultRepoOwner(): String = decodeAndWipe(RemoteStorageNodes.ownerSegment())

    fun defaultRepoName(): String = decodeAndWipe(RuntimeAssetSegments.repoNameSegment())

    fun defaultBranch(): String = decodeAndWipe(NetProtocolTokens.branchSegment())

    fun defaultKeyFilePath(): String = decodeAndWipe(RuntimeAssetSegments.keyDocSegment())

    fun buildCustomKeyApiUrl(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        includeRef: Boolean = true,
    ): String {
        val cleanOwner = owner.trim().trim('/')
        val cleanRepo = repo.trim().trim('/')
        val cleanPath = path.trim().trimStart('/')
        val cleanBranch = branch.trim().ifBlank { "main" }
        val base = "https://api.github.com/repos/$cleanOwner/$cleanRepo/contents/$cleanPath"
        return if (includeRef) "$base?ref=${android.net.Uri.encode(cleanBranch)}" else base
    }

    fun buildKeyGitHubEditUrl(
        owner: String = defaultRepoOwner(),
        repo: String = defaultRepoName(),
        branch: String = defaultBranch(),
        path: String = defaultKeyFilePath(),
    ): String {
        val cleanOwner = owner.trim().trim('/')
        val cleanRepo = repo.trim().trim('/')
        val cleanBranch = branch.trim().ifBlank { "main" }
        val cleanPath = path.trim().trimStart('/')
        return "https://github.com/$cleanOwner/$cleanRepo/edit/$cleanBranch/$cleanPath"
    }

    fun buildKeyIssueRequestUrl(
        owner: String = defaultRepoOwner(),
        repo: String = defaultRepoName(),
        hwid: String,
    ): String {
        val cleanOwner = owner.trim().trim('/')
        val cleanRepo = repo.trim().trim('/')
        val title = android.net.Uri.encode("Key Approve Request: $hwid")
        val body = android.net.Uri.encode(
            "Device ID (HWID):\n```\n$hwid\n```\n\nPlease approve this key in Userkey.txt."
        )
        return "https://github.com/$cleanOwner/$cleanRepo/issues/new?title=$title&body=$body"
    }

    private fun decodeAndWipe(bytes: ByteArray): String {
        return try {
            String(bytes, Charsets.UTF_8)
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    private fun buildGitHubApiUrl(fileSegment: ByteArray): String {
        val parts = listOf(
            NetProtocolTokens.schemeSegment(),
            RemoteStorageNodes.apiHostSegment(),
            RemoteStorageNodes.reposBaseSegment(),
            RemoteStorageNodes.ownerSegment(),
            NetProtocolTokens.dividerSegment(),
            RuntimeAssetSegments.repoNameSegment(),
            NetProtocolTokens.contentPrefixSegment(),
            fileSegment,
            NetProtocolTokens.refQuerySegment(),
            NetProtocolTokens.branchSegment()
        )
        return joinAndWipe(parts)
    }

    private fun buildGitHubRawUrl(fileSegment: ByteArray, timestampMs: Long): String {
        val querySuffix = "?t=$timestampMs".toByteArray(Charsets.UTF_8)
        val parts = listOf(
            NetProtocolTokens.schemeSegment(),
            DisplayChannelTokens.rawHostSegment(),
            NetProtocolTokens.dividerSegment(),
            RemoteStorageNodes.ownerSegment(),
            NetProtocolTokens.dividerSegment(),
            RuntimeAssetSegments.repoNameSegment(),
            NetProtocolTokens.dividerSegment(),
            NetProtocolTokens.branchSegment(),
            NetProtocolTokens.dividerSegment(),
            fileSegment,
            querySuffix
        )
        return joinAndWipe(parts)
    }

    private fun joinAndWipe(parts: List<ByteArray>): String {
        val totalLen = parts.sumOf { it.size }
        val chars = CharArray(totalLen)
        var cursor = 0
        try {
            for (part in parts) {
                for (b in part) {
                    chars[cursor++] = (b.toInt() and 0xFF).toChar()
                }
            }
            return String(chars)
        } finally {
            parts.forEach { Arrays.fill(it, 0.toByte()) }
            Arrays.fill(chars, '\u0000')
        }
    }
}
