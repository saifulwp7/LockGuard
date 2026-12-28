package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface IntruderEventDao {

    @Query("SELECT * FROM intruder_events ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<IntruderEventEntity>>

    @Query("SELECT * FROM intruder_events WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): IntruderEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: IntruderEventEntity): Long

    @Query("UPDATE intruder_events SET emailStatus = :status, errorDetail = :error WHERE id = :id")
    suspend fun updateEmailStatus(id: Long, status: String, error: String?)

    @Query("UPDATE intruder_events SET driveStatus = :status, driveFileId = :fileId, driveWebLink = :webLink, errorDetail = :error WHERE id = :id")
    suspend fun updateDriveStatus(
        id: Long,
        status: String,
        fileId: String?,
        webLink: String?,
        error: String?
    )

    @Query("DELETE FROM intruder_events WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM intruder_events")
    suspend fun deleteAll()
}
