package com.ospay.listener

import com.ospay.listener.capture.MultipartSmsAssembler
import com.ospay.listener.capture.PackageFilterPolicy
import com.ospay.listener.capture.SmsPart
import com.ospay.listener.data.BackoffPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureAndQueueTest {

    @Test
    fun assemblesMultipartSmsWithoutLossAndSeparatesSenders() {
        val parts = listOf(
            SmsPart("VF-Cash", "Received EGP 250.00 ", 1000L),
            SmsPart("OrangeCash", "Credited 100.00 ", 1001L),
            SmsPart("VF-Cash", "from 01012345678 ", 1002L),
            SmsPart("VF-Cash", "Ref: VF777888", 1003L),
            SmsPart("OrangeCash", "Ref: ORG555", 1004L),
        )
        val assembled = MultipartSmsAssembler.assemble(parts)
        assertEquals(2, assembled.size)
        assertEquals("VF-Cash", assembled[0].sender)
        assertEquals("Received EGP 250.00 from 01012345678 Ref: VF777888", assembled[0].body)
        assertEquals(3, assembled[0].partCount)
        assertEquals("OrangeCash", assembled[1].sender)
        assertEquals("Credited 100.00 Ref: ORG555", assembled[1].body)
        assertEquals(2, assembled[1].partCount)
    }

    @Test
    fun filtersNotificationsUsingDynamicAllowlist() {
        assertTrue(
            PackageFilterPolicy.shouldCapture(
                packageName = "com.egyptianbanks.instapay",
                bodyText = "Received EGP 500.25 from ahmed@instapay",
                isOngoing = false,
                isGroupSummary = false,
            ),
        )
        assertFalse(
            PackageFilterPolicy.shouldCapture(
                packageName = "com.whatsapp",
                bodyText = "Fake SMS Received EGP 500.25",
                isOngoing = false,
                isGroupSummary = false,
            ),
        )
        assertFalse(
            PackageFilterPolicy.shouldCapture(
                packageName = "com.egyptianbanks.instapay",
                bodyText = "Background sync",
                isOngoing = true,
                isGroupSummary = false,
            ),
        )
        assertFalse(
            PackageFilterPolicy.shouldCapture(
                packageName = "com.egyptianbanks.instapay",
                bodyText = "Summary",
                isOngoing = false,
                isGroupSummary = true,
            ),
        )
        assertTrue(
            PackageFilterPolicy.shouldCapture(
                packageName = "com.custom.bank.eg",
                bodyText = "Credited EGP 99.00",
                isOngoing = false,
                isGroupSummary = false,
                dynamicPackages = setOf("com.custom.bank.eg"),
            ),
        )
    }

    @Test
    fun computesCappedExponentialBackoff() {
        assertEquals(5_000L, BackoffPolicy.computeDelayMs(1))
        assertEquals(10_000L, BackoffPolicy.computeDelayMs(2))
        assertEquals(20_000L, BackoffPolicy.computeDelayMs(3))
        assertEquals(BackoffPolicy.DEFAULT_MAX_DELAY_MS, BackoffPolicy.computeDelayMs(50))
    }
}
