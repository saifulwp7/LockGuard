package com.example.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserHandle
import androidx.core.content.ContextCompat
import com.example.LockGuardApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Receives OS-level lock-screen unlock failure and success callbacks when the
 * user enables LockGuard as a Device Admin.
 */
class LockGuardDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        NotificationHelper.postSecurityAlert(
            context = context,
            eventId = 1L,
            title = "LockGuard Shield Activated",
            message = "Wrong unlock attempts will now be captured automatically."
        )
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        NotificationHelper.postSecurityAlert(
            context = context,
            eventId = 2L,
            title = "LockGuard Shield Paused",
            message = "Device Admin was disabled. Re-enable to detect failed unlock attempts."
        )
    }

    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        super.onPasswordFailed(context, intent, user)
        handlePasswordFailed(context)
    }

    @Deprecated("Deprecated in Java")
    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            handlePasswordFailed(context)
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent, user: UserHandle) {
        super.onPasswordSucceeded(context, intent, user)
        resetFailedCounter(context)
    }

    @Deprecated("Deprecated in Java")
    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        super.onPasswordSucceeded(context, intent)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            resetFailedCounter(context)
        }
    }

    private fun handlePasswordFailed(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? LockGuardApplication ?: return@launch
                val settings = app.settingsRepository.settingsFlow.first()
                if (!settings.protectionEnabled) return@launch

                val count = app.settingsRepository.incrementFailedAttempts()
                if (count < settings.failedAttemptThreshold) return@launch

                startCaptureServiceSafely(
                    context = context.applicationContext,
                    failedAttempts = count,
                    source = SOURCE_WRONG_UNLOCK
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun resetFailedCounter(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? LockGuardApplication ?: return@launch
                app.settingsRepository.resetFailedAttempts()
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun startCaptureServiceSafely(
        context: Context,
        failedAttempts: Int,
        source: String
    ) {
        val serviceIntent = Intent(context, IntruderCaptureService::class.java).apply {
            action = IntruderCaptureService.ACTION_CAPTURE
            putExtra(IntruderCaptureService.EXTRA_FAILED_ATTEMPTS, failedAttempts)
            putExtra(IntruderCaptureService.EXTRA_SOURCE, source)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            // Android 14+ may block starting a camera foreground service from background
            // on certain OEM builds; record the attempt safely instead of crashing.
            CoroutineScope(Dispatchers.IO).launch {
                val app = context.applicationContext as? LockGuardApplication ?: return@launch
                val eventId = app.intruderRepository.recordBackgroundRestrictionEvent(
                    failedAttempts = failedAttempts,
                    reason = e.localizedMessage ?: "OS blocked background camera launch."
                )
                NotificationHelper.postSecurityAlert(
                    context = context,
                    eventId = eventId,
                    title = "Wrong Unlock Detected (#$failedAttempts)",
                    message = "Failed unlock logged. Background camera was blocked by Android privacy limits."
                )
            }
        }
    }

    companion object {
        const val SOURCE_WRONG_UNLOCK = "WRONG_UNLOCK"
        const val SOURCE_TEST_CAPTURE = "TEST_CAPTURE"
    }
}
