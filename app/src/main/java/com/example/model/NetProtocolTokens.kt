package com.example.model

object NetProtocolTokens {
    private val sData = byteArrayOf(34, -27, 88, 7, 57, -85, 3, 88)
    private val sMask = byteArrayOf(74, -111, 44, 119)
    private val cData = byteArrayOf(28, -58, 118, 12, 71, -64, 119, 22, 64, -118)
    private val cMask = byteArrayOf(51, -91, 25, 98)
    private val rData = byteArrayOf(110, -6, 91, 121, 108)
    private val rMask = byteArrayOf(81, -120, 62, 31)
    private val bData = byteArrayOf(10, 115, -9, 43)
    private val bMask = byteArrayOf(103, 18, -98, 69)
    private val dData = byteArrayOf(6)
    private val dMask = byteArrayOf(41, 123)

    fun schemeSegment(): ByteArray = decodeRaw(sData, sMask)

    fun contentPrefixSegment(): ByteArray = decodeRaw(cData, cMask)

    fun refQuerySegment(): ByteArray = decodeRaw(rData, rMask)

    fun branchSegment(): ByteArray = decodeRaw(bData, bMask)

    fun dividerSegment(): ByteArray = decodeRaw(dData, dMask)

    private fun decodeRaw(data: ByteArray, mask: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        for (i in data.indices) {
            out[i] = (data[i].toInt() xor mask[i % mask.size].toInt()).toByte()
        }
        return out
    }
}
