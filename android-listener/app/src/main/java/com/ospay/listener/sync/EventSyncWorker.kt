package com.ospay.listener.sync

import android.content.Context
import androidx.work.BackoffPolicy as WorkBackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ospay.listener.data.BackoffPolicy
import com.ospay.listener.data.EventSyncStatus
import com.ospay.listener.data.ListenerDatabase
import com.ospay.listener.security.EventSigner
import com.ospay.listener.security.SecureCredentialStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Durable offline-first sync worker.
 * - Requires connected network (`NetworkType.CONNECTED`).
 * - Recovers rows left in `SYNCING` after process kill or crash.
 * - Signs EVERY attempt with a fresh random `Nonce` + UTC `Timestamp` via `EventSigner`.
 * - Applies exponential backoff without losing events on offline/5xx/timeout errors.
 * - Never prints credentials, signatures, or raw message content.
 */
class EventSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun doWork(): Result {
        val credentials = runCatching {
            SecureCredentialStore(applicationContext).loadCredentials()
        }.getOrNull() ?: return Result.retry()

        val dao = ListenerDatabase.getInstance(applicationContext).pendingEventDao()
        val nowMs = System.currentTimeMillis()
        dao.recoverStuckSyncing(staleBeforeEpochMs = nowMs - STUCK_SYNC_TIMEOUT_MS, nowEpochMs = nowMs)

        val dueEvents = dao.getDueEvents(nowEpochMs = nowMs, limit = BATCH_LIMIT)
        if (dueEvents.isEmpty()) {
            return Result.success()
        }

        val endpointUrl = "${credentials.serverBaseUrl.trimEnd('/')}$EVENTS_ENDPOINT_PATH"
        var shouldRetryWork = false

        for (event in dueEvents) {
            val claimTime = System.currentTimeMillis()
            val claimed = dao.markSyncing(event.id, claimTime)
            if (claimed != 1) {
                continue
            }

            val wireBytes = EventPayloadSerializer.toUtf8Bytes(event)
            val signedHeaders = EventSigner.signEvent(
                signingKeyUtf8 = credentials.signingMaterial,
                rawBodyUtf8 = wireBytes,
                deviceUid = credentials.deviceUid,
            )

            val requestBuilder = Request.Builder()
                .url(endpointUrl)
                .post(wireBytes.toRequestBody(JSON_MEDIA_TYPE))
            signedHeaders.toHeaderMap().forEach { (name, value) ->
                requestBuilder.header(name, value)
            }

            try {
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val code = response.code
                    val doneMs = System.currentTimeMillis()
                    when {
                        code in 200..299 -> {
                            dao.markSynced(event.id, code, doneMs)
                        }
                        code == 409 -> {
                            val bodyText = response.body?.string().orEmpty()
                            if (bodyText.contains("DUPLICATE_PAYLOAD") || bodyText.contains("DUPLICATE_REF")) {
                                dao.markSynced(event.id, code, doneMs)
                            } else {
                                scheduleRetry(dao, event.id, event.attemptCount, event.maxAttempts, code, "HTTP_409_CONFLICT", doneMs)
                                shouldRetryWork = true
                            }
                        }
                        code == 400 || code == 422 -> {
                            // Keep record durably as FAILED for diagnostics instead of dropping it silently.
                            dao.markRetryOrFailed(
                                id = event.id,
                                nextStatus = EventSyncStatus.FAILED.name,
                                attemptCount = event.maxAttempts,
                                nextRetryAtEpochMs = doneMs + BackoffPolicy.DEFAULT_MAX_DELAY_MS,
                                httpStatus = code,
                                errorCode = "HTTP_${code}_REJECTED",
                                nowEpochMs = doneMs,
                            )
                        }
                        else -> {
                            // Includes 401/403 (clock skew/re-pair pending), 429, and 5xx.
                            scheduleRetry(dao, event.id, event.attemptCount, event.maxAttempts, code, "HTTP_$code", doneMs)
                            shouldRetryWork = true
                        }
                    }
                }
            } catch (_: IOException) {
                val failMs = System.currentTimeMillis()
                scheduleRetry(dao, event.id, event.attemptCount, event.maxAttempts, null, "NETWORK_IO_ERROR", failMs)
                shouldRetryWork = true
            }
        }

        return if (shouldRetryWork) Result.retry() else Result.success()
    }

    private suspend fun scheduleRetry(
        dao: com.ospay.listener.data.PendingEventDao,
        eventId: Long,
        previousAttempts: Int,
        maxAttempts: Int,
        httpStatus: Int?,
        errorCode: String,
        nowMs: Long,
    ) {
        val nextAttempts = previousAttempts + 1
        val nextStatus = if (nextAttempts >= maxAttempts) {
            EventSyncStatus.FAILED.name
        } else {
            EventSyncStatus.QUEUED.name
        }
        val nextRetryAt = BackoffPolicy.nextRetryAtEpochMs(nowMs, nextAttempts)
        dao.markRetryOrFailed(
            id = eventId,
            nextStatus = nextStatus,
            attemptCount = nextAttempts,
            nextRetryAtEpochMs = nextRetryAt,
            httpStatus = httpStatus,
            errorCode = errorCode,
            nowEpochMs = nowMs,
        )
    }

    companion object {
        const val EVENTS_ENDPOINT_PATH = "/api/v1/devices/events"
        private const val UNIQUE_IMMEDIATE_WORK = "listener_event_sync_now"
        private const val UNIQUE_PERIODIC_WORK = "listener_event_sync_periodic"
        private const val BATCH_LIMIT = 25
        private const val STUCK_SYNC_TIMEOUT_MS = 120_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun networkConstraints(): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        fun enqueueNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<EventSyncWorker>()
                .setConstraints(networkConstraints())
                .setBackoffCriteria(WorkBackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_IMMEDIATE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<EventSyncWorker>(15L, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .setBackoffCriteria(WorkBackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
