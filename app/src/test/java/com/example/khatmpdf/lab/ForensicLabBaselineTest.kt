package com.example.khatmpdf.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForensicLabBaselineTest {
    @Test
    fun deterministicFixtureIsReproducible() {
        val first = ForensicLabImage.deterministic(320, 240, seed = 19)
        val second = ForensicLabImage.deterministic(320, 240, seed = 19)

        assertEquals(first.width, second.width)
        assertEquals(first.height, second.height)
        assertTrue(first.pixels.contentEquals(second.pixels))
    }

    @Test
    fun cropRetainsOnlyRequestedRectangle() {
        val source = ForensicLabImage.deterministic(320, 240)
        val crop = source.crop(left = 40, top = 30, cropWidth = 180, cropHeight = 140)

        assertEquals(180, crop.width)
        assertEquals(140, crop.height)
        assertEquals(source[40, 30], crop[0, 0])
        assertEquals(source[219, 169], crop[179, 139])
    }

    @Test
    fun resizeProducesRequestedDimensionsAndDeterministicPixels() {
        val source = ForensicLabImage.deterministic(320, 240)
        val first = source.resizeNearest(480, 360)
        val second = source.resizeNearest(480, 360)

        assertEquals(480, first.width)
        assertEquals(360, first.height)
        assertTrue(first.pixels.contentEquals(second.pixels))
    }

    @Test
    fun lossyApproximationProducesComparableImage() {
        val source = ForensicLabImage.deterministic(320, 240)
        val transformed = source.lossyQuantizationApproximation(quality = 0.75f)
        val quality = ForensicLabMetrics.compare(source, transformed)

        assertEquals(source.width, transformed.width)
        assertEquals(source.height, transformed.height)
        assertTrue(quality.meanAbsoluteError > 0.0)
        assertTrue(quality.maximumChannelDelta in 0..255)
        assertTrue(quality.changedChannelFraction in 0.0..1.0)
    }

    @Test
    fun identicalImagesHaveZeroErrorAndInfinitePsnr() {
        val source = ForensicLabImage.deterministic(64, 48)
        val quality = ForensicLabMetrics.compare(source, source)

        assertEquals(0.0, quality.meanAbsoluteError, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, quality.peakSignalToNoiseRatioDb, 0.0)
        assertEquals(0.0, quality.changedChannelFraction, 0.0)
        assertEquals(0, quality.maximumChannelDelta)
    }
}
