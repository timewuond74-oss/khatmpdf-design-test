package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * Engine A is reserved for original image files and original PDF documents.
 * Screenshot decoding is handled exclusively by PdfScreenshotCarrierB.
 */
internal object ForensicWatermark {
    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)

    fun embed(bitmap: Bitmap, token: Long, marginPx: Int = 0): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        @Suppress("UNUSED_VARIABLE")
        val retiredMargin = marginPx
        return ForensicWatermarkV1.embed(bitmap, token, maxPixelDelta = 2)
    }

    fun embedPdfPage(bitmap: Bitmap, token: Long): Int =
        ForensicWatermarkV1.embed(bitmap, token, maxPixelDelta = 2, tileStride = 128)

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        marginPx: Int = 0,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null
    ): Extraction? {
        @Suppress("UNUSED_VARIABLE")
        val retiredMargin = marginPx
        if (knownTokens.isEmpty() || bitmap.isRecycled) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("A: لا توجد سجلات مستلمين أو أن الصورة غير صالحة")
            return null
        }
        var lastProgress = 0
        val result = ForensicWatermarkV1.extract(
            bitmap = bitmap,
            knownTokens = knownTokens,
            preferredScale = preferredScale,
            onProgress = { value ->
                val next = value.coerceIn(lastProgress, 100)
                lastProgress = next
                onProgress?.invoke(next)
            },
            maxDurationMs = 30_000L
        )
        if (result != null) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("A: اكتمل استخراج علامة الصورة/PDF الأصلية بواسطة V1")
            return Extraction(result.token, result.confidence, result.blocksUsed)
        }
        if (lastProgress < 100) {
            onProgress?.invoke(99)
            onDiagnostic?.invoke("A: لم يكتمل البحث ضمن المهلة؛ لا يمكن اعتبار ذلك دليلاً على خلو الملف من العلامة")
        } else {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("A: اكتمل فحص الأصل دون العثور على علامة مطابقة")
        }
        return null
    }
}
