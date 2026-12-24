package com.example.khatmpdf

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Multi-scale, crop-resilient screenshot synchronizer for the DCT carrier.
 * Supports both blind multi-scale pyramid synchronization and reference-assisted
 * alignment against the original protected PDF page.
 */
internal data class ForensicDctGeometry(
    val pixelPhaseX: Int,
    val pixelPhaseY: Int,
    val sequenceRowStrideMod: Int,
    val sequenceOffset: Int,
    val scaleFactor: Float = 1.0f
)

internal data class ForensicDctSynchronizationResult(
    val geometry: ForensicDctGeometry,
    val extraction: ForensicDctCarrierExtraction,
    val verifiedRecipient: ForensicRecipientIdCodec.DecodedId,
    val hypothesesTested: Int
)

internal object ForensicDctGeometrySynchronizer {
    private const val CODED_BITS = 448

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
                val grid = ForensicDctCarrierCore.computeBlockScores(image, phaseX, phaseY, cancellation)
                for (rowStride in rowStrideCandidates) {
                    for (offset in sequenceOffsetCandidates) {
                        cancellation.throwIfCancelled()
                        if (tested >= maxHypotheses) return null
                        tested++
                        val extraction = grid.extractAt(rowStride, offset)
                        val decoded = extraction.decodeVerifiedPayload() ?: continue
                        return ForensicDctSynchronizationResult(
                            geometry = ForensicDctGeometry(phaseX, phaseY, rowStride, offset, 1.0f),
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

    /**
     * Reference-assisted recovery:
     * Matches a cropped/compressed screenshot against the protected PDF page to recover
     * the exact scale factor and crop origin (cropX, cropY), then extracts the DCT payload.
     */
    fun synchronizeWithReference(
        screenshot: ForensicArgbRaster,
        referencePage: ForensicArgbRaster,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctSynchronizationResult? {
        if (screenshot.width < 32 || screenshot.height < 32) return null

        val origRowStrideMod = (referencePage.width / 8) % CODED_BITS
        val baseRatio = min(
            screenshot.width.toFloat() / referencePage.width.toFloat(),
            screenshot.height.toFloat() / referencePage.height.toFloat()
        )

        // Build scale candidates around the dimension ratio AND common screen/WhatsApp ratios
        val rawScales = linkedSetOf<Float>()
        val multipliers = floatArrayOf(
            1.0f, 0.98f, 1.02f, 0.95f, 1.05f, 0.90f, 1.10f,
            0.85f, 1.15f, 0.80f, 1.20f, 0.70f, 0.60f, 0.50f
        )
        for (m in multipliers) {
            val s = (baseRatio * m).coerceIn(0.20f, 1.50f)
            rawScales.add((s * 100f).roundToInt() / 100f)
        }
        for (direct in floatArrayOf(0.35f, 0.40f, 0.43f, 0.45f, 0.48f, 0.50f, 0.55f, 0.60f, 0.65f, 0.70f, 0.75f, 0.80f, 0.90f, 1.0f)) {
            rawScales.add(direct)
        }

        // Deduplicate scales that differ by less than 0.015 to speed up matching
        val scaleSet = mutableListOf<Float>()
        for (candidate in rawScales.sorted()) {
            if (scaleSet.none { kotlin.math.abs(it - candidate) < 0.015f }) {
                scaleSet.add(candidate)
            }
        }

        // Downsample by 2x for rapid coarse crop localization
        val fastShotW = (screenshot.width / 2).coerceAtLeast(16)
        val fastShotH = (screenshot.height / 2).coerceAtLeast(16)
        val fastShot = ForensicDctCarrierCore.resizeBilinear(screenshot, fastShotW, fastShotH)
        val fastShotNorm = normalizeLuma(fastShot)

        var totalTested = 0

        for (scale in scaleSet) {
            cancellation.throwIfCancelled()
            val scaledRefW = (referencePage.width * scale).roundToInt()
            val scaledRefH = (referencePage.height * scale).roundToInt()
            if (scaledRefW < screenshot.width || scaledRefH < screenshot.height) continue

            // Guard against OutOfMemoryError when upscaling high-res screenshots
            val restoredW = (screenshot.width / scale).roundToInt().coerceAtLeast(16)
            val restoredH = (screenshot.height / scale).roundToInt().coerceAtLeast(16)
            if (max(restoredW, restoredH) > 4800) continue

            // Fast coarse crop localization on half-resolution buffers
            val fastRefW = (scaledRefW / 2).coerceAtLeast(fastShotW)
            val fastRefH = (scaledRefH / 2).coerceAtLeast(fastShotH)
            val fastRef = ForensicDctCarrierCore.resizeBilinear(referencePage, fastRefW, fastRefH)
            val fastRefNorm = normalizeLuma(fastRef)

            val coarseMatch = locateCropOrigin(
                fastShotNorm, fastShotW, fastShotH,
                fastRefNorm, fastRefW, fastRefH,
                cancellation
            ) ?: continue

            val cropXScaled = coarseMatch.first * 2
            val cropYScaled = coarseMatch.second * 2

            // Upscale the screenshot back to the original planted scale (1 / scale)
            val restoredShot = ForensicDctCarrierCore.resizeBilinear(screenshot, restoredW, restoredH)

            val origCropX = (cropXScaled / scale).roundToInt()
            val origCropY = (cropYScaled / scale).roundToInt()

            // Predicted 8x8 phase and block offset in the original planted raster
            val predPhaseX = (8 - (origCropX % 8)) % 8
            val predPhaseY = (8 - (origCropY % 8)) % 8
            val predBlockX = (origCropX + predPhaseX) / 8
            val predBlockY = (origCropY + predPhaseY) / 8
            val predOffset = ((predBlockY * origRowStrideMod + predBlockX) % CODED_BITS + CODED_BITS) % CODED_BITS

            // Search a tight neighborhood around the predicted phase and block offset (+-3 blocks)
            val offsetCandidates = buildList {
                for (dy in -3..3) {
                    for (dx in -3..3) {
                        val off = ((predOffset + dy * origRowStrideMod + dx) % CODED_BITS + CODED_BITS) % CODED_BITS
                        add(off)
                    }
                }
            }.distinct().toIntArray()

            val strideCandidates = intArrayOf(
                origRowStrideMod,
                (origRowStrideMod + 1) % CODED_BITS,
                (origRowStrideMod + CODED_BITS - 1) % CODED_BITS
            ).distinct().toIntArray()

            val phaseXOrder = intArrayOf(
                predPhaseX,
                (predPhaseX + 1) % 8,
                (predPhaseX + 7) % 8,
                (predPhaseX + 2) % 8,
                (predPhaseX + 6) % 8
            ).distinct().toIntArray()

            val phaseYOrder = intArrayOf(
                predPhaseY,
                (predPhaseY + 1) % 8,
                (predPhaseY + 7) % 8,
                (predPhaseY + 2) % 8,
                (predPhaseY + 6) % 8
            ).distinct().toIntArray()

            val res = synchronizeSpreadSpectrum(
                image = restoredShot,
                rowStrideCandidates = strideCandidates,
                sequenceOffsetCandidates = offsetCandidates,
                phaseCandidatesX = phaseXOrder,
                phaseCandidatesY = phaseYOrder,
                maxHypotheses = 5000,
                cancellation = cancellation
            )
            totalTested += res?.hypothesesTested ?: 1200
            if (res != null) {
                return res.copy(
                    geometry = res.geometry.copy(scaleFactor = scale),
                    hypothesesTested = totalTested
                )
            }
        }
        return null
    }

    /**
     * Blind multi-scale recovery when no reference PDF is supplied.
     * Tests common screen/WhatsApp scaling ratios and searches all 448 sequence offsets.
     */
    fun synchronizeBlindMultiScale(
        screenshot: ForensicArgbRaster,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctSynchronizationResult? {
        // First try 1.0x unscaled (e.g. direct image or unscaled screenshot) with all 448 offsets
        val unscaledStride = (screenshot.width / 8) % CODED_BITS
        val allOffsets = IntArray(CODED_BITS) { it }
        synchronizeSpreadSpectrum(
            image = screenshot,
            rowStrideCandidates = intArrayOf(unscaledStride),
            sequenceOffsetCandidates = allOffsets,
            phaseCandidatesX = IntArray(8) { it },
            phaseCandidatesY = IntArray(8) { it },
            maxHypotheses = 30_000,
            cancellation = cancellation
        )?.let { return it }

        // Test common downscale ratios (e.g. 1080p phone screen viewing 300DPI A4 page -> ~0.435x, WhatsApp -> ~0.35x-0.65x)
        val inverseScales = floatArrayOf(1.25f, 1.50f, 1.75f, 2.00f, 2.25f, 2.30f, 2.50f, 2.75f, 3.00f)
        for (upScale in inverseScales) {
            cancellation.throwIfCancelled()
            val w = (screenshot.width * upScale).roundToInt()
            val h = (screenshot.height * upScale).roundToInt()
            if (max(w, h) > 3800) continue
            val upscaled = ForensicDctCarrierCore.resizeBilinear(screenshot, w, h)
            val stride = (upscaled.width / 8) % CODED_BITS

            val res = synchronizeSpreadSpectrum(
                image = upscaled,
                rowStrideCandidates = intArrayOf(stride),
                sequenceOffsetCandidates = allOffsets,
                phaseCandidatesX = intArrayOf(0, 2, 4, 6),
                phaseCandidatesY = intArrayOf(0, 2, 4, 6),
                maxHypotheses = 8_000,
                cancellation = cancellation
            )
            if (res != null) {
                return res.copy(geometry = res.geometry.copy(scaleFactor = 1f / upScale))
            }
        }
        return null
    }

    private fun normalizeLuma(raster: ForensicArgbRaster): FloatArray {
        val n = raster.pixels.size
        val out = FloatArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            val p = raster.pixels[i]
            val y = (0.299f * ((p ushr 16) and 0xff) + 0.587f * ((p ushr 8) and 0xff) + 0.114f * (p and 0xff))
            out[i] = y
            sum += y
        }
        val mean = (sum / n).toFloat()
        var sq = 0.0
        for (i in 0 until n) {
            out[i] -= mean
            sq += out[i] * out[i]
        }
        val std = sqrt(sq / n).toFloat().coerceAtLeast(1f)
        for (i in 0 until n) out[i] /= std
        return out
    }

    private fun locateCropOrigin(
        shot: FloatArray, shotW: Int, shotH: Int,
        ref: FloatArray, refW: Int, refH: Int,
        cancellation: ForensicCancellationToken
    ): Pair<Int, Int>? {
        val coarseStep = 4
        val sampleStep = 3
        var bestX = 0
        var bestY = 0
        var bestScore = Float.NEGATIVE_INFINITY

        var y = 0
        while (y <= refH - shotH) {
            cancellation.throwIfCancelled()
            var x = 0
            while (x <= refW - shotW) {
                var score = 0f
                var sy = 0
                while (sy < shotH) {
                    val shotRow = sy * shotW
                    val refRow = (y + sy) * refW + x
                    var sx = 0
                    while (sx < shotW) {
                        score += shot[shotRow + sx] * ref[refRow + sx]
                        sx += sampleStep
                    }
                    sy += sampleStep
                }
                if (score > bestScore) {
                    bestScore = score
                    bestX = x
                    bestY = y
                }
                x += coarseStep
            }
            y += coarseStep
        }

        // Fine 1-pixel refinement within +-4 pixels
        val minX = (bestX - coarseStep).coerceIn(0, refW - shotW)
        val maxX = (bestX + coarseStep).coerceIn(0, refW - shotW)
        val minY = (bestY - coarseStep).coerceIn(0, refH - shotH)
        val maxY = (bestY + coarseStep).coerceIn(0, refH - shotH)

        for (ry in minY..maxY) {
            for (rx in minX..maxX) {
                var score = 0f
                var sy = 0
                while (sy < shotH) {
                    val shotRow = sy * shotW
                    val refRow = (ry + sy) * refW + rx
                    var sx = 0
                    while (sx < shotW) {
                        score += shot[shotRow + sx] * ref[refRow + sx]
                        sx += 2
                    }
                    sy += 2
                }
                if (score > bestScore) {
                    bestScore = score
                    bestX = rx
                    bestY = ry
                }
            }
        }
        return if (bestScore > 0f) (bestX to bestY) else null
    }
}
