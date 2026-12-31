package com.ospay.listener.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PendingEventDao {
    /**
     * Inserts a captured event durably. Returns `-1L` when `payload_sha256` already exists.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreDuplicate(event: PendingEventEntity): Long

    @Query(
        """
        SELECT * FROM pending_events
        WHERE sync_status IN ('QUEUED', 'FAILED')
          AND attempt_count < max_attempts
          AND next_retry_at_epoch_ms <= :nowEpochMs
        ORDER BY created_at_epoch_ms ASC
        LIMIT :limit
        """,
    )
    suspend fun getDueEvents(nowEpochMs: Long, limit: Int = 20): List<PendingEventEntity>

    @Query(
        """
        UPDATE pending_events
        SET sync_status = 'SYNCING',
            updated_at_epoch_ms = :nowEpochMs
        WHERE id = :id AND sync_status IN ('QUEUED', 'FAILED')
        """,
    )
    suspend fun markSyncing(id: Long, nowEpochMs: Long): Int

    @Query(
        """
        UPDATE pending_events
        SET sync_status = 'SYNCED',
            last_http_status = :httpStatus,
            last_error = '',
            updated_at_epoch_ms = :nowEpochMs
        WHERE id = :id
        """,
    )
    suspend fun markSynced(id: Long, httpStatus: Int, nowEpochMs: Long)

    @Query(
        """
        UPDATE pending_events
        SET sync_status = :nextStatus,
            attempt_count = :attemptCount,
            next_retry_at_epoch_ms = :nextRetryAtEpochMs,
            last_http_status = :httpStatus,
            last_error = :errorCode,
            updated_at_epoch_ms = :nowEpochMs
        WHERE id = :id
        """,
    )
    suspend fun markRetryOrFailed(
        id: Long,
        nextStatus: String,
        attemptCount: Int,
        nextRetryAtEpochMs: Long,
        httpStatus: Int?,
        errorCode: String,
        nowEpochMs: Long,
    )

    @Query(
        """
        UPDATE pending_events
        SET sync_status = 'QUEUED',
            updated_at_epoch_ms = :nowEpochMs
        WHERE sync_status = 'SYNCING'
          AND updated_at_epoch_ms <= :staleBeforeEpochMs
        """,
    )
    suspend fun recoverStuckSyncing(staleBeforeEpochMs: Long, nowEpochMs: Long): Int

    @Query("SELECT COUNT(*) FROM pending_events WHERE sync_status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("DELETE FROM pending_events WHERE sync_status = 'SYNCED' AND updated_at_epoch_ms < :cutoffEpochMs")
    suspend fun pruneSyncedOlderThan(cutoffEpochMs: Long): Int
}
