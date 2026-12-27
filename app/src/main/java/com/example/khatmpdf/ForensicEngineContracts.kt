package com.example.khatmpdf

import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stable application-facing contracts for the replacement forensic subsystem.
 *
 * These contracts deliberately contain no carrier, synchronization, embedding,
 * or screenshot-recovery algorithm. Implementations must remain offline-only.
 */
enum class ForensicScanStatus {
    MATCH,
    NO_MATCH,
    INSUFFICIENT_EVIDENCE,
    ERROR,
    CANCELLED
}

/** Observable stages shared by extraction and recovery engines. */
enum class ForensicScanStage {
    PREPARING_INPUT,
    LOCALIZATION,
    GEOMETRIC_SYNCHRONIZATION,
    LOCAL_EVIDENCE_ANALYSIS,
    PAYLOAD_AGGREGATION,
    ERROR_CORRECTION,
    CRC_VALIDATION,
    RECIPIENT_LOOKUP,
    FINALIZING
}

/**
 * Progress is work-based, not time-based. Implementations must report
 * monotonically non-decreasing percentages and must not report 100 until
 * the operation has reached a terminal result.
 */
data class ForensicProgress(
    val stage: ForensicScanStage,
    val percent: Int,
    val completedUnits: Long? = null,
    val totalUnits: Long? = null,
    val detail: String? = null
) {
    init {
        require(percent in 0..100) { "Progress percentage must be between 0 and 100" }
        require(completedUnits == null || completedUnits >= 0L)
        require(totalUnits == null || totalUnits >= 0L)
        require(
            completedUnits == null || totalUnits == null ||
                totalUnits == 0L || completedUnits <= totalUnits
        ) { "Completed units cannot exceed total units" }
    }
}

/** Cooperative cancellation shared with long-running engine operations. */
class ForensicCancellationToken {
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean
        get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
    }

    fun throwIfCancelled() {
        if (isCancelled) throw ForensicOperationCancelledException()
    }
}

class ForensicOperationCancelledException :
    java.util.concurrent.CancellationException("Forensic operation was cancelled")

/**
 * Diagnostic measurements are descriptive evidence, not calibrated
 * probabilities. A confidence value must remain null until calibrated
 * against a representative validation corpus.
 */
data class ForensicEvidenceSummary(
    val synchronizationScore: Double? = null,
    val payloadEvidenceScore: Double? = null,
    val candidateRegionCount: Int = 0,
    val usableRegionCount: Int = 0,
    val damagedRegionCount: Int = 0,
    val crcVerified: Boolean? = null,
    val diagnostic: String? = null
) {
    init {
        require(candidateRegionCount >= 0)
        require(usableRegionCount >= 0)
        require(damagedRegionCount >= 0)
        require(usableRegionCount <= candidateRegionCount)
        require(damagedRegionCount <= candidateRegionCount)
    }
}

data class ForensicScanResult(
    val status: ForensicScanStatus,
    val recipientId: String? = null,
    /** Reserved for a statistically calibrated confidence estimate; otherwise null. */
    val confidence: Double? = null,
    val reason: String? = null,
    val progressPercent: Int = 0,
    val elapsedMillis: Long = 0L,
    val finalStage: ForensicScanStage? = null,
    val evidence: ForensicEvidenceSummary? = null,
    /** نسبة نسخ البصمة المطابقة للمعرف؛ نحو 50% تعني صدفة. */
    val signalAgreement: Int? = null,
    /** ترشيح غير متحقق منه من سجل المستلمين. */
    val suggestedRecipientId: String? = null
) {
    init {
        require(progressPercent in 0..100)
        require(elapsedMillis >= 0L)
        require(confidence == null || confidence in 0.0..1.0)
        require(status == ForensicScanStatus.MATCH || recipientId == null) {
            "A recipient ID may only be returned for a verified match"
        }
    }
}

/** Result for one independently analyzed page in a multi-page screenshot. */
data class ForensicPageScanResult(
    val pageOrdinal: Int,
    val result: ForensicScanResult
) {
    init {
        require(pageOrdinal >= 0)
    }
}

interface ForensicEmbeddingEngine {
    fun embedImage(
        source: Bitmap,
        recipientId: String,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): Bitmap

    fun embedPdf(
        source: File,
        recipientId: String,
        destination: File,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    )
}

interface ForensicExtractionEngine {
    fun inspectImage(
        source: Bitmap,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): ForensicScanResult

    fun inspectPdf(
        source: File,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): List<ForensicPageScanResult>
}

/**
 * Separate screenshot-localization/recovery path. It decodes the same
 * recipient payload contract as direct extraction, but does not delegate
 * geometric localization to the original-image engine.
 */
interface PdfScreenshotRecoveryEngine {
    fun recoverPageScreenshot(
        screenshot: Bitmap,
        cancellation: ForensicCancellationToken,
        onProgress: (ForensicProgress) -> Unit = {}
    ): List<ForensicPageScanResult>
}
