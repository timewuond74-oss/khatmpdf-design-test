package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Raster PDF adapter for the app's DCT carrier, supporting both full-document
 * inspection and reference-assisted recovery of cropped screenshots.
 */
internal class ForensicPdfProductionEngine(
    private val bitmapEngine: ForensicBitmapProductionEngine
) {
    data class PdfScanSummary(
        val pagesScanned: Int,
        val recipientId: String?,
        val reason: String,
        val diagnostic: String? = null,
        val signalAgreement: Int? = null
    )

    fun protectPdf(
        source: ParcelFileDescriptor,
        outputFile: File,
        recipientId: String,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): Int {
        val renderer = PdfRenderer(source)
        val document = PdfDocument()
        try {
            require(renderer.pageCount > 0) { "ملف PDF لا يحتوي على صفحات" }
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { stream ->
                for (index in 0 until renderer.pageCount) {
                    cancellation.throwIfCancelled()
                    val page = renderer.openPage(index)
                    var sourceBitmap: Bitmap? = null
                    var markedBitmap: Bitmap? = null
                    try {
                        val scale = renderScale(page.width, page.height)
                        val bitmapWidth = (page.width * scale).toInt().coerceAtLeast(8)
                        val bitmapHeight = (page.height * scale).toInt().coerceAtLeast(8)
                        sourceBitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                        sourceBitmap!!.eraseColor(android.graphics.Color.WHITE)
                        page.render(sourceBitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        onProgress(ForensicProgress(
                            ForensicScanStage.LOCAL_EVIDENCE_ANALYSIS,
                            (index * 100 / renderer.pageCount).coerceAtMost(94),
                            detail = "زرع معرف المستلم في الصفحة ${index + 1} من ${renderer.pageCount}"
                        ))
                        markedBitmap = bitmapEngine.embedImage(sourceBitmap!!, recipientId, cancellation) { p ->
                            val overallPercent = ((index + p.percent / 100.0) * 100 / renderer.pageCount).toInt()
                            onProgress(ForensicProgress(p.stage, overallPercent.coerceAtMost(99), detail = "الصفحة ${index + 1}: ${p.detail ?: p.stage.name}"))
                        }
                        val pageInfo = PdfDocument.PageInfo.Builder(page.width, page.height, index + 1).create()
                        val outputPage = document.startPage(pageInfo)
                        outputPage.canvas.drawBitmap(markedBitmap!!, null, Rect(0, 0, page.width, page.height), null)
                        document.finishPage(outputPage)
                    } finally {
                        markedBitmap?.recycle()
                        sourceBitmap?.recycle()
                        page.close()
                    }
                }
                cancellation.throwIfCancelled()
                document.writeTo(stream)
            }
            onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "اكتمل إنشاء PDF المحمي"))
            return renderer.pageCount
        } finally {
            document.close()
            renderer.close()
        }
    }

    fun inspectPdf(
        source: ParcelFileDescriptor,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): PdfScanSummary {
        val renderer = PdfRenderer(source)
        try {
            require(renderer.pageCount > 0) { "ملف PDF لا يحتوي على صفحات" }
            var pagesScanned = 0
            var bestAgreement: Int? = null
            val matches = linkedSetOf<String>()
            val diagnostics = mutableListOf<String>()
            for (index in 0 until renderer.pageCount) {
                cancellation.throwIfCancelled()
                val page = renderer.openPage(index)
                var bitmap: Bitmap? = null
                try {
                    val scale = renderScale(page.width, page.height)
                    bitmap = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(8),
                        (page.height * scale).toInt().coerceAtLeast(8),
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap!!.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val result = bitmapEngine.inspectImage(bitmap!!, cancellation) { p ->
                        val percent = ((index + p.percent / 100.0) * 100 / renderer.pageCount).toInt().coerceIn(0, 99)
                        onProgress(ForensicProgress(p.stage, percent, detail = "فحص الصفحة ${index + 1}/${renderer.pageCount}: ${p.detail ?: p.stage.name}"))
                    }
                    pagesScanned++
                    result.recipientId?.let { matches.add(it) }
                    result.signalAgreement?.let { bestAgreement = maxOf(it, bestAgreement ?: 0) }
                    if (result.status != ForensicScanStatus.MATCH) diagnostics.add("صفحة ${index + 1}: ${result.reason ?: result.status.name}")
                } finally {
                    bitmap?.recycle()
                    page.close()
                }
            }
            onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "اكتمل فحص جميع الصفحات"))
            val summary = when {
                matches.size == 1 -> PdfScanSummary(pagesScanned, matches.first(), "تم العثور على معرف موثق في صفحات PDF.", diagnostics.take(3).joinToString("؛ ").ifBlank { null })
                matches.size > 1 -> PdfScanSummary(pagesScanned, null, "عُثر على أكثر من معرف داخل المستند؛ لم يتم اختيار مستلم واحد.", matches.joinToString("، "))
                else -> PdfScanSummary(pagesScanned, null, "لم تنتج أي صفحة حمولة تجتاز التحقق FEC وCRC.", diagnostics.take(3).joinToString("؛ ").ifBlank { "لم يظهر دليل صالح في الصفحات المفحوصة" })
            }
            return summary.copy(signalAgreement = bestAgreement)
        } finally {
            renderer.close()
        }
    }

    /**
     * Compares a cropped screenshot against every page of the reference protected PDF
     * to align scale & crop coordinates and recover the embedded recipient ID.
     */
    fun recoverScreenshotAgainstPdf(
        screenshot: Bitmap,
        referencePdf: ParcelFileDescriptor,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): ForensicScanResult {
        val renderer = PdfRenderer(referencePdf)
        try {
            require(renderer.pageCount > 0) { "ملف PDF المرجعي لا يحتوي على صفحات" }
            return recoverAgainstPages(screenshot, renderer.pageCount, cancellation, onProgress) {
                renderPage(renderer, it)
            }
        } finally {
            renderer.close()
        }
    }

    /** معرفات المستلمين المسجلين مع أسمائهم، لترجيح المصدر عند تلف البصمة. */
    var registeredRecipients: Map<String, String> = emptyMap()

    /** المرجع صورة محمية: تُمرَّر بأبعادها الكاملة دون تصغير. */
    fun recoverScreenshotAgainstImage(
        screenshot: Bitmap,
        reference: Bitmap,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): ForensicScanResult {
        val page = ForensicLuma.from(with(bitmapEngine) { reference.toForensicRaster() })
        return recoverAgainstPages(screenshot, 1, cancellation, onProgress) { page }
    }

    private fun recoverAgainstPages(
        screenshot: Bitmap,
        pageCount: Int,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit,
        loadPage: (Int) -> ForensicLuma
    ): ForensicScanResult {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000L
        var shot = ForensicLuma.from(with(bitmapEngine) { screenshot.toForensicRaster() })
        val widths = linkedSetOf<Int>()
        val alignments = mutableListOf<Pair<Int, ForensicAlignment>>()

        fun matched(index: Int, found: ForensicDctSynchronizationResult) = ForensicScanResult(
            status = ForensicScanStatus.MATCH,
            recipientId = found.verifiedRecipient.recipientId,
            signalAgreement = ForensicErrorCorrection.agreementPercent(found.extraction.codedBitEvidence, ForensicRecipientIdCodec.encode(found.verifiedRecipient.recipientId)),
            reason = "تم العثور على المعرف بمطابقة اللقطة مع الصفحة ${index + 1}.",
            progressPercent = 100,
            elapsedMillis = elapsed(),
            finalStage = ForensicScanStage.FINALIZING,
            evidence = ForensicEvidenceSummary(
                candidateRegionCount = found.extraction.blocksUsed,
                usableRegionCount = found.extraction.blocksUsed,
                crcVerified = true,
                diagnostic = "مقياس=${"%.3f".format(found.geometry.scaleFactor)}"
            )
        )

        for (index in 0 until pageCount) {
            cancellation.throwIfCancelled()
            onProgress(ForensicProgress(
                ForensicScanStage.LOCALIZATION,
                5 + index * 60 / pageCount,
                detail = "تحديد موقع اللقطة في الصفحة ${index + 1} من $pageCount"
            ))
            val page = loadPage(index)
            if (index == 0 && shot.width > page.width * 1.6f) {
                val width = (page.width * 1.2f).toInt()
                shot = shot.resize(width, (shot.height.toFloat() * width / shot.width).toInt())
            }
            widths.add(page.width)
            val alignment = ForensicReferenceRegistration.align(shot, page, cancellation) ?: continue
            alignments.add(index to alignment)
            if (alignment.score >= ForensicReferenceRegistration.CONFIDENT_SCORE) {
                ForensicReferenceRegistration.extract(shot, page, alignment, cancellation)
                    ?.let { return matched(index, it) }
            }
        }

        // الصور الممسوحة ضوئياً: ميل ومنظور وانحناء يحتاج إلى تقويم
        val likely = alignments.sortedByDescending { it.second.score }.take(3).map { it.first }
        var suggestion: Pair<ForensicRegistryMatcher.Suggestion, Int>? = null
        likely.forEachIndexed { order, index ->
            cancellation.throwIfCancelled()
            onProgress(ForensicProgress(
                ForensicScanStage.GEOMETRIC_SYNCHRONIZATION,
                65 + order * 30 / likely.size,
                detail = "تقويم الميل والمنظور للصفحة ${index + 1}"
            ))
            ForensicScanRectifier.extract(shot, loadPage(index), cancellation) { evidence ->
                val found = ForensicRegistryMatcher.match(evidence, registeredRecipients.keys)
                if (found != null && found.z > (suggestion?.first?.z ?: 0.0)) suggestion = found to index
            }?.let { return matched(index, it) }
        }

        suggestion?.let { (found, index) ->
            return ForensicScanResult(
                status = ForensicScanStatus.INSUFFICIENT_EVIDENCE,
                reason = "البصمة تالفة جزئياً ولم تجتز التحقق.",
                suggestedRecipientId = found.recipientId,
                signalAgreement = found.copiesPercent,
                progressPercent = 100,
                elapsedMillis = elapsed(),
                finalStage = ForensicScanStage.FINALIZING
            )
        }

        val best = alignments.maxByOrNull { it.second.score }
        if (best != null && best.second.score >= ForensicReferenceRegistration.CONFIDENT_SCORE) {
            // الموقع معروف بدقة، فلا فائدة من مسح المقاييس
            return ForensicScanResult(
                status = ForensicScanStatus.INSUFFICIENT_EVIDENCE,
                reason = "طابقت اللقطة الصفحة ${best.first + 1}، لكن البصمة ضعيفة جداً ولا يمكن التحقق منها (تصغير أو ضغط شديد، أو جزء صغير من الصفحة، أو مسح بوضع الأبيض والأسود؛ استخدم المسح الملون أو الرمادي).",
                progressPercent = 100,
                elapsedMillis = elapsed(),
                finalStage = ForensicScanStage.FINALIZING
            )
        }

        // تعذر تحديد الموقع: تجربة سريعة للمقاييس الأرجح فقط
        val fallback = bitmapEngine.recoverScreenshot(
            screenshot = screenshot,
            cancellation = cancellation,
            referenceWidths = widths.toIntArray(),
            exhaustive = false,
            onProgress = onProgress
        )
        return if (fallback.status == ForensicScanStatus.INSUFFICIENT_EVIDENCE) {
            fallback.copy(reason = "تعذر تحديد موقع اللقطة في الملف المرجعي المرفق. تأكد أنه الملف الصحيح وأن اللقطة غير مقلوبة أو مائلة وتحتوي جزءاً أكبر من الصفحة.")
        } else fallback
    }

    private fun renderPage(renderer: PdfRenderer, index: Int): ForensicLuma {
        val page = renderer.openPage(index)
        var bitmap: Bitmap? = null
        try {
            val scale = renderScale(page.width, page.height)
            val rendered = Bitmap.createBitmap(
                (page.width * scale).toInt().coerceAtLeast(8),
                (page.height * scale).toInt().coerceAtLeast(8),
                Bitmap.Config.ARGB_8888
            )
            bitmap = rendered
            rendered.eraseColor(android.graphics.Color.WHITE)
            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return ForensicLuma.from(with(bitmapEngine) { rendered.toForensicRaster() })
        } finally {
            bitmap?.recycle()
            page.close()
        }
    }

    private fun renderScale(width: Int, height: Int): Double {
        val heapBytes = Runtime.getRuntime().maxMemory().toDouble()
        val pixelBudget = (heapBytes * 0.16 / 4.0).coerceAtLeast(1.0)
        val memoryScale = sqrt(pixelBudget / (width.toDouble() * height.toDouble()))
        val dimensionScale = 3600.0 / maxOf(width, height).toDouble()
        return min(2.25, min(memoryScale, dimensionScale)).coerceAtLeast(1.0)
    }
}
