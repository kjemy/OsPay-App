package com.ospay.listener

import com.ospay.listener.security.EventSigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI-ready cross-platform vector tests matching `tests/fixtures/gate05_event_signer_vectors.json`
 * byte-for-byte with Python `core/device_ingest.py` and `core/matcher.py`.
 */
class EventSignerTest {

    @Test
    fun matchesVector1EnglishSmsRfc3339() {
        val wireBody = """{"source_type":"SMS","raw_sender":"VF-Cash","raw_package":"","raw_body":"Received EGP 150.00 from 01012345678 Ref: VF98765432","captured_at_utc":"2026-12-31T05:51:22Z","client_event_uuid":"evt-vec-0001"}"""
        val sig = EventSigner.computeSignatureHex(
            signingKeyUtf8 = "ospay_vec_alpha_01_2026_test_material",
            rawBodyUtf8 = wireBody.toByteArray(Charsets.UTF_8),
            timestamp = "2026-12-31T05:51:22Z",
            nonce = "nonce_vec_0001_abcdef0123",
            deviceUid = "DEV-VEC0000001",
        )
        assertEquals("6802da5fe24033f083cfd93c353cc5002d1a30bcbd7f7881915f18a185ae58c2", sig)

        val sha = EventSigner.computePayloadSha256(
            sourceType = "SMS",
            rawSender = "VF-Cash",
            rawPackage = "",
            rawBody = "Received EGP 150.00 from 01012345678 Ref: VF98765432",
        )
        assertEquals("f40e54e5d221ade1b0aa0d7ac09059d6d689fe8285c3cab16203d223df522450", sha)
    }

    @Test
    fun matchesVector2ArabicVodafoneCashSmsUtf8() {
        val rawText = "\u062a\u0645 \u0627\u0633\u062a\u0644\u0627\u0645 \u0645\u0628\u0644\u063a \u0661\u0665\u0660.\u0660\u0660 \u062c\u0646\u064a\u0647 \u0645\u0646 \u0631\u0642\u0645 \u0660\u0661\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668 \u0631\u0642\u0645 \u0627\u0644\u0639\u0645\u0644\u064a\u0629 \u0669\u0668\u0667\u0666\u0665\u0664\u0663\u0662\u0661"
        val wireBody = """{"source_type":"SMS","raw_sender":"VF-Cash","raw_package":"","raw_body":"$rawText","captured_at_utc":"2026-12-31T06:00:00Z","client_event_uuid":"evt-vec-0002"}"""
        val sig = EventSigner.computeSignatureHex(
            signingKeyUtf8 = "ospay_vec_beta_02_2026_test_material",
            rawBodyUtf8 = wireBody.toByteArray(Charsets.UTF_8),
            timestamp = "2026-12-31T06:00:00Z",
            nonce = "nonce_vec_0002_1234567890",
            deviceUid = "DEV-VEC0000002",
        )
        assertEquals("24f911d524d78bf8f0d27afeb7b5c987f1c5814ce6e3f32aecd574a8db9f03bc", sig)

        val sha = EventSigner.computePayloadSha256(
            sourceType = "SMS",
            rawSender = "VF-Cash",
            rawPackage = "",
            rawBody = rawText,
        )
        assertEquals("3016916e0a04b42a3ad727619e06fb66d9b5c998ea1df139aa10f5ed25d838ca", sha)
    }

    @Test
    fun matchesVector3InstaPayNotificationUtf8() {
        val rawText = "\u062a\u0645 \u0627\u0633\u062a\u0644\u0627\u0645 \u062a\u062d\u0648\u064a\u0644 \u0628\u0645\u0628\u0644\u063a 500.25 \u062c.\u0645 \u0645\u0646 ahmed@instapay \u0627\u0644\u0631\u0642\u0645 \u0627\u0644\u0645\u0631\u062c\u0639\u064a IPN20261231"
        val wireBody = """{"source_type":"NOTIFICATION","raw_sender":"InstaPay","raw_package":"com.egyptianbanks.instapay","raw_body":"$rawText","captured_at_utc":"2026-12-31T06:15:30Z","client_event_uuid":"evt-vec-0003"}"""
        val sig = EventSigner.computeSignatureHex(
            signingKeyUtf8 = "ospay_vec_gamma_03_2026_test_material",
            rawBodyUtf8 = wireBody.toByteArray(Charsets.UTF_8),
            timestamp = "2026-12-31T06:15:30Z",
            nonce = "nonce_vec_0003_fedcba9876",
            deviceUid = "DEV-VEC0000003",
        )
        assertEquals("42f765cc9e40e0ac2efbdabf31507cede145a415a5fa7427955da9f9d5b39f08", sig)

        val sha = EventSigner.computePayloadSha256(
            sourceType = "NOTIFICATION",
            rawSender = "InstaPay",
            rawPackage = "com.egyptianbanks.instapay",
            rawBody = rawText,
        )
        assertEquals("ec1983f721dd2c3302142f83868b828ffe8864057311911b02d7d401dcce8679", sha)
    }

    @Test
    fun matchesVector4EpochTimestamp() {
        val wireBody = """{"source_type":"SMS","raw_sender":"OrangeCash","raw_package":"","raw_body":"Received EGP 300.50 from 01212345678 Ref: ORG123456","captured_at_utc":"2026-12-31T03:00:00Z","client_event_uuid":"evt-vec-0004"}"""
        val sig = EventSigner.computeSignatureHex(
            signingKeyUtf8 = "ospay_vec_delta_04_2026_test_material",
            rawBodyUtf8 = wireBody.toByteArray(Charsets.UTF_8),
            timestamp = "1767150000",
            nonce = "nonce_vec_0004_epoch98765",
            deviceUid = "DEV-VEC0000004",
        )
        assertEquals("ce4f3880f10d6743c1e0b9e66cdbab424008dbef7db161f3f1be20ed2d036a0a", sig)

        val sha = EventSigner.computePayloadSha256(
            sourceType = "SMS",
            rawSender = "OrangeCash",
            rawPackage = "",
            rawBody = "Received EGP 300.50 from 01212345678 Ref: ORG123456",
        )
        assertEquals("79951626a2019d1d09b40ed586b75098603968f4f7e6fd904ab6eb973e01aad1", sha)
    }

    @Test
    fun detectsTamperedBodyAndGeneratesUniqueNonces() {
        val key = "ospay_vec_alpha_01_2026_test_material"
        val orig = """{"raw_body":"Received EGP 150.00"}""".toByteArray(Charsets.UTF_8)
        val tampered = """{"raw_body":"Received EGP 1500.00"}""".toByteArray(Charsets.UTF_8)
        val ts = "2026-12-31T05:51:22Z"
        val nonce = "nonce_vec_0001_abcdef0123"
        val uid = "DEV-VEC0000001"
        val sig = EventSigner.computeSignatureHex(key, orig, ts, nonce, uid)

        assertTrue(EventSigner.verifySignatureConstantTime(key, orig, ts, nonce, uid, sig))
        assertFalse(EventSigner.verifySignatureConstantTime(key, tampered, ts, nonce, uid, sig))
        assertFalse(EventSigner.verifySignatureConstantTime(key, orig, ts, nonce, "DEV-FORGED0001", sig))
        assertNotEquals(EventSigner.generateNonce(), EventSigner.generateNonce())
    }
}
