package com.example.ui

import android.app.Activity
import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.LockGuardApplication
import com.example.billing.BillingState
import com.example.data.DriveStatus
import com.example.data.EmailStatus
import com.example.data.IntruderEventEntity
import com.example.data.LockGuardSettings
import com.example.security.CaptureResult
import com.example.security.DeviceAdminHelper
import com.example.security.DriveUploadResult
import com.example.security.GmailOAuthSender
import com.example.security.GoogleDriveUploader
import com.example.security.IntruderCameraCapture
import com.example.security.LocationHelper
import com.example.security.LockGuardDeviceAdminReceiver
import com.example.security.SmtpResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PermissionStatus(
    val cameraGranted: Boolean = false,
    val adminActive: Boolean = false,
    val notificationsGranted: Boolean = true,
    val locationGranted: Boolean = false,
    val gpsEnabled: Boolean = false
)

data class FeedbackMessage(
    val text: String,
    val isError: Boolean = false,
    val id: Long = System.currentTimeMillis()
)

enum class AlertFilter(val label: String) {
    ALL("All"),
    INTRUDER("Intruder"),
    TEST("Test"),
    SENT("Sent"),
    PENDING("Pending")
}

data class LockGuardUiState(
    val settings: LockGuardSettings = LockGuardSettings(),
    val events: List<IntruderEventEntity> = emptyList(),
    val permissions: PermissionStatus = PermissionStatus(),
    val selectedFilter: AlertFilter = AlertFilter.ALL,
    val isCapturing: Boolean = false,
    val isSendingEmail: Boolean = false,
    val isTestingSmtp: Boolean = false,
    val isUploadingDrive: Boolean = false,
    val billing: BillingState = BillingState(),
    val feedback: FeedbackMessage? = null
) {
    val isDebugDriveOverrideActive: Boolean
        get() = BuildConfig.DEBUG && settings.debugDriveTestEnabled && !billing.isProActive
    val isProActive: Boolean
        get() = billing.isProActive || (BuildConfig.DEBUG && settings.debugDriveTestEnabled)
    val isFullyArmed: Boolean
        get() = settings.protectionEnabled && permissions.cameraGranted && permissions.adminActive

    val totalCaptures: Int get() = events.count { !it.photoPath.isNullOrBlank() }
    val intruderCount: Int get() = events.count { it.source == LockGuardDeviceAdminReceiver.SOURCE_WRONG_UNLOCK }
    val emailsSentCount: Int get() = events.count { it.emailStatus == EmailStatus.SENT }

    val filteredEvents: List<IntruderEventEntity>
        get() = when (selectedFilter) {
            AlertFilter.ALL -> events
            AlertFilter.INTRUDER -> events.filter {
                it.source == LockGuardDeviceAdminReceiver.SOURCE_WRONG_UNLOCK
            }
            AlertFilter.TEST -> events.filter {
                it.source == LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE
            }
            AlertFilter.SENT -> events.filter { it.emailStatus == EmailStatus.SENT }
            AlertFilter.PENDING -> events.filter { it.emailStatus != EmailStatus.SENT }
        }
}

class LockGuardViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LockGuardApplication
    private val settingsRepo = app.settingsRepository
    private val intruderRepo = app.intruderRepository
    private val billingManager = app.billingManager

    private val _permissions = MutableStateFlow(readPermissions())
    private val _filter = MutableStateFlow(AlertFilter.ALL)
    private val _isCapturing = MutableStateFlow(false)
    private val _isSendingEmail = MutableStateFlow(false)
    private val _isTestingSmtp = MutableStateFlow(false)
    private val _isUploadingDrive = MutableStateFlow(false)
    private val _feedback = MutableStateFlow<FeedbackMessage?>(null)

    private data class BusyState(
        val isCapturing: Boolean,
        val isSendingEmail: Boolean,
        val isTestingSmtp: Boolean,
        val isUploadingDrive: Boolean,
        val billing: BillingState,
        val feedback: FeedbackMessage?
    )

    private val busyState = combine(
        _isCapturing,
        _isSendingEmail,
        _isTestingSmtp,
        _isUploadingDrive,
        billingManager.billingState,
        _feedback
    ) { values ->
        BusyState(
            isCapturing = values[0] as Boolean,
            isSendingEmail = values[1] as Boolean,
            isTestingSmtp = values[2] as Boolean,
            isUploadingDrive = values[3] as Boolean,
            billing = values[4] as BillingState,
            feedback = values[5] as FeedbackMessage?
        )
    }

    val uiState: StateFlow<LockGuardUiState> = combine(
        settingsRepo.settingsFlow,
        intruderRepo.allEvents,
        _permissions,
        _filter,
        busyState
    ) { settings, events, perms, filter, busy ->
        LockGuardUiState(
            settings = settings,
            events = events,
            permissions = perms,
            selectedFilter = filter,
            isCapturing = busy.isCapturing,
            isSendingEmail = busy.isSendingEmail,
            isTestingSmtp = busy.isTestingSmtp,
            isUploadingDrive = busy.isUploadingDrive,
            billing = busy.billing,
            feedback = busy.feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LockGuardUiState(permissions = readPermissions())
    )

    fun refreshPermissions() {
        _permissions.value = readPermissions()
    }

    fun setFilter(filter: AlertFilter) {
        _filter.value = filter
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun showFeedback(message: String, isError: Boolean = false) {
        _feedback.value = FeedbackMessage(message, isError = isError)
    }

    fun setProtectionEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setProtectionEnabled(enabled) }
    }

    fun setAutoEmailEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoEmailEnabled(enabled) }
    }

    fun setFailedThreshold(threshold: Int) {
        viewModelScope.launch { settingsRepo.setFailedThreshold(threshold) }
    }

    fun setUseFrontCamera(useFront: Boolean) {
        viewModelScope.launch { settingsRepo.setUseFrontCamera(useFront) }
    }

    fun setIncludeLocationEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setIncludeLocationEnabled(enabled) }
    }

    fun setDebugDriveTestEnabled(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        viewModelScope.launch {
            settingsRepo.setDebugDriveTestEnabled(enabled)
            _feedback.value = FeedbackMessage(
                if (enabled) "Debug Drive Test Mode ON (hidden in Play Store release builds)."
                else "Debug Drive Test Mode OFF."
            )
        }
    }

    fun refreshBilling() {
        billingManager.connectAndRefresh()
    }

    fun restorePurchases() {
        billingManager.restorePurchases()
        _feedback.value = FeedbackMessage("Checking Google Play for active Pro subscription…")
    }

    fun launchProPurchase(activity: Activity?) {
        if (activity == null) {
            _feedback.value = FeedbackMessage("Unable to open Google Play Billing right now.", isError = true)
            return
        }
        val error = billingManager.launchSubscriptionFlow(activity)
        if (!error.isNullOrBlank()) {
            _feedback.value = FeedbackMessage(error, isError = true)
        }
    }

    fun setDriveBackupEnabled(enabled: Boolean) {
        if (enabled && !uiState.value.isProActive) {
            _feedback.value = FeedbackMessage(
                "Google Drive backup is a Pro feature. Upgrade via Google Play to enable.",
                isError = true
            )
            return
        }
        viewModelScope.launch { settingsRepo.setDriveBackupEnabled(enabled) }
    }

    fun verifyDriveFolder() {
        if (_isUploadingDrive.value) return
        if (!uiState.value.isProActive) {
            _feedback.value = FeedbackMessage(
                "Google Drive backup requires an active LockGuard Pro subscription.",
                isError = true
            )
            return
        }
        val settings = uiState.value.settings
        if (!settings.isGmailOAuthReady) {
            _feedback.value = FeedbackMessage("Connect your Google account first.", isError = true)
            return
        }
        viewModelScope.launch {
            _isUploadingDrive.value = true
            try {
                when (
                    val res = GoogleDriveUploader.verifyDriveAccess(
                        context = app,
                        accountEmail = settings.connectedGmailEmail,
                        cachedFolderId = settings.driveFolderId.ifBlank { null }
                    )
                ) {
                    is DriveUploadResult.Success -> {
                        settingsRepo.setDriveFolderId(res.folderId)
                        _feedback.value = FeedbackMessage(
                            "Google Drive ready! Folder '${GoogleDriveUploader.FOLDER_NAME}' linked."
                        )
                    }
                    is DriveUploadResult.Failure -> {
                        _feedback.value = FeedbackMessage(res.reason, isError = true)
                    }
                }
            } finally {
                _isUploadingDrive.value = false
            }
        }
    }

    fun uploadEventToDrive(event: IntruderEventEntity) {
        if (_isUploadingDrive.value) return
        if (!uiState.value.isProActive) {
            _feedback.value = FeedbackMessage(
                "Google Drive backup requires an active LockGuard Pro subscription.",
                isError = true
            )
            return
        }
        val settings = uiState.value.settings
        if (!settings.isGmailOAuthReady) {
            _feedback.value = FeedbackMessage("Connect your Google account in Settings first.", isError = true)
            return
        }
        val file = event.photoPath?.let(::File)?.takeIf { it.exists() }
        if (file == null) {
            _feedback.value = FeedbackMessage("No photo file found for this capture.", isError = true)
            return
        }
        viewModelScope.launch {
            _isUploadingDrive.value = true
            try {
                intruderRepo.updateDriveStatus(event.id, DriveStatus.PENDING, null, null, null)
                when (
                    val res = GoogleDriveUploader.uploadPhoto(
                        context = app,
                        accountEmail = settings.connectedGmailEmail,
                        cachedFolderId = settings.driveFolderId.ifBlank { null },
                        photoFile = file
                    )
                ) {
                    is DriveUploadResult.Success -> {
                        settingsRepo.setDriveFolderId(res.folderId)
                        intruderRepo.updateDriveStatus(
                            event.id,
                            DriveStatus.SAVED,
                            res.fileId,
                            res.webViewLink,
                            null
                        )
                        _feedback.value = FeedbackMessage(
                            "Saved to Google Drive (${GoogleDriveUploader.FOLDER_NAME})!"
                        )
                    }
                    is DriveUploadResult.Failure -> {
                        intruderRepo.updateDriveStatus(
                            event.id,
                            DriveStatus.FAILED,
                            null,
                            null,
                            res.reason
                        )
                        _feedback.value = FeedbackMessage("Drive upload failed: ${res.reason}", isError = true)
                    }
                }
            } finally {
                _isUploadingDrive.value = false
            }
        }
    }

    fun onGmailAuthorized(accessToken: String) {
        viewModelScope.launch {
            _isTestingSmtp.value = true
            try {
                val email = GmailOAuthSender.fetchAuthorizedEmail(accessToken)
                if (!email.isNullOrBlank()) {
                    settingsRepo.setConnectedGmailAccount(email)
                    _feedback.value = FeedbackMessage("Connected Gmail: $email")
                } else {
                    _feedback.value = FeedbackMessage(
                        "Gmail authorized, but could not read email address. Check userinfo.email scope.",
                        isError = true
                    )
                }
            } finally {
                _isTestingSmtp.value = false
            }
        }
    }

    fun disconnectGmail() {
        val currentEmail = uiState.value.settings.connectedGmailEmail
        viewModelScope.launch {
            GmailOAuthSender.revokeAccountAccess(app, currentEmail)
            settingsRepo.clearConnectedGmailAccount()
            _feedback.value = FeedbackMessage("Gmail account disconnected.")
        }
    }

    fun sendGmailTestEmail() {
        if (_isTestingSmtp.value) return
        val settings = uiState.value.settings
        if (!settings.isGmailOAuthReady) {
            _feedback.value = FeedbackMessage("Connect a Gmail account first.", isError = true)
            return
        }
        val recipient = settings.connectedGmailEmail.trim()

        viewModelScope.launch {
            _isTestingSmtp.value = true
            try {
                val result = GmailOAuthSender.sendAlertEmail(
                    context = app,
                    senderEmail = recipient,
                    recipientEmail = recipient,
                    subject = "LockGuard Gmail Alert Verified",
                    bodyText = "Your one-tap Gmail alert connection is working!\nDevice: ${Build.MANUFACTURER} ${Build.MODEL}",
                    attachmentFile = null
                )
                _feedback.value = when (result) {
                    is SmtpResult.Success ->
                        FeedbackMessage("Test email sent to $recipient!")
                    is SmtpResult.Failure ->
                        FeedbackMessage("Gmail test failed: ${result.reason}", isError = true)
                }
            } finally {
                _isTestingSmtp.value = false
            }
        }
    }

    fun deactivateDeviceAdmin() {
        DeviceAdminHelper.deactivateAdmin(app)
        refreshPermissions()
        _feedback.value = FeedbackMessage("Device Admin deactivated.")
    }

    fun runTestCapture() {
        if (_isCapturing.value) return
        val perms = readPermissions()
        _permissions.value = perms
        if (!perms.cameraGranted) {
            _feedback.value = FeedbackMessage("Grant Camera permission first.", isError = true)
            return
        }

        viewModelScope.launch {
            _isCapturing.value = true
            try {
                val settings = uiState.value.settings
                val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
                val captureResult = IntruderCameraCapture.capturePhoto(
                    context = app,
                    preferFront = settings.useFrontCamera
                )
                when (captureResult) {
                    is CaptureResult.Success -> {
                        val capturedLocation = if (settings.includeLocationEnabled) {
                            LocationHelper.getCurrentLocationNameIfEnabled(app)
                        } else {
                            null
                        }
                        val captureTimestamp = System.currentTimeMillis()
                        val shouldSend = settings.autoEmailEnabled && settings.isEmailConfigured
                        val recipient = settings.effectiveRecipient
                        val initialStatus = when {
                            shouldSend -> EmailStatus.PENDING
                            !settings.isEmailConfigured -> EmailStatus.NOT_CONFIGURED
                            else -> EmailStatus.PENDING
                        }
                        val eventId = intruderRepo.insert(
                            IntruderEventEntity(
                                timestamp = captureTimestamp,
                                failedAttemptsCount = 0,
                                photoPath = captureResult.file.absolutePath,
                                source = LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE,
                                cameraFacing = captureResult.actualFacing,
                                emailStatus = initialStatus,
                                recipientEmail = recipient.ifBlank { null },
                                errorDetail = null,
                                deviceModel = deviceModel,
                                locationName = capturedLocation?.name,
                                latitude = capturedLocation?.latitude,
                                longitude = capturedLocation?.longitude
                            )
                        )
                        val driveSavedNote = if (uiState.value.isProActive && settings.driveBackupEnabled && settings.isGmailOAuthReady) {
                            when (
                                val driveRes = GoogleDriveUploader.uploadPhoto(
                                    context = app,
                                    accountEmail = settings.connectedGmailEmail,
                                    cachedFolderId = settings.driveFolderId.ifBlank { null },
                                    photoFile = captureResult.file
                                )
                            ) {
                                is DriveUploadResult.Success -> {
                                    settingsRepo.setDriveFolderId(driveRes.folderId)
                                    intruderRepo.updateDriveStatus(
                                        eventId,
                                        DriveStatus.SAVED,
                                        driveRes.fileId,
                                        driveRes.webViewLink,
                                        null
                                    )
                                    " + saved to Drive"
                                }
                                is DriveUploadResult.Failure -> {
                                    intruderRepo.updateDriveStatus(
                                        eventId,
                                        DriveStatus.FAILED,
                                        null,
                                        null,
                                        driveRes.reason
                                    )
                                    ""
                                }
                            }
                        } else {
                            ""
                        }

                        if (shouldSend) {
                            val result = sendEventEmailInternal(
                                eventId = eventId,
                                photoFile = captureResult.file,
                                facing = captureResult.actualFacing,
                                source = LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE,
                                failedAttempts = 0,
                                deviceModel = deviceModel,
                                timestamp = captureTimestamp,
                                settings = settings,
                                locationName = capturedLocation?.name,
                                latitude = capturedLocation?.latitude,
                                longitude = capturedLocation?.longitude
                            )
                            _feedback.value = when (result) {
                                is SmtpResult.Success ->
                                    FeedbackMessage("Test photo emailed to $recipient$driveSavedNote.")
                                is SmtpResult.Failure ->
                                    FeedbackMessage("Photo saved$driveSavedNote! Email failed: ${result.reason}", isError = true)
                            }
                        } else {
                            _feedback.value = FeedbackMessage(
                                if (!settings.isEmailConfigured) {
                                    "Test photo captured$driveSavedNote! Connect Gmail in Settings for auto-email."
                                } else {
                                    "Test photo captured$driveSavedNote and saved to Intruder Log."
                                }
                            )
                        }
                    }
                    is CaptureResult.Failure -> {
                        intruderRepo.insert(
                            IntruderEventEntity(
                                timestamp = System.currentTimeMillis(),
                                failedAttemptsCount = 0,
                                photoPath = null,
                                source = LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE,
                                cameraFacing = if (settings.useFrontCamera) "FRONT" else "BACK",
                                emailStatus = EmailStatus.NO_PHOTO,
                                recipientEmail = settings.effectiveRecipient.ifBlank { null },
                                errorDetail = captureResult.reason,
                                deviceModel = deviceModel
                            )
                        )
                        _feedback.value = FeedbackMessage(captureResult.reason, isError = true)
                    }
                }
            } finally {
                _isCapturing.value = false
            }
        }
    }

    fun retryEmailForEvent(event: IntruderEventEntity) {
        if (_isSendingEmail.value) return
        val settings = uiState.value.settings
        if (!settings.isEmailConfigured) {
            _feedback.value = FeedbackMessage(
                "Connect Gmail in Settings first.",
                isError = true
            )
            return
        }
        val file = event.photoPath?.let(::File)?.takeIf { it.exists() }
        viewModelScope.launch {
            _isSendingEmail.value = true
            try {
                val res = sendEventEmailInternal(
                    eventId = event.id,
                    photoFile = file,
                    facing = event.cameraFacing,
                    source = event.source,
                    failedAttempts = event.failedAttemptsCount,
                    deviceModel = event.deviceModel,
                    timestamp = event.timestamp,
                    settings = settings,
                    locationName = event.locationName,
                    latitude = event.latitude,
                    longitude = event.longitude
                )
                val target = settings.effectiveRecipient
                _feedback.value = when (res) {
                    is SmtpResult.Success ->
                        FeedbackMessage("Alert email sent to $target.")
                    is SmtpResult.Failure ->
                        FeedbackMessage("Email failed: ${res.reason}", isError = true)
                }
            } finally {
                _isSendingEmail.value = false
            }
        }
    }

    fun deleteEvent(event: IntruderEventEntity) {
        viewModelScope.launch {
            intruderRepo.deleteEvent(event)
            _feedback.value = FeedbackMessage("Capture deleted.")
        }
    }

    fun deleteAllEvents() {
        viewModelScope.launch {
            intruderRepo.deleteAllEvents()
            _feedback.value = FeedbackMessage("All captures and logs deleted.")
        }
    }

    private suspend fun sendEventEmailInternal(
        eventId: Long,
        photoFile: File?,
        facing: String,
        source: String,
        failedAttempts: Int,
        deviceModel: String,
        timestamp: Long,
        settings: LockGuardSettings,
        locationName: String? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): SmtpResult {
        val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestamp))
        val subject = if (source == LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE) {
            "LockGuard Test Capture - $deviceModel"
        } else {
            "LockGuard Alert: Wrong Unlock Attempt #$failedAttempts"
        }
        val body = buildString {
            appendLine("LockGuard Security Alert")
            appendLine("------------------------")
            appendLine("Event: ${if (source == LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE) "Manual Test Capture" else "Failed Screen Unlock"}")
            appendLine("Time: $formattedTime")
            appendLine("Failed Attempts: $failedAttempts")
            appendLine("Camera: $facing")
            appendLine("Device: $deviceModel (Android ${Build.VERSION.RELEASE})")
            if (!locationName.isNullOrBlank()) {
                appendLine("Location: $locationName")
                if (latitude != null && longitude != null) {
                    appendLine("Map: https://maps.google.com/?q=$latitude,$longitude")
                }
            }
        }
        val result = GmailOAuthSender.sendAlertEmail(
            context = app,
            senderEmail = settings.connectedGmailEmail,
            recipientEmail = settings.effectiveRecipient,
            subject = subject,
            bodyText = body,
            attachmentFile = photoFile
        )
        when (result) {
            is SmtpResult.Success -> intruderRepo.updateEmailStatus(eventId, EmailStatus.SENT, null)
            is SmtpResult.Failure -> intruderRepo.updateEmailStatus(eventId, EmailStatus.FAILED, result.reason)
        }
        return result
    }

    private fun readPermissions(): PermissionStatus = PermissionStatus(
        cameraGranted = DeviceAdminHelper.hasCameraPermission(app),
        adminActive = DeviceAdminHelper.isAdminActive(app),
        notificationsGranted = DeviceAdminHelper.hasNotificationPermission(app),
        locationGranted = LocationHelper.hasLocationPermission(app),
        gpsEnabled = LocationHelper.isLocationEnabled(app)
    )
}
