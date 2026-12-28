package com.example.data

import android.os.Build
import com.example.security.LockGuardDeviceAdminReceiver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.io.File

class IntruderRepository(private val dao: IntruderEventDao) {

    val allEvents: Flow<List<IntruderEventEntity>> = dao.observeAll()

    suspend fun getById(id: Long): IntruderEventEntity? = dao.getById(id)

    suspend fun insert(event: IntruderEventEntity): Long = dao.insert(event)

    suspend fun updateEmailStatus(id: Long, status: String, error: String?) {
        dao.updateEmailStatus(id, status, error)
    }

    suspend fun updateDriveStatus(
        id: Long,
        status: String,
        fileId: String?,
        webLink: String?,
        error: String?
    ) {
        dao.updateDriveStatus(id, status, fileId, webLink, error)
    }

    suspend fun recordBackgroundRestrictionEvent(
        failedAttempts: Int,
        reason: String
    ): Long {
        return dao.insert(
            IntruderEventEntity(
                timestamp = System.currentTimeMillis(),
                failedAttemptsCount = failedAttempts,
                photoPath = null,
                source = LockGuardDeviceAdminReceiver.SOURCE_WRONG_UNLOCK,
                cameraFacing = "FRONT",
                emailStatus = EmailStatus.NO_PHOTO,
                recipientEmail = null,
                errorDetail = reason,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            )
        )
    }

    suspend fun deleteEvent(event: IntruderEventEntity) {
        if (!event.photoPath.isNullOrBlank()) {
            runCatching { File(event.photoPath).delete() }
        }
        dao.deleteById(event.id)
    }

    suspend fun deleteAllEvents() {
        val events = dao.observeAll().first()
        events.forEach { event ->
            if (!event.photoPath.isNullOrBlank()) {
                runCatching { File(event.photoPath).delete() }
            }
        }
        dao.deleteAll()
    }
}
