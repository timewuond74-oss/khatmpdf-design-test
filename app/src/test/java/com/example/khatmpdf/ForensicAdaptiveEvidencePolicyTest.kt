package com.example.khatmpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForensicAdaptiveEvidencePolicyTest {
    private val recipientId = "A1B2C3D4"
    private val payload = ForensicRecipientIdCodec.encode(recipientId)
    private val encoded = ForensicErrorCorrection.encode(payload)

    private val fusion = ForensicEvidenceFusion { spread, differential ->
        DoubleArray(spread.size) { spread[it] + differential[it] }
    }

    @Test
    fun validPrimaryPayloadSkipsDifferentialForSpeed() {
        var fallbackCalled = false
        val result = policy().decode(evidence(ForensicEvidenceChannel.SPREAD_SPECTRUM, "same", encoded)) {
            fallbackCalled = true
            evidence(ForensicEvidenceChannel.DIFFERENTIAL, "same", encoded)
        }

        assertTrue(result is ForensicAdaptiveDecodeResult.Verified)
        val verified = result as ForensicAdaptiveDecodeResult.Verified
        assertEquals(recipientId, verified.recipientId)
        assertEquals(ForensicAdaptiveSource.SPREAD_SPECTRUM, verified.source)
        assertFalse(verified.differentialAttempted)
        assertFalse(fallbackCalled)
    }

    @Test
    fun failedPrimaryInvokesDifferentialAndFusesComparableEvidence() {
        val primary = evidence(
            ForensicEvidenceChannel.SPREAD_SPECTRUM,
            "geometry-1",
            BooleanArray(encoded.size) { false },
            magnitude = 0.1
        )
        val differential = evidence(
            ForensicEvidenceChannel.DIFFERENTIAL,
            "geometry-1",
            encoded
        )

        val result = policy().decode(primary) { differential }

        assertTrue(result is ForensicAdaptiveDecodeResult.Verified)
        val verified = result as ForensicAdaptiveDecodeResult.Verified
        assertEquals(recipientId, verified.recipientId)
        assertEquals(ForensicAdaptiveSource.FUSED, verified.source)
        assertTrue(verified.differentialAttempted)
    }

    @Test
    fun differentialCanRecoverWhenGeometryCannotBeFused() {
        val primary = evidence(
            ForensicEvidenceChannel.SPREAD_SPECTRUM,
            "geometry-primary",
            BooleanArray(encoded.size) { false }
        )
        val differential = evidence(
            ForensicEvidenceChannel.DIFFERENTIAL,
            "geometry-secondary",
            encoded
        )

        val result = policy().decode(primary) { differential }

        assertTrue(result is ForensicAdaptiveDecodeResult.Verified)
        val verified = result as ForensicAdaptiveDecodeResult.Verified
        assertEquals(recipientId, verified.recipientId)
        assertEquals(ForensicAdaptiveSource.DIFFERENTIAL, verified.source)
    }

    @Test
    fun invalidOrMissingEvidenceNeverReturnsRecipientId() {
        val primary = evidence(
            ForensicEvidenceChannel.SPREAD_SPECTRUM,
            "geometry-1",
            BooleanArray(encoded.size) { false }
        )

        val result = policy().decode(primary) { null }

        assertTrue(result is ForensicAdaptiveDecodeResult.Rejected)
        assertTrue((result as ForensicAdaptiveDecodeResult.Rejected).differentialAttempted)
    }

    private fun policy() = ForensicAdaptiveEvidencePolicy(fusion)

    private fun evidence(
        channel: ForensicEvidenceChannel,
        geometry: String,
        bits: BooleanArray,
        magnitude: Double = 1.0
    ) = ForensicChannelEvidence(
        channel = channel,
        geometryKey = geometry,
        bitLogLikelihoods = DoubleArray(bits.size) { if (bits[it]) magnitude else -magnitude },
        usableRegions = bits.size
    )
}
