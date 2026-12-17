package com.example.khatmpdf

import android.graphics.Bitmap

/**
 * First app-runtime adapter for the current DCT carrier.
 * Experimental: strength and crop/scale recovery are not calibrated on
 * handset captures or representative unmarked controls.
 */
internal class ForensicBitmapProductionEngine {
    companion object { private const val EMBEDDING_STRENGTH = 18.0 }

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
                reason = "لم ينتج فحص Spread Spectrum حمولة تجتاز FEC وCRC. الزرع الحالي يستخدم Spread Spectrum فقط.",
                progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                evidence = ForensicEvidenceSummary(candidateRegionCount = extracted.blocksUsed, usableRegionCount = extracted.blocksUsed, crcVerified = false, diagnostic = "لا يوجد تطابق موثق")
            )
        } catch (cancelled: ForensicOperationCancelledException) {
            ForensicScanResult(status = ForensicScanStatus.CANCELLED, reason = "أُلغيت العملية", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: Exception) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = error.localizedMessage ?: "تعذر فحص الصورة", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        }
    }

    fun recoverScreenshot(screenshot: Bitmap, cancellation: ForensicCancellationToken, onProgress: (ForensicProgress) -> Unit = {}): ForensicScanResult {
        val started = System.nanoTime()
        return try {
            onProgress(ForensicProgress(ForensicScanStage.PREPARING_INPUT, 5, detail = "تهيئة لقطة الشاشة"))
            cancellation.throwIfCancelled()
            val raster = screenshot.toForensicRaster()
            onProgress(ForensicProgress(ForensicScanStage.GEOMETRIC_SYNCHRONIZATION, 15, detail = "البحث عن طور شبكة DCT"))
            val rowStride = (raster.width / 8).coerceIn(1, 447)
            val synchronized = ForensicDctGeometrySynchronizer.synchronizeSpreadSpectrum(
                image = raster, rowStrideCandidates = intArrayOf(rowStride),
                sequenceOffsetCandidates = intArrayOf(0),
                phaseCandidatesX = IntArray(8) { it }, phaseCandidatesY = IntArray(8) { it },
                maxHypotheses = 64, cancellation = cancellation
            )
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            if (synchronized != null) {
                onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "تم التحقق من المعرف"))
                ForensicScanResult(
                    status = ForensicScanStatus.MATCH, recipientId = synchronized.verifiedRecipient.recipientId,
                    reason = "تم العثور على المعرف بعد مزامنة طور DCT. البحث محدود بمقياس الزرع وإزاحة تسلسل صفرية.",
                    progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                    evidence = ForensicEvidenceSummary(candidateRegionCount = synchronized.extraction.blocksUsed, usableRegionCount = synchronized.extraction.blocksUsed, crcVerified = true, diagnostic = "فرضيات هندسية: ${synchronized.hypothesesTested}؛ طور X=${synchronized.geometry.pixelPhaseX}، Y=${synchronized.geometry.pixelPhaseY}")
                )
            } else {
                onProgress(ForensicProgress(ForensicScanStage.FINALIZING, 100, detail = "لم يُعثر على معرف موثق"))
                ForensicScanResult(
                    status = ForensicScanStatus.INSUFFICIENT_EVIDENCE,
                    reason = "لم يُعثر على تطابق ضمن المقياس الحالي وإزاحة التسلسل صفر. لم يُنفذ بحث شامل عن التحجيم أو إزاحات القص.",
                    progressPercent = 100, elapsedMillis = elapsed, finalStage = ForensicScanStage.FINALIZING,
                    evidence = ForensicEvidenceSummary(candidateRegionCount = raster.width / 8 * (raster.height / 8), usableRegionCount = 0, crcVerified = false, diagnostic = "مزامنة هندسية محدودة؛ ليست محرك استعادة قص/تحجيم كامل")
                )
            }
        } catch (cancelled: ForensicOperationCancelledException) {
            ForensicScanResult(status = ForensicScanStatus.CANCELLED, reason = "أُلغيت العملية", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        } catch (error: Exception) {
            ForensicScanResult(status = ForensicScanStatus.ERROR, reason = error.localizedMessage ?: "تعذر فحص لقطة الشاشة", progressPercent = 100, elapsedMillis = (System.nanoTime() - started) / 1_000_000L)
        }
    }

    private fun Bitmap.toForensicRaster(): ForensicArgbRaster {
        require(width >= 8 && height >= 8) { "أبعاد الصورة أصغر من الحد الأدنى 8×8" }
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return ForensicArgbRaster(width, height, pixels)
    }
}
