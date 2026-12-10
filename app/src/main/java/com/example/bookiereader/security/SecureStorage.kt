package com.example.bookiereader.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/**
 * Stores sensitive authentication credentials (server URL and session cookie) in
 * Android Keystore-backed [EncryptedSharedPreferences].
 *
 * Also performs a one-time migration from legacy Base64-obfuscated keys in `bookie_prefs`
 * and removes those legacy keys from plain SharedPreferences.
 */
class SecureStorage(context: Context) {

    private val appContext = context.applicationContext
    private val securePrefs: SharedPreferences = createEncryptedPrefs()

    init {
        migrateLegacyCredentials()
    }

    private fun createEncryptedPrefs(): SharedPreferences {
        return try {
            buildEncryptedPrefs()
        } catch (e: Exception) {
            // Keystore key can become invalid after backup restore or OS/key reset.
            // Delete the corrupted file and recreate cleanly rather than crashing.
            Log.e(TAG, "EncryptedSharedPreferences corrupted; resetting secure storage", e)
            deleteSecurePrefsFile()
            try {
                buildEncryptedPrefs()
            } catch (retryEx: Exception) {
                Log.e(TAG, "Failed to recreate EncryptedSharedPreferences", retryEx)
                throw retryEx
            }
        }
    }

    private fun buildEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            appContext,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun deleteSecurePrefsFile() {
        try {
            appContext.deleteSharedPreferences(SECURE_PREFS_NAME)
        } catch (_: Exception) {
            val prefsFile = File(appContext.applicationInfo.dataDir, "shared_prefs/$SECURE_PREFS_NAME.xml")
            if (prefsFile.exists()) {
                prefsFile.delete()
            }
        }
    }

    private fun migrateLegacyCredentials() {
        val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val rawUrl = legacyPrefs.getString(KEY_BASE_URL, null)
        val rawCookie = legacyPrefs.getString(KEY_SESSION_COOKIE, null)

        if (rawUrl == null && rawCookie == null) return

        val decodedUrl = decodeLegacy(rawUrl)
        val decodedCookie = decodeLegacy(rawCookie)

        if (!decodedUrl.isNullOrBlank() && !decodedCookie.isNullOrBlank()) {
            if (getBaseUrl().isNullOrBlank() || getSessionCookie().isNullOrBlank()) {
                saveSession(decodedUrl, decodedCookie)
            }
        } else if (!decodedUrl.isNullOrBlank() && getLastServerUrl().isNullOrBlank()) {
            securePrefs.edit { putString(KEY_LAST_SERVER_URL, decodedUrl) }
        }

        // Always scrub legacy plaintext/Base64 credentials from unencrypted prefs
        legacyPrefs.edit {
            remove(KEY_BASE_URL)
            remove(KEY_SESSION_COOKIE)
        }
    }

    private fun decodeLegacy(value: String?): String? {
        if (value == null) return null
        if (!value.startsWith("enc:")) return value
        return try {
            val bytes = Base64.decode(value.substring(4), Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun saveSession(baseUrl: String, sessionCookie: String) {
        securePrefs.edit {
            putString(KEY_BASE_URL, baseUrl)
            putString(KEY_SESSION_COOKIE, sessionCookie)
            putString(KEY_LAST_SERVER_URL, baseUrl)
        }
    }

    fun updateSessionCookie(sessionCookie: String) {
        if (sessionCookie.isBlank()) return
        securePrefs.edit {
            putString(KEY_SESSION_COOKIE, sessionCookie)
        }
    }

    fun clearSession() {
        securePrefs.edit {
            remove(KEY_BASE_URL)
            remove(KEY_SESSION_COOKIE)
        }
    }

    fun getBaseUrl(): String? = securePrefs.getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() }

    fun getSessionCookie(): String? = securePrefs.getString(KEY_SESSION_COOKIE, null)?.takeIf { it.isNotBlank() }

    fun getLastServerUrl(): String? = securePrefs.getString(KEY_LAST_SERVER_URL, null)?.takeIf { it.isNotBlank() }

    fun hasActiveSession(): Boolean = !getBaseUrl().isNullOrBlank() && !getSessionCookie().isNullOrBlank()

    companion object {
        private const val TAG = "SecureStorage"
        const val SECURE_PREFS_NAME = "bookie_secure_prefs"
        private const val LEGACY_PREFS_NAME = "bookie_prefs"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_SESSION_COOKIE = "session_cookie"
        private const val KEY_LAST_SERVER_URL = "last_server_url"
    }
}
