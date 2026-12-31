package com.ospay.listener

import com.ospay.listener.pairing.QrPayloadParser
import com.ospay.listener.security.EventSigner
import com.ospay.listener.security.SignedServerRedirect
import com.ospay.listener.watchdog.BatteryWatchdog
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM Unit Tests executed in GitHub Actions CI (GATE-06).
 * Cross-platform redirect vector matches `tests/fixtures/gate06_redirect_vectors.json` byte-for-byte.
 */
class PairingAndHeartbeatTest {

    private val vectorKeyUtf8 = "vec_redir_key_2026_ospay_alpha99"
    private val expectedRedirectSig =
        "a3edaabbcbdae05f401c3a7e8b58061b4c109fbb4ccdc5a7abacdf54ee0e3a73"

    @Test
    fun qrPayloadParserAcceptsValidHttpsAndRedactsToken() {
        val now = Instant.parse("2026-12-31T04:02:00Z")
        val raw = """
            {
              "v": 1,
              "device_uid": "DEV-PAIR-001",
              "pairing_token": "tok_single_use_value_0123456789abcdef",
              "server_base_url": "https://gateway.example.invalid/",
              "expires_at_utc": "2026-12-31T04:05:00Z"
            }
        """.trimIndent()
        val parsed = QrPayloadParser.parseAndValidate(raw, now = now)
        assertEquals("DEV-PAIR-001", parsed.deviceUid)
        assertEquals("https://gateway.example.invalid", parsed.serverBaseUrl)
        assertFalse(parsed.toString().contains("tok_single_use_value"))
        assertTrue(parsed.toString().contains("[REDACTED]"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun qrPayloadParserRejectsHttpUrl() {
        val now = Instant.parse("2026-12-31T04:02:00Z")
        val raw = """
            {
              "device_uid": "DEV-PAIR-002",
              "pairing_token": "tok_single_use_value_0123456789abcdef",
              "server_base_url": "http://gateway.example.invalid",
              "expires_at_utc": "2026-12-31T04:05:00Z"
            }
        """.trimIndent()
        QrPayloadParser.parseAndValidate(raw, now = now)
    }

    @Test(expected = IllegalArgumentException::class)
    fun qrPayloadParserRejectsExpiredOrEqualBoundary() {
        val now = Instant.parse("2026-12-31T04:05:00Z")
        val raw = """
            {
              "device_uid": "DEV-PAIR-003",
              "pairing_token": "tok_single_use_value_0123456789abcdef",
              "server_base_url": "https://gateway.example.invalid",
              "expires_at_utc": "2026-12-31T04:05:00Z"
            }
        """.trimIndent()
        QrPayloadParser.parseAndValidate(raw, now = now)
    }

    @Test
    fun signedServerRedirectMatchesCrossPlatformVectorAndFailsClosed() {
        val validRedirect = SignedServerRedirect(
            deviceUid = "DEV-REDIR-001",
            newServerBaseUrl = "https://edge.example.invalid/ospay",
            issuedAtUtc = "2026-12-31T04:00:00Z",
            expiresAtUtc = "2026-12-31T04:05:00Z",
            nonce = "redir_nonce_0001_abcd",
            signatureHex = expectedRedirectSig,
        )
        val computedSig = EventSigner.computeServerRedirectSignatureHex(
            signingKeyUtf8 = vectorKeyUtf8,
            deviceUid = validRedirect.deviceUid,
            newServerBaseUrl = validRedirect.newServerBaseUrl,
            issuedAtUtc = validRedirect.issuedAtUtc,
            expiresAtUtc = validRedirect.expiresAtUtc,
            nonce = validRedirect.nonce,
        )
        assertEquals(expectedRedirectSig, computedSig)

        assertTrue(
            EventSigner.verifyServerRedirect(
                signingKeyUtf8 = vectorKeyUtf8,
                expectedDeviceUid = "DEV-REDIR-001",
                redirect = validRedirect,
                now = Instant.parse("2026-12-31T04:02:00Z"),
            ),
        )
        // Strict expiry boundary: exp <= now must fail closed
        assertFalse(
            EventSigner.verifyServerRedirect(
                signingKeyUtf8 = vectorKeyUtf8,
                expectedDeviceUid = "DEV-REDIR-001",
                redirect = validRedirect,
                now = Instant.parse("2026-12-31T04:05:00Z"),
            ),
        )
        // Wrong device UID
        assertFalse(
            EventSigner.verifyServerRedirect(
                signingKeyUtf8 = vectorKeyUtf8,
                expectedDeviceUid = "DEV-OTHER-999",
                redirect = validRedirect,
                now = Instant.parse("2026-12-31T04:02:00Z"),
            ),
        )
        // Tampered URL
        assertFalse(
            EventSigner.verifyServerRedirect(
                signingKeyUtf8 = vectorKeyUtf8,
                expectedDeviceUid = "DEV-REDIR-001",
                redirect = validRedirect.copy(newServerBaseUrl = "https://attacker.example.invalid/ospay"),
                now = Instant.parse("2026-12-31T04:02:00Z"),
            ),
        )
        // Cleartext HTTP redirect must be rejected even if signed with the right key
        val httpUrl = "http://edge.example.invalid/ospay"
        val httpSig = EventSigner.computeServerRedirectSignatureHex(
            signingKeyUtf8 = vectorKeyUtf8,
            deviceUid = "DEV-REDIR-001",
            newServerBaseUrl = httpUrl,
            issuedAtUtc = "2026-12-31T04:00:00Z",
            expiresAtUtc = "2026-12-31T04:05:00Z",
            nonce = "redir_nonce_0001_abcd",
        )
        assertFalse(
            EventSigner.verifyServerRedirect(
                signingKeyUtf8 = vectorKeyUtf8,
                expectedDeviceUid = "DEV-REDIR-001",
                redirect = validRedirect.copy(newServerBaseUrl = httpUrl, signatureHex = httpSig),
                now = Instant.parse("2026-12-31T04:02:00Z"),
            ),
        )
    }

    @Test
    fun batteryWatchdogFlagsAttentionProperly() {
        assertTrue(BatteryWatchdog.needsUserAttention(ignoringOptimizations = false, isPowerSaveMode = false, batteryPct = 90))
        assertTrue(BatteryWatchdog.needsUserAttention(ignoringOptimizations = true, isPowerSaveMode = true, batteryPct = 90))
        assertTrue(BatteryWatchdog.needsUserAttention(ignoringOptimizations = true, isPowerSaveMode = false, batteryPct = 15))
        assertFalse(BatteryWatchdog.needsUserAttention(ignoringOptimizations = true, isPowerSaveMode = false, batteryPct = 80))
    }
}
