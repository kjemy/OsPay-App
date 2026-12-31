package com.ospay.listener.data

/**
 * Deterministic exponential backoff calculator for durable offline sync retries.
 */
object BackoffPolicy {
    const val DEFAULT_BASE_DELAY_MS = 5_000L
    const val DEFAULT_MAX_DELAY_MS = 1_800_000L // 30 minutes

    fun computeDelayMs(
        attemptCount: Int,
        baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
        maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    ): Long {
        val safeAttempt = attemptCount.coerceAtLeast(1)
        val exp = (safeAttempt - 1).coerceAtMost(16)
        val factor = 1L shl exp
        val raw = if (baseDelayMs > maxDelayMs / factor) maxDelayMs else baseDelayMs * factor
        return raw.coerceAtMost(maxDelayMs)
    }

    fun nextRetryAtEpochMs(nowEpochMs: Long, attemptCount: Int): Long =
        nowEpochMs + computeDelayMs(attemptCount)
}
