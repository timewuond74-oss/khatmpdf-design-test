package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CroppedScreenshotForensicExtractorV2Test {
    private val recipientToken = 0x0005A31CL
    private val unrelatedToken = 0x0002B47DL

    @Test
    fun recoversExactTokenFromJpegNativeScaleOffsetCrop() {
        val crop = makeNativeScaleScreenshotCrop()
        try {
            val result = CroppedScreenshotForensicExtractorV2.extract(
                bitmap = crop,
                knownTokens = setOf(recipientToken),
                preferredScale = 1.0,
                maxDurationMs = 0L,
                scaleCandidates = listOf(1.0)
            )
            assertEquals(recipientToken, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun doesNotAttributeAnUnmarkedCrop() {
        val crop = makeScreenshotCrop(marked = false)
        try {
            val result = CroppedScreenshotForensicExtractorV2.extract(
                bitmap = crop,
                knownTokens = setOf(recipientToken),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertNull(result)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun doesNotResolveMarkedCropToAnUnrelatedRegisteredToken() {
        val crop = makeScreenshotCrop(marked = true)
        try {
            val result = CroppedScreenshotForensicExtractorV2.extract(
                bitmap = crop,
                knownTokens = setOf(unrelatedToken),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertNull(result)
        } finally {
            crop.recycle()
        }
    }

    private fun makeNativeScaleScreenshotCrop(): Bitmap {
        val original = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val random = Random(0x218L)
        for (y in 0 until original.height) {
            for (x in 0 until original.width) {
                val value = 40 + random.nextInt(176)
                original.setPixel(x, y, android.graphics.Color.rgb(value, value, value))
            }
        }
        ForensicWatermarkV1.embed(original, recipientToken)
        val jpeg = ByteArrayOutputStream()
        check(original.compress(Bitmap.CompressFormat.JPEG, 96, jpeg))
        original.recycle()
        val decoded = BitmapFactory.decodeByteArray(jpeg.toByteArray(), 0, jpeg.size())
            ?: error("JPEG fixture decode failed")
        val crop = Bitmap.createBitmap(decoded, 7, 9, 240, 240)
        decoded.recycle()
        return crop
    }

    private fun makeScreenshotCrop(marked: Boolean): Bitmap {
        val original = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val random = Random(0x218L)
        for (y in 0 until original.height) {
            for (x in 0 until original.width) {
                val value = 40 + random.nextInt(176)
                original.setPixel(x, y, android.graphics.Color.rgb(value, value, value))
            }
        }
        if (marked) ForensicWatermarkV1.embed(original, recipientToken)

        val jpeg = ByteArrayOutputStream()
        check(original.compress(Bitmap.CompressFormat.JPEG, 96, jpeg))
        original.recycle()

        val decoded = BitmapFactory.decodeByteArray(jpeg.toByteArray(), 0, jpeg.size())
            ?: error("JPEG fixture decode failed")
        val resized = Bitmap.createScaledBitmap(decoded, 128, 128, true)
        decoded.recycle()
        val crop = Bitmap.createBitmap(resized, 3, 5, 120, 120)
        resized.recycle()
        return crop
    }
}
