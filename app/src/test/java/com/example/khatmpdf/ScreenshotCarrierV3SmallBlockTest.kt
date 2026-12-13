package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreenshotCarrierV3SmallBlockTest {
    private val token = 0x0006789AL

    private fun documentColumn(): Bitmap {
        val bitmap = Bitmap.createBitmap(160, 640, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(bitmap.width * bitmap.height)
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                // Deterministic, low-amplitude paper/print texture; no random source.
                val grain = ((x * 17 + y * 29 + (x * y) % 31) % 7) - 3
                val shade = (246 + grain).coerceIn(0, 255)
                pixels[y * bitmap.width + x] = Color.rgb(shade, shade, shade)
            }
        }
        bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(35, 35, 35)
            textSize = 15f
        }
        for (line in 0 until 24) {
            canvas.drawText("Document text line ${line + 1}", 5f, 24f + line * 25f, paint)
        }
        return bitmap
    }

    @Test
    fun smallBlockColumnRecoversTheExactRegisteredTokenAtNativeScale() {
        val bitmap = documentColumn()
        try {
            val before = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(before, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

            val planted = ScreenshotCarrierV3SmallBlock.embedColumn(bitmap, token)
            assertTrue("The narrow B column must contain repeated carrier blocks", planted >= 64)

            val after = IntArray(before.size)
            bitmap.getPixels(after, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            var maxChannelDelta = 0
            var lumaDelta = 0.0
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
                lumaDelta += kotlin.math.abs(la - lb)
            }
            val meanLumaDelta = lumaDelta / before.size
            println("V3SB_MAX_CHANNEL_DELTA=$maxChannelDelta")
            println("V3SB_MEAN_ABSOLUTE_LUMA_DELTA=$meanLumaDelta")

            val result = ScreenshotCarrierV3SmallBlock.extractScreenshot(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 15_000L
            )
            println("V3SB_NATIVE_EXTRACTION=$result")

            assertTrue("Small-block channel change exceeds the stricter 1-level gate", maxChannelDelta <= 1)
            assertTrue("Small-block mean luminance change exceeds the existing gate", meanLumaDelta < 0.30)
            assertNotNull("Small-block carrier must recover the exact token", result)
            assertEquals(token, result!!.token)
        } finally {
            bitmap.recycle()
        }
    }
    @Test
    fun smallBlockEmbeddingDoesNotCreateOneSidedDarkeningBias() {
        val bitmap = documentColumn()
        try {
            val before = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(before, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            ScreenshotCarrierV3SmallBlock.embedColumn(bitmap, token)
            val after = IntArray(before.size)
            bitmap.getPixels(after, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

            var brighterPixels = 0
            var darkerPixels = 0
            var maxChannelDelta = 0
            for (i in before.indices) {
                val delta = Color.red(after[i]) - Color.red(before[i])
                if (delta > 0) brighterPixels++
                if (delta < 0) darkerPixels++
                maxChannelDelta = maxOf(
                    maxChannelDelta,
                    kotlin.math.abs(delta),
                    kotlin.math.abs(Color.green(after[i]) - Color.green(before[i])),
                    kotlin.math.abs(Color.blue(after[i]) - Color.blue(before[i]))
                )
            }
            assertTrue("Embedding only darkened pixels; quantization is biased", brighterPixels > 0)
            assertTrue("Embedding did not produce negative-direction adjustments", darkerPixels > 0)
            assertTrue("Per-channel changes exceeded one level", maxChannelDelta <= 1)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun smallBlockColumnRecoversAfterAnArbitraryPixelCropOffset() {
        val original = documentColumn()
        var crop: Bitmap? = null
        try {
            val planted = ScreenshotCarrierV3SmallBlock.embedColumn(original, token)
            assertTrue(planted >= 64)
            crop = Bitmap.createBitmap(original, 7, 3, 153, 637)
            val result = ScreenshotCarrierV3SmallBlock.extractScreenshot(
                bitmap = crop,
                knownTokens = setOf(token),
                maxDurationMs = 15_000L
            )
            assertNotNull("16px synchronizer should recover this integer-offset crop", result)
            assertEquals(token, result!!.token)
        } finally {
            crop?.recycle()
            original.recycle()
        }
    }

    @Test
    fun optimizedSlidingCorrelationsMatchDirectBlockCorrelations() {
        val width = 143
        val luma = DoubleArray(width * width) { index ->
            val x = index % width
            val y = index / width
            128.0 + ((x * 17 + y * 29 + (x * y) % 31) % 53) - 26.0
        }
        val error = ScreenshotCarrierV3SmallBlock.slidingCorrelationParityErrorForTest(
            sampleLuma = luma,
            sampleWidth = width,
            offsetX = 7,
            offsetY = 9
        )
        assertTrue("Sliding DCT correlation differs from direct calculation: $error", error < 1e-7)
    }

    @Test
    fun unmarkedSmallColumnIsNotAttributedToARegisteredRecipient() {
        val bitmap = Bitmap.createBitmap(160, 640, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val result = ScreenshotCarrierV3SmallBlock.extractScreenshot(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 15_000L
            )
            assertEquals(null, result)
        } finally {
            bitmap.recycle()
        }
    }

}
