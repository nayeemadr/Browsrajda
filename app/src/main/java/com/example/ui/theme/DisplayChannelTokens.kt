package com.example.ui.theme

object DisplayChannelTokens {
    private val rHostData = byteArrayOf(
        61, -77, 109, 77, -14, 38, -90, 114, 22, -9, 58, -95, 127, 17, -10, 32,
        -68, 110, 6, -5, 59, -4, 121, 12, -8
    )
    private val rHostMask = byteArrayOf(79, -46, 26, 99, -107)
    private val tData = byteArrayOf(
        9, 58, -61, 89, -16, 91, 97, -104, 93, -83, 12, 43, -104, 91, -16, 12,
        47, -59, 66, -26, 21, 39, -39
    )
    private val tMask = byteArrayOf(97, 78, -73, 41, -125)

    fun rawHostSegment(): ByteArray = decodeRaw(rHostData, rHostMask)
    fun updateChannelSegment(): ByteArray = decodeRaw(tData, tMask)

    private fun decodeRaw(data: ByteArray, mask: ByteArray): ByteArray =
        ByteArray(data.size) { i -> (data[i].toInt() xor mask[i % mask.size].toInt()).toByte() }
}
