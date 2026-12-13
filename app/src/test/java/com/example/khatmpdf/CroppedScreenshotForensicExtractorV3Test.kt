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
class CroppedScreenshotForensicExtractorV3Test {
    private val recipientToken = 0x0005A31CL
    private val unrelatedToken = 0x0002B47DL

    @Test
    fun recoversRegisteredTokenFromJpegDownscaledOffsetCrop() {
        val crop = makeScreenshotCrop(marked = true)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(recipientToken, unrelatedToken, 0x0007C21AL),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertEquals(recipientToken, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun rejectsUnmarkedTexturedCrop() {
        val crop = makeScreenshotCrop(marked = false)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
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
    fun selectsExactCrcValidatedRecipientWhenRegistryHasSeveralEntries() {
        val crop = makeScreenshotCrop(marked = true)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(unrelatedToken, 0x0007C21AL, recipientToken),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertEquals(recipientToken, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun doesNotMisattributeKnownCarrierToDifferentRegisteredRecipient() {
        val actualToken = 585307L
        val falseRecipientToken = 0x1B919L
        val crop = makeScreenshotCrop(marked = true, token = actualToken)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(actualToken, falseRecipientToken),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertEquals(actualToken, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun rejectsUnverifiedSoftRecipientFromJpegUpscaledCropAtScale25() {
        val token = 585307L
        val crop = makeUpscaledScreenshotCrop(token, 2.5, 7, 11)
        try {
            var diagnostic = "لم يصل أي تشخيص"
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(token, 0x1B919L, unrelatedToken),
                preferredScale = 2.5,
                maxDurationMs = 0L,
                onDiagnostic = { diagnostic = it },
                scaleCandidates = listOf(2.5)
            )
            assertNull(
                "A soft-only match must not assign a recipient without a valid Hamming+CRC16 payload. " +
                    "$diagnostic; result=$result",
                result
            )
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun recoversExactTokenFromJpegUpscaledCropAtScale30() {
        val token = 585307L
        val crop = makeUpscaledScreenshotCrop(token, 3.0, 9, 15)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(token, 0x1B919L, unrelatedToken),
                preferredScale = 3.0,
                maxDurationMs = 0L,
                scaleCandidates = listOf(3.0)
            )
            assertEquals(token, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun rejectsWrongRegisteredRecipientForObservedFullScreenshotToken705915() {
        val actualToken = 705915L
        val wrongToken = 0x4568L
        val crop = makeScreenshotCrop(marked = true, token = actualToken)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(wrongToken),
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
    fun selectsExactRegisteredToken705915OverWrongToken4568() {
        val actualToken = 705915L
        val wrongToken = 0x4568L
        val crop = makeScreenshotCrop(marked = true, token = actualToken)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(wrongToken, actualToken),
                preferredScale = 0.5,
                maxDurationMs = 0L,
                scaleCandidates = listOf(0.5)
            )
            assertEquals(actualToken, result?.token)
        } finally {
            crop.recycle()
        }
    }

    @Test
    fun rejectsFalseRecipientWhenOnlyThatWrongIdIsRegistered() {
        val actualToken = 585307L
        val falseRecipientToken = 0x1B919L
        val crop = makeScreenshotCrop(marked = true, token = actualToken)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
                bitmap = crop,
                knownTokens = setOf(falseRecipientToken),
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
    fun rejectsMarkedCropWhenRecipientIsNotRegistered() {
        val crop = makeScreenshotCrop(marked = true)
        try {
            val result = CroppedScreenshotForensicExtractorV3.extract(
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

    private fun makeUpscaledScreenshotCrop(token: Long, scale: Double, offsetX: Int, offsetY: Int): Bitmap {
        val original = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val random = Random(0x218L)
        for (y in 0 until original.height) {
            for (x in 0 until original.width) {
                val value = 40 + random.nextInt(176)
                original.setPixel(x, y, android.graphics.Color.rgb(value, value, value))
            }
        }
        ForensicWatermarkV1.embed(original, token)
        val scaledWidth = (original.width * scale).toInt()
        val scaledHeight = (original.height * scale).toInt()
        val scaled = Bitmap.createScaledBitmap(original, scaledWidth, scaledHeight, true)
        original.recycle()
        val jpeg = ByteArrayOutputStream()
        check(scaled.compress(Bitmap.CompressFormat.JPEG, 96, jpeg))
        scaled.recycle()
        val decoded = BitmapFactory.decodeByteArray(jpeg.toByteArray(), 0, jpeg.size())
            ?: error("Upscaled JPEG fixture decode failed")
        val cropSize = (96 * scale).toInt()
        val crop = Bitmap.createBitmap(decoded, offsetX, offsetY, cropSize, cropSize)
        decoded.recycle()
        return crop
    }

    private fun makeScreenshotCrop(marked: Boolean, token: Long = recipientToken): Bitmap {
        val original = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val random = Random(0x218L)
        for (y in 0 until original.height) {
            for (x in 0 until original.width) {
                val value = 40 + random.nextInt(176)
                original.setPixel(x, y, android.graphics.Color.rgb(value, value, value))
            }
        }
        if (marked) ForensicWatermarkV1.embed(original, token)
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
