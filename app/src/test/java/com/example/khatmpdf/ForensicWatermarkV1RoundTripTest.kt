package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ForensicWatermarkV1RoundTripTest {
    private fun sourceBitmap(): Bitmap {
        val width = 923
        val height = 638
        val random = Random(20261129L)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height) {
            val value = 72 + random.nextInt(112)
            Color.rgb(value, value, value)
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    private fun pdfRasterBitmap(): Bitmap {
        val width = 1785
        val height = 2523
        val random = Random(20261202L)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height) {
            val value = 72 + random.nextInt(112)
            Color.rgb(value, value, value)
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        return bitmap
    }

    @Test
    fun engineAEmbedsAndExtractsOriginalImageWithoutOuterMargin() {
        val token = 0xABCDE
        val bitmap = sourceBitmap()
        try {
            ForensicWatermark.embed(bitmap, token.toLong(), 0)
            val result = ForensicWatermark.extract(
                bitmap = bitmap,
                knownTokens = setOf(token.toLong()),
                marginPx = 0,
                preferredScale = 1.0
            )
            assertNotNull("Engine A must recover the protected original image", result)
            assertEquals(token.toLong(), result!!.token)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun engineAEmbedsAndExtractsOriginalPdfPageAtFullRaster() {
        val token = 0xABCDE
        val bitmap = pdfRasterBitmap()
        try {
            ForensicWatermark.embedPdfPage(bitmap, token.toLong())
            val result = ForensicWatermark.extract(
                bitmap = bitmap,
                knownTokens = setOf(token.toLong()),
                marginPx = 0,
                preferredScale = 1.0,
                centerFirst = false
            )
            assertNotNull("Engine A must recover the protected original PDF page", result)
            assertEquals(token.toLong(), result!!.token)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun engineASurvivesTheAppsQuality100JpegSave() {
        val token = 0xABCDE
        val source = sourceBitmap()
        var decoded: Bitmap? = null
        try {
            ForensicWatermark.embed(source, token.toLong(), 0)
            val output = ByteArrayOutputStream()
            check(source.compress(Bitmap.CompressFormat.JPEG, 100, output))
            val bytes = output.toByteArray()
            decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            assertNotNull("The JPEG test image should decode", decoded)
            val result = ForensicWatermark.extract(
                bitmap = decoded!!,
                knownTokens = setOf(token.toLong()),
                marginPx = 0,
                preferredScale = 1.0
            )
            assertNotNull("Engine A should recover the app's quality-100 JPEG output", result)
            assertEquals(token.toLong(), result!!.token)
        } finally {
            decoded?.recycle()
            source.recycle()
        }
    }
}
