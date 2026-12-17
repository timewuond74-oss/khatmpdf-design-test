package com.example.khatmpdf.lab

import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Test-only geometric grid synchronizer.
 *
 * It searches candidate block scale and sub-block x/y phase for a centered
 * crop/resize model. It reconstructs a canonical 40x30 block raster so the
 * unchanged candidate extractors can be evaluated against their original
 * row-major block coordinates. This is an experiment, not a general image
 * registration algorithm.
 */
internal object ForensicLabGeometrySearch {
    data class Result(
        val extraction: ForensicLabExtraction,
        val cellSize: Double,
        val phaseX: Int,
        val phaseY: Int,
        val visibleColumns: Int,
        val visibleRows: Int,
        val evidenceScore: Double,
        val runnerUpScore: Double
    ) {
        val scoreMargin: Double get() = evidenceScore - runnerUpScore
    }

    fun searchCentered(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int = 40,
        originalBlocksHigh: Int = 30,
        minCellSize: Double = 5.5,
        maxCellSize: Double = 11.0,
        cellSizeStep: Double = 0.5
    ): Result {
        require(originalBlocksWide > 0 && originalBlocksHigh > 0)
        require(minCellSize > 0.0 && maxCellSize >= minCellSize && cellSizeStep > 0.0)
        val scored = ArrayList<Result>()
        var cellSize = minCellSize
        while (cellSize <= maxCellSize + 1e-9) {
            val columns = (image.width / cellSize).toInt().coerceAtLeast(1)
                .coerceAtMost(originalBlocksWide)
            val rows = (image.height / cellSize).toInt().coerceAtLeast(1)
                .coerceAtMost(originalBlocksHigh)
            val originX = (originalBlocksWide - columns) / 2
            val originY = (originalBlocksHigh - rows) / 2
            val phaseLimit = ceil(cellSize).toInt().coerceAtLeast(1)
            for (phaseY in 0 until phaseLimit step 4) {
                for (phaseX in 0 until phaseLimit step 4) {
                    val canonical = ForensicLabImage(
                        originalBlocksWide * 8,
                        originalBlocksHigh * 8,
                        IntArray(originalBlocksWide * 8 * originalBlocksHigh * 8) { 0xff808080.toInt() }
                    )
                    val pixels = canonical.pixels.copyOf()
                    var placed = 0
                    for (row in 0 until rows) {
                        for (column in 0 until columns) {
                            val left = phaseX + (column * cellSize).roundToInt()
                            val top = phaseY + (row * cellSize).roundToInt()
                            val right = phaseX + ((column + 1) * cellSize).roundToInt()
                            val bottom = phaseY + ((row + 1) * cellSize).roundToInt()
                            if (left < 0 || top < 0 || right > image.width ||
                                bottom > image.height || right - left < 2 || bottom - top < 2
                            ) continue
                            val targetLeft = (originX + column) * 8
                            val targetTop = (originY + row) * 8
                            for (y in 0 until 8) {
                                val sourceY = top + (y * (bottom - top) / 8).coerceAtMost(bottom - top - 1)
                                for (x in 0 until 8) {
                                    val sourceX = left + (x * (right - left) / 8).coerceAtMost(right - left - 1)
                                    pixels[(targetTop + y) * canonical.width + targetLeft + x] =
                                        image[sourceX, sourceY]
                                }
                            }
                            placed++
                        }
                    }
                    if (placed < 4) continue
                    val extraction = candidate.extract(
                        ForensicLabImage(canonical.width, canonical.height, pixels),
                        payloadSizeBytes
                    )
                    val score = extraction.bitEvidence.map { abs(it) }.average()
                    scored += Result(
                        extraction, cellSize, phaseX, phaseY, columns, rows, score, 0.0
                    )
                }
            }
            cellSize += cellSizeStep
        }
        require(scored.isNotEmpty()) { "No usable geometric grid hypotheses" }
        val ordered = scored.sortedByDescending { it.evidenceScore }
        return ordered.first().copy(
            runnerUpScore = ordered.getOrNull(1)?.evidenceScore ?: 0.0
        )
    }
}
