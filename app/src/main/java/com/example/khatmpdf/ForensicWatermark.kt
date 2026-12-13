package com.example.khatmpdf

import android.graphics.Bitmap

internal object ForensicWatermark {
    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)

    fun embed(bitmap: Bitmap, token: Long, marginPx: Int): Int =
        ForensicWatermarkV3.embed(bitmap, token, marginPx)

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        marginPx: Int,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null
    ): Extraction? {
        @Suppress("UNUSED_VARIABLE")
        val embeddingMargin = marginPx

        var lastProgress = 0
        fun report(value: Int) {
            val next = value.coerceIn(lastProgress, 100)
            if (next > lastProgress) {
                lastProgress = next
                onProgress?.invoke(next)
            }
        }

        val result = ForensicWatermarkV3.extract(
            bitmap = bitmap,
            knownTokens = knownTokens,
            preferredScale = preferredScale,
            onProgress = ::report,
            onDiagnostic = onDiagnostic,
            maxDurationMs = 25_000L
        )
        if (result != null) {
            report(100)
            return Extraction(result.token, result.confidence, result.blocksUsed)
        }

        if (lastProgress < 100) {
            report(99)
        } else {
            report(100)
        }
        return null
    }
}
