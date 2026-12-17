package com.example.khatmpdf.lab

import kotlin.math.ln
import kotlin.math.sqrt

/** Descriptive image-difference metrics; not a perceptual guarantee. */
internal object ForensicLabMetrics {
    data class Quality(
        val meanAbsoluteError: Double,
        val peakSignalToNoiseRatioDb: Double,
        val changedChannelFraction: Double,
        val maximumChannelDelta: Int
    )

    fun compare(reference: ForensicLabImage, candidate: ForensicLabImage): Quality {
        require(reference.width == candidate.width && reference.height == candidate.height) {
            "Images must have identical dimensions for a direct quality comparison"
        }
        val totalChannels = reference.pixels.size * 3L
        var absoluteError = 0L
        var squaredError = 0.0
        var changedChannels = 0L
        var maximumDelta = 0

        for (index in reference.pixels.indices) {
            val a = reference.pixels[index]
            val b = candidate.pixels[index]
            for (shift in intArrayOf(16, 8, 0)) {
                val delta = kotlin.math.abs(((a ushr shift) and 0xff) - ((b ushr shift) and 0xff))
                absoluteError += delta
                squaredError += delta.toDouble() * delta
                if (delta != 0) changedChannels++
                if (delta > maximumDelta) maximumDelta = delta
            }
        }

        val mae = absoluteError.toDouble() / totalChannels
        val mse = squaredError / totalChannels
        val psnr = if (mse == 0.0) Double.POSITIVE_INFINITY
            else 10.0 * ln((255.0 * 255.0) / mse) / ln(10.0)

        return Quality(
            meanAbsoluteError = mae,
            peakSignalToNoiseRatioDb = psnr,
            changedChannelFraction = changedChannels.toDouble() / totalChannels,
            maximumChannelDelta = maximumDelta
        )
    }
}
