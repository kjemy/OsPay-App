package com.ospay.listener.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class SignedEventHeaders(
    val deviceUid: String,
    val timestamp: String,
    val nonce: String,
    val signatureHex: String,
) {
    fun toHeaderMap(): Map<String, String> = mapOf(
        EventSigner.HEADER_DEVICE_UID to deviceUid,
        EventSigner.HEADER_TIMESTAMP to timestamp,
        EventSigner.HEADER_NONCE to nonce,
        EventSigner.HEADER_SIGNATURE to signatureHex,
    )

    override fun toString(): String =
        "SignedEventHeaders(deviceUid='$deviceUid', timestamp='$timestamp', noncePrefix='${nonce.take(8)}', signatureHex=[REDACTED])"
}

data class SignedServerRedirect(
    val deviceUid: String,
    val newServerBaseUrl: String,
    val issuedAtUtc: String,
    val expiresAtUtc: String,
    val nonce: String,
    val signatureHex: String,
) {
    override fun toString(): String =
        "SignedServerRedirect(deviceUid='$deviceUid', newServerBaseUrl='$newServerBaseUrl', expiresAtUtc='$expiresAtUtc', signatureHex=[REDACTED])"
}

/**
 * Pure Kotlin HMAC-SHA256 signer and payload normalizer guaranteed byte-for-byte identical
 * to Python `core/device_ingest.py` and `core/matcher.py`.
 */
object EventSigner {
    const val HEADER_DEVICE_UID = "X-OsPay-Device-Uid"
    const val HEADER_TIMESTAMP = "X-OsPay-Timestamp"
    const val HEADER_NONCE = "X-OsPay-Nonce"
    const val HEADER_SIGNATURE = "X-OsPay-Signature"
    const val SERVER_REDIRECT_PREFIX = "OSPAY_SERVER_REDIRECT_V1"

    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val PIPE = '|'
    private const val REDIRECT_MAX_FUTURE_ISSUE_SECONDS = 300L
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val NONCE_REGEX = Regex("^[A-Za-z0-9._-]{16,128}$")
    private val HEX64_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val SECURE_RANDOM = SecureRandom()
    private val RFC3339_UTC_SECONDS: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun generateNonce(numBytes: Int = 16): String {
        require(numBytes >= 12) { "Nonce must be at least 12 random bytes" }
        val buf = ByteArray(numBytes)
        SECURE_RANDOM.nextBytes(buf)
        return bytesToLowerHex(buf)
    }

    fun currentTimestampUtc(instant: Instant = Instant.now()): String =
        RFC3339_UTC_SECONDS.format(instant)

    fun currentEpochSeconds(instant: Instant = Instant.now()): String =
        instant.epochSecond.toString()

    fun buildCanonicalPayload(
        rawBodyUtf8: ByteArray,
        timestamp: String,
        nonce: String,
        deviceUid: String,
    ): ByteArray {
        val suffix = "$PIPE$timestamp$PIPE$nonce$PIPE$deviceUid".toByteArray(Charsets.UTF_8)
        return ByteArray(rawBodyUtf8.size + suffix.size).also { out ->
            System.arraycopy(rawBodyUtf8, 0, out, 0, rawBodyUtf8.size)
            System.arraycopy(suffix, 0, out, rawBodyUtf8.size, suffix.size)
        }
    }

    fun computeSignatureHex(
        signingKeyUtf8: String,
        rawBodyUtf8: ByteArray,
        timestamp: String,
        nonce: String,
        deviceUid: String,
    ): String {
        val keyBytes = signingKeyUtf8.toByteArray(Charsets.UTF_8)
        require(keyBytes.size >= 16) { "Signing key must be at least 16 bytes" }
        val canonical = buildCanonicalPayload(rawBodyUtf8, timestamp, nonce, deviceUid)
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(keyBytes, HMAC_ALGORITHM))
        return bytesToLowerHex(mac.doFinal(canonical))
    }

    fun signEvent(
        signingKeyUtf8: String,
        rawBodyUtf8: ByteArray,
        deviceUid: String,
        timestamp: String = currentTimestampUtc(),
        nonce: String = generateNonce(),
    ): SignedEventHeaders {
        val sigHex = computeSignatureHex(
            signingKeyUtf8 = signingKeyUtf8,
            rawBodyUtf8 = rawBodyUtf8,
            timestamp = timestamp,
            nonce = nonce,
            deviceUid = deviceUid,
        )
        return SignedEventHeaders(
            deviceUid = deviceUid,
            timestamp = timestamp,
            nonce = nonce,
            signatureHex = sigHex,
        )
    }

    fun verifySignatureConstantTime(
        signingKeyUtf8: String,
        rawBodyUtf8: ByteArray,
        timestamp: String,
        nonce: String,
        deviceUid: String,
        expectedHex: String,
    ): Boolean {
        val cleaned = expectedHex.trim().lowercase(Locale.ROOT)
        if (cleaned.length != 64) {
            return false
        }
        val actual = computeSignatureHex(signingKeyUtf8, rawBodyUtf8, timestamp, nonce, deviceUid)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.UTF_8),
            cleaned.toByteArray(Charsets.UTF_8),
        )
    }

    fun buildServerRedirectCanonical(
        deviceUid: String,
        newServerBaseUrl: String,
        issuedAtUtc: String,
        expiresAtUtc: String,
        nonce: String,
    ): ByteArray =
        "$SERVER_REDIRECT_PREFIX$PIPE$deviceUid$PIPE$newServerBaseUrl$PIPE$issuedAtUtc$PIPE$expiresAtUtc$PIPE$nonce"
            .toByteArray(Charsets.UTF_8)

    fun computeServerRedirectSignatureHex(
        signingKeyUtf8: String,
        deviceUid: String,
        newServerBaseUrl: String,
        issuedAtUtc: String,
        expiresAtUtc: String,
        nonce: String,
    ): String {
        val keyBytes = signingKeyUtf8.toByteArray(Charsets.UTF_8)
        require(keyBytes.size >= 16) { "Signing key must be at least 16 bytes" }
        val canonical = buildServerRedirectCanonical(
            deviceUid = deviceUid,
            newServerBaseUrl = newServerBaseUrl,
            issuedAtUtc = issuedAtUtc,
            expiresAtUtc = expiresAtUtc,
            nonce = nonce,
        )
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(keyBytes, HMAC_ALGORITHM))
        return bytesToLowerHex(mac.doFinal(canonical))
    }

    /**
     * Strictly verifies a signed remote `server_base_url` redirect directive (fail-closed, HTTPS-only).
     */
    fun verifyServerRedirect(
        signingKeyUtf8: String,
        expectedDeviceUid: String,
        redirect: SignedServerRedirect,
        now: Instant = Instant.now(),
    ): Boolean {
        return try {
            val cleanUid = redirect.deviceUid.trim()
            if (cleanUid.isEmpty() || cleanUid != expectedDeviceUid.trim()) return false
            val rawUrl = redirect.newServerBaseUrl.trim().trimEnd('/')
            val normalizedUrl = SecureCredentialStore.normalizeAndValidateHttpsOnlyUrl(rawUrl)
            if (rawUrl != normalizedUrl) return false
            val cleanNonce = redirect.nonce.trim()
            val cleanSig = redirect.signatureHex.trim().lowercase(Locale.ROOT)
            if (!NONCE_REGEX.matches(cleanNonce) || !HEX64_REGEX.matches(cleanSig)) return false
            val issuedAt = Instant.parse(redirect.issuedAtUtc.trim())
            val expiresAt = Instant.parse(redirect.expiresAtUtc.trim())
            // Strict fail-closed boundary: exp <= now is EXPIRED.
            if (!now.isBefore(expiresAt) || !issuedAt.isBefore(expiresAt)) return false
            if (!issuedAt.isBefore(now.plusSeconds(REDIRECT_MAX_FUTURE_ISSUE_SECONDS))) return false
            val actualSig = computeServerRedirectSignatureHex(
                signingKeyUtf8 = signingKeyUtf8,
                deviceUid = cleanUid,
                newServerBaseUrl = normalizedUrl,
                issuedAtUtc = redirect.issuedAtUtc.trim(),
                expiresAtUtc = redirect.expiresAtUtc.trim(),
                nonce = cleanNonce,
            )
            MessageDigest.isEqual(
                actualSig.toByteArray(Charsets.UTF_8),
                cleanSig.toByteArray(Charsets.UTF_8),
            )
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Converts Arabic-Indic (U+0660..U+0669) and Extended Arabic-Indic/Persian (U+06F0..U+06F9)
     * digits to ASCII digits and normalizes decimal/thousands separators to match `core/parsers.py`.
     */
    fun normalizeDigits(input: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
                in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
                '\u066B' -> sb.append('.')
                '\u066C' -> sb.append(',')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Mirrors Python `core/matcher.py:compute_payload_sha256` exactly for local + server dedup.
     */
    fun computePayloadSha256(
        sourceType: String,
        rawSender: String,
        rawPackage: String,
        rawBody: String,
    ): String {
        val canonical = buildString {
            append(sourceType.trim().uppercase(Locale.ROOT))
            append(PIPE)
            append(rawSender.trim().lowercase(Locale.ROOT))
            append(PIPE)
            append(rawPackage.trim().lowercase(Locale.ROOT))
            append(PIPE)
            append(normalizeDigits(rawBody).trim())
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest)
    }

    private fun bytesToLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}
