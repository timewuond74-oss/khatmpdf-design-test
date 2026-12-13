package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * Compatibility facade retained for internal legacy references.
 * The 113px/3cm inner-margin design is retired; active flows use Engine A.
 */
@Deprecated("Use ForensicWatermark (Engine A) or PdfScreenshotCarrierB (Engine B)")
internal object ForensicWatermarkV3 {
    const val DEFAULT_IMAGE_MARGIN_PX = 0
    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)

    fun embed(bitmap: Bitmap, token: Long, marginPx: Int = 0): Int =
        ForensicWatermark.embed(bitmap, token, 0)

    fun embedPdf(bitmap: Bitmap, token: Long, marginPx: Int = 0): Int =
        ForensicWatermark.embedPdfPage(bitmap, token)

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 30_000L
    ): Extraction? {
        val result = ForensicWatermarkV1.extract(bitmap, knownTokens, preferredScale, onProgress, maxDurationMs)
            ?: return null
        onDiagnostic?.invoke("A: تم استخراج علامة الأصل بواسطة V1")
        return Extraction(result.token, result.confidence, result.blocksUsed)
    }
}
