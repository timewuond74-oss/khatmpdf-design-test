package com.example.khatmpdf

/**
 * Screenshot/crop synchronizer for the DCT carrier.
 *
 * Searches the 8x8 pixel-grid phase and the row-major coded-frame coordinates.
 * The row stride is expressed modulo the existing 448-bit FEC frame, because
 * the planted carrier repeats that frame over the original raster's row-major
 * block stream. No payload, FEC, CRC, or planting changes are made here.
 *
 * IMPORTANT: scale normalization is an upstream responsibility in this
 * iteration. The input raster must already be at the planted pixel scale.
 * Callers may provide candidate original row strides and sequence offsets
 * obtained from image geometry hypotheses. Defaults are deliberately narrow
 * (crop dimensions and offset zero) to avoid an unbounded brute-force scan.
 */
internal data class ForensicDctGeometry(
    val pixelPhaseX: Int,
    val pixelPhaseY: Int,
    val sequenceRowStrideMod: Int,
    val sequenceOffset: Int
)

internal data class ForensicDctSynchronizationResult(
    val geometry: ForensicDctGeometry,
    val extraction: ForensicDctCarrierExtraction,
    val verifiedRecipient: ForensicRecipientIdCodec.DecodedId,
    val hypothesesTested: Int
)

internal object ForensicDctGeometrySynchronizer {
    /**
     * Returns only after the candidate frame passes the existing FEC and CRC
     * decoder. Candidate lists are caller-controlled so a higher-level image
     * pyramid can supply geometry hypotheses without changing the carrier.
     */
    fun synchronizeSpreadSpectrum(
        image: ForensicArgbRaster,
        rowStrideCandidates: IntArray = intArrayOf((image.width / 8).coerceIn(1, 447)),
        sequenceOffsetCandidates: IntArray = intArrayOf(0),
        phaseCandidatesX: IntArray = IntArray(8) { it },
        phaseCandidatesY: IntArray = IntArray(8) { it },
        maxHypotheses: Int = 100_000,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctSynchronizationResult? {
        require(rowStrideCandidates.isNotEmpty())
        require(sequenceOffsetCandidates.isNotEmpty())
        require(phaseCandidatesX.isNotEmpty() && phaseCandidatesY.isNotEmpty())
        require(maxHypotheses > 0)
        require(rowStrideCandidates.all { it in 0 until 448 })
        require(sequenceOffsetCandidates.all { it in 0 until 448 })
        require(phaseCandidatesX.all { it in 0..7 })
        require(phaseCandidatesY.all { it in 0..7 })

        var tested = 0
        for (phaseY in phaseCandidatesY) {
            for (phaseX in phaseCandidatesX) {
                if (image.width - phaseX < 8 || image.height - phaseY < 8) continue
                for (rowStride in rowStrideCandidates) {
                    for (offset in sequenceOffsetCandidates) {
                        cancellation.throwIfCancelled()
                        if (tested >= maxHypotheses) return null
                        tested++
                        val extraction = ForensicDctCarrierCore.extractSpreadSpectrumAtGeometry(
                            image = image,
                            pixelPhaseX = phaseX,
                            pixelPhaseY = phaseY,
                            sequenceRowStrideMod = rowStride,
                            sequenceOffset = offset,
                            cancellation = cancellation
                        )
                        val decoded = extraction.decodeVerifiedPayload() ?: continue
                        return ForensicDctSynchronizationResult(
                            geometry = ForensicDctGeometry(phaseX, phaseY, rowStride, offset),
                            extraction = extraction,
                            verifiedRecipient = decoded,
                            hypothesesTested = tested
                        )
                    }
                }
            }
        }
        return null
    }
}
