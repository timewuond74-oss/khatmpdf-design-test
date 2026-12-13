package com.example.khatmpdf

import android.graphics.Bitmap

internal object ForensicWatermarkV3 {
    const val DEFAULT_IMAGE_MARGIN_PX = 113

    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)

    fun embed(bitmap: Bitmap, token: Long, marginPx: Int): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        val margin = marginPx.coerceAtLeast(0)
        val regionWidth = bitmap.width - margin * 2
        val regionHeight = bitmap.height - margin * 2
        require(regionWidth >= 64 && regionHeight >= 64) {
            "المساحة الداخلية بعد ترك هامش الحماية أصغر من 64×64 بكسل"
        }

        val cropped = Bitmap.createBitmap(bitmap, margin, margin, regionWidth, regionHeight)
        val region = if (cropped.isMutable) cropped else {
            cropped.copy(Bitmap.Config.ARGB_8888, true)
                ?: throw IllegalStateException("تعذر تجهيز المنطقة الداخلية للزرع")
        }
        if (region !== cropped) cropped.recycle()
        val embeddedBlocks: Int
        try {
            embeddedBlocks = ForensicWatermarkV1.embed(region, token)
            val pixels = IntArray(regionWidth * regionHeight)
            region.getPixels(pixels, 0, regionWidth, 0, 0, regionWidth, regionHeight)
            bitmap.setPixels(pixels, 0, regionWidth, margin, margin, regionWidth, regionHeight)
        } finally {
            region.recycle()
        }

        val auxBlocks = ForensicWatermarkAuxiliary.embed(bitmap, token, margin)
        return embeddedBlocks + auxBlocks
    }

    fun embedPdf(bitmap: Bitmap, token: Long, marginPx: Int): Int {
        return embed(bitmap, token, marginPx)
    }

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 15_000L
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("لا توجد سجلات مستلمين أو أن الصورة غير صالحة")
            return null
        }

        onDiagnostic?.invoke("فحص القناة الأصلية عالية الدقة...")
        val v1Budget = minOf(3_000L, maxDurationMs / 4)
        val v1Result = ForensicWatermarkV1.extract(
            bitmap = bitmap,
            knownTokens = knownTokens,
            preferredScale = preferredScale,
            onProgress = { p -> onProgress?.invoke((p * 0.25).toInt()) },
            maxDurationMs = v1Budget
        )
        if (v1Result != null) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("تم التعرف على العلامة من القناة الأصلية (V1)")
            return Extraction(v1Result.token, v1Result.confidence, v1Result.blocksUsed)
        }

        onDiagnostic?.invoke("فحص القناة المقاومة للقص وضغط منصات التواصل...")
        val remainingMs = (maxDurationMs - v1Budget).coerceAtLeast(8_000L)
        val auxResult = ForensicWatermarkAuxiliary.extract(
            bitmap = bitmap,
            knownTokens = knownTokens,
            onProgress = { p -> onProgress?.invoke(25 + (p * 0.75).toInt()) },
            onDiagnostic = onDiagnostic,
            maxDurationMs = remainingMs
        )
        if (auxResult != null) {
            onProgress?.invoke(100)
            return Extraction(auxResult.token, auxResult.confidence, auxResult.blocksUsed)
        }

        onProgress?.invoke(100)
        return null
    }
}
