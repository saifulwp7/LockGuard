package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

object EmailStatus {
    const val SENT = "SENT"
    const val FAILED = "FAILED"
    const val PENDING = "PENDING"
    const val NOT_CONFIGURED = "NOT_CONFIGURED"
    const val NO_PHOTO = "NO_PHOTO"
}

object DriveStatus {
    const val NONE = "NONE"
    const val SAVED = "SAVED"
    const val FAILED = "FAILED"
    const val PENDING = "PENDING"
}

@Entity(tableName = "intruder_events")
data class IntruderEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val failedAttemptsCount: Int = 1,
    val photoPath: String? = null,
    val source: String = "WRONG_UNLOCK",
    val cameraFacing: String = "FRONT",
    val emailStatus: String = EmailStatus.PENDING,
    val recipientEmail: String? = null,
    val errorDetail: String? = null,
    val deviceModel: String = "",
    val driveStatus: String = DriveStatus.NONE,
    val driveFileId: String? = null,
    val driveWebLink: String? = null,
    val locationName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null
)
