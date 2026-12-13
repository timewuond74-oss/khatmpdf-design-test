package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * V3 confines new V1-format marks to a protected inner region.
 * The outer margin is excluded from both embedding and extraction.
 */
internal object ForensicWatermarkV3 {
    // 3 cm at the agreed fixed 96 DPI image standard (rounded to 113 px).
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
        try {
            // New marks deliberately use the previously validated, visually
            // unobtrusive V1 embedding algorithm; V2 remains extraction-only
            // compatibility for files marked by earlier experimental builds.
            val embeddedBlocks = ForensicWatermarkV1.embed(region, token)
            val pixels = IntArray(regionWidth * regionHeight)
            region.getPixels(pixels, 0, regionWidth, 0, 0, regionWidth, regionHeight)
            bitmap.setPixels(pixels, 0, regionWidth, margin, margin, regionWidth, regionHeight)
            return embeddedBlocks
        } finally {
            region.recycle()
        }
    }

    /**
     * PDF embedding uses the same direct V1 DCT operation as images, confined
     * to the agreed inner region. No downsampling or interpolated delta field.
     */
    fun embedPdf(bitmap: Bitmap, token: Long, marginPx: Int): Int {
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
        try {
            // Match the validated V1 image embedding directly at the PDF raster resolution.
            // Do not downsample and interpolate the watermark delta: that can spread
            // the DCT pattern into visible low-amplitude texture behind document text.
            val embeddedBlocks = ForensicWatermarkV1.embed(region, token)
            val pixels = IntArray(regionWidth * regionHeight)
            region.getPixels(pixels, 0, regionWidth, 0, 0, regionWidth, regionHeight)
            bitmap.setPixels(pixels, 0, regionWidth, margin, margin, regionWidth, regionHeight)
            return embeddedBlocks
        } finally {
            region.recycle()
        }
    }

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 10_000L
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("لا توجد سجلات مستلمين أو أن الصورة غير صالحة")
            return null
        }

        // One V1 search path scans the whole visible raster. This deliberately
        // avoids assuming that a screenshot still contains the original page
        // center or the 3 cm outer margin.
        onDiagnostic?.invoke("بدء البحث الموحد بعلامة V1 عبر كامل المساحة المرئية")
        var searchProgress = 0
        val result = ForensicWatermarkV1.extract(
            bitmap = bitmap,
            knownTokens = knownTokens,
            preferredScale = preferredScale,
            onProgress = { percent ->
                searchProgress = percent.coerceIn(searchProgress, 100)
                onProgress?.invoke(searchProgress)
            },
            maxDurationMs = maxDurationMs
        )
        if (result != null) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("تم التعرف على علامة V1 ضمن البحث الموحد")
            return Extraction(result.token, result.confidence, result.blocksUsed)
        }

        if (searchProgress < 100) {
            onProgress?.invoke(99)
            onDiagnostic?.invoke("لم يكتمل البحث الموحد ضمن المهلة المحددة؛ لا يمكن الجزم بخلو الملف من العلامة")
        } else {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("اكتمل البحث الموحد بعلامة V1 عبر كامل المساحة دون تطابق")
        }
        return null
    }
}
