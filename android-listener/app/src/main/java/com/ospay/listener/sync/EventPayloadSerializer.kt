package com.ospay.listener.sync

import com.ospay.listener.data.PendingEventEntity
import org.json.JSONObject

/**
 * Produces the canonical UTF-8 JSON body transmitted to `/api/v1/devices/events`.
 * Must remain byte-stable between signing and HTTP write.
 */
object EventPayloadSerializer {
    fun toJsonString(event: PendingEventEntity): String =
        JSONObject()
            .put("source_type", event.sourceType)
            .put("raw_sender", event.rawSender)
            .put("raw_package", event.rawPackage)
            .put("raw_body", event.rawBody)
            .put("captured_at_utc", event.capturedAtUtc)
            .put("client_event_uuid", event.clientEventUuid)
            .toString()

    fun toUtf8Bytes(event: PendingEventEntity): ByteArray =
        toJsonString(event).toByteArray(Charsets.UTF_8)
}
