package com.ospay.listener.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_events",
    indices = [
        Index(value = ["payload_sha256"], unique = true),
        Index(value = ["sync_status", "next_retry_at_epoch_ms"]),
    ],
)
data class PendingEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "client_event_uuid")
    val clientEventUuid: String,

    @ColumnInfo(name = "source_type")
    val sourceType: String,

    @ColumnInfo(name = "raw_sender")
    val rawSender: String,

    @ColumnInfo(name = "raw_package")
    val rawPackage: String,

    @ColumnInfo(name = "raw_body")
    val rawBody: String,

    @ColumnInfo(name = "payload_sha256")
    val payloadSha256: String,

    @ColumnInfo(name = "captured_at_utc")
    val capturedAtUtc: String,

    @ColumnInfo(name = "sync_status")
    val syncStatus: String = EventSyncStatus.QUEUED.name,

    @ColumnInfo(name = "attempt_count")
    val attemptCount: Int = 0,

    @ColumnInfo(name = "max_attempts")
    val maxAttempts: Int = 12,

    @ColumnInfo(name = "next_retry_at_epoch_ms")
    val nextRetryAtEpochMs: Long = 0L,

    @ColumnInfo(name = "last_http_status")
    val lastHttpStatus: Int? = null,

    @ColumnInfo(name = "last_error")
    val lastError: String = "",

    @ColumnInfo(name = "created_at_epoch_ms")
    val createdAtEpochMs: Long,

    @ColumnInfo(name = "updated_at_epoch_ms")
    val updatedAtEpochMs: Long,
) {
    override fun toString(): String =
        "PendingEventEntity(id=$id, sourceType='$sourceType', payloadSha256='${payloadSha256.take(12)}', syncStatus='$syncStatus', attemptCount=$attemptCount)"
}
