package com.example.engine

object RuntimeAssetSegments {
    private val nData = byteArrayOf(39, 123, -20, 25, 38, 116, -20, 11, 34, 121, -128, 2)
    private val nMask = byteArrayOf(110, 53, -63, 74)
    private val kData = byteArrayOf(110, -9, 55, -109, 80, -31, 43, -49, 79, -4, 38)
    private val kMask = byteArrayOf(59, -124, 82, -31)
    private val cData = byteArrayOf(
        91, 49, -99, 19, -55, 93, 64, -22, 99, -72, 47, 70, -22, 110, -72, 92,
        71, -103, 102, -69, 44, 71, -19, 101, -52, 45, 70, -99, 99, -53, 42, 64,
        -21, 101, -67, 90, 68, -111, 111, -75, 93, 68, -97, 16, -66, 45, 74, -104,
        19, -71, 93, 54, -17, 20, -53, 38, 64, -100, 98, -53, 44, 74, -99, 100
    )
    private val cMask = byteArrayOf(31, 115, -87, 86, -115)
    private val f1Data = byteArrayOf(51, 110, -29, 49, 125)
    private val f1Mask = byteArrayOf(85, 28, -118)
    private val f2Data = byteArrayOf(77, -26, 35, 92, 64, -32, 99, 29, 69, -4, 62)
    private val f2Mask = byteArrayOf(42, -109, 78, 113)
    private val f3Data = byteArrayOf(17, 124, -127, 34, 17, 112, -53, 37, 77, 106, -54, 54, 21, 124, -35)
    private val f3Mask = byteArrayOf(99, 25, -81, 68)
    private val x1Data = byteArrayOf(
        88, -28, 120, 93, -10, 94, -9, 120, 78, -9, 88, -13, 57, 70, -3, 18,
        -7, 38, 64, -22, 89, -27, 120, 119, -23, 83, -14, 51, 75, -37, 78, -24,
        50, 72, -4
    )
    private val x1Mask = byteArrayOf(60, -127, 86, 47, -103)
    private val x2Data = byteArrayOf(9, 91, -85, 2, 78, -96)
    private val x2Mask = byteArrayOf(113, 43, -60)
    private val x3Data = byteArrayOf(37, -23, 65, 38, -23, 84, 45)
    private val x3Mask = byteArrayOf(73, -102, 49)

    fun repoNameSegment(): ByteArray = decodeRaw(nData, nMask)
    fun keyDocSegment(): ByteArray = decodeRaw(kData, kMask)
    fun certFingerprintBytes(): ByteArray = decodeRaw(cData, cMask)
    fun probeF1(): ByteArray = decodeRaw(f1Data, f1Mask)
    fun probeF2(): ByteArray = decodeRaw(f2Data, f2Mask)
    fun probeF3(): ByteArray = decodeRaw(f3Data, f3Mask)
    fun probeX1(): ByteArray = decodeRaw(x1Data, x1Mask)
    fun probeX2(): ByteArray = decodeRaw(x2Data, x2Mask)
    fun probeX3(): ByteArray = decodeRaw(x3Data, x3Mask)

    private fun decodeRaw(data: ByteArray, mask: ByteArray): ByteArray =
        ByteArray(data.size) { i -> (data[i].toInt() xor mask[i % mask.size].toInt()).toByte() }
}
