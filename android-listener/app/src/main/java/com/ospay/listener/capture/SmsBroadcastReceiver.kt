package com.ospay.listener.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.ospay.listener.data.EventSyncStatus
import com.ospay.listener.data.ListenerDatabase
import com.ospay.listener.data.PendingEventEntity
import com.ospay.listener.security.EventSigner
import com.ospay.listener.sync.EventSyncWorker
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Captures complete multipart SMS messages via `pdus` and persists them durably in Room
 * before scheduling signed background sync. Never logs SMS body or credentials.
 */
class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            return
        }
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) {
            return
        }

        val parts = messages.map { sms ->
            SmsPart(
                sender = sms.displayOriginatingAddress ?: sms.originatingAddress.orEmpty(),
                body = sms.displayMessageBody ?: sms.messageBody.orEmpty(),
                timestampMillis = sms.timestampMillis,
            )
        }
        val assembledList = MultipartSmsAssembler.assemble(parts)
        if (assembledList.isEmpty()) {
            return
        }

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = ListenerDatabase.getInstance(appContext).pendingEventDao()
                val nowMs = System.currentTimeMillis()
                var insertedAny = false
                for (sms in assembledList) {
                    val capturedInstant = if (sms.timestampMillis > 0L) {
                        Instant.ofEpochMilli(sms.timestampMillis)
                    } else {
                        Instant.ofEpochMilli(nowMs)
                    }
                    val sha256 = EventSigner.computePayloadSha256(
                        sourceType = SOURCE_TYPE_SMS,
                        rawSender = sms.sender,
                        rawPackage = "",
                        rawBody = sms.body,
                    )
                    val entity = PendingEventEntity(
                        clientEventUuid = UUID.randomUUID().toString(),
                        sourceType = SOURCE_TYPE_SMS,
                        rawSender = sms.sender.take(160),
                        rawPackage = "",
                        rawBody = sms.body.take(MAX_BODY_CHARS),
                        payloadSha256 = sha256,
                        capturedAtUtc = EventSigner.currentTimestampUtc(capturedInstant),
                        syncStatus = EventSyncStatus.QUEUED.name,
                        createdAtEpochMs = nowMs,
                        updatedAtEpochMs = nowMs,
                    )
                    val rowId = dao.insertIgnoreDuplicate(entity)
                    if (rowId != -1L) {
                        insertedAny = true
                    }
                }
                if (insertedAny) {
                    EventSyncWorker.enqueueNow(appContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val SOURCE_TYPE_SMS = "SMS"
        private const val MAX_BODY_CHARS = 8192
    }
}
