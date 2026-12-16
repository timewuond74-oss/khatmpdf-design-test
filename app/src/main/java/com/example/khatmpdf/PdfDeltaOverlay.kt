package com.example.khatmpdf

import android.graphics.Color

/**
 * Builds a sparse, lossless difference layer for a PDF page.
 *
 * Unchanged pixels remain transparent. Changed pixels are stored as opaque
 * target RGB values so Android/PDF soft-mask premultiplication cannot amplify
 * tiny alpha-rounding errors into halos or color speckles.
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
        return Color.rgb(
            Color.red(marked),
            Color.green(marked),
            Color.blue(marked)
        )
    }
}
