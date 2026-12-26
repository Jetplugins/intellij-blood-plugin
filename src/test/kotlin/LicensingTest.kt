package dev.jetplugins.blood

import junit.framework.TestCase

class LicensingTest : TestCase() {
    fun testBundledTrustAnchorsAreValid() {
        val anchors = MarketplaceStamp.roots
        assertEquals(2, anchors.size)
        for (root in anchors) {
            val cert = root.trustedCert
            assertTrue(cert.basicConstraints >= 0)
            cert.verify(cert.publicKey)
        }
    }

    fun testRejectMalformedOrUnsignedEvidence() {
        val now = System.currentTimeMillis()
        val samples =
            listOf(
                "",
                "key:",
                "key:id-e30=-AA==-AA==",
                "unknown",
                "stamp:bad",
                "stamp:id:$now:id:SHA256withRSA:AA==:AA==",
                "stamp:id:$now:other:SHA256withRSA:AA==:AA==",
                "stamp:id:1:id:SHA256withRSA:AA==:AA==",
            )
        for (sample in samples) assertFalse(MarketplaceStamp.verify(sample, now))
    }

    fun testChangingStampOrProductInvalidatesSuccess() {
        var calls = 0
        val cache = LicenseCache { stamp, _ ->
            calls++
            stamp == "test"
        }
        assertTrue(cache.valid("A", "test", 1))
        assertTrue(cache.valid("A", "test", 2))
        assertEquals(1, calls)
        assertTrue(cache.valid("B", "test", 2))
        assertEquals(2, calls)
        assertFalse(cache.valid("B", "expired", 3))
        assertTrue(cache.valid("B", "test", 4))
        assertEquals(4, calls)
        assertTrue(cache.valid("B", "test", 14400004))
        assertEquals(5, calls)
    }

    fun testTicketRecheckedAtExpirationAndAfterClockRollback() {
        var calls = 0
        val stamp = "stamp:client:1000:client"
        val cache = LicenseCache { _, now ->
            calls++
            now < 3601000
        }
        assertTrue(cache.valid("A", stamp, 3600900))
        assertTrue(cache.valid("A", stamp, 3600901))
        assertTrue(cache.valid("A", stamp, 3600890))
        assertEquals(2, calls)
        assertFalse(cache.valid("A", stamp, 3601000))
        assertEquals(3, calls)
    }
}
