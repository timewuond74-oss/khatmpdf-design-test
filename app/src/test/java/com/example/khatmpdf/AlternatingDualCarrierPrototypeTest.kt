package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AlternatingDualCarrierPrototypeTest {
    private val token = 0x0006789AL

    private fun documentRaster(): Bitmap {
        val bitmap = Bitmap.createBitmap(923, 638, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(bitmap.width * bitmap.height)
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val grain = ((x * 17 + y * 29 + (x * y) % 31) % 7) - 3
                val shade = (246 + grain).coerceIn(0, 255)
                pixels[y * bitmap.width + x] = Color.rgb(shade, shade, shade)
            }
        }
        bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(35, 35, 35)
            textSize = 17f
        }
        for (line in 0 until 24) {
            canvas.drawText("Dual carrier document line ${line + 1}", 24f, 28f + line * 25f, paint)
        }
        return bitmap
    }

    @Test
    fun bothIndependentCarriersRecoverTheSameRegisteredTokenOn923PixelRaster() {
        val bitmap = documentRaster()
        try {
            val before = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(before, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

            val planted = AlternatingDualCarrierPrototype.embed(bitmap, token)
            val after = IntArray(before.size)
            bitmap.getPixels(after, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            var maxChannelDelta = 0
            var totalLumaDelta = 0.0
            for (i in before.indices) {
                val a = before[i]
                val b = after[i]
                maxChannelDelta = maxOf(
                    maxChannelDelta,
                    kotlin.math.abs(Color.red(a) - Color.red(b)),
                    kotlin.math.abs(Color.green(a) - Color.green(b)),
                    kotlin.math.abs(Color.blue(a) - Color.blue(b))
                )
                val la = 0.299 * Color.red(a) + 0.587 * Color.green(a) + 0.114 * Color.blue(a)
                val lb = 0.299 * Color.red(b) + 0.587 * Color.green(b) + 0.114 * Color.blue(b)
                totalLumaDelta += kotlin.math.abs(la - lb)
            }
            val meanLumaDelta = totalLumaDelta / before.size
            println("DUAL_MAX_CHANNEL_DELTA=$maxChannelDelta")
            println("DUAL_MEAN_ABSOLUTE_LUMA_DELTA=$meanLumaDelta")
            assertTrue("Dual-carrier per-channel distortion exceeds the gate", maxChannelDelta <= 2)
            assertTrue("Dual-carrier mean luminance distortion exceeds the gate", meanLumaDelta < 0.30)

            assertEquals(3, planted.aColumns)
            assertEquals(3, planted.bColumns)
            assertTrue(planted.aBlocks >= 64)
            assertTrue(planted.bBlocks >= 64)

            val extracted = AlternatingDualCarrierPrototype.extract(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 60_000L
            )
            assertNotNull("A and B must independently recover the shared recipient ID", extracted)
            assertEquals(token, extracted!!.token)
            assertTrue(extracted.verifiedAColumns >= 1)
            assertTrue(extracted.verifiedBColumns >= 1)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun laterConflictingColumnInvalidatesAnEarlierMatchingABPair() {
        val a = AlternatingCarrierLayout.Carrier.A_PRIMARY
        val b = AlternatingCarrierLayout.Carrier.B_SCREENSHOT
        val resolved = AlternatingDualCarrierPrototype.resolveMatches(
            listOf(a to token, b to token, a to (token + 1L))
        )
        assertEquals(null, resolved)
    }

    @Test
    fun matchingIdsFromBothCarrierFamiliesAreResolvedOnlyAfterAllMatches() {
        val a = AlternatingCarrierLayout.Carrier.A_PRIMARY
        val b = AlternatingCarrierLayout.Carrier.B_SCREENSHOT
        val resolved = AlternatingDualCarrierPrototype.resolveMatches(
            listOf(a to token, b to token, a to token, b to token)
        )
        assertNotNull(resolved)
        assertEquals(token, resolved!!.token)
        assertEquals(2, resolved.verifiedAColumns)
        assertEquals(2, resolved.verifiedBColumns)
    }

    @Test
    fun undersizedRasterFailsClosedWithoutChangingTheOriginalPixels() {
        val bitmap = Bitmap.createBitmap(600, 638, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val before = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(before, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

            assertThrows(IllegalArgumentException::class.java) {
                AlternatingDualCarrierPrototype.embed(bitmap, token)
            }

            val after = IntArray(before.size)
            bitmap.getPixels(after, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue(before.contentEquals(after))
        } finally {
            bitmap.recycle()
        }
    }
}
