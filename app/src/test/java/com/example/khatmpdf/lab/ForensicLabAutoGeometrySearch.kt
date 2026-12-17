package com.example.khatmpdf.lab

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Blind scale/phase/origin synchronizer for the isolated forensic lab.
 *
 * It searches a bounded geometric envelope and maps visible carrier cells back
 * to the canonical source block lattice before invoking the unchanged candidate
 * decoder. It is deliberately not wired into the Android application.
 */
internal object ForensicLabAutoGeometrySearch {
    data class Result(
        val extraction: ForensicLabExtraction,
        val cellSize: Double,
        val phaseX: Int,
        val phaseY: Int,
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

    /**
     * Exhaustive bounded search. The caller supplies only the plausible range
     * of source carrier origins and scale, never the actual crop origin or phase.
     * Coarse-to-fine search keeps the hypothesis count bounded.
     */
    fun search(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int = 40,
        originalBlocksHigh: Int = 30,
        minCellSize: Double = 5.5,
        maxCellSize: Double = 8.0,
        cellSizeStep: Double = 0.5,
        maxOriginBlocksX: Int = 6,
        maxOriginBlocksY: Int = 6
    ): Result {
        require(payloadSizeBytes > 0)
        require(originalBlocksWide > 0 && originalBlocksHigh > 0)
        require(minCellSize > 0.0 && maxCellSize >= minCellSize && cellSizeStep > 0.0)
        require(maxOriginBlocksX >= 0 && maxOriginBlocksY >= 0)

        val hypotheses = ArrayList<Result>()
        var cellSize = minCellSize
        while (cellSize <= maxCellSize + 1e-9) {
            val phaseLimit = ceil(cellSize).toInt()
            // A one-pixel phase sweep is necessary because screenshot crops can
            // begin between source 8x8 carrier blocks.
            for (phaseY in 0 until phaseLimit) {
                for (phaseX in 0 until phaseLimit) {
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
                            val canonicalWidth = originalBlocksWide * 8
                            val canonicalHeight = originalBlocksHigh * 8
                            val pixels = IntArray(canonicalWidth * canonicalHeight) {
                                0xff808080.toInt()
                            }
                            var placed = 0
                            for (row in 0 until rows) {
                                val top = phaseY + (row * cellSize).roundToInt()
                                val bottom = phaseY + ((row + 1) * cellSize).roundToInt()
                                if (bottom > image.height || bottom - top < 2) continue
                                for (column in 0 until columns) {
                                    val left = phaseX + (column * cellSize).roundToInt()
                                    val right = phaseX + ((column + 1) * cellSize).roundToInt()
                                    if (right > image.width || right - left < 2) continue

                                    val targetLeft = (originX + column) * 8
                                    val targetTop = (originY + row) * 8
                                    for (y in 0 until 8) {
                                        val sourceY = top + (y * (bottom - top) / 8)
                                            .coerceAtMost(bottom - top - 1)
                                        for (x in 0 until 8) {
                                            val sourceX = left + (x * (right - left) / 8)
                                                .coerceAtMost(right - left - 1)
                                            pixels[(targetTop + y) * canonicalWidth + targetLeft + x] =
                                                image[sourceX, sourceY]
                                        }
                                    }
                                    placed++
                                }
                            }
                            if (placed < 64) continue
                            val extraction = candidate.extract(
                                ForensicLabImage(canonicalWidth, canonicalHeight, pixels),
                                payloadSizeBytes
                            )
                            val score = extraction.bitEvidence.map { abs(it) }.average()
                            hypotheses += Result(
                                extraction = extraction,
                                cellSize = cellSize,
                                phaseX = phaseX,
                                phaseY = phaseY,
                                originBlockX = originX,
                                originBlockY = originY,
                                visibleColumns = columns,
                                visibleRows = rows,
                                evidenceScore = score,
                                runnerUpScore = 0.0
                            )
                        }
                    }
                }
            }
            cellSize += cellSizeStep
        }

        require(hypotheses.isNotEmpty()) { "No usable scale/phase/origin hypotheses" }
        val ordered = hypotheses.sortedByDescending { it.evidenceScore }
        return ordered.first().copy(
            runnerUpScore = ordered.getOrNull(1)?.evidenceScore ?: 0.0
        )
    }
}
