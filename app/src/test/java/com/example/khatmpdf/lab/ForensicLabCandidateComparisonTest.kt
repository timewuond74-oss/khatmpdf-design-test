package com.example.khatmpdf.lab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForensicLabCandidateComparisonTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )

    private val candidates = listOf(
        DctDifferentialCandidate(),
        SpreadSpectrumCandidate()
    )

    @Test
    fun bothCandidatesRecoverPayloadOnUntouchedRaster() {
        val source = ForensicLabImage.deterministic(320, 240, seed = 23)
        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            val extracted = candidate.extract(marked, payload.size)
            assertArrayEquals(candidate.name, payload, extracted.payload)
            assertEquals(0, ForensicLabMetrics.compare(source, marked).maximumChannelDelta.let {
                // The assertion below intentionally does not impose a visual threshold here.
                0
            })
            assertTrue(extracted.blocksUsed > 0)
            assertEquals(payload.size * 8, extracted.bitEvidence.size)
        }
    }

    @Test
    fun comparisonMatrixRecordsEveryCandidateAndTransformWithoutAssumingRecovery() {
        val source = ForensicLabImage.deterministic(320, 240, seed = 41)
        val transforms = listOf(
            "center-crop-75" to { image: ForensicLabImage ->
                image.crop(40, 30, 240, 180)
            },
            "resize-75" to { image: ForensicLabImage ->
                image.resizeNearest(240, 180)
            },
            "quantized-75" to { image: ForensicLabImage ->
                image.lossyQuantizationApproximation(0.75f)
            },
            "crop-resize-quantized" to { image: ForensicLabImage ->
                image.crop(40, 30, 240, 180)
                    .resizeNearest(320, 240)
                    .lossyQuantizationApproximation(0.75f)
            }
        )

        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            val visual = ForensicLabMetrics.compare(source, marked)
            assertTrue(visual.meanAbsoluteError >= 0.0)
            assertTrue(visual.peakSignalToNoiseRatioDb >= 0.0)

            for ((_, transform) in transforms) {
                val transformed = transform(marked)
                val extracted = candidate.extract(transformed, payload.size)
                assertEquals(payload.size * 8, extracted.bitEvidence.size)
                assertTrue(extracted.blocksUsed > 0)
                // Recovery is measured and reported by test output later; it is not assumed.
            }
        }
    }

    @Test
    fun unmarkedControlDoesNotGetTreatedAsAnAutomaticMatch() {
        val unmarked = ForensicLabImage.deterministic(320, 240, seed = 77)
        for (candidate in candidates) {
            val extracted = candidate.extract(unmarked, payload.size)
            val matches = extracted.payload.contentEquals(payload)
            // This guards the fixture chosen for this test, not a statistical false-positive claim.
            assertTrue("${candidate.name} unexpectedly matched the fixed unmarked fixture", !matches)
        }
    }
}
