package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.lockGuardDataStore by preferencesDataStore(name = "lockguard_settings")

data class LockGuardSettings(
    val protectionEnabled: Boolean = true,
    val autoEmailEnabled: Boolean = true,
    val failedAttemptThreshold: Int = 1,
    val useFrontCamera: Boolean = true,
    val connectedGmailEmail: String = "",
    val currentFailedStreak: Int = 0,
    val driveBackupEnabled: Boolean = false,
    val driveFolderId: String = "",
    val includeLocationEnabled: Boolean = true,
    val debugDriveTestEnabled: Boolean = false
) {
    val isGmailOAuthReady: Boolean
        get() = connectedGmailEmail.contains("@")

    val effectiveRecipient: String
        get() = connectedGmailEmail.trim()

    val isEmailConfigured: Boolean
        get() = isGmailOAuthReady
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val PROTECTION_ENABLED = booleanPreferencesKey("protection_enabled")
        val AUTO_EMAIL_ENABLED = booleanPreferencesKey("auto_email_enabled")
        val FAILED_THRESHOLD = intPreferencesKey("failed_threshold")
        val USE_FRONT_CAMERA = booleanPreferencesKey("use_front_camera")
        val CONNECTED_GMAIL_EMAIL = stringPreferencesKey("connected_gmail_email")
        val FAILED_STREAK = intPreferencesKey("failed_streak")
        val DRIVE_BACKUP_ENABLED = booleanPreferencesKey("drive_backup_enabled")
        val DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
        val INCLUDE_LOCATION_ENABLED = booleanPreferencesKey("include_location_enabled")
        val DEBUG_DRIVE_TEST_ENABLED = booleanPreferencesKey("debug_drive_test_enabled")
    }

    val settingsFlow: Flow<LockGuardSettings> = context.lockGuardDataStore.data.map { prefs ->
        LockGuardSettings(
            protectionEnabled = prefs[Keys.PROTECTION_ENABLED] ?: true,
            autoEmailEnabled = prefs[Keys.AUTO_EMAIL_ENABLED] ?: true,
            failedAttemptThreshold = prefs[Keys.FAILED_THRESHOLD] ?: 1,
            useFrontCamera = prefs[Keys.USE_FRONT_CAMERA] ?: true,
            connectedGmailEmail = prefs[Keys.CONNECTED_GMAIL_EMAIL].orEmpty(),
            currentFailedStreak = prefs[Keys.FAILED_STREAK] ?: 0,
            driveBackupEnabled = prefs[Keys.DRIVE_BACKUP_ENABLED] ?: false,
            driveFolderId = prefs[Keys.DRIVE_FOLDER_ID].orEmpty(),
            includeLocationEnabled = prefs[Keys.INCLUDE_LOCATION_ENABLED] ?: true,
            debugDriveTestEnabled = BuildConfig.DEBUG && (prefs[Keys.DEBUG_DRIVE_TEST_ENABLED] ?: false)
        )
    }

    suspend fun setProtectionEnabled(enabled: Boolean) {
        context.lockGuardDataStore.edit { it[Keys.PROTECTION_ENABLED] = enabled }
    }

    suspend fun setAutoEmailEnabled(enabled: Boolean) {
        context.lockGuardDataStore.edit { it[Keys.AUTO_EMAIL_ENABLED] = enabled }
    }

    suspend fun setFailedThreshold(threshold: Int) {
        context.lockGuardDataStore.edit {
            it[Keys.FAILED_THRESHOLD] = threshold.coerceIn(1, 5)
        }
    }

    suspend fun setUseFrontCamera(useFront: Boolean) {
        context.lockGuardDataStore.edit { it[Keys.USE_FRONT_CAMERA] = useFront }
    }

    suspend fun setDriveBackupEnabled(enabled: Boolean) {
        context.lockGuardDataStore.edit { it[Keys.DRIVE_BACKUP_ENABLED] = enabled }
    }

    suspend fun setDriveFolderId(folderId: String) {
        context.lockGuardDataStore.edit { it[Keys.DRIVE_FOLDER_ID] = folderId.trim() }
    }

    suspend fun setIncludeLocationEnabled(enabled: Boolean) {
        context.lockGuardDataStore.edit { it[Keys.INCLUDE_LOCATION_ENABLED] = enabled }
    }

    suspend fun setDebugDriveTestEnabled(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        context.lockGuardDataStore.edit { it[Keys.DEBUG_DRIVE_TEST_ENABLED] = enabled }
    }

    suspend fun setConnectedGmailAccount(email: String) {
        context.lockGuardDataStore.edit { prefs ->
            prefs[Keys.CONNECTED_GMAIL_EMAIL] = email.trim()
        }
    }

    suspend fun clearConnectedGmailAccount() {
        context.lockGuardDataStore.edit { prefs ->
            prefs.remove(Keys.CONNECTED_GMAIL_EMAIL)
        }
    }

    suspend fun incrementFailedAttempts(): Int {
        var newCount = 1
        context.lockGuardDataStore.edit { prefs ->
            val current = prefs[Keys.FAILED_STREAK] ?: 0
            newCount = current + 1
            prefs[Keys.FAILED_STREAK] = newCount
        }
        return newCount
    }

    suspend fun resetFailedAttempts() {
        context.lockGuardDataStore.edit { it[Keys.FAILED_STREAK] = 0 }
    }
}
