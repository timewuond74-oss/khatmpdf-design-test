package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Dedicated crop-only decoder for the already-planted low-frequency auxiliary carrier.
 * The validated V1/V3 carrier is always planted first and is not modified here.
 */
internal object ForensicWatermarkCropAuxiliary {
    private const val BLOCK = 32
    private const val GRID = 8
    private const val TILE = BLOCK * GRID
    private const val COEFF_A_U = 1
    private const val COEFF_A_V = 2
    private const val COEFF_B_U = 2
    private const val COEFF_B_V = 1
    private const val TARGET_DIFFERENCE = 96.0

    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)
    private data class TileRead(val bits: Long, val validMask: Long, val validBlocks: Int)

    private data class Basis(
        val cosine: Array<DoubleArray>,
        val norm: DoubleArray,
        val difference: DoubleArray
    )

    private fun basis(): Basis {
        val cosine = Array(BLOCK) { x ->
            DoubleArray(BLOCK) { f -> cos((2.0 * x + 1.0) * f * PI / (2.0 * BLOCK)) }
        }
        val norm = DoubleArray(BLOCK) { f ->
            if (f == 0) 1.0 / sqrt(BLOCK.toDouble()) else sqrt(2.0 / BLOCK.toDouble())
        }
        val difference = DoubleArray(BLOCK * BLOCK)
        for (y in 0 until BLOCK) {
            val ay = norm[COEFF_A_V] * cosine[y][COEFF_A_V]
            val by = norm[COEFF_B_V] * cosine[y][COEFF_B_V]
            for (x in 0 until BLOCK) {
                val ax = norm[COEFF_A_U] * cosine[x][COEFF_A_U]
                val bx = norm[COEFF_B_U] * cosine[x][COEFF_B_U]
                difference[y * BLOCK + x] = ax * ay - bx * by
            }
        }
        return Basis(cosine, norm, difference)
    }

    /** Call only after the original V1/V3 embedding has completed successfully. */
    fun embed(bitmap: Bitmap, token: Long, marginPx: Int): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        val margin = marginPx.coerceAtLeast(0)
        val right = bitmap.width - margin
        val bottom = bitmap.height - margin
        // Keep legacy protection available for small images; the auxiliary
        // carrier is omitted when a complete 256x256 tile cannot fit.
        if (right - margin < TILE || bottom - margin < TILE) return 0

        val transform = basis()
        val codeword = encodeToken(token)
        val pixels = IntArray(TILE * TILE)
        var embedded = 0
        var top = margin
        while (top + TILE <= bottom) {
            var left = margin
            while (left + TILE <= right) {
                bitmap.getPixels(pixels, 0, TILE, left, top, TILE, TILE)
                for (by in 0 until GRID) {
                    for (bx in 0 until GRID) {
                        val bitIndex = by * GRID + bx
                        val bit = ((codeword ushr bitIndex) and 1L) != 0L
                        if (embedBlock(pixels, bx * BLOCK, by * BLOCK, transform, bit)) embedded++
                    }
                }
                bitmap.setPixels(pixels, 0, TILE, left, top, TILE, TILE)
                left += TILE
            }
            top += TILE
        }
        require(embedded >= 64) { "تعذر زرع وحدات القناة المساعدة في تفاصيل الصورة" }
        return embedded
    }

    private fun embedBlock(
        tilePixels: IntArray,
        left: Int,
        top: Int,
        b: Basis,
        bit: Boolean
    ): Boolean {
        val values = DoubleArray(BLOCK * BLOCK)
        var index = 0
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                values[index++] = luma(tilePixels[(top + y) * TILE + left + x])
            }
        }
        var current = 0.0
        for (i in values.indices) current += values[i] * b.difference[i]
        val target = if (bit) TARGET_DIFFERENCE else -TARGET_DIFFERENCE
        val delta = (target - current) / 2.0
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                val p = (top + y) * TILE + left + x
                val old = tilePixels[p]
                val shift = delta * b.difference[y * BLOCK + x]
                val r = (Color.red(old) + shift).toInt().coerceIn(0, 255)
                val g = (Color.green(old) + shift).toInt().coerceIn(0, 255)
                val bl = (Color.blue(old) + shift).toInt().coerceIn(0, 255)
                tilePixels[p] = Color.argb(Color.alpha(old), r, g, bl)
            }
        }
        return true
    }

    /**
     * Cropped-screenshot-only decoder. It probes likely crop regions and scale ratios,
     * then verifies complete 64-bit codewords against the recipient registry.
     * It never writes to the bitmap and never invokes the V1 decoder.
     */
    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 20_000L
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled ||
            bitmap.width <= 0 || bitmap.height <= 0 ||
            bitmap.width.toLong() * bitmap.height.toLong() > Int.MAX_VALUE.toLong()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("لا توجد معرّفات مسجلة أو أن الصورة غير صالحة أو تتجاوز حدود الذاكرة الآمنة")
            return null
        }
        val startedNs = System.nanoTime()
        val deadline = if (maxDurationMs > 0L) startedNs + maxDurationMs * 1_000_000L else Long.MAX_VALUE
        // The geometry-first probe used to consume the entire timeout on difficult crops.
        // Cap it at 20%, and cap local refinements at 40%, so the broad crop search
        // always receives most of the remaining time.
        val geometryDeadline = if (maxDurationMs > 0L) startedNs + maxDurationMs * 200_000L else Long.MAX_VALUE
        val refinementDeadline = if (maxDurationMs > 0L) startedNs + maxDurationMs * 400_000L else Long.MAX_VALUE
        var geometryProbes = 0
        var geometryReadable = 0
        var geometryBestScore = Double.POSITIVE_INFINITY
        var geometryBestScale = 0.0
        var geometryBestPhaseX = 0
        var geometryBestPhaseY = 0
        val transform = basis()
        val rowPixels = IntArray(bitmap.width)
        val luminance = FloatArray(bitmap.width * bitmap.height)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, y, bitmap.width, 1)
            val rowOffset = y * bitmap.width
            for (x in 0 until bitmap.width) luminance[rowOffset + x] = luma(rowPixels[x]).toFloat()
        }
        val encoded = knownTokens.map { it to encodeToken(it) }
        val scales = ArrayList<Double>()
        var s = 0.25
        // Screenshot resizing ratios are rarely neat tenths. A 0.01 step
        // limits accumulated drift to about 2.6 px across a 256 px tile.
        while (s <= 1.0001) {
            scales.add(s)
            s += 0.01
        }
        // Locate the document surface first. Candidate coordinates are then
        // expressed relative to that surface, not the phone screenshot canvas.
        // This makes the search invariant to removal of status bars, margins,
        // and other crop offsets. If no clear page/background boundary exists,
        // the full bitmap is used as a conservative fallback.
        // Page bounds are a search hint only. Ambiguous or edge-to-edge crops
        // fall back to the complete bitmap; no margin or UI condition rejects input.
        val page = detectPageBounds(luminance, bitmap.width, bitmap.height)
        // Blank outer margins are allowed: the user's crop may retain the
        // complete page with a little empty space around it. Reject only when
        // those margins contain phone-interface details such as status icons,
        // navigation indicators, or toolbar text.
        // Never reject a candidate because phone UI or blank margins remain around it.
        // The page estimate is only a geometric hint; the full bitmap remains searchable.
        var completed = 0
        var activeStage = "المحاذاة الهندسية"
        var geometryFinishedNs = 0L
        var refinementStartedNs = 0L
        var refinementFinishedNs = 0L
        var broadStartedNs = 0L
        var broadProbes = 0
        var broadReadable = 0
        var broadScalesCompleted = 0
        var broadScaleInProgress = 0.0

        // Geometry-linked first probe: embed() plants the first auxiliary tile
        // at (margin, margin), then repeats every TILE source pixels. A crop
        // that removes only the outer page frame preserves this first interior
        // tile. Map that known planting coordinate through the screenshot scale
        // and allow a small translation for the pixels removed by the crop.
        val plantingMargin = ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX.toDouble()
        val mappedScales = scales.filter { it in 0.34..0.40 }.sortedBy { kotlin.math.abs(it - 0.37) }
        var globalBestQuality = Double.POSITIVE_INFINITY
        var globalBestScale = 0.0
        var globalBestPhaseX = 0
        var globalBestPhaseY = 0
        for ((scaleIndex, scale) in mappedScales.withIndex()) {
            if (System.nanoTime() >= geometryDeadline) break
            val tileSpan = TILE * scale
            val cropTolerance = maxOf(32.0, tileSpan / 2.0)
            val phaseLimit = cropTolerance.toInt()
            val baseX = page.left + plantingMargin * scale
            val baseY = page.top + plantingMargin * scale

            // First perform a cheap coarse phase scan. Keep the most plausible
            // alignment, then refine only its immediate neighbourhood at 1 px.
            // Allow outer-frame trims up to 32 screenshot pixels. An 8 px
            // coarse grid plus a 5 px local refinement covers every offset
            // while keeping the number of tile reads near the previous scan.
            val coarseOffsets = (listOf(-phaseLimit, phaseLimit) + (-phaseLimit..phaseLimit).filter { it % 16 == 0 }).distinct()
            for (phaseY in coarseOffsets) {
                if (System.nanoTime() >= geometryDeadline) break
                for (phaseX in coarseOffsets) {
                    if (System.nanoTime() >= geometryDeadline) break
                    val originX = baseX + phaseX
                    val originY = baseY + phaseY
                    if (originX < page.left || originY < page.top ||
                        originX + tileSpan > page.right || originY + tileSpan > page.bottom) continue
                    geometryProbes++
                    val bits = readTile(luminance, bitmap.width, bitmap.height,
                        originX, originY, scale, transform) ?: continue
                    geometryReadable++
                    val match = match(bits.bits, bits.validMask, encoded)
                    if (match != null) {
                        onProgress?.invoke(100)
                        onDiagnostic?.invoke("تم التحقق من العلامة وفق إحداثيات الزرع الأصلية مع تصحيح إزاحة القص")
                        return match
                    }
                    val quality = alignmentQuality(bits, encoded)
                    if (quality < geometryBestScore) {
                        geometryBestScore = quality
                        geometryBestScale = scale
                        geometryBestPhaseX = phaseX
                        geometryBestPhaseY = phaseY
                    }
                    if (quality < globalBestQuality) {
                        globalBestQuality = quality
                        globalBestScale = scale
                        globalBestPhaseX = phaseX
                        globalBestPhaseY = phaseY
                    }
                }
            }

            onDiagnostic?.invoke(
                "محاذاة القص: مقياس ${String.format("%.3f", scale)}، قراءات $geometryProbes، صالحة $geometryReadable، أفضل جودة ${if (geometryBestScore.isFinite()) String.format("%.3f", geometryBestScore) else "غير متاحة"}"
            )
        }

        geometryFinishedNs = System.nanoTime()
        activeStage = "تحسين إزاحة القص"
        refinementStartedNs = System.nanoTime()
        // The coarse grid is deliberately symmetric around zero. Refine the
        // best phase at its selected scale before trying nearby scale ratios.
        if (globalBestQuality.isFinite() && System.nanoTime() < deadline) {
            val scale = globalBestScale
            val tileSpan = TILE * scale
            val baseX = page.left + plantingMargin * scale
            val baseY = page.top + plantingMargin * scale
            for (phaseY in (globalBestPhaseY - 10)..(globalBestPhaseY + 10)) {
                if (System.nanoTime() >= refinementDeadline) break
                for (phaseX in (globalBestPhaseX - 10)..(globalBestPhaseX + 10)) {
                    if (System.nanoTime() >= refinementDeadline) break
                    val originX = baseX + phaseX
                    val originY = baseY + phaseY
                    if (originX < page.left || originY < page.top ||
                        originX + tileSpan > page.right || originY + tileSpan > page.bottom) continue
                    val bits = readTile(luminance, bitmap.width, bitmap.height,
                        originX, originY, scale, transform) ?: continue
                    val match = match(bits.bits, bits.validMask, encoded)
                    if (match != null) {
                        onProgress?.invoke(100)
                        onDiagnostic?.invoke("تم استخراج العلامة بعد تحسين إزاحة القص حول أفضل محاذاة")
                        return match
                    }
                }
            }
        }

        activeStage = "تحسين مقياس الصورة"
        // Refine the scale itself around the best coarse observation. The
        // screenshot resize ratio is usually fractional (for example 656/1785),
        // so a 0.01 scale grid can leave cumulative drift across a 256 px tile.
        if (globalBestQuality.isFinite() && System.nanoTime() < deadline) {
            for (scaleStep in -5..5) {
                if (System.nanoTime() >= refinementDeadline) break
                val refinedScale = globalBestScale + scaleStep * 0.001
                if (refinedScale !in 0.33..0.41) continue
                val tileSpan = TILE * refinedScale
                for (phaseY in (globalBestPhaseY - 2)..(globalBestPhaseY + 2)) {
                    if (System.nanoTime() >= refinementDeadline) break
                    for (phaseX in (globalBestPhaseX - 2)..(globalBestPhaseX + 2)) {
                        if (System.nanoTime() >= refinementDeadline) break
                        val originX = page.left + plantingMargin * refinedScale + phaseX
                        val originY = page.top + plantingMargin * refinedScale + phaseY
                        if (originX < page.left || originY < page.top ||
                            originX + tileSpan > page.right || originY + tileSpan > page.bottom) continue
                        val bits = readTile(luminance, bitmap.width, bitmap.height,
                            originX, originY, refinedScale, transform) ?: continue
                        val match = match(bits.bits, bits.validMask, encoded)
                        if (match != null) {
                            onProgress?.invoke(100)
                            onDiagnostic?.invoke("تم استخراج العلامة بعد تحسين المقياس وإزاحة القص")
                            return match
                        }
                    }
                }
            }
        }

        refinementFinishedNs = System.nanoTime()
        activeStage = "البحث الواسع عن مواضع العلامة"
        broadStartedNs = System.nanoTime()
        val xCenters = listOf(0.135, 0.279, 0.422, 0.565, 0.709, 0.852)
        val yCenters = listOf(0.096, 0.198, 0.299, 0.401, 0.502, 0.603, 0.705, 0.806, 0.907)
        for (scale in scales) {
            if (System.nanoTime() >= deadline) break
            broadScaleInProgress = scale
            val span = BLOCK * scale
            val tileSpan = TILE * scale
            if (bitmap.width < tileSpan || bitmap.height < tileSpan) continue
            // A partial crop shifts the tile origin by an arbitrary amount.
            // At common phone/PDF scales, search a wider tile-relative phase
            // window. Keep the fine phase scan for other scales to bound cost.
            val cropRecoveryScale = scale in 0.30..0.50
            val phaseExtent = if (cropRecoveryScale) tileSpan / 2.0 else span / 2.0
            val phaseStep = if (cropRecoveryScale) tileSpan / 2.0 else maxOf(1.0, span / 2.0)
            var phaseY = -phaseExtent
            while (phaseY <= phaseExtent + 0.001 && System.nanoTime() < deadline) {
                var phaseX = -phaseExtent
                while (phaseX <= phaseExtent + 0.001 && System.nanoTime() < deadline) {
                    for (cy in yCenters) {
                        for (cx in xCenters) {
                            if (System.nanoTime() >= deadline) break
                            val pageWidth = page.width().toDouble()
                            val pageHeight = page.height().toDouble()
                            val originX = (page.left + pageWidth * cx - tileSpan / 2.0 + phaseX)
                                .toInt().coerceIn(page.left, maxOf(page.left, page.right - tileSpan.toInt()))
                            val originY = (page.top + pageHeight * cy - tileSpan / 2.0 + phaseY)
                                .toInt().coerceIn(page.top, maxOf(page.top, page.bottom - tileSpan.toInt()))
                            broadProbes++
                            val bits = readTile(luminance, bitmap.width, bitmap.height,
                                originX.toDouble(), originY.toDouble(), scale, transform)
                                ?: continue
                            broadReadable++
                            if (broadProbes % 120 == 0) {
                                val elapsed = (System.nanoTime() - broadStartedNs) / 1_000_000L
                                onDiagnostic?.invoke(
                                    "البحث الواسع: مقياس ${String.format("%.3f", scale)}؛ محاولات $broadProbes؛ قراءات صالحة $broadReadable؛ الزمن ${elapsed}ms"
                                )
                            }
                            val match = match(bits.bits, bits.validMask, encoded)
                            if (match != null) {
                                onProgress?.invoke(100)
                                onDiagnostic?.invoke("تم التحقق من القناة المساعدة منخفضة التردد")
                                return match
                            }
                        }
                    }
                    phaseX += phaseStep
                }
                phaseY += phaseStep
            }
            completed++
            broadScalesCompleted = completed
            onProgress?.invoke((completed * 100 / scales.size).coerceIn(0, 99))
            onDiagnostic?.invoke(
                "البحث الواسع — اكتمل المقياس ${String.format("%.2f", scale)}؛ المقاييس $broadScalesCompleted/${scales.size}؛ المحاولات $broadProbes؛ القراءات الصالحة $broadReadable"
            )
        }
        val timedOut = System.nanoTime() >= deadline
        onProgress?.invoke(if (timedOut) 99 else 100)
        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
        val bestGeometry = if (geometryBestScore.isFinite())
            "أفضل مرشح: مقياس ${String.format("%.3f", geometryBestScale)}، إزاحة ($geometryBestPhaseX,$geometryBestPhaseY)، جودة ${String.format("%.3f", geometryBestScore)}"
        else "لم تتوفر قراءة صالحة لمحاذاة هندسية"
        val geometryElapsedMs = ((if (geometryFinishedNs > 0L) geometryFinishedNs else System.nanoTime()) - startedNs) / 1_000_000L
        val refinementElapsedMs = if (refinementStartedNs > 0L) {
            ((if (refinementFinishedNs > 0L) refinementFinishedNs else System.nanoTime()) - refinementStartedNs) / 1_000_000L
        } else 0L
        val broadElapsedMs = if (broadStartedNs > 0L) (System.nanoTime() - broadStartedNs) / 1_000_000L else 0L
        onDiagnostic?.invoke(
            "${if (timedOut) "انتهت المهلة" else "اكتمل البحث"} في القناة المساعدة بعد ${elapsedMs}ms؛ المرحلة الأخيرة: $activeStage؛ حدود الصفحة ${page.width()}×${page.height()} عند (${page.left},${page.top})؛ " +
                "المحاذاة الهندسية: ${geometryElapsedMs}ms، محاولات $geometryProbes، قراءات $geometryReadable؛ " +
                "التحسين: ${refinementElapsedMs}ms؛ البحث الواسع: ${broadElapsedMs}ms، المقاييس $broadScalesCompleted/${scales.size}، المقياس الجاري ${String.format("%.3f", broadScaleInProgress)}، محاولات $broadProbes، قراءات $broadReadable؛ $bestGeometry"
        )
        return null
    }


    /**
     * Returns true only when the area outside the detected page contains
     * structured high-contrast details. Uniform blank margins are deliberately
     * accepted, regardless of whether they are white, grey, or dark.
     *
     * A row/column is considered detailed when it contains a minority of pixels
     * that differ substantially from its dominant background. Requiring several
     * such rows avoids treating a single page edge or isolated compression
     * artifact as a phone status/navigation bar.
     */
    internal fun hasPhoneUiInMargins(
        luminance: FloatArray,
        width: Int,
        height: Int,
        page: Rect
    ): Boolean {
        if (width < 32 || height < 32 || luminance.size < width * height) return false
        val left = page.left.coerceIn(0, width)
        val top = page.top.coerceIn(0, height)
        val right = page.right.coerceIn(left, width)
        val bottom = page.bottom.coerceIn(top, height)
        // Thin borders, scan shadows, and compression noise around a photographed
        // document are not phone UI. Require a substantial outer band before
        // inspecting it for interface details; real status/navigation regions
        // occupy a much larger strip than the few-pixel page-frame margins.
        val minBand = maxOf(12, (minOf(width, height) * 0.05).toInt())

        fun rowBandHasDetails(yStart: Int, yEnd: Int): Boolean {
            if (yEnd - yStart < minBand) return false
            var detailedRows = 0
            var consecutiveRows = 0
            var longestRun = 0
            val histogram = IntArray(256)
            val detailFloor = maxOf(2, (width * 0.0015).toInt())
            val detailCeiling = (width * 0.45).toInt()
            for (y in yStart until yEnd) {
                histogram.fill(0)
                for (x in 0 until width) {
                    val value = luminance[y * width + x].toInt().coerceIn(0, 255)
                    histogram[value]++
                }
                var dominant = 0
                for (value in 1..255) if (histogram[value] > histogram[dominant]) dominant = value
                var details = 0
                for (x in 0 until width) {
                    val value = luminance[y * width + x].toInt().coerceIn(0, 255)
                    if (kotlin.math.abs(value - dominant) >= 45) details++
                }
                if (details in detailFloor..detailCeiling) {
                    detailedRows++
                    consecutiveRows++
                    longestRun = maxOf(longestRun, consecutiveRows)
                } else {
                    consecutiveRows = 0
                }
            }
            return detailedRows >= 3 && longestRun >= 2
        }

        fun columnBandHasDetails(xStart: Int, xEnd: Int): Boolean {
            if (xEnd - xStart < minBand) return false
            var detailedColumns = 0
            var consecutiveColumns = 0
            var longestRun = 0
            val histogram = IntArray(256)
            val detailFloor = maxOf(2, (height * 0.0015).toInt())
            val detailCeiling = (height * 0.45).toInt()
            for (x in xStart until xEnd) {
                histogram.fill(0)
                for (y in 0 until height) {
                    val value = luminance[y * width + x].toInt().coerceIn(0, 255)
                    histogram[value]++
                }
                var dominant = 0
                for (value in 1..255) if (histogram[value] > histogram[dominant]) dominant = value
                var details = 0
                for (y in 0 until height) {
                    val value = luminance[y * width + x].toInt().coerceIn(0, 255)
                    if (kotlin.math.abs(value - dominant) >= 45) details++
                }
                if (details in detailFloor..detailCeiling) {
                    detailedColumns++
                    consecutiveColumns++
                    longestRun = maxOf(longestRun, consecutiveColumns)
                } else {
                    consecutiveColumns = 0
                }
            }
            return detailedColumns >= 3 && longestRun >= 2
        }

        // Ignore the immediate page-edge pixels to avoid counting its border.
        val topStart = if (top > 2) 1 else 0
        val topEnd = (top - 2).coerceAtLeast(topStart)
        val bottomStart = (bottom + 2).coerceAtMost(height)
        val bottomEnd = (height - 1).coerceAtLeast(bottomStart)
        if (rowBandHasDetails(topStart, topEnd) || rowBandHasDetails(bottomStart, bottomEnd)) {
            return true
        }

        val leftStart = if (left > 2) 1 else 0
        val leftEnd = (left - 2).coerceAtLeast(leftStart)
        val rightStart = (right + 2).coerceAtMost(width)
        val rightEnd = (width - 1).coerceAtLeast(rightStart)
        return columnBandHasDetails(leftStart, leftEnd) ||
            columnBandHasDetails(rightStart, rightEnd)
    }

    /**
     * Finds the largest connected bright surface on a coarse grid. A white
     * document page on a darker viewer/background becomes one dominant region.
     * Cropped images whose page fills the frame naturally resolve to the frame.
     * If detection is ambiguous, use the complete bitmap rather than guessing.
     */
    internal fun detectPageBounds(luminance: FloatArray, width: Int, height: Int): Rect {
        if (width < 32 || height < 32 || luminance.size < width * height) {
            return Rect(0, 0, width.coerceAtLeast(0), height.coerceAtLeast(0))
        }

        // Phone screenshots commonly place a bright PDF page on a dark viewer
        // canvas. In that case the dark-pixel projection is dominated by the
        // broad outer canvas bands, not by a thin page border. Detect the
        // contiguous bright surface first, independently on each axis.
        // The existing dark-edge detector remains the fallback for scans and
        // images with a bright background.
        fun longestBrightRun(projection: IntArray, orthogonalSize: Int): IntRange? {
            val threshold = (orthogonalSize * 0.55).toInt()
            var bestStart = -1
            var bestEnd = -1
            var start = -1
            for (i in projection.indices) {
                if (projection[i] >= threshold) {
                    if (start < 0) start = i
                } else if (start >= 0) {
                    if (i - start > bestEnd - bestStart) {
                        bestStart = start
                        bestEnd = i
                    }
                    start = -1
                }
            }
            if (start >= 0 && projection.size - start > bestEnd - bestStart) {
                bestStart = start
                bestEnd = projection.size
            }
            return if (bestStart >= 0) bestStart until bestEnd else null
        }

        val brightColumns = IntArray(width)
        val brightRows = IntArray(height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                if (luminance[offset + x] >= 180f) {
                    brightColumns[x]++
                    brightRows[y]++
                }
            }
        }
        val brightX = longestBrightRun(brightColumns, height)
        val brightY = longestBrightRun(brightRows, width)
        if (brightX != null && brightY != null) {
            val candidate = Rect(brightX.first, brightY.first, brightX.last + 1, brightY.last + 1)
            val areaRatio = candidate.width().toDouble() * candidate.height() /
                (width.toDouble() * height.toDouble())
            val aspect = candidate.width().toDouble() / candidate.height().toDouble()
            if (candidate.width() >= width * 0.30 &&
                candidate.height() >= height * 0.30 &&
                areaRatio in 0.15..0.99 && aspect in 0.40..1.05) {
                return candidate
            }
        }

        // Build dark-pixel projections. A page outline contributes a long,
        // concentrated run to a small number of columns/rows, while text and
        // icons contribute shorter, scattered runs.
        val columns = IntArray(width)
        val rows = IntArray(height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                if (luminance[offset + x] < 150f) {
                    columns[x]++
                    rows[y]++
                }
            }
        }

        fun candidateRuns(projection: IntArray): List<Int> {
            val maxValue = projection.maxOrNull() ?: 0
            if (maxValue <= 0) return emptyList()
            // Relative threshold adapts to both thin borders and scaled pages.
            val threshold = maxOf(8, (maxValue * 0.24).toInt())
            val selected = BooleanArray(projection.size) { projection[it] >= threshold }

            // Bridge tiny antialiasing/gaps in a page edge, but do not join
            // separate text lines or unrelated UI elements.
            var i = 0
            while (i < selected.size) {
                if (selected[i]) { i++; continue }
                val gapStart = i
                while (i < selected.size && !selected[i] && i - gapStart <= 3) i++
                if (i < selected.size && i - gapStart <= 3 &&
                    gapStart > 0 && selected[i]) {
                    for (j in gapStart until i) selected[j] = true
                }
            }

            val centers = ArrayList<Int>()
            i = 0
            while (i < selected.size) {
                if (!selected[i]) { i++; continue }
                val first = i
                var peak = i
                while (i < selected.size && selected[i]) {
                    if (projection[i] > projection[peak]) peak = i
                    i++
                }
                // Use the strongest coordinate within a run. The run itself
                // may be several pixels wide due to anti-aliasing.
                if (i - first <= 8) centers.add(peak)
            }
            return centers
        }

        val vertical = candidateRuns(columns)
        val horizontal = candidateRuns(rows)
        if (vertical.size < 2 || horizontal.size < 2) return Rect(0, 0, width, height)

        var best: Rect? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (li in 0 until vertical.size - 1) {
            for (ri in li + 1 until vertical.size) {
                val left = vertical[li]
                val right = vertical[ri]
                val pageWidth = right - left
                if (pageWidth < width * 0.30) continue

                for (ti in 0 until horizontal.size - 1) {
                    for (bi in ti + 1 until horizontal.size) {
                        val top = horizontal[ti]
                        val bottom = horizontal[bi]
                        val pageHeight = bottom - top
                        if (pageHeight < height * 0.30) continue
                        val aspect = pageWidth.toDouble() / pageHeight.toDouble()
                        if (aspect !in 0.40..1.05) continue

                        val verticalSupport =
                            (columns[left].toDouble() + columns[right].toDouble()) /
                                (2.0 * height.toDouble())
                        val horizontalSupport =
                            (rows[top].toDouble() + rows[bottom].toDouble()) /
                                (2.0 * width.toDouble())
                        val areaRatio = pageWidth.toDouble() * pageHeight /
                            (width.toDouble() * height.toDouble())
                        val aspectPenalty = kotlin.math.abs(aspect - 0.68)
                        val score = verticalSupport + horizontalSupport +
                            areaRatio * 0.12 - aspectPenalty * 0.35
                        if (score > bestScore) {
                            bestScore = score
                            best = Rect(left, top, right + 1, bottom + 1)
                        }
                    }
                }
            }
        }

        val candidate = best ?: return Rect(0, 0, width, height)
        val areaRatio = candidate.width().toDouble() * candidate.height() /
            (width.toDouble() * height.toDouble())
        // Avoid mistaking a small panel/card for the document page.
        return if (areaRatio in 0.15..0.99) candidate else Rect(0, 0, width, height)
    }

    /**
     * Lower is better. This score is used only to choose a neighbourhood for
     * the fine alignment pass; a successful extraction still requires match().
     */
    private fun alignmentQuality(bits: TileRead, encoded: List<Pair<Long, Long>>): Double {
        val available = java.lang.Long.bitCount(bits.validMask)
        if (available < 40) return Double.POSITIVE_INFINITY
        var bestErrors = Int.MAX_VALUE
        var secondErrors = Int.MAX_VALUE
        for ((_, codeword) in encoded) {
            val errors = java.lang.Long.bitCount((bits.bits xor codeword) and bits.validMask)
            if (errors < bestErrors) {
                secondErrors = bestErrors
                bestErrors = errors
            } else if (errors < secondErrors) {
                secondErrors = errors
            }
        }
        // Prefer a strong, unambiguous partial codeword. A tiny tie-breaker
        // favours observations with more complete blocks.
        val ambiguityPenalty = if (secondErrors == Int.MAX_VALUE) 1.0 else
            (1.0 / (1 + (secondErrors - bestErrors).coerceAtLeast(0)))
        return bestErrors.toDouble() / available + ambiguityPenalty * 0.001 -
            available.toDouble() * 0.000001
    }

    private fun readTile(
        luminance: FloatArray,
        width: Int,
        height: Int,
        left: Double,
        top: Double,
        scale: Double,
        b: Basis
    ): TileRead? {
        var word = 0L
        var validMask = 0L
        var validBlocks = 0
        val values = DoubleArray(BLOCK * BLOCK)
        for (by in 0 until GRID) {
            for (bx in 0 until GRID) {
                val bitIndex = by * GRID + bx
                if (!sampleBlock(luminance, width, height,
                        left + bx * BLOCK * scale, top + by * BLOCK * scale, scale, values)) {
                    // A crop may cut through a tile. Keep the readable blocks
                    // rather than discarding the entire 64-bit observation.
                    continue
                }
                var diff = 0.0
                for (i in values.indices) diff += values[i] * b.difference[i]
                validMask = validMask or (1L shl bitIndex)
                validBlocks++
                if (diff >= 0.0) word = word or (1L shl bitIndex)
            }
        }
        return if (validBlocks >= 40) TileRead(word, validMask, validBlocks) else null
    }

    private fun sampleBlock(
        luminance: FloatArray,
        width: Int,
        height: Int,
        left: Double,
        top: Double,
        scale: Double,
        out: DoubleArray
    ): Boolean {
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                val px = left + (x + 0.5) * scale - 0.5
                val py = top + (y + 0.5) * scale - 0.5
                if (px < 0.0 || py < 0.0 || px >= width - 1.0 || py >= height - 1.0) return false
                val x0 = px.toInt()
                val y0 = py.toInt()
                val x1 = x0 + 1
                val y1 = y0 + 1
                val fx = px - x0
                val fy = py - y0
                val p00 = luminance[y0 * width + x0].toDouble()
                val p10 = luminance[y0 * width + x1].toDouble()
                val p01 = luminance[y1 * width + x0].toDouble()
                val p11 = luminance[y1 * width + x1].toDouble()
                val topValue = p00 * (1.0 - fx) + p10 * fx
                val bottomValue = p01 * (1.0 - fx) + p11 * fx
                out[y * BLOCK + x] = topValue * (1.0 - fy) + bottomValue * fy
            }
        }
        return true
    }

    private fun match(observed: Long, validMask: Long, encoded: List<Pair<Long, Long>>): Extraction? {
        val available = java.lang.Long.bitCount(validMask)
        if (available < 40) return null
        var bestToken = 0L
        var bestErrors = 65
        var secondErrors = 65
        for ((token, codeword) in encoded) {
            val errors = java.lang.Long.bitCount((observed xor codeword) and validMask)
            if (errors < bestErrors) {
                secondErrors = bestErrors
                bestErrors = errors
                bestToken = token
            } else if (errors < secondErrors) {
                secondErrors = errors
            }
        }
        val allowedErrors = minOf(5, (available * 0.08).toInt())
        if (bestErrors > allowedErrors || secondErrors - bestErrors < 3) return null
        return Extraction(bestToken, (available - bestErrors).toDouble() / available, available - bestErrors)
    }

    private fun encodeToken(token: Long): Long {
        val id = token and 0x000FFFFFL
        val payload = id or (crc16(id).toLong() shl 20)
        var codeword = 0L
        for (group in 0 until 9) {
            val nibble = ((payload ushr (group * 4)) and 0xFL).toInt()
            val d1 = nibble and 1
            val d2 = (nibble ushr 1) and 1
            val d3 = (nibble ushr 2) and 1
            val d4 = (nibble ushr 3) and 1
            val bits = intArrayOf(
                d1 xor d2 xor d4, d1 xor d3 xor d4, d1,
                d2 xor d3 xor d4, d2, d3, d4
            )
            for (i in 0 until 7) if (bits[i] != 0) codeword = codeword or (1L shl (group * 7 + i))
        }
        return codeword or (1L shl 63)
    }

    private fun crc16(value: Long): Int {
        var crc = 0xFFFF
        for (shift in intArrayOf(16, 8, 0)) {
            crc = crc xor (((value ushr shift) and 0xFFL).toInt() shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF
                else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun luma(color: Int): Double =
        0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
}
