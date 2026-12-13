package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises only the independent low-frequency carrier through the same
 * PDF-page scaling and phone-screen placement used by the legacy regression.
 * The original V1/V3 native-resolution tests remain in ForensicWatermarkV1RoundTripTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ForensicWatermarkAuxiliaryScreenshotTest {

    private fun pdfRasterBitmap(): Bitmap {
        val width = 1785
        val height = 2523
        val pixels = IntArray(width * height) { index ->
            // Deterministic, non-flat document-like grayscale texture.
            val x = index % width
            val y = index / width
            val value = 205 + ((x * 17 + y * 29 + (x * y) % 37) % 48)
            Color.rgb(value, value, value)
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun assertToken(bitmap: Bitmap, token: Long, message: String) {
        val result = ForensicWatermarkAuxiliary.extract(
            bitmap = bitmap,
            knownTokens = setOf(token),
            maxDurationMs = 60_000L
        )
        assertTrue(message, result != null)
        assertEquals(token, result!!.token)
    }


    // Regression for the observed full-screen and cropped screenshot frame geometry.
    // Build the frame directly in pixels. Robolectric Canvas drawing left this
    // test bitmap at its default black value, making every projection meaningless.
    private fun assertDetectedFrame(width: Int, height: Int, frame: Rect) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(width * height) { Color.WHITE }
            for (x in frame.left until frame.right) {
                if (frame.top in 0 until height) pixels[frame.top * width + x] = Color.BLACK
                if (frame.bottom - 1 in 0 until height) pixels[(frame.bottom - 1) * width + x] = Color.BLACK
            }
            for (y in frame.top until frame.bottom) {
                if (frame.left in 0 until width) pixels[y * width + frame.left] = Color.BLACK
                if (frame.right - 1 in 0 until width) pixels[y * width + frame.right - 1] = Color.BLACK
            }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            val luma = FloatArray(pixels.size) { i ->
                val color = pixels[i]
                (0.299 * Color.red(color) + 0.587 * Color.green(color) +
                    0.114 * Color.blue(color)).toFloat()
            }
            fun projectionDiag(values: IntArray): String {
                val maxValue = values.maxOrNull() ?: 0
                val threshold = maxOf(8, (maxValue * 0.24).toInt())
                val selected = BooleanArray(values.size) { values[it] >= threshold }
                val runs = ArrayList<String>()
                var i = 0
                while (i < selected.size) {
                    if (!selected[i]) { i++; continue }
                    val first = i
                    var peak = i
                    while (i < selected.size && selected[i]) {
                        if (values[i] > values[peak]) peak = i
                        i++
                    }
                    runs.add("$first..${i - 1}(peak=$peak,max=${values[peak]},len=${i - first})")
                }
                return "max=$maxValue threshold=$threshold runs=${runs.joinToString()}"
            }
            val columnProjection = IntArray(width)
            val rowProjection = IntArray(height)
            for (y in 0 until height) for (x in 0 until width) {
                if (luma[y * width + x] < 150f) {
                    columnProjection[x]++
                    rowProjection[y]++
                }
            }
            val detected = ForensicWatermarkAuxiliary.detectPageBounds(luma, width, height)
            println("PAGE_BOUNDS_DIAG expected=$frame detected=$detected input=${width}x${height}")
            println("PAGE_BOUNDS_PROJECTION columns=${projectionDiag(columnProjection)}")
            println("PAGE_BOUNDS_PROJECTION rows=${projectionDiag(rowProjection)}")
            assertTrue("Detected left edge should follow the page frame: $detected",
                kotlin.math.abs(detected.left - frame.left) <= 2)
            assertTrue("Detected top edge should follow the page frame: $detected",
                kotlin.math.abs(detected.top - frame.top) <= 2)
            assertTrue("Detected right edge should follow the page frame: $detected",
                kotlin.math.abs(detected.right - frame.right) <= 2)
            assertTrue("Detected bottom edge should follow the page frame: $detected",
                kotlin.math.abs(detected.bottom - frame.bottom) <= 2)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun smallValidBitmapIsAcceptedForScanningWithoutDimensionGate() {
        val bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        try {
            var progress = 0
            var diagnostic = ""
            val result = ForensicWatermarkCropAuxiliary.extract(
                bitmap = bitmap,
                knownTokens = setOf(261L),
                maxDurationMs = 2_000L,
                onProgress = { progress = it },
                onDiagnostic = { diagnostic = it }
            )
            assertEquals(null, result)
            assertEquals("A valid small image should complete the scan rather than be rejected by a fixed 64px gate", 100, progress)
            assertTrue("The result should describe a completed search, not an invalid-size rejection", diagnostic.contains("اكتمل البحث"))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun blankPageMarginsAreAllowedButPhoneUiInMarginsIsRejected() {
        val width = 720
        val height = 1520
        val page = Rect(59, 239, 655, 1109)
        val pixels = IntArray(width * height) { Color.rgb(72, 78, 88) }
        for (y in page.top until page.bottom) {
            for (x in page.left until page.right) {
                pixels[y * width + x] = Color.WHITE
            }
        }
        fun toLuminance(): FloatArray = FloatArray(pixels.size) { index ->
            val color = pixels[index]
            (0.299 * Color.red(color) + 0.587 * Color.green(color) +
                0.114 * Color.blue(color)).toFloat()
        }

        val blankMargins = toLuminance()
        assertTrue(
            "A full page surrounded only by blank margins must be accepted by the crop decoder",
            !ForensicWatermarkCropAuxiliary.hasPhoneUiInMargins(blankMargins, width, height, page)
        )

        // Simulate small bright status icons on a dark phone-status background.
        for (y in 70 until 88) {
            for (x in 44 until 49) pixels[y * width + x] = Color.WHITE
            for (x in 92 until 98) pixels[y * width + x] = Color.WHITE
            for (x in 610 until 616) pixels[y * width + x] = Color.WHITE
        }
        val phoneUiMargins = toLuminance()
        assertTrue(
            "Status-bar details outside the page must be rejected",
            ForensicWatermarkCropAuxiliary.hasPhoneUiInMargins(phoneUiMargins, width, height, page)
        )
    }

    @Test
    fun narrowDocumentFrameMarginsAreNotMisclassifiedAsPhoneUi() {
        val width = 653
        val height = 915
        // Approximate the narrow white margins surrounding the supplied
        // photographed/scanned page: the detected frame is only 15–30 px
        // from the bitmap edges, unlike a phone status/navigation region.
        val page = Rect(29, 15, 623, 888)
        val pixels = IntArray(width * height) { Color.WHITE }
        // Include a few isolated dark edge/noise pixels in the outer margins.
        for (x in 8 until 18) pixels[7 * width + x] = Color.DKGRAY
        for (y in 400 until 410) pixels[y * width + 12] = Color.DKGRAY
        val luma = FloatArray(pixels.size) { i ->
            val c = pixels[i]
            (0.299 * Color.red(c) + 0.587 * Color.green(c) +
                0.114 * Color.blue(c)).toFloat()
        }
        assertTrue(
            "Narrow scan/page-frame margins must not be treated as phone interface",
            !ForensicWatermarkCropAuxiliary.hasPhoneUiInMargins(luma, width, height, page)
        )
    }

    @Test
    fun detectsPageFrameInFullPhoneScreenshotCoordinates() {
        assertDetectedFrame(720, 1520, Rect(59, 239, 655, 1109))
    }

    @Test
    fun detectsPageFrameAfterCropAndCoordinateShift() {
        assertDetectedFrame(653, 900, Rect(31, 4, 627, 874))
    }

    @Test
    fun diagnosticAuxiliaryCarrierBeforeV3() {
        val token = 261L
        val source = pdfRasterBitmap()
        try {
            val planted = ForensicWatermarkAuxiliary.embed(
                source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX
            )
            assertTrue("Auxiliary channel should plant at least 64 blocks", planted >= 64)
            assertToken(source, token,
                "Stage 1 failed: auxiliary carrier did not decode before V3 embedding")
        } finally {
            source.recycle()
        }
    }

    @Test
    fun diagnosticAuxiliaryCarrierAfterV3() {
        val token = 261L
        val source = pdfRasterBitmap()
        try {
            val planted = ForensicWatermarkAuxiliary.embed(
                source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX
            )
            assertTrue("Auxiliary channel should plant at least 64 blocks", planted >= 64)
            ForensicWatermarkV3.embedPdf(
                source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX
            )
            assertToken(source, token,
                "Stage 2 failed: V3 embedding changed auxiliary carrier readability")
        } finally {
            source.recycle()
        }
    }

    @Test
    fun extractsAuxiliaryMarkerFromScaledPdfPageInsidePhoneScreenshot() {
        val token = 261L
        val source = pdfRasterBitmap()
        var scaledPage: Bitmap? = null
        var screenshot: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val planted = ForensicWatermarkAuxiliary.embed(
                source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX
            )
            assertTrue("The auxiliary channel must plant at least one complete 64-bit tile", planted >= 64)
            ForensicWatermarkV3.embedPdf(source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX)

            scaledPage = Bitmap.createScaledBitmap(source, 656, 929, true)
            screenshot = Bitmap.createBitmap(720, 1520, Bitmap.Config.ARGB_8888)
            // Compose directly into the pixel buffer: this is deterministic under Robolectric.
            val screenPixels = IntArray(720 * 1520) { Color.rgb(72, 78, 88) }
            val pagePixels = IntArray(656 * 929)
            scaledPage!!.getPixels(pagePixels, 0, 656, 0, 0, 656, 929)
            for (y in 0 until 929) {
                System.arraycopy(pagePixels, y * 656, screenPixels, (y + 215) * 720 + 32, 656)
            }
            // Add representative phone status/navigation details so this
            // remains a genuine full-screen-frame rejection regression.
            for (y in 70 until 88) {
                for (x in 44 until 49) screenPixels[y * 720 + x] = Color.WHITE
                for (x in 92 until 98) screenPixels[y * 720 + x] = Color.WHITE
                for (x in 610 until 616) screenPixels[y * 720 + x] = Color.WHITE
            }
            for (y in 1460 until 1466) {
                for (x in 340 until 380) screenPixels[y * 720 + x] = Color.WHITE
            }
            screenshot!!.setPixels(screenPixels, 0, 720, 0, 0, 720, 1520)

            assertToken(screenshot!!, token,
                "The marker should survive page downscaling and phone screenshot placement")
            var fullFrameProgress = 0
            var fullFrameDiagnostic = ""
            val fullFrameResult = ForensicWatermarkCropAuxiliary.extract(
                bitmap = screenshot!!,
                knownTokens = setOf(token),
                maxDurationMs = 2_000L,
                onProgress = { fullFrameProgress = it },
                onDiagnostic = { fullFrameDiagnostic = it }
            )
            if (fullFrameResult != null) {
                assertEquals(token, fullFrameResult.token)
            } else {
                assertTrue(
                    "A full screenshot must be scanned to completion or report a timeout, never rejected because phone UI remains",
                    fullFrameProgress < 100 || fullFrameDiagnostic.contains("اكتمل البحث")
                )
            }
            assertTrue(
                "Phone UI outside the page must not trigger an early rejection",
                !fullFrameDiagnostic.contains("أوقف محرك القص")
            )

            // Primary real-world scenario: trim only the outer page frame.
            // The protected page content and the auxiliary planting region remain
            // intact; only the page origin shifts by a small, asymmetric amount.
            cropped = Bitmap.createBitmap(scaledPage!!, 12, 9,
                scaledPage!!.width - 24, scaledPage!!.height - 18)
            assertToken(cropped!!, token,
                "The marker should be found when only the outer page frame is cropped and all content remains")
            val cropOnlyResult = ForensicWatermarkCropAuxiliary.extract(
                bitmap = Bitmap.createBitmap(screenshot!!, 152, 345, 400, 600),
                knownTokens = setOf(token),
                maxDurationMs = 20_000L
            )
            assertTrue("Dedicated crop decoder should recognize the deep partial screenshot crop", cropOnlyResult != null)
            assertEquals(token, cropOnlyResult!!.token)
            cropped!!.recycle()
            // A second asymmetric trim verifies that the decoder does not rely
            // on a single crop offset or on a perfectly centered page.
            cropped = Bitmap.createBitmap(scaledPage!!, 24, 18,
                scaledPage!!.width - 48, scaledPage!!.height - 36)
            assertToken(cropped!!, token,
                "The marker should survive a larger asymmetric trim of the outer page frame")
        } finally {
            cropped?.recycle()
            screenshot?.recycle()
            scaledPage?.recycle()
            source.recycle()
        }
    }

    @Test
    fun extractsAfterCropSocialStyleJpegRecompressionAndResizing() {
        val token = 261L
        val source = pdfRasterBitmap()
        var page: Bitmap? = null
        var compressed: Bitmap? = null
        var resized: Bitmap? = null
        try {
            val planted = ForensicWatermarkAuxiliary.embed(
                source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX
            )
            assertTrue(planted >= 64)
            ForensicWatermarkV3.embedPdf(source, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX)

            page = Bitmap.createScaledBitmap(source, 656, 929, true)
            val bytes = ByteArrayOutputStream().use { stream ->
                assertTrue(page!!.compress(Bitmap.CompressFormat.JPEG, 72, stream))
                stream.toByteArray()
            }
            compressed = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertTrue("JPEG recompression should produce a readable image", compressed != null)
            resized = Bitmap.createScaledBitmap(compressed!!, 525, 743, true)
            assertToken(resized!!, token,
                "The marker should survive crop, JPEG recompression at quality 72, and 80% resizing")
        } finally {
            resized?.recycle()
            compressed?.recycle()
            page?.recycle()
            source.recycle()
        }
    }

}
