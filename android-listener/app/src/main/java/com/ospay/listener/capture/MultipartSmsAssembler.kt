package com.ospay.listener.capture

data class SmsPart(
    val sender: String,
    val body: String,
    val timestampMillis: Long,
)

data class AssembledSms(
    val sender: String,
    val body: String,
    val timestampMillis: Long,
    val partCount: Int,
)

/**
 * Pure Kotlin assembler that preserves arrival order and joins multipart SMS PDUs per sender.
 */
object MultipartSmsAssembler {
    fun assemble(parts: List<SmsPart>): List<AssembledSms> {
        if (parts.isEmpty()) return emptyList()

        val grouped = LinkedHashMap<String, MutableList<SmsPart>>()
        for (part in parts) {
            if (part.body.isEmpty()) continue
            val key = part.sender.trim().ifEmpty { "UNKNOWN" }
            grouped.getOrPut(key) { mutableListOf() }.add(part)
        }

        return grouped.mapNotNull { (sender, senderParts) ->
            val joined = buildString {
                for (p in senderParts) {
                    append(p.body)
                }
            }.trim()
            if (joined.isEmpty()) {
                null
            } else {
                AssembledSms(
                    sender = sender,
                    body = joined,
                    timestampMillis = senderParts.first().timestampMillis,
                    partCount = senderParts.size,
                )
            }
        }
    }
}
