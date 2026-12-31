package com.ospay.listener.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ospay.listener.data.EventSyncStatus
import com.ospay.listener.data.ListenerDatabase
import com.ospay.listener.data.PendingEventEntity
import com.ospay.listener.security.EventSigner
import com.ospay.listener.security.SecureCredentialStore
import com.ospay.listener.sync.EventSyncWorker
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Captures allowed wallet/bank notifications (e.g. InstaPay) using a dynamic package allowlist.
 * Persists events to Room before syncing and never logs notification text or credentials.
 */
class WalletNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val notification = posted.notification ?: return
        val extras = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val body = bigText.ifEmpty { plainText }

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val appContext = applicationContext
        val dynamicPackages = runCatching {
            SecureCredentialStore(appContext).loadAllowedPackages()
        }.getOrDefault(emptySet())

        if (
            !PackageFilterPolicy.shouldCapture(
                packageName = posted.packageName,
                bodyText = body,
                isOngoing = posted.isOngoing,
                isGroupSummary = isGroupSummary,
                dynamicPackages = dynamicPackages,
            )
        ) {
            return
        }

        val combinedBody = if (title.isNotEmpty() && !body.contains(title)) {
            "$title: $body"
        } else {
            body
        }.take(MAX_BODY_CHARS)

        val pkgName = posted.packageName.orEmpty().trim().lowercase().take(160)
        val senderLabel = title.ifEmpty { pkgName }.take(160)
        val postedMs = if (posted.postTime > 0L) posted.postTime else System.currentTimeMillis()

        serviceScope.launch {
            val nowMs = System.currentTimeMillis()
            val sha256 = EventSigner.computePayloadSha256(
                sourceType = SOURCE_TYPE_NOTIFICATION,
                rawSender = senderLabel,
                rawPackage = pkgName,
                rawBody = combinedBody,
            )
            val entity = PendingEventEntity(
                clientEventUuid = UUID.randomUUID().toString(),
                sourceType = SOURCE_TYPE_NOTIFICATION,
                rawSender = senderLabel,
                rawPackage = pkgName,
                rawBody = combinedBody,
                payloadSha256 = sha256,
                capturedAtUtc = EventSigner.currentTimestampUtc(Instant.ofEpochMilli(postedMs)),
                syncStatus = EventSyncStatus.QUEUED.name,
                createdAtEpochMs = nowMs,
                updatedAtEpochMs = nowMs,
            )
            val rowId = ListenerDatabase.getInstance(appContext)
                .pendingEventDao()
                .insertIgnoreDuplicate(entity)
            if (rowId != -1L) {
                EventSyncWorker.enqueueNow(appContext)
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val SOURCE_TYPE_NOTIFICATION = "NOTIFICATION"
        private const val MAX_BODY_CHARS = 8192
    }
}
