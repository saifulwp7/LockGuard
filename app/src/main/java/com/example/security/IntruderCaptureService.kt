package com.example.security

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.BuildConfig
import com.example.LockGuardApplication
import com.example.data.DriveStatus
import com.example.data.EmailStatus
import com.example.data.IntruderEventEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground camera service triggered when a failed unlock attempt crosses the
 * configured threshold (or via a user-initiated test capture). Captures a real
 * photo, persists the record in Room, and dispatches an SMTP email alert.
 */
class IntruderCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val failedAttempts = intent?.getIntExtra(EXTRA_FAILED_ATTEMPTS, 1) ?: 1
        val source = intent?.getStringExtra(EXTRA_SOURCE)
            ?: LockGuardDeviceAdminReceiver.SOURCE_WRONG_UNLOCK

        val notification = NotificationHelper.buildCaptureForegroundNotification(
            context = this,
            statusText = if (source == LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE) {
                "Running test intruder capture…"
            } else {
                "Capturing unauthorized unlock attempt…"
            }
        )

        val startedForeground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NotificationHelper.NOTIFICATION_ID_FOREGROUND,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
            } else {
                startForeground(NotificationHelper.NOTIFICATION_ID_FOREGROUND, notification)
            }
            true
        }.getOrDefault(false)

        if (!startedForeground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val wakeLock = runCatching {
                getSystemService(PowerManager::class.java)?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "LockGuard::IntruderCapture"
                )?.apply { acquire(35_000L) }
            }.getOrNull()

            try {
                executeCapturePipeline(failedAttempts, source)
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private suspend fun executeCapturePipeline(failedAttempts: Int, source: String) {
        val app = applicationContext as? LockGuardApplication ?: return
        val settings = app.settingsRepository.settingsFlow.first()
        val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val timestamp = System.currentTimeMillis()

        val captureResult = IntruderCameraCapture.capturePhoto(
            context = applicationContext,
            preferFront = settings.useFrontCamera
        )

        val photoFile = (captureResult as? CaptureResult.Success)?.file
        val facing = (captureResult as? CaptureResult.Success)?.actualFacing
            ?: if (settings.useFrontCamera) "FRONT" else "BACK"
        val captureError = (captureResult as? CaptureResult.Failure)?.reason

        val capturedLocation = if (settings.includeLocationEnabled) {
            LocationHelper.getCurrentLocationNameIfEnabled(applicationContext)
        } else {
            null
        }

        val isReadyToEmail = settings.isGmailOAuthReady
        val shouldSendEmail = photoFile != null && settings.autoEmailEnabled && isReadyToEmail
        val recipient = settings.effectiveRecipient

        val initialStatus = when {
            photoFile == null -> EmailStatus.NO_PHOTO
            !settings.autoEmailEnabled -> EmailStatus.PENDING
            !isReadyToEmail -> EmailStatus.NOT_CONFIGURED
            else -> EmailStatus.PENDING
        }

        val eventId = app.intruderRepository.insert(
            IntruderEventEntity(
                timestamp = timestamp,
                failedAttemptsCount = failedAttempts,
                photoPath = photoFile?.absolutePath,
                source = source,
                cameraFacing = facing,
                emailStatus = initialStatus,
                recipientEmail = recipient.ifBlank { null },
                errorDetail = captureError,
                deviceModel = deviceModel,
                locationName = capturedLocation?.name,
                latitude = capturedLocation?.latitude,
                longitude = capturedLocation?.longitude
            )
        )

        if (shouldSendEmail) {
            val formattedTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(Date(timestamp))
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
                if (capturedLocation != null) {
                    appendLine("Location: ${capturedLocation.name}")
                    appendLine("Map: ${capturedLocation.mapsUrl}")
                }
                appendLine()
                appendLine("The captured photo is attached to this email.")
            }

            val sendResult = GmailOAuthSender.sendAlertEmail(
                context = applicationContext,
                senderEmail = settings.connectedGmailEmail,
                recipientEmail = recipient,
                subject = subject,
                bodyText = body,
                attachmentFile = photoFile
            )

            when (sendResult) {
                is SmtpResult.Success -> {
                    app.intruderRepository.updateEmailStatus(eventId, EmailStatus.SENT, null)
                    NotificationHelper.postSecurityAlert(
                        context = this,
                        eventId = eventId,
                        title = "Intruder Photo Emailed",
                        message = "Sent alert to $recipient."
                    )
                }
                is SmtpResult.Failure -> {
                    app.intruderRepository.updateEmailStatus(
                        eventId,
                        EmailStatus.FAILED,
                        sendResult.reason
                    )
                    NotificationHelper.postSecurityAlert(
                        context = this,
                        eventId = eventId,
                        title = "Photo Saved — Email Failed",
                        message = sendResult.reason
                    )
                }
            }
        } else {
            val title = when {
                photoFile == null -> "Capture Failed"
                source == LockGuardDeviceAdminReceiver.SOURCE_TEST_CAPTURE -> "Test Photo Captured"
                else -> "Intruder Photo Saved"
            }
            val message = when {
                photoFile == null -> captureError ?: "Could not access camera."
                !isReadyToEmail -> "Saved locally. Connect Gmail in Settings for auto-email."
                else -> "Saved locally in Intruder Log."
            }
            NotificationHelper.postSecurityAlert(this, eventId, title, message)
        }

        // Back up photo to Google Drive for active Play Pro subscribers
        // (or in debug test builds when the BuildConfig.DEBUG test toggle is enabled)
        val isProSubscriber = if (photoFile != null && settings.driveBackupEnabled && settings.isGmailOAuthReady) {
            (BuildConfig.DEBUG && settings.debugDriveTestEnabled) ||
                app.billingManager.refreshEntitlementSuspend()
        } else {
            false
        }
        if (photoFile != null && settings.driveBackupEnabled && settings.isGmailOAuthReady && isProSubscriber) {
            app.intruderRepository.updateDriveStatus(eventId, DriveStatus.PENDING, null, null, null)
            when (
                val driveRes = GoogleDriveUploader.uploadPhoto(
                    context = applicationContext,
                    accountEmail = settings.connectedGmailEmail,
                    cachedFolderId = settings.driveFolderId.ifBlank { null },
                    photoFile = photoFile
                )
            ) {
                is DriveUploadResult.Success -> {
                    app.settingsRepository.setDriveFolderId(driveRes.folderId)
                    app.intruderRepository.updateDriveStatus(
                        eventId,
                        DriveStatus.SAVED,
                        driveRes.fileId,
                        driveRes.webViewLink,
                        null
                    )
                }
                is DriveUploadResult.Failure -> {
                    app.intruderRepository.updateDriveStatus(
                        eventId,
                        DriveStatus.FAILED,
                        null,
                        null,
                        driveRes.reason
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CAPTURE = "com.example.lockguard.ACTION_CAPTURE"
        const val EXTRA_FAILED_ATTEMPTS = "extra_failed_attempts"
        const val EXTRA_SOURCE = "extra_source"
    }
}
