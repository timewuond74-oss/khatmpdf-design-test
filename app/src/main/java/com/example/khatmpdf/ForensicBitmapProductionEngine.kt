package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * App-runtime adapter for the DCT carrier with multi-scale screenshot recovery
 * and reference-assisted crop comparison.
 */
internal class ForensicBitmapProductionEngine {
    companion object { private const val EMBEDDING_STRENGTH = 24.0 }

    // آخر لقطة فشل معها البحث الأعمى؛ نتيجته لا تعتمد على الصفحة المرجعية فلا داعي لتكراره
    private var blindSearchFailedFor: java.lang.ref.WeakReference<Bitmap>? = null

    fun embedImage(source: Bitmap, recipientId: String, cancellation: ForensicCancellationToken, onProgress: (ForensicProgress) -> Unit = {}): Bitmap {
        onProgress(ForensicProgress(ForensicScanStage.PREPARING_INPUT, 5, detail = "تهيئة الصورة"))
        cancellation.throwIfCancelled()
        val raster = source.toForensicRaster()
        onProgress(ForensicProgress(ForensicScanStage.LOCAL_EVIDENCE_ANALYSIS, 15, detail = "زرع البصمة داخل كتل DCT"))
        val marked = ForensicDctCarrierCore.embedSpreadSpectrum(raster, recipientId, EMBEDDING_STRENGTH, cancellation)
        cancellation.throwIfCancelled()
        onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 95, detail = "إعادة تكوين الصورة"))
        val output = Bitmap.createBitmap(marked.width, marked.height, Bitmap.Config.ARGB_8888)
        output.setPixels(marked.pixels, 0, marked.width, 0, 0, marked.width, marked.height)
        onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "اكتمل الزرع"))
        return output
    }

    fun inspectImage(source: Bitmap, cancellation: ForensicCancellationToken, onProgress: (ForensicProgress) -> Unit = {}): ForensicScanResult {
        val started = System.nanoTime()
        return try {
            onProgress(ForensicProgress(ForensicScanStage.PREPARING_INPUT, 5, detail = "قراءة الصورة"))
            cancellation.throwIfCancelled()
            val raster = source.toForensicRaster()
            onProgress(ForensicProgress(ForensicScanStage.LOCAL_EVIDENCE_ANALYSIS, 35, detail = "فحص قناة Spread Spectrum"))
            val extracted = ForensicDctCarrierCore.extractSpreadSpectrum(raster, cancellation)
            val decoded = extracted.decodeVerifiedPayload()
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = if (decoded == null) "لم يُعثر على معرف صالح" else "تم استخراج المعرف"))
            if (decoded != null) ForensicScanResult(
                status = ForensicScanStatus.MATCH, recipientId = decoded.recipientId,
                reason = "تم التحقق من المعرف عبر Spread Spectrum", progressPercent = 100,
                elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                evidence = ForensicEvidenceSummary(candidateRegionCount = extracted.blocksUsed, usableRegionCount = extracted.blocksUsed, crcVerified = true, diagnostic = "Spread Spectrum؛ ${extracted.blocksUsed} كتلة")
            ) else ForensicScanResult(
                status = ForensicScanStatus.NO_MATCH,
                reason = "لم ينتج فحص Spread Spectrum حمولة تجتاز FEC وCRC.",
                progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                evidence = ForensicEvidenceSummary(candidateRegionCount = extracted.blocksUsed, usableRegionCount = extracted.blocksUsed, crcVerified = false, diagnostic = "لا يوجد تطابق موثق")
            )
        } catch (cancelled: ForensicOperationCancelledException) {
            ForensicScanResult(status = ForensicScanStatus.CANCELLED, reason = "أُلغيت العملية", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: OutOfMemoryError) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = "الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: Exception) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = error.localizedMessage ?: "تعذر فحص الصورة", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        }
    }

    fun recoverScreenshot(
        screenshot: Bitmap,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {},
        referencePage: Bitmap? = null
    ): ForensicScanResult {
        val started = System.nanoTime()
        return try {
            onProgress(ForensicProgress(ForensicScanStage.PREPARING_INPUT, 5, detail = "تهيئة لقطة الشاشة"))
            cancellation.throwIfCancelled()
            val raster = screenshot.toForensicRaster()

            var synchronized: ForensicDctSynchronizationResult? = null
            var usedReference = false
            if (referencePage != null) {
                onProgress(ForensicProgress(ForensicScanStage.GEOMETRIC_SYNCHRONIZATION, 25, detail = "مطابقة اللقطة مع الصفحة المرجعية وتحديد موقع القص"))
                val refRaster = referencePage.toForensicRaster()
                synchronized = ForensicDctGeometrySynchronizer.synchronizeWithReference(raster, refRaster, cancellation)
                usedReference = synchronized != null
            }

            if (synchronized == null && blindSearchFailedFor?.get() !== screenshot) {
                onProgress(ForensicProgress(ForensicScanStage.GEOMETRIC_SYNCHRONIZATION, 55, detail = "البحث الهرمي متعدد المقاييس عن شبكة DCT"))
                synchronized = ForensicDctGeometrySynchronizer.synchronizeBlindMultiScale(raster, cancellation)
                if (synchronized == null) blindSearchFailedFor = java.lang.ref.WeakReference(screenshot)
            }

            val elapsed = (System.nanoTime() - started) / 1_000_000L
            if (synchronized != null) {
                onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "تم التحقق من المعرف"))
                val modeText = if (usedReference) "المطابقة المرجعية" else "المزامنة متعددة المقاييس"
                ForensicScanResult(
                    status = ForensicScanStatus.MATCH, recipientId = synchronized.verifiedRecipient.recipientId,
                    reason = "تم العثور على المعرف بنجاح عبر $modeText.",
                    progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                    evidence = ForensicEvidenceSummary(
                        candidateRegionCount = synchronized.extraction.blocksUsed,
                        usableRegionCount = synchronized.extraction.blocksUsed,
                        crcVerified = true,
                        diagnostic = "فرضيات: ${synchronized.hypothesesTested}؛ مقياس=${"%.2f".format(synchronized.geometry.scaleFactor)}؛ طور=(${synchronized.geometry.pixelPhaseX},${synchronized.geometry.pixelPhaseY})"
                    )
                )
            } else {
                onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "لم يُعثر على معرف موثق"))
                ForensicScanResult(
                    status = ForensicScanStatus.INSUFFICIENT_EVIDENCE,
                    reason = "لم يُعثر على تطابق موثق. أرفق ملف PDF المحمي الأصلي للمقارنة المرجعية إذا كانت اللقطة مقصوصة بشدة.",
                    progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                    evidence = ForensicEvidenceSummary(candidateRegionCount = raster.width / 8 * (raster.height / 8), usableRegionCount = 0, crcVerified = false, diagnostic = "لم يتطابق أي مقياس أو إزاحة")
                )
            }
        } catch (cancelled: ForensicOperationCancelledException) {
            ForensicScanResult(status = ForensicScanStatus.CANCELLED, reason = "أُلغيت العملية", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: OutOfMemoryError) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = "الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: Exception) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = error.localizedMessage ?: "تعذر فحص لقطة الشاشة", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        }
    }

    internal fun Bitmap.toForensicRaster(): ForensicArgbRaster {
        require(width >= 8 && height >= 8) { "أبعاد الصورة أصغر من الحد الأدنى 8×8" }
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return ForensicArgbRaster(width, height, pixels)
    }
}
