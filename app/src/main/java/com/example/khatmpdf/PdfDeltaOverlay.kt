package com.example.khatmpdf

import android.graphics.Color
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Encodes the small RGB difference between a rendered PDF page and its marked
 * version as a transparent PNG overlay. Unchanged pixels remain fully transparent.
 */
internal object PdfDeltaOverlay {
    fun encodeRow(original: IntArray, marked: IntArray, output: IntArray) {
        require(original.size == marked.size && marked.size == output.size) {
            "أبعاد صف البكسلات غير متطابقة"
        }
        for (index in original.indices) {
            output[index] = encodePixel(original[index], marked[index])
        }
    }

    internal fun encodePixel(original: Int, marked: Int): Int {
        if (original == marked) return Color.TRANSPARENT

        val red = Color.red(original)
        val green = Color.green(original)
        val blue = Color.blue(original)
        val targetRed = Color.red(marked)
        val targetGreen = Color.green(marked)
        val targetBlue = Color.blue(marked)

        val alpha = maxOf(
            requiredAlpha(red, targetRed),
            requiredAlpha(green, targetGreen),
            requiredAlpha(blue, targetBlue)
        ).coerceIn(1, 255)

        return Color.argb(
            alpha,
            overlayChannel(red, targetRed, alpha),
            overlayChannel(green, targetGreen, alpha),
            overlayChannel(blue, targetBlue, alpha)
        )
    }

    private fun requiredAlpha(base: Int, target: Int): Int {
        val delta = target - base
        if (delta == 0) return 1
        val available = if (delta > 0) 255 - base else base
        if (available <= 0) return 255
        return ceil(kotlin.math.abs(delta) * 255.0 / available).toInt().coerceIn(1, 255)
    }

    private fun overlayChannel(base: Int, target: Int, alpha: Int): Int =
        (base + (target - base) * 255.0 / alpha)
            .roundToInt()
            .coerceIn(0, 255)
}
