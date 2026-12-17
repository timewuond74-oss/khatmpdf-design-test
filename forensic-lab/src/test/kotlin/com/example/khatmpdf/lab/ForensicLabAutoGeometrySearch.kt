package com.example.khatmpdf.lab

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Blind scale/phase/origin synchronizer for the isolated forensic lab.
 *
 * Hypotheses are ranked using a balanced subset of carrier blocks. Only the
 * winning geometry is expanded to the full canonical raster for final decode.
 * This keeps the search bounded without changing the candidate embed/extract
 * algorithms or connecting this experiment to Android production code.
 */
internal object ForensicLabAutoGeometrySearch {
    data class Result(
        val extraction: ForensicLabExtraction,
        val cellSize: Double,
        val phaseX: Double,
        val phaseY: Double,
        val originBlockX: Int,
        val originBlockY: Int,
        val visibleColumns: Int,
        val visibleRows: Int,
        val evidenceScore: Double,
        val runnerUpScore: Double
    ) {
        val scoreMargin: Double get() = evidenceScore - runnerUpScore
        val scoreRatio: Double get() =
            if (runnerUpScore <= 1e-12) Double.POSITIVE_INFINITY
            else evidenceScore / runnerUpScore
    }

    private data class Hypothesis(
        val cellSize: Double,
        val phaseX: Double,
        val phaseY: Double,
        val originBlockX: Int,
        val originBlockY: Int,
        val columns: Int,
        val rows: Int,
        val score: Double
    )

    /**
     * Searches scale, sub-block pixel phase, and source crop origin without
     * receiving the actual transform parameters from the caller.
     */
    fun search(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int = image.width / 8,
        originalBlocksHigh: Int = image.height / 8,
        minCellSize: Double = 5.5,
        maxCellSize: Double = 8.0,
        cellSizeStep: Double = 0.5,
        maxOriginBlocksX: Int = 6,
        maxOriginBlocksY: Int = 6,
        samplesPerBit: Int = 4,
        phaseStep: Double = 0.5
    ): Result {
        require(payloadSizeBytes > 0)
        require(originalBlocksWide > 0 && originalBlocksHigh > 0)
        require(minCellSize > 0.0 && maxCellSize >= minCellSize && cellSizeStep > 0.0)
        require(maxOriginBlocksX >= 0 && maxOriginBlocksY >= 0)
        require(samplesPerBit > 0)
        require(phaseStep > 0.0 && phaseStep.isFinite() && phaseStep <= maxCellSize) { "Phase step must be positive and no larger than the largest searched cell size" }

        val bitCount = payloadSizeBytes * 8
        var best: Hypothesis? = null
        var runnerUpScore = Double.NEGATIVE_INFINITY
        var cellSize = minCellSize
        while (cellSize <= maxCellSize + 1e-9) {
            val phases = generateSequence(0.0) { it + phaseStep }
                .takeWhile { it < cellSize - 1e-9 }
                .toList()
            for (phaseY in phases) {
                for (phaseX in phases) {
                    val columns = ((image.width - phaseX) / cellSize).toInt()
                        .coerceAtLeast(0).coerceAtMost(originalBlocksWide)
                    val rows = ((image.height - phaseY) / cellSize).toInt()
                        .coerceAtLeast(0).coerceAtMost(originalBlocksHigh)
                    if (columns < 8 || rows < 8) continue

                    val maxX = minOf(maxOriginBlocksX, originalBlocksWide - columns)
                    val maxY = minOf(maxOriginBlocksY, originalBlocksHigh - rows)
                    if (maxX < 0 || maxY < 0) continue

                    for (originY in 0..maxY) {
                        for (originX in 0..maxX) {
                            val score = scoreSampledHypothesis(
                                image, candidate, payloadSizeBytes,
                                originalBlocksWide, columns, rows,
                                cellSize, phaseX, phaseY, originX, originY,
                                samplesPerBit
                            ) ?: continue
                            val hypothesis = Hypothesis(
                                cellSize, phaseX, phaseY, originX, originY,
                                columns, rows, score
                            )
                            if (best == null || score > best!!.score) {
                                if (best != null) runnerUpScore = maxOf(runnerUpScore, best!!.score)
                                best = hypothesis
                            } else {
                                runnerUpScore = maxOf(runnerUpScore, score)
                            }
                        }
                    }
                }
            }
            cellSize += cellSizeStep
        }

        val winner = best ?: error("No usable scale/phase/origin hypotheses")
        val canonical = buildCanonical(
            image, originalBlocksWide, originalBlocksHigh,
            winner.columns, winner.rows, winner.cellSize,
            winner.phaseX, winner.phaseY,
            winner.originBlockX, winner.originBlockY
        )
        val extraction = candidate.extract(canonical, payloadSizeBytes)
        return Result(
            extraction = extraction,
            cellSize = winner.cellSize,
            phaseX = winner.phaseX,
            phaseY = winner.phaseY,
            originBlockX = winner.originBlockX,
            originBlockY = winner.originBlockY,
            visibleColumns = winner.columns,
            visibleRows = winner.rows,
            evidenceScore = winner.score,
            runnerUpScore = if (runnerUpScore.isFinite()) runnerUpScore else 0.0
        )
    }

    private fun scoreSampledHypothesis(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int,
        columns: Int,
        rows: Int,
        cellSize: Double,
        phaseX: Double,
        phaseY: Double,
        originX: Int,
        originY: Int,
        samplesPerBit: Int
    ): Double? {
        val bitCount = payloadSizeBytes * 8
        val buckets = Array(bitCount) { ArrayList<Pair<Int, IntArray>>(samplesPerBit) }
        for (row in 0 until rows) {
            val top = (phaseY + row * cellSize).roundToInt()
            val bottom = (phaseY + (row + 1) * cellSize).roundToInt()
            if (bottom > image.height || bottom - top < 2) continue
            for (column in 0 until columns) {
                val left = (phaseX + column * cellSize).roundToInt()
                val right = (phaseX + (column + 1) * cellSize).roundToInt()
                if (right > image.width || right - left < 2) continue
                val sourceBlockIndex = (originY + row) * originalBlocksWide + originX + column
                val bucket = buckets[sourceBlockIndex % bitCount]
                if (bucket.size < samplesPerBit) {
                    bucket += sourceBlockIndex to resampleCell(image, left, top, right, bottom)
                }
            }
        }
        val balancedCount = minOf(samplesPerBit, buckets.minOf { it.size })
        if (balancedCount < 2) return null

        val sampledWidth = bitCount * 8
        val sampledHeight = balancedCount * 8
        val pixels = IntArray(sampledWidth * sampledHeight) { 0xff808080.toInt() }
        val sourceIndices = IntArray(bitCount * balancedCount)
        var sampleBlockIndex = 0
        for (sample in 0 until balancedCount) {
            for (bit in 0 until bitCount) {
                val (sourceBlockIndex, block) = buckets[bit][sample]
                sourceIndices[sampleBlockIndex++] = sourceBlockIndex
                val left = bit * 8
                val top = sample * 8
                for (y in 0 until 8) {
                    block.copyInto(pixels, (top + y) * sampledWidth + left, y * 8, y * 8 + 8)
                }
            }
        }
        val extraction = candidate.extractIndexed(
            ForensicLabImage(sampledWidth, sampledHeight, pixels),
            payloadSizeBytes,
            sourceIndices
        )
        return extraction.bitEvidence.map { abs(it) }.average()
    }

    private fun buildCanonical(
        image: ForensicLabImage,
        originalBlocksWide: Int,
        originalBlocksHigh: Int,
        columns: Int,
        rows: Int,
        cellSize: Double,
        phaseX: Double,
        phaseY: Double,
        originX: Int,
        originY: Int
    ): ForensicLabImage {
        val width = originalBlocksWide * 8
        val height = originalBlocksHigh * 8
        val pixels = IntArray(width * height) { 0xff808080.toInt() }
        for (row in 0 until rows) {
            val top = (phaseY + row * cellSize).roundToInt()
            val bottom = (phaseY + (row + 1) * cellSize).roundToInt()
            if (bottom > image.height || bottom - top < 2) continue
            for (column in 0 until columns) {
                val left = (phaseX + column * cellSize).roundToInt()
                val right = (phaseX + (column + 1) * cellSize).roundToInt()
                if (right > image.width || right - left < 2) continue
                val block = resampleCell(image, left, top, right, bottom)
                val targetLeft = (originX + column) * 8
                val targetTop = (originY + row) * 8
                for (y in 0 until 8) {
                    block.copyInto(pixels, (targetTop + y) * width + targetLeft, y * 8, y * 8 + 8)
                }
            }
        }
        return ForensicLabImage(width, height, pixels)
    }

    /** Bilinear reconstruction keeps fractional crop/resize phase information. */
    private fun resampleCell(
        image: ForensicLabImage,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int
    ): IntArray {
        val output = IntArray(64)
        for (y in 0 until 8) {
            val sourceY = top + ((y + 0.5) * (bottom - top) / 8.0) - 0.5
            for (x in 0 until 8) {
                val sourceX = left + ((x + 0.5) * (right - left) / 8.0) - 0.5
                output[y * 8 + x] = bilinearPixel(image, sourceX, sourceY)
            }
        }
        return output
    }

    private fun bilinearPixel(image: ForensicLabImage, x: Double, y: Double): Int {
        val x0 = x.toInt().coerceIn(0, image.width - 1)
        val y0 = y.toInt().coerceIn(0, image.height - 1)
        val x1 = (x0 + 1).coerceAtMost(image.width - 1)
        val y1 = (y0 + 1).coerceAtMost(image.height - 1)
        val fx = (x - x0).coerceIn(0.0, 1.0)
        val fy = (y - y0).coerceIn(0.0, 1.0)
        val p00 = image[x0, y0]
        val p10 = image[x1, y0]
        val p01 = image[x0, y1]
        val p11 = image[x1, y1]
        fun channel(shift: Int): Int {
            val top = ((p00 ushr shift) and 0xff) * (1.0 - fx) +
                ((p10 ushr shift) and 0xff) * fx
            val bottom = ((p01 ushr shift) and 0xff) * (1.0 - fx) +
                ((p11 ushr shift) and 0xff) * fx
            return (top * (1.0 - fy) + bottom * fy).roundToInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (channel(16) shl 16) or
            (channel(8) shl 8) or channel(0)
    }
}
