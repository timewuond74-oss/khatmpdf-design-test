package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * Single active forensic extraction path.
 * New V1 marks are searched across the full visible raster so both original
 * documents and cropped screenshots use the same decoder and alignment logic.
 */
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
        // marginPx remains part of the call contract because it describes the
        // embedding policy. Extraction must not crop to it: screenshot crops
        // can remove the original page margins.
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
            maxDurationMs = 10_000L
        )
        if (result != null) {
            report(100)
            onDiagnostic?.invoke("اكتمل فحص العلامة الجديدة والتعرف على المستلم")
            return Extraction(result.token, result.confidence, result.blocksUsed)
        }

        if (lastProgress < 100) {
            report(99)
            onDiagnostic?.invoke("توقف البحث قبل الاكتمال؛ النتيجة ليست دليلاً على خلو الملف من العلامة")
        } else {
            report(100)
        }
        return null
    }
}
