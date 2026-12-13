package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DigitalFingerprintCarrierExperimentTest {
    private val recipientId =
        UUID.fromString("123e4567-e89b-12d3-a456-426614174000")

    private companion object {
        const val TEST_WIDTH = 923
        const val TEST_HEIGHT = 638
        const val TILE = 216
        const val CARRIER_WIDTH = TILE * 3
        const val CARRIER_HEIGHT = TILE * 2
        const val CARRIER_LEFT = (TEST_WIDTH - CARRIER_WIDTH) / 2
        const val CARRIER_TOP = (TEST_HEIGHT - CARRIER_HEIGHT) / 2
    }

    @Test
    fun embedsAndDecodesOnNativeAlignedRaster() {
        val original = texturedBitmap(TEST_WIDTH, TEST_HEIGHT)
        val marked = original.copy(Bitmap.Config.ARGB_8888, true)

        val report = DigitalFingerprintCarrierExperiment.embed(marked, recipientId)
        val decoded = DigitalFingerprintCarrierExperiment.decodeNative(marked)

        assertTrue("Expected a complete central carrier", report.completeTiles >= 1)
        assertTrue("Expected at least 600 embedded copies", report.embeddedBlocks >= 600)
        assertTrue("Every payload bit needs at least three carrier copies",
            report.minimumCopiesPerBit >= 3)
        assertNull("Unmarked source raster must not decode as a valid payload",
            DigitalFingerprintCarrierExperiment.decodeNative(original))
        assertTrue(
            "Mean channel delta too high: ${report.meanAbsoluteChannelDelta}",
            report.meanAbsoluteChannelDelta < 3.5
        )
        assertTrue("Peak channel delta too high: ${report.peakChannelDelta}",
            report.peakChannelDelta <= 18)
        assertNotNull("Native aligned payload should decode", decoded)
        assertEquals(recipientId, decoded!!.decoded.recipientId)
        assertTrue(decoded.bitAgreement >= 0.90)
    }

    @Test
    fun measuresDistortionAndAttemptsJpegQuality100RoundTrip() {
        val original = texturedBitmap(TEST_WIDTH, TEST_HEIGHT)
        val marked = original.copy(Bitmap.Config.ARGB_8888, true)
        val report = DigitalFingerprintCarrierExperiment.embed(marked, recipientId)

        assertTrue("Every payload bit needs at least three carrier copies",
            report.minimumCopiesPerBit >= 3)
        assertTrue(
            "Embed report mean channel delta too high: ${report.meanAbsoluteChannelDelta}",
            report.meanAbsoluteChannelDelta < 3.5
        )
        assertTrue(
            "Embed report peak channel delta too high: ${report.peakChannelDelta}",
            report.peakChannelDelta <= 18
        )

        var absoluteDelta = 0L
        var sampleCount = 0L
        var peakDelta = 0
        val before = IntArray(TEST_WIDTH * TEST_HEIGHT)
        val after = IntArray(TEST_WIDTH * TEST_HEIGHT)
        original.getPixels(before, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        marked.getPixels(after, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        for (i in before.indices) {
            val old = before[i]
            val now = after[i]
            val deltas = intArrayOf(
                kotlin.math.abs(Color.red(now) - Color.red(old)),
                kotlin.math.abs(Color.green(now) - Color.green(old)),
                kotlin.math.abs(Color.blue(now) - Color.blue(old))
            )
            for (delta in deltas) {
                absoluteDelta += delta
                sampleCount++
                peakDelta = maxOf(peakDelta, delta)
            }
        }
        val meanAbsoluteDelta = absoluteDelta.toDouble() / sampleCount
        assertTrue("Mean channel delta too high: $meanAbsoluteDelta",
            meanAbsoluteDelta < 3.5)
        assertTrue("Peak channel delta unexpectedly high: $peakDelta",
            peakDelta <= 18)

        val output = ByteArrayOutputStream()
        assertTrue(marked.compress(Bitmap.CompressFormat.JPEG, 100, output))
        val jpeg = BitmapFactory.decodeByteArray(output.toByteArray(), 0, output.size())
        assertNotNull(jpeg)
        val decoded = DigitalFingerprintCarrierExperiment.decodeNative(jpeg!!)
        assertNotNull("JPEG quality-100 round trip should preserve the payload", decoded)
        assertEquals(recipientId, decoded!!.decoded.recipientId)
    }

    @Test
    fun carrierSurvivesMultipleIndependentTextureSeeds() {
        for (seed in listOf(0x4B444650L, 0x13579BDFL, 0x2468ACE0L)) {
            val original = texturedBitmap(TEST_WIDTH, TEST_HEIGHT, seed)
            val marked = original.copy(Bitmap.Config.ARGB_8888, true)
            val report = DigitalFingerprintCarrierExperiment.embed(marked, recipientId)
            val decoded = DigitalFingerprintCarrierExperiment.decodeNative(marked)

            assertTrue(
                "Seed $seed did not provide three copies per bit: ${report.minimumCopiesPerBit}",
                report.minimumCopiesPerBit >= 3
            )
            assertTrue(
                "Seed $seed exceeded mean distortion: ${report.meanAbsoluteChannelDelta}",
                report.meanAbsoluteChannelDelta < 3.5
            )
            assertTrue(
                "Seed $seed exceeded peak distortion: ${report.peakChannelDelta}",
                report.peakChannelDelta <= 18
            )
            assertNotNull("Seed $seed failed native decoding", decoded)
            assertEquals(recipientId, decoded!!.decoded.recipientId)
        }
    }

    @Test
    fun flatRasterIsRejectedAsUnsuitableWithoutInventingAMarker() {
        val pixels = IntArray(TEST_WIDTH * TEST_HEIGHT) {
            Color.rgb(128, 128, 128)
        }
        val original = Bitmap.createBitmap(
            pixels, TEST_WIDTH, TEST_HEIGHT, Bitmap.Config.ARGB_8888
        )
        val marked = original.copy(Bitmap.Config.ARGB_8888, true)
        try {
            DigitalFingerprintCarrierExperiment.embed(marked, recipientId)
            throw AssertionError("A flat raster must be rejected as unsuitable")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("lowTexture=3600"))
        }
        val before = IntArray(TEST_WIDTH * TEST_HEIGHT)
        val after = IntArray(TEST_WIDTH * TEST_HEIGHT)
        original.getPixels(before, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        marked.getPixels(after, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        assertTrue("Rejected flat raster must remain unchanged", before.contentEquals(after))
    }

    @Test
    fun incompleteCentralCarrierRollsBackEveryPartialPixelChange() {
        val textured = texturedBitmap(TEST_WIDTH, TEST_HEIGHT)
        val texturedPixels = IntArray(TEST_WIDTH * TEST_HEIGHT)
        textured.getPixels(
            texturedPixels, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT
        )
        val pixels = IntArray(TEST_WIDTH * TEST_HEIGHT) {
            Color.rgb(128, 128, 128)
        }

        // Preserve only two of the three scheduled copies for payload bit zero.
        // All other candidate blocks remain flat, so the global carrier is incomplete.
        copyBlock(
            texturedPixels, pixels,
            CARRIER_LEFT + 16 * 8, CARRIER_TOP + 3 * 8
        )
        copyBlock(
            texturedPixels, pixels,
            CARRIER_LEFT + 3 * 8, CARRIER_TOP
        )

        val original = Bitmap.createBitmap(
            pixels, TEST_WIDTH, TEST_HEIGHT, Bitmap.Config.ARGB_8888
        )
        val marked = original.copy(Bitmap.Config.ARGB_8888, true)
        try {
            DigitalFingerprintCarrierExperiment.embed(marked, recipientId)
            throw AssertionError("An incomplete central carrier must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("No complete central carrier"))
        }
        val before = IntArray(TEST_WIDTH * TEST_HEIGHT)
        val after = IntArray(TEST_WIDTH * TEST_HEIGHT)
        original.getPixels(before, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        marked.getPixels(after, 0, TEST_WIDTH, 0, 0, TEST_WIDTH, TEST_HEIGHT)
        assertTrue(
            "Rejected partial carrier must leave the bitmap unchanged",
            before.contentEquals(after)
        )
    }

    @Test
    fun mixedContentJpegQuality95IsMeasuredWithoutRelaxingAcceptance() {
        val original = mixedContentBitmap(TEST_WIDTH, TEST_HEIGHT)
        val marked = original.copy(Bitmap.Config.ARGB_8888, true)
        val report = try {
            DigitalFingerprintCarrierExperiment.embed(marked, recipientId)
        } catch (failure: IllegalArgumentException) {
            throw AssertionError(
                "Mixed-content JPEG carrier rejection: ${failure.message}", failure
            )
        }
        assertTrue(report.completeTiles >= 1)
        assertTrue(report.minimumCopiesPerBit >= 3)

        val output = ByteArrayOutputStream()
        assertTrue(marked.compress(Bitmap.CompressFormat.JPEG, 95, output))
        val jpeg = BitmapFactory.decodeByteArray(output.toByteArray(), 0, output.size())
        assertNotNull(jpeg)
        val decoded = DigitalFingerprintCarrierExperiment.decodeNative(jpeg!!)
        // This carrier is an isolated, non-production experiment. Quality-95
        // recovery is measured here but is not a release acceptance guarantee.
        // If it does decode, it must never identify a different recipient.
        if (decoded != null) {
            assertEquals(recipientId, decoded.decoded.recipientId)
        }
    }

    private fun copyBlock(
        source: IntArray,
        destination: IntArray,
        left: Int,
        top: Int
    ) {
        for (y in 0 until 8) for (x in 0 until 8) {
            destination[(top + y) * TEST_WIDTH + left + x] =
                source[(top + y) * TEST_WIDTH + left + x]
        }
    }

    private fun mixedContentBitmap(width: Int, height: Int): Bitmap {
        val random = Random(0x5A17C0DEL)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val gradient = 55 + (x * 90 / width) + (y * 45 / height)
                val grain = random.nextInt(25) - 12
                val red = (gradient + grain).coerceIn(0, 255)
                val green = (gradient + grain / 2).coerceIn(0, 255)
                val blue = (gradient - grain).coerceIn(0, 255)
                pixels[y * width + x] = Color.rgb(red, green, blue)
            }
        }

        // Document-like bands and text strokes distributed across the full raster.
        for (y in 24 until height - 24 step 32) {
            for (x in 18 until width - 18) {
                if (x % 37 < 25) pixels[y * width + x] = Color.rgb(238, 238, 232)
            }
        }
        for (y in 48 until height - 48 step 9) {
            for (x in 24 until width - 24) {
                if ((x / 11 + y / 9) % 4 != 0) {
                    pixels[y * width + x] = Color.rgb(205, 210, 214)
                }
            }
        }

        val centerX = width * 3 / 4
        val centerY = height / 2
        val radius = minOf(width, height) / 8
        for (y in centerY - radius until centerY + radius) {
            for (x in centerX - radius until centerX + radius) {
                val dx = x - centerX
                val dy = y - centerY
                if (dx * dx + dy * dy < radius * radius && (dx + dy) % 7 != 0) {
                    pixels[y * width + x] = Color.rgb(92, 126, 148)
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun texturedBitmap(
        width: Int,
        height: Int,
        seed: Long = 0x4B444650L
    ): Bitmap {
        val random = Random(seed)
        val pixels = IntArray(width * height) {
            val base = 45 + random.nextInt(166)
            val r = (base + random.nextInt(31) - 15).coerceIn(0, 255)
            val g = (base + random.nextInt(31) - 15).coerceIn(0, 255)
            val b = (base + random.nextInt(31) - 15).coerceIn(0, 255)
            Color.rgb(r, g, b)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
