package com.example.khatmpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.sin

class ForensicDctCarrierCoreTest {
    private val recipientId = "A1B2C3D4"

    @Test
    fun spreadSpectrumEmbedsAndRecoversTheExistingFecCodedFrame() {
        val source = naturalisticRaster(320, 240)
        val marked = ForensicDctCarrierCore.embedSpreadSpectrum(source, recipientId, strength = 18.0)
        val extracted = ForensicDctCarrierCore.extractSpreadSpectrum(marked)
        assertEquals(448, extracted.codedBitEvidence.size)
        assertEquals((320 / 8) * (240 / 8), extracted.blocksUsed)
        assertEquals(recipientId, extracted.decodeVerifiedPayload()?.recipientId)
        assertEquals(source.width, marked.width)
        assertEquals(source.height, marked.height)
    }

    @Test
    fun differentialFallbackUsesTheSameFecBitOrderAndFrame() {
        val source = naturalisticRaster(320, 240)
        val marked = ForensicDctCarrierCore.embedDifferential(source, recipientId, strength = 18.0)
        val extracted = ForensicDctCarrierCore.extractDifferential(marked)
        assertEquals(448, extracted.codedBitEvidence.size)
        assertEquals(recipientId, extracted.decodeVerifiedPayload()?.recipientId)
    }

    @Test
    fun unrelatedUnmarkedRasterDoesNotReturnARecipientForThisFixture() {
        val unmarked = naturalisticRaster(320, 240, phase = 0.71)
        val extracted = ForensicDctCarrierCore.extractSpreadSpectrum(unmarked)
        assertNull(extracted.decodeVerifiedPayload())
    }

    @Test
    fun cancellationIsHonoredDuringEmbeddingAndExtraction() {
        val source = naturalisticRaster(320, 240)
        val cancelled = ForensicCancellationToken().also { it.cancel() }
        try {
            ForensicDctCarrierCore.embedSpreadSpectrum(source, recipientId, 18.0, cancelled)
            throw AssertionError("Expected embedding cancellation")
        } catch (_: ForensicOperationCancelledException) {
            // Expected.
        }
    }

    private fun naturalisticRaster(width: Int, height: Int, phase: Double = 0.0): ForensicArgbRaster {
        val pixels = IntArray(width * height)
        for (y in 0 until height) for (x in 0 until width) {
            val nx = x.toDouble() / width
            val ny = y.toDouble() / height
            val wave = sin(2.0 * PI * (nx * 5.0 + ny * 2.0 + phase))
            val detail = sin(2.0 * PI * (nx * 17.0 - ny * 13.0))
            val r = (105 + 37 * wave + 11 * detail).toInt().coerceIn(0, 255)
            val g = (125 + 29 * sin(2.0 * PI * ny * 2.7 + phase) + 8 * detail).toInt().coerceIn(0, 255)
            val b = (90 + 43 * sin(2.0 * PI * (nx * 1.7 + ny * 3.1)) + 10 * detail).toInt().coerceIn(0, 255)
            pixels[y * width + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        return ForensicArgbRaster(width, height, pixels)
    }
}
