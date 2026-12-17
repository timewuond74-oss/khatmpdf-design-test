package com.example.khatmpdf.lab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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
            val visual = ForensicLabMetrics.compare(source, marked)
            assertTrue(visual.meanAbsoluteError > 0.0)
            assertTrue(visual.maximumChannelDelta in 0..255)
            assertTrue(extracted.blocksUsed > 0)
            assertEquals(payload.size * 8, extracted.bitEvidence.size)
            println(
                "FORENSIC_LAB_DIRECT candidate=${candidate.name} " +
                    "exact=true recoveredBits=${recoveredBitCount(payload, extracted.bitEvidence)}/${payload.size * 8} " +
                    "meanAbsEvidence=${meanAbs(extracted.bitEvidence)} " +
                    "MAE=${visual.meanAbsoluteError} PSNR_dB=${visual.peakSignalToNoiseRatioDb} " +
                    "changedFraction=${visual.changedChannelFraction} maxDelta=${visual.maximumChannelDelta}"
            )
        }
    }

    @Test
    fun comparisonMatrixReportsRecoveryAndVisualCostForEveryTransform() {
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
            for ((transformName, transform) in transforms) {
                val transformedMarked = transform(marked)
                val transformedReference = transform(source)
                val extracted = candidate.extract(transformedMarked, payload.size)
                val recovered = recoveredBitCount(payload, extracted.bitEvidence)
                val exact = extracted.payload.contentEquals(payload)
                val visual = ForensicLabMetrics.compare(transformedReference, transformedMarked)

                assertEquals(payload.size * 8, extracted.bitEvidence.size)
                assertTrue(extracted.blocksUsed > 0)
                println(
                    "FORENSIC_LAB_TRANSFORM candidate=${candidate.name} transform=$transformName " +
                        "dimensions=${transformedMarked.width}x${transformedMarked.height} " +
                        "recoveredBits=$recovered/${payload.size * 8} exact=$exact " +
                        "meanAbsEvidence=${meanAbs(extracted.bitEvidence)} " +
                        "MAE=${visual.meanAbsoluteError} PSNR_dB=${visual.peakSignalToNoiseRatioDb} " +
                        "changedFraction=${visual.changedChannelFraction} maxDelta=${visual.maximumChannelDelta} " +
                        "blocks=${extracted.blocksUsed}"
                )
            }
        }
    }

    @Test
    fun unmarkedCorpusReportsExactPayloadMatchesWithoutClaimingStatisticalRates() {
        val controlCount = 32
        for (candidate in candidates) {
            var exactMatches = 0
            var bestBitAgreement = 0
            for (seed in 100 until 100 + controlCount) {
                val unmarked = ForensicLabImage.deterministic(320, 240, seed = seed)
                val extracted = candidate.extract(unmarked, payload.size)
                if (extracted.payload.contentEquals(payload)) exactMatches++
                val agreement = recoveredBitCount(payload, extracted.bitEvidence)
                if (agreement > bestBitAgreement) bestBitAgreement = agreement
            }
            println(
                "FORENSIC_LAB_UNMARKED candidate=${candidate.name} " +
                    "controls=$controlCount exactPayloadMatches=$exactMatches " +
                    "bestBitAgreement=$bestBitAgreement/${payload.size * 8}"
            )
            assertEquals("Unmarked controls must not decode to the planted payload: " + candidate.name, 0, exactMatches)
            assertTrue(
                "Unmarked controls must remain below 56/" + (payload.size * 8) + " bit agreement: " + candidate.name,
                bestBitAgreement < 56
            )
        }
        assertTrue("Control corpus must contain multiple independent deterministic fixtures", controlCount >= 16)
    }

    private fun recoveredBitCount(expected: ByteArray, evidence: DoubleArray): Int {
        var correct = 0
        for (bitIndex in evidence.indices) {
            val expectedBit = ((expected[bitIndex / 8].toInt() ushr (7 - bitIndex % 8)) and 1) != 0
            val recoveredBit = evidence[bitIndex] > 0.0
            if (expectedBit == recoveredBit) correct++
        }
        return correct
    }

    private fun meanAbs(values: DoubleArray): Double =
        if (values.isEmpty()) 0.0 else values.map { abs(it) }.average()
}
