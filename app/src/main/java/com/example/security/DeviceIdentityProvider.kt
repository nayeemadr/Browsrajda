package com.example.security

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.Locale

class DeviceIdentityProvider(
    private val context: Context
) {
    @Volatile
    private var inMemoryHwid: String? = null

    fun getPermanentHwid(): String {
        inMemoryHwid?.let { return it }
        return synchronized(this) {
            inMemoryHwid?.let { return@synchronized it }
            val prefs = context.getSharedPreferences(IDENTITY_PREFS, Context.MODE_PRIVATE)
            val cached = prefs.getString(KEY_DEVICE_HWID, null)?.trim().orEmpty()
            if (isFormattedHwid(cached)) {
                inMemoryHwid = cached
                return@synchronized cached
            }

            val androidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull().orEmpty().trim()

            val computed = computeDeterministicHwid(
                androidId = androidId,
                board = Build.BOARD.orEmpty(),
                brand = Build.BRAND.orEmpty(),
                device = Build.DEVICE.orEmpty(),
                hardware = Build.HARDWARE.orEmpty(),
                manufacturer = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                product = Build.PRODUCT.orEmpty()
            )
            prefs.edit().putString(KEY_DEVICE_HWID, computed).apply()
            inMemoryHwid = computed
            computed
        }
    }

    internal fun computeDeterministicHwid(
        androidId: String,
        board: String,
        brand: String,
        device: String,
        hardware: String,
        manufacturer: String,
        model: String,
        product: String
    ): String {
        val fingerprintMaterial = listOf(
            androidId.lowercase(Locale.US),
            board.trim().lowercase(Locale.US),
            brand.trim().lowercase(Locale.US),
            device.trim().lowercase(Locale.US),
            hardware.trim().lowercase(Locale.US),
            manufacturer.trim().lowercase(Locale.US),
            model.trim().lowercase(Locale.US),
            product.trim().lowercase(Locale.US)
        ).joinToString("|")

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(fingerprintMaterial.toByteArray(Charsets.UTF_8))

        val hex20 = digest.take(10).joinToString("") { "%02X".format(it) }
        return hex20.chunked(4).joinToString("-")
    }

    private fun isFormattedHwid(value: String): Boolean {
        return Regex("^[0-9A-F]{4}(?:-[0-9A-F]{4}){4}$").matches(value)
    }

    companion object {
        private const val IDENTITY_PREFS = "device_identity_cache"
        private const val KEY_DEVICE_HWID = "cached_hwid_v1"
    }
}
