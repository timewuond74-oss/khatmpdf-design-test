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
        val runnerUpScore: Double,
        val originBlockX: Int = 0,
        val originBlockY: Int = 0
    ) {
        val scoreMargin: Double get() = evidenceScore - runnerUpScore
    }

    /**
     * Searches a bounded set of canonical block placements for block-aligned
     * randomized crops. This is deliberately separate from searchCentered.
     * The crop's left/top offsets are unknown to the search; the caller only
     * supplies a conservative maximum placement range derived from the
     * fixture-generation envelope.
     */
    fun searchPlacement(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int = 40,
        originalBlocksHigh: Int = 30,
        cellSize: Double,
        maxOriginBlocksX: Int = 3,
        maxOriginBlocksY: Int = 3
    ): Result {
        require(originalBlocksWide > 0 && originalBlocksHigh > 0)
        require(cellSize > 0.0 && maxOriginBlocksX >= 0 && maxOriginBlocksY >= 0)
        val columns = (image.width / cellSize).toInt().coerceAtLeast(1)
            .coerceAtMost(originalBlocksWide)
        val rows = (image.height / cellSize).toInt().coerceAtLeast(1)
            .coerceAtMost(originalBlocksHigh)
        val maxX = minOf(maxOriginBlocksX, originalBlocksWide - columns)
        val maxY = minOf(maxOriginBlocksY, originalBlocksHigh - rows)
        val scored = ArrayList<Result>()
        for (originY in 0..maxY) {
            for (originX in 0..maxX) {
                val canonicalWidth = originalBlocksWide * 8
                val canonicalHeight = originalBlocksHigh * 8
                val pixels = IntArray(canonicalWidth * canonicalHeight) { 0xff808080.toInt() }
                var placed = 0
                for (row in 0 until rows) {
                    for (column in 0 until columns) {
                        val left = (column * cellSize).roundToInt()
                        val top = (row * cellSize).roundToInt()
                        val right = ((column + 1) * cellSize).roundToInt()
                        val bottom = ((row + 1) * cellSize).roundToInt()
                        if (right > image.width || bottom > image.height ||
                            right - left < 2 || bottom - top < 2
                        ) continue
                        val targetLeft = (originX + column) * 8
                        val targetTop = (originY + row) * 8
                        for (y in 0 until 8) {
                            val sourceY = top + (y * (bottom - top) / 8).coerceAtMost(bottom - top - 1)
                            for (x in 0 until 8) {
                                val sourceX = left + (x * (right - left) / 8).coerceAtMost(right - left - 1)
                                pixels[(targetTop + y) * canonicalWidth + targetLeft + x] =
                                    image[sourceX, sourceY]
                            }
                        }
                        placed++
                    }
                }
                if (placed < 4) continue
                val extraction = candidate.extract(
                    ForensicLabImage(canonicalWidth, canonicalHeight, pixels),
                    payloadSizeBytes
                )
                val score = extraction.bitEvidence.map { abs(it) }.average()
                scored += Result(
                    extraction, cellSize, 0, 0, columns, rows, score, 0.0, originX, originY
                )
            }
        }
        require(scored.isNotEmpty()) { "No usable placement hypotheses" }
        val ordered = scored.sortedByDescending { it.evidenceScore }
        return ordered.first().copy(
            runnerUpScore = ordered.getOrNull(1)?.evidenceScore ?: 0.0
        )
    }

    /**
     * Searches pixel-phase hypotheses for crops whose edges cut through 8x8
     * carrier blocks. The phase is measured in the transformed image; each
     * accepted complete cell is resampled onto the canonical 8x8 lattice.
     */
    fun searchSubBlockPlacement(
        image: ForensicLabImage,
        candidate: ForensicLabCandidate,
        payloadSizeBytes: Int,
        originalBlocksWide: Int = 40,
        originalBlocksHigh: Int = 30,
        cellSize: Double,
        minOriginBlockX: Int = 1,
        maxOriginBlockX: Int = 3,
        minOriginBlockY: Int = 1,
        maxOriginBlockY: Int = 3,
        phaseStep: Int = 1
    ): Result {
        require(originalBlocksWide > 0 && originalBlocksHigh > 0)
        require(cellSize > 0.0 && phaseStep > 0)
        require(minOriginBlockX >= 0 && minOriginBlockY >= 0)
        require(maxOriginBlockX >= minOriginBlockX && maxOriginBlockY >= minOriginBlockY)
        val scored = ArrayList<Result>()
        val canonicalWidth = originalBlocksWide * 8
        val canonicalHeight = originalBlocksHigh * 8
        var phaseY = 0
        while (phaseY < ceil(cellSize).toInt()) {
            var phaseX = 0
            while (phaseX < ceil(cellSize).toInt()) {
                val columns = ((image.width - phaseX) / cellSize).toInt()
                    .coerceAtLeast(0).coerceAtMost(originalBlocksWide)
                val rows = ((image.height - phaseY) / cellSize).toInt()
                    .coerceAtLeast(0).coerceAtMost(originalBlocksHigh)
                if (columns >= 4 && rows >= 4) {
                    for (originY in minOriginBlockY..minOf(maxOriginBlockY, originalBlocksHigh - rows)) {
                        for (originX in minOriginBlockX..minOf(maxOriginBlockX, originalBlocksWide - columns)) {
                            val pixels = IntArray(canonicalWidth * canonicalHeight) { 0xff808080.toInt() }
                            for (row in 0 until rows) {
                                for (column in 0 until columns) {
                                    val left = phaseX + (column * cellSize).roundToInt()
                                    val top = phaseY + (row * cellSize).roundToInt()
                                    val right = phaseX + ((column + 1) * cellSize).roundToInt()
                                    val bottom = phaseY + ((row + 1) * cellSize).roundToInt()
                                    if (right > image.width || bottom > image.height ||
                                        right - left < 2 || bottom - top < 2
                                    ) continue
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
                                }
                            }
                            val extraction = candidate.extract(
                                ForensicLabImage(canonicalWidth, canonicalHeight, pixels),
                                payloadSizeBytes
                            )
                            val score = extraction.bitEvidence.map { abs(it) }.average()
                            scored += Result(
                                extraction, cellSize, phaseX, phaseY, columns, rows,
                                score, 0.0, originX, originY
                            )
                        }
                    }
                }
                phaseX += phaseStep
            }
            phaseY += phaseStep
        }
        require(scored.isNotEmpty()) { "No usable sub-block placement hypotheses" }
        val ordered = scored.sortedByDescending { it.evidenceScore }
        return ordered.first().copy(
            runnerUpScore = ordered.getOrNull(1)?.evidenceScore ?: 0.0
        )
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
