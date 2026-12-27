package com.aistudio.pianobar.kxuvzq.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.aistudio.pianobar.kxuvzq.security.KeystoreFailure
import com.aistudio.pianobar.kxuvzq.security.SecureEnclaveKeyStore

class PianobarPreferences(
    context: Context,
    private val encryptSecret: (String) -> String = SecureEnclaveKeyStore::encrypt,
    private val decryptSecret: (String) -> String = SecureEnclaveKeyStore::decrypt
) {

    private val prefs: SharedPreferences = context.getSharedPreferences("pianobar_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_USERNAME = "key_pandora_username"
        private const val KEY_ENCRYPTED_SECRET = "key_pandora_enclave_secret"
        private const val KEY_IS_LOGGED_IN = "key_is_logged_in"
        private const val KEY_HIGH_QUALITY = "key_high_quality"
        private const val KEY_BACKGROUND_STREAMING = "key_background_streaming"
        private const val KEY_LAST_STATION_ID = "key_last_station_id"
        private const val KEY_THEME_ID = "key_theme_id"
        private const val KEY_SLEEP_TIMER_END_AT = "key_sleep_timer_end_at"
        private const val DEFAULT_THEME_ID = "midnight"
        private const val TAG = "PianobarPreferences"
    }

    /** Last Keystore failure message, or null. The manager shows it to the user. */
    var credentialError: String? = null
        private set

    var lastStationId: String
        get() = prefs.getString(KEY_LAST_STATION_ID, "") ?: ""
        set(value) = prefs.edit { putString(KEY_LAST_STATION_ID, value) }

    var username: String
        get() = prefs.getString(KEY_USERNAME, "") ?: ""
        set(value) = prefs.edit { putString(KEY_USERNAME, value) }

    /**
     * Retrieves the decrypted secret using hardware-isolated keys in AndroidKeyStore.
     * On a Keystore failure, it clears the stored secret and login flag and sets
     * [credentialError] so the user is asked to sign in again.
     */
    var password: String
        get() {
            val encrypted = prefs.getString(KEY_ENCRYPTED_SECRET, "") ?: ""
            if (encrypted.isEmpty()) return ""
            return try {
                decryptSecret(encrypted)
            } catch (e: KeystoreFailure) {
                Log.w(TAG, "Could not decrypt saved password; clearing it.", e)
                prefs.edit {
                    remove(KEY_ENCRYPTED_SECRET)
                    putBoolean(KEY_IS_LOGGED_IN, false)
                }
                credentialError = "Saved password could not be read. Please sign in again."
                ""
            }
        }
        set(value) {
            if (value.isEmpty()) {
                prefs.edit { remove(KEY_ENCRYPTED_SECRET) }
                credentialError = null
                return
            }
            val encrypted = try {
                encryptSecret(value)
            } catch (e: KeystoreFailure) {
                Log.w(TAG, "Could not encrypt password; not saving it.", e)
                prefs.edit {
                    remove(KEY_ENCRYPTED_SECRET)
                    putBoolean(KEY_IS_LOGGED_IN, false)
                }
                credentialError = "Could not save password securely. Please sign in again."
                return
            }
            credentialError = null
            prefs.edit { putString(KEY_ENCRYPTED_SECRET, encrypted) }
        }

    var isLoggedIn: Boolean
        get() = prefs.getBoolean(KEY_IS_LOGGED_IN, false)
        set(value) = prefs.edit { putBoolean(KEY_IS_LOGGED_IN, value) }

    var isHighQualityAudio: Boolean
        get() = prefs.getBoolean(KEY_HIGH_QUALITY, true)
        set(value) = prefs.edit { putBoolean(KEY_HIGH_QUALITY, value) }

    var isBackgroundStreaming: Boolean
        get() = prefs.getBoolean(KEY_BACKGROUND_STREAMING, true)
        set(value) = prefs.edit { putBoolean(KEY_BACKGROUND_STREAMING, value) }

    /** Stable id from PianobarThemes; survives sign-out and app restarts. */
    var themeId: String
        get() = prefs.getString(KEY_THEME_ID, DEFAULT_THEME_ID) ?: DEFAULT_THEME_ID
        set(value) = prefs.edit { putString(KEY_THEME_ID, value) }

    /** Wall-clock end time of the active sleep timer, or 0 when none is active. */
    var sleepTimerEndAtMs: Long
        get() = prefs.getLong(KEY_SLEEP_TIMER_END_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_SLEEP_TIMER_END_AT, value) }

    /**
     * Stores credentials with the secret password/token encrypted via hardware StrongBox/TEE.
     * Returns false and stores no secret if encryption fails.
     */
    fun saveAccount(user: String, pass: String, highQuality: Boolean, backgroundStreaming: Boolean): Boolean {
        val encryptedSecret = if (pass.isNotEmpty()) {
            try {
                encryptSecret(pass)
            } catch (e: KeystoreFailure) {
                Log.w(TAG, "Could not encrypt password; not saving it.", e)
                prefs.edit {
                    putString(KEY_USERNAME, user)
                    remove(KEY_ENCRYPTED_SECRET)
                    putBoolean(KEY_IS_LOGGED_IN, false)
                    putBoolean(KEY_HIGH_QUALITY, highQuality)
                    putBoolean(KEY_BACKGROUND_STREAMING, backgroundStreaming)
                }
                credentialError = "Could not save password securely. Please sign in again."
                return false
            }
        } else ""
        credentialError = null
        prefs.edit {
            putString(KEY_USERNAME, user)
            putString(KEY_ENCRYPTED_SECRET, encryptedSecret)
            putBoolean(KEY_IS_LOGGED_IN, user.isNotBlank())
            putBoolean(KEY_HIGH_QUALITY, highQuality)
            putBoolean(KEY_BACKGROUND_STREAMING, backgroundStreaming)
        }
        return true
    }

    fun clearAccount() {
        credentialError = null
        prefs.edit {
            remove(KEY_USERNAME)
            remove(KEY_ENCRYPTED_SECRET)
            putBoolean(KEY_IS_LOGGED_IN, false)
        }
    }
}
