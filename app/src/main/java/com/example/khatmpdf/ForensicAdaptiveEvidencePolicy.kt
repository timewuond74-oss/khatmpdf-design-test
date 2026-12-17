package com.example.khatmpdf

/**
 * Adaptive payload-decision layer shared by direct extraction and screenshot
 * recovery. It is deliberately not a carrier or synchronization engine.
 *
 * Channel implementations must provide calibrated signed log-likelihood
 * evidence for the 448 FEC-coded bits (8 payload bytes x 8 bits x 7 copies).
 * Calibration/fusion must be measured on held-out marked and unmarked corpora;
 * this class intentionally contains no guessed confidence thresholds/weights.
 */
internal enum class ForensicEvidenceChannel {
    SPREAD_SPECTRUM,
    DIFFERENTIAL
}

internal data class ForensicChannelEvidence(
    val channel: ForensicEvidenceChannel,
    /** Canonical geometry/region mapping identifier produced by synchronization. */
    val geometryKey: String,
    /** Calibrated signed log-likelihood ratio for each of the 448 coded bits. */
    val bitLogLikelihoods: DoubleArray,
    val usableRegions: Int
) {
    init {
        require(geometryKey.isNotBlank())
        require(usableRegions >= 0)
    }
}

internal fun interface ForensicEvidenceFusion {
    /**
     * Fuse two calibrated evidence arrays for the same geometry and bit order.
     * The implementation must account for channel dependence; do not blindly
     * sum correlated evidence or apply uncalibrated constants.
     */
    fun fuse(
        spreadSpectrum: DoubleArray,
        differential: DoubleArray
    ): DoubleArray
}

internal enum class ForensicAdaptiveSource {
    SPREAD_SPECTRUM,
    DIFFERENTIAL,
    FUSED
}

internal sealed class ForensicAdaptiveDecodeResult {
    data class Verified(
        val recipientId: String,
        val source: ForensicAdaptiveSource,
        val correctedCopies: Int,
        val weakBits: Int,
        val differentialAttempted: Boolean
    ) : ForensicAdaptiveDecodeResult()

    data class Rejected(
        val reason: String,
        val differentialAttempted: Boolean
    ) : ForensicAdaptiveDecodeResult()
}

/**
 * Runs Spread Spectrum first. Differential is invoked only if the primary
 * evidence cannot produce an FEC-corrected, CRC-valid recipient payload.
 * Evidence is fused only for identical canonical geometry and bit mapping.
 *
 * Recipient-registry lookup remains the caller's responsibility and must
 * happen only after this class returns Verified.
 */
internal class ForensicAdaptiveEvidencePolicy(
    private val fusion: ForensicEvidenceFusion
) {
    companion object {
        const val PAYLOAD_BYTES = 8
        const val CODED_BIT_COUNT = PAYLOAD_BYTES * 8 * ForensicErrorCorrection.REPETITIONS
    }

    fun decode(
        primary: ForensicChannelEvidence,
        differentialFallback: () -> ForensicChannelEvidence?
    ): ForensicAdaptiveDecodeResult {
        require(primary.channel == ForensicEvidenceChannel.SPREAD_SPECTRUM) {
            "The primary extraction channel must be Spread Spectrum"
        }

        val primaryDecoded = decodeCandidate(primary)
        if (primaryDecoded != null) {
            return primaryDecoded.copy(
                source = ForensicAdaptiveSource.SPREAD_SPECTRUM,
                differentialAttempted = false
            )
        }

        val differential = differentialFallback()
            ?: return ForensicAdaptiveDecodeResult.Rejected(
                "Spread Spectrum did not produce a CRC-valid payload and Differential returned no evidence",
                differentialAttempted = true
            )

        require(differential.channel == ForensicEvidenceChannel.DIFFERENTIAL) {
            "The fallback extraction channel must be Differential"
        }

        val differentialDecoded = decodeCandidate(differential)
        val comparable = primary.isComparableWith(differential)

        if (comparable) {
            val fusedValues = fusion.fuse(
                primary.bitLogLikelihoods.copyOf(),
                differential.bitLogLikelihoods.copyOf()
            )
            if (fusedValues.size == CODED_BIT_COUNT && fusedValues.all { it.isFinite() }) {
                val fusedEvidence = differential.copy(bitLogLikelihoods = fusedValues)
                val fusedDecoded = decodeCandidate(fusedEvidence)
                if (fusedDecoded != null) {
                    if (differentialDecoded != null &&
                        differentialDecoded.recipientId != fusedDecoded.recipientId
                    ) {
                        return ForensicAdaptiveDecodeResult.Rejected(
                            "The fused and Differential payloads disagree after CRC validation",
                            differentialAttempted = true
                        )
                    }
                    return fusedDecoded.copy(
                        source = ForensicAdaptiveSource.FUSED,
                        differentialAttempted = true
                    )
                }
            }
        }

        if (differentialDecoded != null) {
            return differentialDecoded.copy(
                source = ForensicAdaptiveSource.DIFFERENTIAL,
                differentialAttempted = true
            )
        }

        return ForensicAdaptiveDecodeResult.Rejected(
            if (comparable) {
                "Neither the fused evidence nor Differential produced a CRC-valid payload"
            } else {
                "Differential did not produce a CRC-valid payload; channel geometries were not comparable"
            },
            differentialAttempted = true
        )
    }

    private fun ForensicChannelEvidence.isComparableWith(other: ForensicChannelEvidence): Boolean =
        geometryKey == other.geometryKey &&
            bitLogLikelihoods.size == CODED_BIT_COUNT &&
            other.bitLogLikelihoods.size == CODED_BIT_COUNT &&
            bitLogLikelihoods.all { it.isFinite() } &&
            other.bitLogLikelihoods.all { it.isFinite() }

    private fun decodeCandidate(evidence: ForensicChannelEvidence): ForensicAdaptiveDecodeResult.Verified? {
        if (evidence.bitLogLikelihoods.size != CODED_BIT_COUNT) return null
        if (evidence.bitLogLikelihoods.any { !it.isFinite() }) return null

        val hardBits = BooleanArray(CODED_BIT_COUNT) { evidence.bitLogLikelihoods[it] > 0.0 }
        val corrected = ForensicErrorCorrection.decode(hardBits, PAYLOAD_BYTES) ?: return null
        val decodedId = ForensicRecipientIdCodec.decode(corrected.payload) ?: return null

        return ForensicAdaptiveDecodeResult.Verified(
            recipientId = decodedId.recipientId,
            source = when (evidence.channel) {
                ForensicEvidenceChannel.SPREAD_SPECTRUM -> ForensicAdaptiveSource.SPREAD_SPECTRUM
                ForensicEvidenceChannel.DIFFERENTIAL -> ForensicAdaptiveSource.DIFFERENTIAL
            },
            correctedCopies = corrected.correctedCopies,
            weakBits = corrected.weakBits,
            differentialAttempted = false
        )
    }
}
