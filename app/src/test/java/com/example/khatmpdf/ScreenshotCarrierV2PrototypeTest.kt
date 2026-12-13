package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreenshotCarrierV2PrototypeTest {
    private val token = 0x0006789AL

    private fun lowerPage(): Bitmap {
        val bitmap = Bitmap.createBitmap(923, 319, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 18f
        }
        for (i in 0 until 10) {
            canvas.drawText("Screenshot carrier V2 page content line ${i + 1}", 60f, 45f + i * 25f, paint)
        }
        return bitmap
    }

    @Test
    fun boundedEmbeddingKeepsPerChannelChangesSmallAndRemainsReadableAtNativeSize() {
        val bitmap = lowerPage()
        try {
            val before = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(before, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(bitmap, token)
            assertTrue("V2 must distribute enough carrier blocks", planted >= 64)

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
            println("V2_MAX_CHANNEL_DELTA=$maxChannelDelta")
            println("V2_MEAN_ABSOLUTE_LUMA_DELTA=$meanLumaDelta")

            // Run extraction before the visual gate so diagnostics tell us whether
            // the prototype is readable even when its distortion gate rejects it.
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 15_000L
            )
            println("V2_NATIVE_EXTRACTION=$result")

            assertTrue("V2 must cap per-channel pixel change", maxChannelDelta <= 2)
            assertTrue("V2 mean luminance change must remain bounded", meanLumaDelta < 0.30)
            assertNotNull("V2 mark should be readable at native lower-page resolution", result)
            assertEquals(token, result!!.token)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun optimizedSlidingCorrelationsMatchDirectDctPairAtAllPixelPhases() {
        val width = 287
        val luma = DoubleArray(width * width) { index ->
            val x = index % width
            val y = index / width
            127.0 + 41.0 * kotlin.math.sin(x * 0.071) +
                29.0 * kotlin.math.cos(y * 0.053) +
                17.0 * kotlin.math.sin((x + y) * 0.031)
        }
        val phases = listOf(0 to 0, 7 to 19, 31 to 31)
        for ((offsetX, offsetY) in phases) {
            val error = ScreenshotCarrierV2.slidingCorrelationParityErrorForTest(
                luma, width, offsetX, offsetY
            )
            println("V2_SLIDING_PARITY_" + offsetX + "_" + offsetY + "=" + error)
            assertTrue(
                "Separable sliding response must match direct DCT-pair correlation",
                error < 1e-6
            )
        }
    }

    @Test
    fun v2ExtractorConfirmsTokenByAggregatingRepeatedCellsAcrossLargerRaster() {
        val bitmap = Bitmap.createBitmap(923, 638, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        bitmap.eraseColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 18f
        }
        for (i in 0 until 22) {
            canvas.drawText("Repeated carrier evidence across page ${i + 1}", 45f, 35f + i * 27f, paint)
        }
        try {
            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(bitmap, token)
            assertTrue("V2 must plant carrier blocks across the larger raster", planted >= 256)

            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 30_000L
            )
            assertNotNull("V2 must verify the coarse candidate using repeated blocks", result)
            val extracted = result ?: throw AssertionError("V2 did not recover the registered recipient")
            assertEquals(token, extracted.token)
            assertTrue("Confirmation should combine more than one 8x8 tile", extracted.blocksUsed >= 256)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun v2ExtractorFindsRecipientAfterArbitraryIntegerPixelCropOffset() {
        val original = lowerPage()
        var cropped: Bitmap? = null
        try {
            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(original, token)
            assertTrue("V2 must plant enough measurable blocks", planted >= 64)

            // The crop starts 67x3 pixels into the protected raster: neither
            // coordinate is a multiple of the 32-pixel carrier block size.
            cropped = Bitmap.createBitmap(original, 67, 3, 800, 300)
            val diagnostics = ArrayList<String>()
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = cropped!!,
                knownTokens = setOf(token),
                maxDurationMs = 30_000L,
                onDiagnostic = { diagnostics.add(it) }
            )
            println("V2_ARBITRARY_PIXEL_CROP_DIAGNOSTICS=" + diagnostics.joinToString(" || "))
            assertNotNull("V2 must synchronize a crop whose origin falls inside a 32x32 block", result)
            val extracted = result ?: throw AssertionError("V2 did not recover the registered recipient")
            assertEquals(token, extracted.token)
            assertEquals(29, extracted.offsetX)
            assertEquals(29, extracted.offsetY)
        } finally {
            cropped?.recycle()
            original.recycle()
        }
    }

    @Test
    fun v2ExtractorFindsRecipientWhenCentralCoarseWindowIsErased() {
        val original = lowerPage()
        var damaged: Bitmap? = null
        try {
            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(original, token)
            assertTrue("V2 must plant enough measurable blocks", planted >= 64)
            val pixels = IntArray(original.width * original.height)
            original.getPixels(pixels, 0, original.width, 0, 0, original.width, original.height)
            for (y in 0 until original.height) {
                for (x in 288 until 608) pixels[y * original.width + x] = Color.WHITE
            }
            damaged = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
            damaged!!.setPixels(pixels, 0, original.width, 0, 0, original.width, original.height)

            val diagnostics = ArrayList<String>()
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = damaged!!,
                knownTokens = setOf(token),
                maxDurationMs = 30_000L,
                onDiagnostic = { diagnostics.add(it) }
            )
            println("V2_CENTRAL_ERASURE_DIAGNOSTICS=" + diagnostics.joinToString(" || "))
            assertNotNull("V2 must recover from a surviving off-center carrier window", result)
            assertEquals(token, result!!.token)
        } finally {
            damaged?.recycle()
            original.recycle()
        }
    }


    @Test
    fun v2ExtractorFindsRecipientWhenCentralPortraitWindowIsErased() {
        val original = Bitmap.createBitmap(319, 923, Bitmap.Config.ARGB_8888)
        original.eraseColor(Color.WHITE)
        val canvas = Canvas(original)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 14f
        }
        for (i in 0 until 22) {
            canvas.drawText("Portrait carrier evidence " + (i + 1), 12f, 28f + i * 40f, paint)
        }
        var damaged: Bitmap? = null
        try {
            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(original, token)
            assertTrue("V2 must plant enough measurable carrier blocks", planted >= 64)
            val pixels = IntArray(original.width * original.height)
            original.getPixels(pixels, 0, original.width, 0, 0, original.width, original.height)
            for (y in 288 until 608) {
                for (x in 0 until original.width) pixels[y * original.width + x] = Color.WHITE
            }
            damaged = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
            damaged!!.setPixels(pixels, 0, original.width, 0, 0, original.width, original.height)

            val diagnostics = ArrayList<String>()
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = damaged!!,
                knownTokens = setOf(token),
                maxDurationMs = 30_000L,
                onDiagnostic = { diagnostics.add(it) }
            )
            println("V2_PORTRAIT_CENTRAL_ERASURE_DIAGNOSTICS=" + diagnostics.joinToString(" || "))
            assertNotNull("V2 must recover from a surviving top/bottom portrait window", result)
            assertEquals(token, result!!.token)
        } finally {
            damaged?.recycle()
            original.recycle()
        }
    }

    @Test
    fun v2ExtractorFindsRecipientAfterBlockAlignedCropChangesGridPhase() {
        val original = lowerPage()
        var cropped: Bitmap? = null
        try {
            val planted = ScreenshotCarrierV2.embedPdfLowerHalf(original, token)
            assertTrue("V2 must plant enough measurable blocks", planted >= 64)

            // Remove two block columns and one block row. The crop retains the
            // carrier but its repeated 8x8 code tile now has a different phase.
            cropped = Bitmap.createBitmap(original, 64, 32, 832, 287)
            val diagnostics = ArrayList<String>()
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = cropped!!,
                knownTokens = setOf(token),
                maxDurationMs = 15_000L,
                onDiagnostic = { diagnostics.add(it) }
            )
            println("V2_BLOCK_ALIGNED_CROP_DIAGNOSTICS=" + diagnostics.joinToString(" || "))
            assertNotNull("V2 must synchronize all 64 block-grid phases", result)
            assertEquals(token, result!!.token)
        } finally {
            cropped?.recycle()
            original.recycle()
        }
    }

    @Test
    fun v2CodecRoundTripsAndCorrectsEverySingleHammingBitError() {
        val codeword = ScreenshotCarrierV2.encodeToken(token)
        val clean = IntArray(64) { index ->
            if (((codeword ushr index) and 1L) != 0L) 1 else 0
        }
        assertEquals(token, ScreenshotCarrierV2.decodeToken(clean) ?: -1L)

        // The first 63 bits are nine independent Hamming(7,4) groups.
        for (bit in 0 until 63) {
            val damaged = clean.copyOf()
            damaged[bit] = damaged[bit] xor 1
            assertEquals("Single-bit error at codeword position $bit", token,
                ScreenshotCarrierV2.decodeToken(damaged) ?: -1L)
        }

        val damagedMarker = clean.copyOf()
        damagedMarker[63] = 0
        assertNull(ScreenshotCarrierV2.decodeToken(damagedMarker))
    }

    @Test
    fun v2CodecRecoversUpToTwoErasedBitsPerHammingGroup() {
        val codeword = ScreenshotCarrierV2.encodeToken(token)
        val clean = IntArray(64) { index ->
            if (((codeword ushr index) and 1L) != 0L) 1 else 0
        }

        // Every pair of erased positions in each Hamming(7,4) group must recover.
        for (group in 0 until 9) {
            for (first in 0 until 7) {
                for (second in first + 1 until 7) {
                    val erased = clean.copyOf()
                    erased[group * 7 + first] = -1
                    erased[group * 7 + second] = -1
                    assertEquals(
                        "Two erasures in group $group at $first,$second",
                        token,
                        ScreenshotCarrierV2.decodeToken(erased) ?: -1L
                    )
                }
            }
        }

        // Three erasures exceed the guaranteed Hamming(7,4) recovery bound.
        val tooManyErasures = clean.copyOf()
        tooManyErasures[0] = -1
        tooManyErasures[1] = -1
        tooManyErasures[2] = -1
        assertNull(ScreenshotCarrierV2.decodeToken(tooManyErasures))

        // One erased bit plus one erroneous known bit is outside 2e+s < 3.
        val mixedDamage = clean.copyOf()
        mixedDamage[0] = -1
        mixedDamage[1] = mixedDamage[1] xor 1
        assertNull(ScreenshotCarrierV2.decodeToken(mixedDamage))
    }

    @Test
    fun v2CodecRejectsTwoBitDamageWhenCrcCannotValidateThePayload() {
        val codeword = ScreenshotCarrierV2.encodeToken(token)
        val damaged = IntArray(64) { index ->
            if (((codeword ushr index) and 1L) != 0L) 1 else 0
        }
        damaged[0] = damaged[0] xor 1
        damaged[1] = damaged[1] xor 1
        assertNull(ScreenshotCarrierV2.decodeToken(damaged))
    }

    @Test
    fun unmarkedPageMustNotBeAttributedToRegisteredRecipient() {
        val bitmap = lowerPage()
        try {
            val result = ScreenshotCarrierV2.extractScreenshot(
                bitmap = bitmap,
                knownTokens = setOf(token),
                maxDurationMs = 5_000L
            )
            assertTrue("Unmarked page must not return a recipient match", result == null)
        } finally {
            bitmap.recycle()
        }
    }
}
