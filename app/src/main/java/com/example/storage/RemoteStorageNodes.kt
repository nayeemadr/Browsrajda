package com.example.storage

object RemoteStorageNodes {
    private val hData = byteArrayOf(29, 65, -20, 97, 126, 21, 69, -19, 58, 123, 82, 82, -22, 34)
    private val hMask = byteArrayOf(124, 49, -123, 79, 25)
    private val pData = byteArrayOf(13, -17, 46, 17, 77, -18, 100)
    private val pMask = byteArrayOf(34, -99, 75, 97)
    private val oData = byteArrayOf(48, 67, -3, 3, 86, 106, 29, -90, 91, 15, 106, 29, -87, 65, 91, 50, 78, -12)
    private val oMask = byteArrayOf(93, 42, -111, 108, 56)
    private val uData = byteArrayOf(17, -62, 115, -24, 48, -41, 57, -29, 55, -35, 121)
    private val uMask = byteArrayOf(68, -78, 23, -119)

    fun apiHostSegment(): ByteArray = decodeRaw(hData, hMask)

    fun reposBaseSegment(): ByteArray = decodeRaw(pData, pMask)

    fun ownerSegment(): ByteArray = decodeRaw(oData, oMask)

    fun updateDocSegment(): ByteArray = decodeRaw(uData, uMask)

    private fun decodeRaw(data: ByteArray, mask: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        for (i in data.indices) {
            out[i] = (data[i].toInt() xor mask[i % mask.size].toInt()).toByte()
        }
        return out
    }
}
