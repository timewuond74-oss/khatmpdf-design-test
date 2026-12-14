package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfScreenshotCarrierBTest {
    private val token = 0x0006789AL

    private fun pdfPage(): Bitmap {
        val width = 600
        val height = 800
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val grain = ((x * 17 + y * 29 + (x * y) % 31) % 13) - 6
                val shade = (238 + grain).coerceIn(0, 255)
                pixels[y * width + x] = Color.rgb(shade, shade, shade)
            }
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val canvas = Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 30, 30)
            textSize = 18f
        }
        for (line in 0 until 28) canvas.drawText("PDF page content line " + line, 24f, 35f + line * 27f, paint)
        return bitmap
    }

    private fun fullScreenshot(page: Bitmap): Bitmap {
        val screenshot = Bitmap.createBitmap(page.width + 100, page.height + 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(screenshot)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(page, 50f, 80f, null)
        return screenshot
    }

    private fun measureDeltas(before: IntArray, after: IntArray): Pair<Int, Double> {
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
        return maxChannelDelta to (totalLumaDelta / before.size)
    }

    @Test
    fun pdfPageCarriesAForOriginalAndBForFullAndCroppedScreenshots() {
        val page = pdfPage()
        var screenshot: Bitmap? = null
        var crop: Bitmap? = null
        try {
            val before = IntArray(page.width * page.height)
            page.getPixels(before, 0, page.width, 0, 0, page.width, page.height)
            ForensicWatermark.embedPdfPage(page, token)
            val plantedB = PdfScreenshotCarrierB.embedPdfPage(page, token)
            assertTrue("B must be repeated across the PDF page", plantedB >= 64)
            val after = IntArray(before.size)
            page.getPixels(after, 0, page.width, 0, 0, page.width, page.height)
            val (maxChannelDelta, meanLumaDelta) = measureDeltas(before, after)
            println("AB_VISUAL_MAX_CHANNEL_DELTA=" + maxChannelDelta)
            println("AB_VISUAL_MEAN_LUMA_DELTA=" + meanLumaDelta)

            val a = ForensicWatermark.extract(page, setOf(token), marginPx = 0, preferredScale = 1.0)
            assertNotNull("A must still read the original protected PDF page after B is planted", a)
            assertEquals(token, a!!.token)

            screenshot = fullScreenshot(page)
            var fullDiagnostic = "no diagnostic"
            val full = PdfScreenshotCarrierB.extractFromScreenshot(
                screenshot = screenshot!!,
                knownTokens = setOf(token),
                maxDurationMs = 45_000L,
                onDiagnostic = { fullDiagnostic = it }
            )
            assertNotNull("B must read the full PDF screenshot after ignoring its black surround: " + fullDiagnostic, full)
            assertEquals(token, full!!.token)

            crop = Bitmap.createBitmap(screenshot!!, 50, 80, page.width, page.height)
            val cropped = PdfScreenshotCarrierB.extractFromScreenshot(
                screenshot = crop!!,
                knownTokens = setOf(token),
                maxDurationMs = 45_000L
            )
            assertNotNull("B must read the user-cropped page image", cropped)
            assertEquals(token, cropped!!.token)
        } finally {
            crop?.recycle()
            screenshot?.recycle()
            page.recycle()
        }
    }

    @Test
    fun screenshotBIsTestedAfterResizeAndJpegReencoding() {
        val page = pdfPage()
        var screenshot: Bitmap? = null
        var resized: Bitmap? = null
        var decoded: Bitmap? = null
        try {
            PdfScreenshotCarrierB.embedPdfPage(page, token)
            screenshot = fullScreenshot(page)
            resized = Bitmap.createScaledBitmap(screenshot!!, 490, 672, true)
            val bytes = ByteArrayOutputStream()
            assertTrue(resized!!.compress(Bitmap.CompressFormat.JPEG, 84, bytes))
            val jpeg = bytes.toByteArray()
            decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            assertNotNull("The transformed screenshot must decode from JPEG", decoded)
            var jpegDiagnostic = "no diagnostic"
            val result = PdfScreenshotCarrierB.extractFromScreenshot(
                screenshot = decoded!!,
                knownTokens = setOf(token),
                maxDurationMs = 60_000L,
                onDiagnostic = { jpegDiagnostic = it }
            )
            assertNotNull("B must recover the ID after screenshot resize and JPEG re-encoding: " + jpegDiagnostic, result)
            assertEquals(token, result!!.token)
        } finally {
            decoded?.recycle()
            resized?.recycle()
            screenshot?.recycle()
            page.recycle()
        }
    }
    @Test
    fun combinedABEmbeddingRespectsTheVisualDistortionGate() {
        val page = pdfPage()
        try {
            val before = IntArray(page.width * page.height)
            page.getPixels(before, 0, page.width, 0, 0, page.width, page.height)
            ForensicWatermark.embedPdfPage(page, token)
            PdfScreenshotCarrierB.embedPdfPage(page, token)
            val after = IntArray(before.size)
            page.getPixels(after, 0, page.width, 0, 0, page.width, page.height)
            val (maxChannelDelta, meanLumaDelta) = measureDeltas(before, after)
            println("AB_VISUAL_GATE_MAX_CHANNEL_DELTA=" + maxChannelDelta)
            println("AB_VISUAL_GATE_MEAN_LUMA_DELTA=" + meanLumaDelta)
            assertTrue("Combined A+B channel changes exceed two levels: " + maxChannelDelta, maxChannelDelta <= 2)
            assertTrue("Combined A+B mean luma change exceeds 0.30: " + meanLumaDelta, meanLumaDelta < 0.30)
        } finally {
            page.recycle()
        }
    }

}
