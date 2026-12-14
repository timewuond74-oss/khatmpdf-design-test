package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * Screenshot-only carrier B. It is planted into protected PDF pages at export,
 * but decoded only from full or cropped screenshots of those PDF pages.
 */
internal object PdfScreenshotCarrierB {
    data class Extraction(
        val token: Long,
        val confidence: Double,
        val blocksUsed: Int,
        val scale: Float,
        val pageBounds: String
    )
    data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int)

    fun embedPdfPage(bitmap: Bitmap, token: Long): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "PDF page bitmap must be mutable and available" }
        val left = (bitmap.width / 4 / 64) * 64
        val top = (bitmap.height / 4 / 64) * 64
        val right = (bitmap.width * 3 / 4 / 64) * 64
        val bottom = (bitmap.height * 3 / 4 / 64) * 64
        return ScreenshotCarrierV3SmallBlock.embedRegion(bitmap, token, left, top, right, bottom)
    }

    fun extractFromScreenshot(
        screenshot: Bitmap,
        knownTokens: Set<Long>,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 60_000L
    ): Extraction? {
        if (screenshot.isRecycled || knownTokens.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("B: لقطة الشاشة غير صالحة أو لا توجد معرفات مستلم مسجلة")
            return null
        }
        val bounds = detectPageBounds(screenshot)
        val page = if (bounds.left == 0 && bounds.top == 0 &&
            bounds.width == screenshot.width && bounds.height == screenshot.height) screenshot
        else Bitmap.createBitmap(screenshot, bounds.left, bounds.top, bounds.width, bounds.height)
        val ownsPage = page !== screenshot
        val started = System.nanoTime()
        val scales = floatArrayOf(1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f)
        var lastDiagnostic = "لم يتم بدء البحث"
        try {
            onDiagnostic?.invoke(
                "B: مساحة الصفحة " + bounds.width + "×" + bounds.height +
                    " بعد استبعاد المحيط الخارجي (" + bounds.left + "," + bounds.top + ")"
            )
            for ((index, scale) in scales.withIndex()) {
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                val remaining = maxDurationMs - elapsed
                if (remaining <= 0L) {
                    onProgress?.invoke(99)
                    onDiagnostic?.invoke("B: انتهت المهلة قبل تجربة جميع مقاييس إعادة التحجيم")
                    return null
                }
                var scaled: Bitmap? = null
                val candidate = if (scale == 1.0f) page else {
                    val w = (page.width * scale).toInt().coerceAtLeast(1)
                    val h = (page.height * scale).toInt().coerceAtLeast(1)
                    if (w.toLong() * h.toLong() > 12_000_000L) {
                        lastDiagnostic = "B: تم تجاوز حد الذاكرة عند مقياس " + scale
                        onProgress?.invoke(((index + 1) * 90 / scales.size).coerceAtMost(95))
                        continue
                    }
                    scaled = Bitmap.createScaledBitmap(page, w, h, true)
                    scaled!!
                }
                try {
                    onDiagnostic?.invoke("B: فحص لقطة PDF — مقياس الاستعادة " +
                        "%.1f".format(java.util.Locale.US, scale) + "×")
                    val result = ScreenshotCarrierV3SmallBlock.extractScreenshot(
                        bitmap = candidate,
                        knownTokens = knownTokens,
                        onProgress = { value ->
                            onProgress?.invoke((index * 90 + value * 90 / scales.size).coerceIn(0, 99))
                        },
                        onDiagnostic = { detail -> lastDiagnostic = detail; onDiagnostic?.invoke(detail) },
                        maxDurationMs = min(remaining, 15_000L)
                    )
                    if (result != null) {
                        onProgress?.invoke(100)
                        onDiagnostic?.invoke(
                            "B: تم تأكيد المعرف بواسطة Hamming وCRC16 وسجل المستلمين؛ مقياس الاستعادة " +
                                scale + "×، وحدات القراءة " + result.blocksUsed
                        )
                        return Extraction(
                            result.token, result.confidence, result.blocksUsed, scale,
                            bounds.left.toString() + "," + bounds.top + "," +
                                bounds.width + "," + bounds.height
                        )
                    }
                } finally {
                    scaled?.recycle()
                }
            }
            onProgress?.invoke(100)
            onDiagnostic?.invoke("B: اكتمل فحص الصفحة ومقاييس الاستعادة دون تطابق. آخر تشخيص: " + lastDiagnostic)
            return null
        } finally {
            if (ownsPage && !page.isRecycled) page.recycle()
        }
    }

    /**
     * Detect the mostly-light PDF page against dark viewer/letterbox margins.
     * Weak evidence falls back to the full screenshot to avoid cutting content.
     */
    internal fun detectPageBounds(bitmap: Bitmap): Bounds {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32) return Bounds(0, 0, w, h)
        val rowCounts = IntArray(h)
        val colCounts = IntArray(w)
        val rowStep = max(1, w / 800)
        val colStep = max(1, h / 800)
        for (y in 0 until h step rowStep) {
            for (x in 0 until w step colStep) {
                val c = bitmap.getPixel(x, y)
                val luma = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
                if (luma >= 96.0) {
                    rowCounts[y]++
                    colCounts[x]++
                }
            }
        }
        val rowDenominator = ((w + colStep - 1) / colStep).coerceAtLeast(1)
        val colDenominator = ((h + rowStep - 1) / rowStep).coerceAtLeast(1)
        val top = (0 until h).firstOrNull { rowCounts[it].toDouble() / rowDenominator >= 0.20 } ?: 0
        val bottom = (h - 1 downTo 0).firstOrNull { rowCounts[it].toDouble() / rowDenominator >= 0.20 } ?: (h - 1)
        val left = (0 until w).firstOrNull { colCounts[it].toDouble() / colDenominator >= 0.20 } ?: 0
        val right = (w - 1 downTo 0).firstOrNull { colCounts[it].toDouble() / colDenominator >= 0.20 } ?: (w - 1)
        val cw = right - left + 1
        val ch = bottom - top + 1
        val areaRatio = cw.toDouble() * ch / (w.toDouble() * h)
        if (cw < 143 || ch < 143 || areaRatio < 0.25 ||
            (left == 0 && top == 0 && right == w - 1 && bottom == h - 1)) return Bounds(0, 0, w, h)
        return Bounds(left, top, cw, ch)
    }
}
