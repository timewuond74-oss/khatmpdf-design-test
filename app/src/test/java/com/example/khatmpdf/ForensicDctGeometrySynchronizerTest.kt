package com.example.khatmpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class ForensicDctGeometrySynchronizerTest {
    @Test
    fun recoversMarkedCropWithNonZeroDctGridPhaseAndOriginalRowStride() {
        val id = "A1B2C3D4"
        val original = raster(320, 240)
        val marked = ForensicDctCarrierCore.embedSpreadSpectrum(original, id, strength = 18.0)

        // Simulate a crop beginning 3 pixels right and 5 pixels down from
        // the original origin. Its first complete DCT block begins at (5, 3).
        val crop = crop(marked, left = 3, top = 5, width = 314, height = 235)
        val result = ForensicDctGeometrySynchronizer.synchronizeSpreadSpectrum(
            image = crop,
            rowStrideCandidates = intArrayOf(40),
            sequenceOffsetCandidates = intArrayOf(41),
            phaseCandidatesX = intArrayOf(5),
            phaseCandidatesY = intArrayOf(3)
        )

        assertNotNull(result)
        assertEquals(id, result!!.verifiedRecipient.recipientId)
        assertEquals(5, result.geometry.pixelPhaseX)
        assertEquals(3, result.geometry.pixelPhaseY)
        assertEquals(40, result.geometry.sequenceRowStrideMod)
        assertEquals(41, result.geometry.sequenceOffset)
    }

    private fun crop(
        source: ForensicArgbRaster,
        left: Int,
        top: Int,
        width: Int,
        height: Int
    ): ForensicArgbRaster {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            pixels[y * width + x] = source[left + x, top + y]
        }
        return ForensicArgbRaster(width, height, pixels)
    }

    private fun raster(width: Int, height: Int): ForensicArgbRaster {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            val nx = x.toDouble() / width
            val ny = y.toDouble() / height
            val a = sin(2.0 * PI * (nx * 5.0 + ny * 2.0))
            val b = sin(2.0 * PI * (nx * 17.0 - ny * 13.0))
            val r = (105 + 37 * a + 11 * b).toInt().coerceIn(0, 255)
            val g = (125 + 29 * sin(2.0 * PI * ny * 2.7) + 8 * b).toInt().coerceIn(0, 255)
            val blue = (90 + 43 * sin(2.0 * PI * (nx * 1.7 + ny * 3.1)) + 10 * b).toInt().coerceIn(0, 255)
            pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or blue
        }
        return ForensicArgbRaster(width, height, pixels)
    }
}
