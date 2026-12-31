package com.ospay.listener.pairing

import com.ospay.listener.security.SecureCredentialStore
import java.time.Instant
import org.json.JSONObject

data class QrPairingPayload(
    val deviceUid: String,
    val pairingToken: String,
    val serverBaseUrl: String,
    val expiresAtUtc: String,
) {
    override fun toString(): String =
        "QrPairingPayload(deviceUid='$deviceUid', pairingToken=[REDACTED], serverBaseUrl='$serverBaseUrl', expiresAtUtc='$expiresAtUtc')"
}

/**
 * Strictly validates single-use QR pairing payloads before making any network call.
 * Rejects non-HTTPS URLs, localhost/private hosts, malformed tokens, and expired codes (`exp <= now`).
 */
object QrPayloadParser {
    private val DEVICE_UID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$")
    private val TOKEN_REGEX = Regex("^[A-Za-z0-9._-]{16,128}$")

    fun parseAndValidate(
        rawQrJson: String,
        now: Instant = Instant.now(),
    ): QrPairingPayload {
        val trimmed = rawQrJson.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
            "INVALID_QR_FORMAT"
        }
        val obj = try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            throw IllegalArgumentException("INVALID_QR_JSON")
        }

        val deviceUid = obj.optString("device_uid", "").trim()
        require(DEVICE_UID_REGEX.matches(deviceUid)) {
            "INVALID_DEVICE_UID"
        }

        val pairingToken = obj.optString("pairing_token", "").trim()
        require(TOKEN_REGEX.matches(pairingToken)) {
            "INVALID_PAIRING_TOKEN"
        }

        val rawServerUrl = obj.optString("server_base_url", "").trim()
        val serverBaseUrl = SecureCredentialStore.normalizeAndValidateHttpsOnlyUrl(rawServerUrl)

        val expiresAtUtc = obj.optString("expires_at_utc", "").trim()
        val expiresAt = try {
            Instant.parse(expiresAtUtc)
        } catch (_: Exception) {
            throw IllegalArgumentException("INVALID_EXPIRY_TIMESTAMP")
        }
        // Strict fail-closed boundary: exp <= now is EXPIRED.
        require(now.isBefore(expiresAt)) {
            "PAIRING_QR_EXPIRED"
        }

        return QrPairingPayload(
            deviceUid = deviceUid,
            pairingToken = pairingToken,
            serverBaseUrl = serverBaseUrl,
            expiresAtUtc = expiresAtUtc,
        )
    }
}
