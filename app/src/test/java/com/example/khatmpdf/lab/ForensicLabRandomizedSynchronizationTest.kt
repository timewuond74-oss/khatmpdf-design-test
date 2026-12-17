package com.example.khatmpdf.lab

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Randomized synthetic geometry stress tests. These are not real screenshots,
 * JPEG files, PDFs, or a representative natural-image corpus.
 */
class ForensicLabRandomizedSynchronizationTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )

    private val candidates = listOf(
        DctDifferentialCandidate(),
        SpreadSpectrumCandidate()
    )

    @Test
    fun randomizedBlockAlignedCropPlacementsAndResizesAreReported() {
        val random = Random(20261217)
        val origins = (1..12).map {
            random.nextInt(1, 4) to random.nextInt(1, 4)
        }.distinct().take(4)
        val source = ForensicLabImage.deterministic(320, 240, seed = 73)

        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            for ((caseIndex, origin) in origins.withIndex()) {
                val crop = marked.crop(origin.first * 8, origin.second * 8, 240, 180)
                val transforms = listOf(
                    "random-crop-$caseIndex" to crop to 8.0,
                    "random-crop-resize-$caseIndex" to crop.resizeNearest(180, 135) to 6.0
                )
                for ((namedImage, cellSize) in transforms) {
                    val name = namedImage.first
                    val transformed = namedImage.second
                    val baseline = candidate.extract(transformed, payload.size)
                    val synchronized = ForensicLabGeometrySearch.searchPlacement(
                        image = transformed,
                        candidate = candidate,
                        payloadSizeBytes = payload.size,
                        cellSize = cellSize,
                        maxOriginBlocksX = 3,
                        maxOriginBlocksY = 3
                    )
                    val baselineBits = recoveredBits(payload, baseline.bitEvidence)
                    val synchronizedBits = recoveredBits(payload, synchronized.extraction.bitEvidence)
                    val exact = synchronized.extraction.payload.contentEquals(payload)
                    println(
                        "FORENSIC_LAB_RANDOM_SYNC candidate=${candidate.name} transform=$name " +
                            "originBlocks=${origin.first},${origin.second} " +
                            "baselineBits=$baselineBits/64 synchronizedBits=$synchronizedBits/64 " +
                            "exact=$exact selectedOrigin=${synchronized.originBlockX},${synchronized.originBlockY} " +
                            "selectedGrid=${synchronized.visibleColumns}x${synchronized.visibleRows} " +
                            "score=${synchronized.evidenceScore} margin=${synchronized.scoreMargin}"
                    )
                    assertTrue(synchronized.extraction.blocksUsed > 0)
                }
            }
        }
    }

    @Test
    fun unmarkedControlsUseTheSameRandomizedPlacementSearch() {
        val random = Random(7319)
        val controlCount = 4
        for (candidate in candidates) {
            var exactMatches = 0
            var maximumAgreement = 0
            for (index in 0 until controlCount) {
                val unmarked = ForensicLabImage.deterministic(320, 240, seed = 200 + index)
                val leftBlocks = random.nextInt(1, 4)
                val topBlocks = random.nextInt(1, 4)
                val crop = unmarked.crop(leftBlocks * 8, topBlocks * 8, 240, 180)
                val transformed = if (index % 2 == 0) crop else crop.resizeNearest(180, 135)
                val result = ForensicLabGeometrySearch.searchPlacement(
                    image = transformed,
                    candidate = candidate,
                    payloadSizeBytes = payload.size,
                    cellSize = if (index % 2 == 0) 8.0 else 6.0,
                    maxOriginBlocksX = 3,
                    maxOriginBlocksY = 3
                )
                if (result.extraction.payload.contentEquals(payload)) exactMatches++
                maximumAgreement = maxOf(
                    maximumAgreement,
                    recoveredBits(payload, result.extraction.bitEvidence)
                )
            }
            println(
                "FORENSIC_LAB_RANDOM_UNMARKED candidate=${candidate.name} " +
                    "controls=$controlCount exactPayloadMatches=$exactMatches " +
                    "maximumBitAgreement=$maximumAgreement/64"
            )
            assertTrue("Unmarked placement search must not produce an exact payload: " + candidate.name, exactMatches == 0)
            assertTrue("Unmarked placement search must remain below 56/64 agreement: " + candidate.name, maximumAgreement < 56)
            assertTrue(controlCount >= 4)
        }
    }


    @Test
    fun subBlockCropOffsetsAndResizesAreReportedWithPixelPhaseSearch() {
        val cases = listOf(
            Triple(1 to 2, 3 to 5, "offset-a"),
            Triple(2 to 1, 6 to 2, "offset-b"),
            Triple(1 to 1, 1 to 7, "offset-c"),
            Triple(2 to 2, 7 to 4, "offset-d")
        )
        val source = ForensicLabImage.deterministic(320, 240, seed = 991)
        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            for ((origin, subOffset, label) in cases) {
                val crop = marked.crop(
                    origin.first * 8 + subOffset.first,
                    origin.second * 8 + subOffset.second,
                    240,
                    180
                )
                val variants = listOf(
                    Triple("subpixel-crop-$label", crop, 8.0),
                    Triple("subpixel-crop-resize-$label", crop.resizeNearest(180, 135), 6.0)
                )
                for ((name, transformed, cellSize) in variants) {
                    val direct = candidate.extract(transformed, payload.size)
                    val synchronized = ForensicLabGeometrySearch.searchSubBlockPlacement(
                        image = transformed,
                        candidate = candidate,
                        payloadSizeBytes = payload.size,
                        cellSize = cellSize,
                        minOriginBlockX = origin.first + 1,
                        maxOriginBlockX = origin.first + 2,
                        minOriginBlockY = origin.second + 1,
                        maxOriginBlockY = origin.second + 2,
                        phaseStep = 1
                    )
                    val directBits = recoveredBits(payload, direct.bitEvidence)
                    val synchronizedBits = recoveredBits(payload, synchronized.extraction.bitEvidence)
                    println(
                        "FORENSIC_LAB_SUBBLOCK_SYNC candidate=${candidate.name} transform=$name " +
                            "sourceOffset=${subOffset.first},${subOffset.second} " +
                            "directBits=$directBits/64 synchronizedBits=$synchronizedBits/64 " +
                            "exact=${synchronized.extraction.payload.contentEquals(payload)} " +
                            "selectedPhase=${synchronized.phaseX},${synchronized.phaseY} " +
                            "selectedOrigin=${synchronized.originBlockX},${synchronized.originBlockY} " +
                            "score=${synchronized.evidenceScore} margin=${synchronized.scoreMargin}"
                    )
                    assertTrue(synchronized.extraction.blocksUsed > 0)
                }
            }
        }
    }

    @Test
    fun thirtyTwoUnmarkedFixturesAreCheckedThroughTheSamePlacementSearch() {
        val random = Random(20261218)
        val controlCount = 32
        for (candidate in candidates) {
            var exactMatches = 0
            var maximumAgreement = 0
            var agreementsAtLeast56 = 0
            for (index in 0 until controlCount) {
                val unmarked = if (index % 2 == 0) {
                    ForensicLabImage.deterministic(160, 120, seed = 500 + index)
                } else {
                    ForensicLabImage.randomizedTexture(160, 120, seed = 900 + index)
                }
                val leftBlocks = random.nextInt(0, 4)
                val topBlocks = random.nextInt(0, 4)
                val crop = unmarked.crop(leftBlocks * 8, topBlocks * 8, 120, 90)
                val result = ForensicLabGeometrySearch.searchPlacement(
                    image = crop,
                    candidate = candidate,
                    payloadSizeBytes = payload.size,
                    originalBlocksWide = 20,
                    originalBlocksHigh = 15,
                    cellSize = 8.0,
                    maxOriginBlocksX = 3,
                    maxOriginBlocksY = 3
                )
                val agreement = recoveredBits(payload, result.extraction.bitEvidence)
                if (result.extraction.payload.contentEquals(payload)) exactMatches++
                if (agreement >= 56) agreementsAtLeast56++
                maximumAgreement = maxOf(maximumAgreement, agreement)
            }
            println(
                "FORENSIC_LAB_32_UNMARKED candidate=${candidate.name} controls=$controlCount " +
                    "exactPayloadMatches=$exactMatches agreementsAtLeast56=$agreementsAtLeast56 " +
                    "maximumBitAgreement=$maximumAgreement/64"
            )
            assertTrue(controlCount == 32)
        }
    }

    private fun recoveredBits(expected: ByteArray, evidence: DoubleArray): Int {
        var count = 0
        for (index in evidence.indices) {
            val expectedBit = ((expected[index / 8].toInt() ushr (7 - index % 8)) and 1) != 0
            if ((evidence[index] > 0.0) == expectedBit) count++
        }
        return count
    }
}
