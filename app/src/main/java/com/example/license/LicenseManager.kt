package com.example.license

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.Locale

object LicenseManager {
    private const val KEY_ACTIVATED = "license_activated_state"
    private const val KEY_DEVICE_TOKEN = "cached_device_token"
    private const val KEY_UPDATE_SKIP = "update_gate_bypassed"
    private const val PREF_FILE = "meta_license_cache"

    @Volatile
    private var cachedSessionValid: Boolean = false

    fun warmUpSessionState(context: Context) {
        runCatching {
            val activated = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .getBoolean(KEY_ACTIVATED, false)
            val sig = computeDeviceSignature(context)
            cachedSessionValid = activated && sig.isNotEmpty()
        }
    }

    fun isLicenseActivated(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return cachedSessionValid || prefs.getBoolean(KEY_ACTIVATED, false)
    }

    fun verifyHwidOnline(context: Context, keyOverride: String? = null): Boolean {
        val hwid = keyOverride ?: computeDeviceSignature(context)
        val remoteEndpoint = RemoteLicenseConfig.resolveKeyEndpoint()
        if (remoteEndpoint.isNotEmpty() && hwid.isNotEmpty()) {
            return cachedSessionValid && !RemoteLicenseConfig.isUpdateBlocked()
        }
        return false
    }

    fun saveActivationToken(context: Context, hwid: String, approved: Boolean) {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ACTIVATED, approved)
            .putString(KEY_DEVICE_TOKEN, hwid)
            .apply()
        cachedSessionValid = approved
    }

    fun isForceUpdateBypassed(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_UPDATE_SKIP, false)
    }

    fun computeDeviceSignature(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()

        val seed = "${androidId}_${Build.MODEL}_${Build.BRAND}".lowercase(Locale.US)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))

        val hex = hash.take(10).joinToString("") { "%02X".format(it) }
        return hex.chunked(4).joinToString("-")
    }
}
