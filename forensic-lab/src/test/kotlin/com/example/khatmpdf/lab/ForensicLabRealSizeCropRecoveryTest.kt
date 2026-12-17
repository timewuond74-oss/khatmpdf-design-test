package com.example.khatmpdf.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Geometry-only acceptance test at the user's previously supplied 923x638
 * image dimensions. The carrier remains test-only and this is not an Android
 * screenshot or PDF-rendering test.
 */
class ForensicLabRealSizeCropRecoveryTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )

    @Test
    fun blockAlignedCropResizeAndJpegRecoverAt923x638SourceGeometry() {
        val source = naturalisticScene(923, 638)
        val candidate = SpreadSpectrumCandidate()
        val marked = candidate.embed(source, payload, strength = 18.0)

        // Crop begins at source block (16,10), then scales each 8px block to 6px.
        val transformed = ForensicLabJpegCodec.roundTrip(
            marked.crop(16 * 8, 10 * 8, 99 * 8, 69 * 8).resizeNearest(99 * 6, 69 * 6),
            0.90f
        )

        val result = ForensicLabAutoGeometrySearch.search(
            image = transformed,
            candidate = candidate,
            payloadSizeBytes = payload.size,
            originalBlocksWide = 923 / 8,
            originalBlocksHigh = 638 / 8,
            minCellSize = 6.0,
            maxCellSize = 6.0,
            cellSizeStep = 0.5,
            maxOriginBlocksX = 16,
            maxOriginBlocksY = 10,
            samplesPerBit = 4,
            phaseStep = 6.0
        )

        println(
            "FORENSIC_LAB_REAL_SIZE_CROP recoveredBits=" +
                recoveredBits(payload, result.extraction.bitEvidence) + "/64 " +
                "exact=${result.extraction.payload.contentEquals(payload)} " +
                "sourceGrid=115x79 visible=${result.visibleColumns}x${result.visibleRows} " +
                "cell=${result.cellSize} phase=${result.phaseX},${result.phaseY} " +
                "origin=${result.originBlockX},${result.originBlockY} " +
                "score=${result.evidenceScore} margin=${result.scoreMargin}"
        )

        assertEquals(594, transformed.width)
        assertEquals(414, transformed.height)
        assertEquals(16, result.originBlockX)
        assertEquals(10, result.originBlockY)
        assertEquals("Exact payload recovery after crop + resize + JPEG", true,
            result.extraction.payload.contentEquals(payload))
    }

    @Test
    fun unmarkedRealSizeCropMustNotMatchThePlantedPayload() {
        val source = naturalisticScene(923, 638)
        val candidate = SpreadSpectrumCandidate()
        val transformed = ForensicLabJpegCodec.roundTrip(
            source.crop(16 * 8, 10 * 8, 99 * 8, 69 * 8).resizeNearest(99 * 6, 69 * 6),
            0.90f
        )
        val result = ForensicLabAutoGeometrySearch.search(
            image = transformed,
            candidate = candidate,
            payloadSizeBytes = payload.size,
            originalBlocksWide = 923 / 8,
            originalBlocksHigh = 638 / 8,
            minCellSize = 6.0,
            maxCellSize = 6.0,
            cellSizeStep = 0.5,
            maxOriginBlocksX = 16,
            maxOriginBlocksY = 10,
            samplesPerBit = 4,
            phaseStep = 6.0
        )
        assertFalse(
            "An unmarked crop must not reproduce the exact planted payload",
            result.extraction.payload.contentEquals(payload)
        )
    }

    private fun recoveredBits(expected: ByteArray, evidence: DoubleArray): Int =
        evidence.indices.count { index ->
            val expectedBit = ((expected[index / 8].toInt() ushr (7 - index % 8)) and 1) != 0
            (evidence[index] > 0.0) == expectedBit
        }

    private fun naturalisticScene(width: Int, height: Int): ForensicLabImage {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val nx = x.toDouble() / width
                val ny = y.toDouble() / height
                val broad = sin(2.0 * PI * (nx * 3.1 + ny * 1.7))
                val detail = sin(2.0 * PI * (nx * 17.0 - ny * 11.0))
                val r = (92 + 48 * broad + 13 * detail).toInt().coerceIn(0, 255)
                val g = (112 + 39 * sin(2.0 * PI * ny * 2.2) + 9 * detail)
                    .toInt().coerceIn(0, 255)
                val b = (78 + 52 * sin(2.0 * PI * (nx * 1.3 + ny * 2.8 + 0.25)) + 11 * detail)
                    .toInt().coerceIn(0, 255)
                pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return ForensicLabImage(width, height, pixels)
    }
}
