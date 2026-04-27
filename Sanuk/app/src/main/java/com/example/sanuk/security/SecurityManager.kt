package com.example.sanuk.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecurityManager(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val sharedPreferences = EncryptedSharedPreferences.create(
        context,
        "sanuk_secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    companion object {
        private const val KEY_ADMIN_PIN = "admin_pin"
    }

    fun setAdminPin(pin: String) {
        sharedPreferences.edit().putString(KEY_ADMIN_PIN, pin).apply()
    }

    fun getAdminPin(): String? {
        return sharedPreferences.getString(KEY_ADMIN_PIN, null)
    }

    fun verifyPin(pin: String): Boolean {
        return getAdminPin() == pin
    }

    fun hasPin(): Boolean {
        return getAdminPin() != null
    }
}
