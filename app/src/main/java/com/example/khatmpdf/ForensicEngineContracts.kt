package com.example.khatmpdf

import android.graphics.Bitmap
import java.io.File

/**
 * Stable application-facing contracts for the replacement forensic subsystem.
 * Interfaces only: no legacy embedding, spatial scan, synchronization, or screenshot-recovery algorithm.
 */
enum class ForensicScanStatus { MATCH, NO_MATCH, INSUFFICIENT_EVIDENCE, ERROR }

data class ForensicScanResult(
    val status: ForensicScanStatus,
    val recipientId: String? = null,
    val confidence: Double? = null,
    val reason: String? = null,
    val progressPercent: Int = 0,
    val elapsedMillis: Long = 0L
)

interface ForensicEmbeddingEngine {
    fun embedImage(source: Bitmap, recipientId: String): Bitmap
    fun embedPdf(source: File, recipientId: String, destination: File, onProgress: (Int, String) -> Unit)
}

interface ForensicExtractionEngine {
    fun inspectImage(source: Bitmap, onProgress: (Int, String) -> Unit = {}): ForensicScanResult
    fun inspectPdf(source: File, onProgress: (Int, String) -> Unit = {}): ForensicScanResult
}

interface PdfScreenshotRecoveryEngine {
    fun recoverCroppedPageScreenshot(
        screenshot: Bitmap,
        onProgress: (Int, String) -> Unit = {}
    ): ForensicScanResult
}
