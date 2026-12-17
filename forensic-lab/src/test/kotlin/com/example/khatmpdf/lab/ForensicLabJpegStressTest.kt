package com.example.khatmpdf.lab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Actual JDK JPEG encode/decode stress tests over deterministic naturalistic
 * synthetic scenes. These are not licensed photographs or Android screenshots.
 */
class ForensicLabJpegStressTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )
    private val candidates = listOf(DctDifferentialCandidate(), SpreadSpectrumCandidate())

    @Test
    fun jpegQualitySweepReportsRecoveryAndVisualCostAcrossSceneTypes() {
        val qualities = listOf(0.95f, 0.85f, 0.70f)
        val scenes = listOf("landscape-like", "soft-detail", "high-detail")
        val failures = mutableListOf<String>()
        for (candidate in candidates) {
            for ((sceneIndex, sceneName) in scenes.withIndex()) {
                val source = naturalisticScene(320, 240, seed = 1200 + sceneIndex, scene = sceneIndex)
                val marked = candidate.embed(source, payload, strength = 18.0)
                for (quality in qualities) {
                    val jpegMarked = ForensicLabJpegCodec.roundTrip(marked, quality)
                    val jpegReference = ForensicLabJpegCodec.roundTrip(source, quality)
                    val extracted = candidate.extract(jpegMarked, payload.size)
                    val visual = ForensicLabMetrics.compare(jpegReference, jpegMarked)
                    val recovered = recoveredBits(payload, extracted.bitEvidence)
                    println(
                        "FORENSIC_LAB_REAL_JPEG candidate=${candidate.name} scene=$sceneName " +
                            "quality=$quality dimensions=${jpegMarked.width}x${jpegMarked.height} " +
                            "bits=$recovered/64 exact=${extracted.payload.contentEquals(payload)} " +
                            "status=${if (extracted.payload.contentEquals(payload)) "PASS" else if (candidate is SpreadSpectrumCandidate) "FAIL" else "REFERENCE-BASELINE-FAIL"} " +
                            "MAE=${visual.meanAbsoluteError} PSNR_dB=${visual.peakSignalToNoiseRatioDb} " +
                            "changedFraction=${visual.changedChannelFraction} " +
                            "maxDelta=${visual.maximumChannelDelta} blocks=${extracted.blocksUsed}"
                    )
                    assertEquals(source.width, jpegMarked.width)
                    assertEquals(source.height, jpegMarked.height)
                    assertEquals(64, extracted.bitEvidence.size)
                    assertTrue(extracted.blocksUsed > 0)
                    assertArrayEquals(
                        "Marked direct JPEG must recover the complete payload for " + candidate.name +
                            ", quality=" + quality + ", scene=" + sceneName,
                        payload,
                        extracted.payload
                    )
                    if (!extracted.payload.contentEquals(payload)) {
                        failures += "${candidate.name}/$sceneName/JPEG-$quality recovered=$recovered/64"
                    }
                }
            }
        }
        assertTrue(
            "Exact JPEG payload recovery gate failed: ${failures.joinToString()}",
            failures.isEmpty()
        )
    }

    @Test
    fun cropResizeThenRealJpegPipelineIsReportedWithoutAssumingRecovery() {
        val source = naturalisticScene(320, 240, seed = 8821, scene = 2)
        val failures = mutableListOf<String>()
        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            val markedPipeline = ForensicLabJpegCodec.roundTrip(
                marked.crop(37, 29, 240, 180).resizeNearest(180, 135), 0.82f
            )
            val referencePipeline = ForensicLabJpegCodec.roundTrip(
                source.crop(37, 29, 240, 180).resizeNearest(180, 135), 0.82f
            )
            val synchronized = ForensicLabAutoGeometrySearch.search(
                image = markedPipeline,
                candidate = candidate,
                payloadSizeBytes = payload.size,
                minCellSize = 5.5,
                maxCellSize = 6.5,
                cellSizeStep = 0.5,
                maxOriginBlocksX = 6,
                maxOriginBlocksY = 6
            )
            val extracted = synchronized.extraction
            val visual = ForensicLabMetrics.compare(referencePipeline, markedPipeline)
            println(
                "FORENSIC_LAB_CROP_RESIZE_JPEG candidate=${candidate.name} " +
                    "bits=${recoveredBits(payload, extracted.bitEvidence)}/64 " +
                    "exact=${extracted.payload.contentEquals(payload)} " +
                    "status=${if (extracted.payload.contentEquals(payload)) "PASS" else "FAIL"} " +
                    "MAE=${visual.meanAbsoluteError} PSNR_dB=${visual.peakSignalToNoiseRatioDb} " +
                    "changedFraction=${visual.changedChannelFraction} maxDelta=${visual.maximumChannelDelta} " +
                    "grid=${synchronized.cellSize} phase=${synchronized.phaseX},${synchronized.phaseY} " +
                    "origin=${synchronized.originBlockX},${synchronized.originBlockY} " +
                    "score=${synchronized.evidenceScore} margin=${synchronized.scoreMargin}"
            )
            assertEquals(180, markedPipeline.width)
            assertEquals(135, markedPipeline.height)
            // DCT differential pair is retained as a comparison baseline. The
            // robust spread-spectrum carrier is the candidate that must satisfy
            // exact recovery after crop + resize + JPEG; do not hide baseline loss.
            if (candidate is SpreadSpectrumCandidate &&
                !extracted.payload.contentEquals(payload)
            ) {
                failures += "${candidate.name}/crop-resize-JPEG recovered=${recoveredBits(payload, extracted.bitEvidence)}/64"
            }
        }
        assertTrue(
            "Exact crop+resize+JPEG payload recovery gate failed: ${failures.joinToString()}",
            failures.isEmpty()
        )
    }

    @Test
    fun thirtyTwoUnmarkedNaturalisticSyntheticControlsAreReportedAfterJpeg() {
        val random = Random(20261219)
        for (candidate in candidates) {
            var exactMatches = 0
            var agreementsAtLeast56 = 0
            var maximumAgreement = 0
            for (index in 0 until 32) {
                val scene = index % 3
                val source = naturalisticScene(320, 240, seed = 3000 + random.nextInt(), scene = scene)
                val jpeg = ForensicLabJpegCodec.roundTrip(source, 0.82f)
                val extracted = candidate.extract(jpeg, payload.size)
                val agreement = recoveredBits(payload, extracted.bitEvidence)
                if (extracted.payload.contentEquals(payload)) exactMatches++
                if (agreement >= 56) agreementsAtLeast56++
                maximumAgreement = maxOf(maximumAgreement, agreement)
            }
            println(
                "FORENSIC_LAB_JPEG_UNMARKED candidate=${candidate.name} controls=32 " +
                    "exactPayloadMatches=$exactMatches agreementsAtLeast56=$agreementsAtLeast56 " +
                    "maximumBitAgreement=$maximumAgreement/64 " +
                    "status=${if (exactMatches == 0) "PASS" else "FAIL"}"
            )
            assertEquals(
                "False exact payload match on unmarked JPEG controls for ${candidate.name}",
                0,
                exactMatches
            )
            assertEquals("Unmarked JPEG controls must not decode to the planted payload: " + candidate.name, 0, exactMatches)
            assertEquals("Unmarked JPEG controls must remain below 56/64 agreement: " + candidate.name, 0, agreementsAtLeast56)
            assertTrue(maximumAgreement in 0..64)
        }
    }

    private fun naturalisticScene(width: Int, height: Int, seed: Int, scene: Int): ForensicLabImage {
        val random = Random(seed)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val nx = x.toDouble() / width
                val ny = y.toDouble() / height
                val broad = sin(nx * 5.1 * PI + scene) * 12.0 +
                    sin(ny * 3.7 * PI + 0.4) * 10.0
                val mid = sin((nx * 17.0 + ny * 11.0) * PI) * (if (scene == 1) 5.0 else 13.0)
                val fine = if (scene == 2) random.nextDouble(-17.0, 17.0)
                    else random.nextDouble(-5.0, 5.0)
                val horizon = 0.55 + 0.08 * sin(nx * 2.0 * PI)
                val base = if (ny < horizon) {
                    val t = (ny / horizon).coerceIn(0.0, 1.0)
                    intArrayOf((75 + 65 * t).toInt(), (115 + 45 * t).toInt(), (155 + 35 * t).toInt())
                } else {
                    val t = ((ny - horizon) / (1.0 - horizon)).coerceIn(0.0, 1.0)
                    intArrayOf((65 - 25 * t).toInt(), (112 - 40 * t).toInt(), (48 - 18 * t).toInt())
                }
                val r = (base[0] + broad + mid + fine).toInt().coerceIn(0, 255)
                val g = (base[1] + broad * 0.7 + mid + fine).toInt().coerceIn(0, 255)
                val b = (base[2] + broad * 0.5 + mid * 0.8 + fine).toInt().coerceIn(0, 255)
                pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return ForensicLabImage(width, height, pixels)
    }

    private fun recoveredBits(expected: ByteArray, evidence: DoubleArray): Int =
        evidence.indices.count { index ->
            val expectedBit = ((expected[index / 8].toInt() ushr (7 - index % 8)) and 1) != 0
            (evidence[index] > 0.0) == expectedBit
        }
}
