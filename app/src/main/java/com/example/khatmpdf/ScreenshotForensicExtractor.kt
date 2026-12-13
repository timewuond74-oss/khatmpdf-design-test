package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Extraction-only screenshot recovery engine for existing V1 8x8 DCT marks.
 *
 * Each 64-pixel tile carries the same 64-bit recipient token. Repetition
 * allows a cropped region to retain a decodable copy. Extraction searches
 * block sizes and pixel phases to tolerate moderate rescaling and offsets.
 *
 * This is a practical signal-processing layer, not an unbreakable DRM system.
 * Severe crop, perspective, re-photography, denoising or content replacement
 * can still destroy the signal.
 */
internal object ScreenshotForensicExtractor {
    private const val EMBED_BLOCK = 8
    private const val TILE_BLOCKS = 8
    private const val COEFF_A_U = 2
    private const val COEFF_A_V = 3
    private const val COEFF_B_U = 3
    private const val COEFF_B_V = 2
    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)

    private data class Basis(val n: Int, val cosine: Array<DoubleArray>, val norm: DoubleArray)

    private fun basis(n: Int): Basis {
        val cosine = Array(n) { x ->
            DoubleArray(n) { frequency ->
                cos((2.0 * x + 1.0) * frequency * PI / (2.0 * n))
            }
        }
        val norm = DoubleArray(n) { frequency ->
            if (frequency == 0) 1.0 / sqrt(n.toDouble()) else sqrt(2.0 / n.toDouble())
        }
        return Basis(n, cosine, norm)
    }

    /**
     * Search candidate block scales and pixel phases. Repeated 8x8 tiles mean
     * any surviving complete tile can contribute a complete recipient token.
     */
    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        maxDurationMs: Long = 60_000L,
        onDiagnostic: ((String) -> Unit)? = null
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled || bitmap.width < 16 || bitmap.height < 16) {
            onProgress?.invoke(100)
            return null
        }

        val width = bitmap.width
        val height = bitmap.height
        val rowPixels = IntArray(width)
        val luminance = FloatArray(width * height)
        for (y in 0 until height) {
            bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
            val rowOffset = y * width
            for (x in 0 until width) {
                luminance[rowOffset + x] = luma(rowPixels[x]).toFloat()
            }
        }
        val transform = basis(EMBED_BLOCK)
        val sampledValues = DoubleArray(EMBED_BLOCK * EMBED_BLOCK)
        val encodedTokens = knownTokens.map { token -> token to encodeToken(token) }

        // Screenshot captures commonly reduce the embedded raster to a
        // substantially smaller scale than the original file. Search that
        // range first; ordering candidates around 1.0 used to spend the
        // deadline on irrelevant scales before reaching screenshot scales.
        val preferred = preferredScale.takeIf { it.isFinite() && it in 0.15..3.0 } ?: 1.0
        val screenshotScales = ArrayList<Double>()
        var screenshotScale = 0.15
        while (screenshotScale <= 1.000001) {
            screenshotScales.add(screenshotScale)
            screenshotScale += 0.01
        }

        val candidates = ArrayList<Double>()
        var scale = 0.35
        while (scale <= 2.500001) {
            candidates.add(scale)
            scale += 0.05
        }
        val scales = ArrayList<Double>()
        // Scan larger scales first: they are cheaper and often match captures
        // that preserve most of the original raster dimensions.
        screenshotScales.asReversed().forEach { candidate ->
            if (scales.none { abs(it - candidate) < 0.001 }) scales.add(candidate)
        }
        if (scales.none { abs(it - preferred) < 0.001 }) scales.add(preferred)
        candidates
            .filter { candidate -> scales.none { abs(it - candidate) < 0.001 } }
            .sortedBy { abs(it - preferred) }
            .forEach { scales.add(it) }

        val startedNs = System.nanoTime()
        val deadlineNs = if (maxDurationMs > 0L) startedNs + maxDurationMs * 1_000_000L else Long.MAX_VALUE
        var phaseStartedNs = startedNs
        var lastScale = 0.0
        var completedScales = 0
        onDiagnostic?.invoke("تشخيص محرك اللقطة الكاملة: أبعاد الصورة ${width}×${height}، عدد المعرفات ${knownTokens.size}")

        // PDF pages displayed inside a phone screenshot are commonly
        // rendered at fractional scales. Refine the likely small-page range
        // around the portrait page center before spending the deadline on
        // the broad 0.01 scale sweep. This changes extraction search only.
        var refinedScale = 0.35
        var refinedAttempts = 0
        onDiagnostic?.invoke("المرحلة 1: تحسين المقياس المركزي 0.350–0.385")
        while (refinedScale <= 0.385001 && System.nanoTime() < deadlineNs) {
            refinedAttempts++
            val blockSpan = EMBED_BLOCK * refinedScale
            val centered = extractAtScale(
                luminance, width, height, refinedScale, transform, sampledValues, encodedTokens,
                centerOnly = true,
                offsetStep = 0.5,
                maxOffsetX = blockSpan,
                maxOffsetY = blockSpan,
                deadlineNs = deadlineNs,
                centerXFraction = 0.5,
                centerYFraction = 0.45
            )
            if (centered != null) {
                onProgress?.invoke(100)
                return centered
            }
            refinedScale += 0.0025
        }

        onDiagnostic?.invoke("انتهت المرحلة 1: محاولات $refinedAttempts؛ الزمن ${(System.nanoTime() - phaseStartedNs) / 1_000_000L}ms")
        phaseStartedNs = System.nanoTime()
        // Probe the center at fine screenshot scales before the expensive
        // whole-image scan. One-pixel phase steps are required here because
        // the scaled 8-pixel DCT blocks can be only 1.6-6.4 pixels wide.
        for (candidateScale in screenshotScales) {
            if (System.nanoTime() >= deadlineNs) break
            val blockSpan = EMBED_BLOCK * candidateScale
            val fineStep = if (candidateScale <= 0.50) 0.5 else 1.0
            onDiagnostic?.invoke("فحص المحاذاة المركزية — مقياس ${String.format("%.2f", candidateScale)}، خطوة ${fineStep} بكسل")
            val centered = extractAtScale(
                luminance, width, height, candidateScale, transform, sampledValues, encodedTokens,
                centerOnly = true,
                offsetStep = fineStep,
                maxOffsetX = blockSpan,
                maxOffsetY = blockSpan,
                deadlineNs = deadlineNs
            )
            if (centered != null) {
                onProgress?.invoke(100)
                return centered
            }
        }

        onDiagnostic?.invoke("انتهت المرحلة 2: الزمن ${(System.nanoTime() - phaseStartedNs) / 1_000_000L}ms؛ بدء مراكز الصفحة")
        phaseStartedNs = System.nanoTime()
        // A phone screenshot often contains status/navigation bars and viewer
        // chrome, so the PDF page center is not the bitmap center. Probe
        // additional portrait-page centers before the expensive full-canvas scan.
        for (pageCenterY in listOf(0.35, 0.45, 0.55, 0.65)) {
            for (candidateScale in screenshotScales) {
                if (System.nanoTime() >= deadlineNs) break
                val blockSpan = EMBED_BLOCK * candidateScale
                val fineStep = if (candidateScale <= 0.50) 0.5 else 1.0
                val centered = extractAtScale(
                    luminance, width, height, candidateScale, transform, sampledValues, encodedTokens,
                    centerOnly = true,
                    offsetStep = fineStep,
                    maxOffsetX = blockSpan,
                    maxOffsetY = blockSpan,
                    deadlineNs = deadlineNs,
                    centerXFraction = 0.5,
                    centerYFraction = pageCenterY
                )
                if (centered != null) {
                    onProgress?.invoke(100)
                    return centered
                }
            }
        }

        onDiagnostic?.invoke("انتهت المرحلة 3: الزمن ${(System.nanoTime() - phaseStartedNs) / 1_000_000L}ms؛ بدء المقياس الأصلي")
        phaseStartedNs = System.nanoTime()
        // Keep the exact preferred-scale probe for original files after the
        // screenshot-focused probe, without changing the embedding algorithm.
        val preferredBlockSpan = EMBED_BLOCK * preferred
        if (preferredBlockSpan >= 1.0 && System.nanoTime() < deadlineNs) {
            val centered = extractAtScale(
                luminance, width, height, preferred, transform, sampledValues, encodedTokens,
                centerOnly = true,
                offsetStep = 1.0,
                maxOffsetX = preferredBlockSpan,
                maxOffsetY = preferredBlockSpan,
                deadlineNs = deadlineNs
            )
            if (centered != null) {
                onProgress?.invoke(100)
                return centered
            }
        }

        onDiagnostic?.invoke("انتهت المرحلة 4: الزمن ${(System.nanoTime() - phaseStartedNs) / 1_000_000L}ms؛ بدء المسح الشامل ${scales.size} مقياساً")
        phaseStartedNs = System.nanoTime()
        for ((index, candidateScale) in scales.withIndex()) {
            if (System.nanoTime() >= deadlineNs) {
                onProgress?.invoke(99)
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                onDiagnostic?.invoke(
                    "انتهت مهلة محرك التوافق بعد ${elapsedMs}ms عند المقياس ${String.format("%.2f", candidateScale)}؛ اكتملت $completedScales من ${scales.size} مقاييس"
                )
                return null
            }
            val fineStep = if (candidateScale <= 0.50) 0.5 else 1.0
            lastScale = candidateScale
            onDiagnostic?.invoke("المسح الشامل — مقياس ${String.format("%.2f", candidateScale)}، خطوة ${fineStep} بكسل")
            val found = extractAtScale(
                luminance, width, height, candidateScale, transform, sampledValues, encodedTokens,
                // Half-pixel phase refinement at small scales improves alignment
                // after screenshot downsampling without changing embedding or CRC.
                offsetStep = fineStep,
                deadlineNs = deadlineNs
            )
            if (System.nanoTime() >= deadlineNs) {
                onProgress?.invoke(99)
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                onDiagnostic?.invoke(
                    "انتهت مهلة محرك التوافق بعد ${elapsedMs}ms أثناء فحص المقياس ${String.format("%.2f", candidateScale)}؛ اكتملت $completedScales من ${scales.size} مقاييس"
                )
                return null
            }
            completedScales = index + 1
            onProgress?.invoke(((index + 1) * 100 / scales.size).coerceIn(0, 100))
            if (found != null) {
                onProgress?.invoke(100)
                return found
            }
        }
        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
        onProgress?.invoke(100)
        onDiagnostic?.invoke(
            "اكتمل البحث في محرك التوافق دون تطابق بعد ${elapsedMs}ms؛ اكتملت $completedScales من ${scales.size} مقاييس في المسح الشامل؛ آخر مقياس ${String.format("%.2f", lastScale)}"
        )
        return null
    }

    /**
     * Scan overlapping windows across the entire candidate image, not only
     * its four corners. A screenshot can place the marked image anywhere
     * inside the canvas; 4-block strides provide overlap while keeping the
     * spatial search substantially cheaper than testing every block origin.
     * Always include the final edge-aligned window.
     */
    /**
     * Bounded compatibility scan for legacy V1 marks.
     * It checks the central repeated tile at expected image/PDF downsample ratios.
     */
    fun extractFast(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled || bitmap.width < 16 || bitmap.height < 16) {
            onProgress?.invoke(100)
            return null
        }
        val width = bitmap.width
        val height = bitmap.height
        val rowPixels = IntArray(width)
        val luminance = FloatArray(width * height)
        for (y in 0 until height) {
            bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
            val rowOffset = y * width
            for (x in 0 until width) luminance[rowOffset + x] = luma(rowPixels[x]).toFloat()
        }
        val transform = basis(EMBED_BLOCK)
        val sampledValues = DoubleArray(EMBED_BLOCK * EMBED_BLOCK)
        val encodedTokens = knownTokens.map { token -> token to encodeToken(token) }
        val scales = (listOf(preferredScale) + listOf(1.0, 2.0, 2.0 / 3.0, 0.8, 0.6, 0.5, 0.75, 0.9))
            .filter { it in 0.25..3.0 }
            .distinct()
            .toDoubleArray()
        for ((index, scale) in scales.withIndex()) {
            val blockSpan = EMBED_BLOCK * scale
            val offsetLimit = if (index == 0) 0.01 else blockSpan
            val found = extractAtScale(
                luminance, width, height, scale, transform, sampledValues, encodedTokens,
                centerOnly = true, offsetStep = 1.0,
                maxOffsetX = offsetLimit, maxOffsetY = offsetLimit
            )
            onProgress?.invoke((index + 1) * 100 / scales.size)
            if (found != null) { onProgress?.invoke(100); return found }
        }
        onProgress?.invoke(100)
        return null
    }

    private fun windowStarts(blockCount: Int): List<Int> {
        if (blockCount <= TILE_BLOCKS) return listOf(0)
        val last = blockCount - TILE_BLOCKS
        val starts = ArrayList<Int>()
        var start = 0
        while (start < last) {
            starts.add(start)
            start += TILE_BLOCKS / 2
        }
        if (starts.lastOrNull() != last) starts.add(last)
        return starts
    }

    /**
     * Evaluate each sampled 8x8 block only once for a given scale/phase.
     * The resulting bit grid is then reused by every overlapping 8x8 window.
     * This avoids recalculating the same DCT coefficients for neighboring windows.
     */
    private fun extractAtScale(
        luminance: FloatArray,
        width: Int,
        height: Int,
        scale: Double,
        transform: Basis,
        sampledValues: DoubleArray,
        encodedTokens: List<Pair<Long, Long>>,
        centerOnly: Boolean = false,
        offsetStep: Double = 1.0,
        maxOffsetX: Double = Double.POSITIVE_INFINITY,
        maxOffsetY: Double = Double.POSITIVE_INFINITY,
        deadlineNs: Long = Long.MAX_VALUE,
        centerXFraction: Double = 0.5,
        centerYFraction: Double = 0.5
    ): Extraction? {
        val blockSpan = EMBED_BLOCK * scale
        if (width < blockSpan * 6.0 || height < blockSpan * 6.0) return null

        var offsetY = 0.0
        while (offsetY < minOf(blockSpan, maxOffsetY) && offsetY + blockSpan * 6.0 <= height) {
            if (System.nanoTime() >= deadlineNs) return null
            var offsetX = 0.0
            while (offsetX < minOf(blockSpan, maxOffsetX) && offsetX + blockSpan * 6.0 <= width) {
                if (System.nanoTime() >= deadlineNs) return null
                val blocksX = ((width - offsetX) / blockSpan).toInt()
                val blocksY = ((height - offsetY) / blockSpan).toInt()
                if (blocksX >= 6 && blocksY >= 6) {
                    // -1 means that this sampled block falls outside the usable image area.
                    val bitGrid = IntArray(if (centerOnly) TILE_BLOCKS * TILE_BLOCKS else blocksX * blocksY) { -1 }
                    val candidateYStarts = if (centerOnly && blocksY >= TILE_BLOCKS)
                        listOf(((blocksY * centerYFraction).toInt() - TILE_BLOCKS / 2)
                            .coerceIn(0, blocksY - TILE_BLOCKS)) else windowStarts(blocksY)
                    val candidateXStarts = if (centerOnly && blocksX >= TILE_BLOCKS)
                        listOf(((blocksX * centerXFraction).toInt() - TILE_BLOCKS / 2)
                            .coerceIn(0, blocksX - TILE_BLOCKS)) else windowStarts(blocksX)
                    val firstGridY = if (centerOnly) candidateYStarts.first() else 0
                    val lastGridY = if (centerOnly) minOf(blocksY, firstGridY + TILE_BLOCKS) else blocksY
                    val firstGridX = if (centerOnly) candidateXStarts.first() else 0
                    val lastGridX = if (centerOnly) minOf(blocksX, firstGridX + TILE_BLOCKS) else blocksX

                    // Legacy fast path calculates only the selected central 8x8 tile.
                    for (gridY in firstGridY until lastGridY) {
                        if (System.nanoTime() >= deadlineNs) return null
                        val blockTop = offsetY + gridY * blockSpan
                        for (gridX in firstGridX until lastGridX) {
                            if ((gridX and 31) == 0 && System.nanoTime() >= deadlineNs) return null
                            val blockLeft = offsetX + gridX * blockSpan
                            if (!sampleScaledBlock(
                                    luminance, width, height,
                                    blockLeft, blockTop, scale, sampledValues
                                )) continue
                            val diff = coefficientDifference(sampledValues, transform)
                            val bitIndex = if (centerOnly) {
                                (gridY - firstGridY) * TILE_BLOCKS + (gridX - firstGridX)
                            } else {
                                gridY * blocksX + gridX
                            }
                            bitGrid[bitIndex] = if (diff >= 0.0) 1 else 0
                        }
                    }

                    for (startY in candidateYStarts) {
                        if (System.nanoTime() >= deadlineNs) return null
                        for (startX in candidateXStarts) {
                            if (System.nanoTime() >= deadlineNs) return null
                            val observed = IntArray(64) { -1 }
                            val ones = IntArray(64)
                            val zeros = IntArray(64)
                            var used = 0
                            for (by in 0 until TILE_BLOCKS) {
                                val gridY = startY + by
                                if (gridY >= blocksY) continue
                                for (bx in 0 until TILE_BLOCKS) {
                                    val gridX = startX + bx
                                    if (gridX >= blocksX) continue
                                    val storageIndex = if (centerOnly) {
                                        (gridY - firstGridY) * TILE_BLOCKS + (gridX - firstGridX)
                                    } else {
                                        gridY * blocksX + gridX
                                    }
                                    val bit = bitGrid[storageIndex]
                                    if (bit < 0) continue
                                    val bitIndex = by * TILE_BLOCKS + bx
                                    observed[bitIndex] = bit
                                    if (bit == 1) ones[bitIndex] = 1 else zeros[bitIndex] = 1
                                    used++
                                }
                            }
                            if (used < 36) continue

                            if (used == 64) {
                                val complete = decodeVotes(ones, zeros, used, encodedTokens)
                                if (complete != null) return complete
                            }
                            val partial = matchPartialCodeword(observed, used, encodedTokens)
                            if (partial != null) return partial
                        }
                    }
                }
                offsetX += offsetStep
            }
            offsetY += offsetStep
        }
        return null
    }

    /** Compute the two-coefficient difference in one pass over the 8x8 block. */
    private fun coefficientDifference(values: DoubleArray, b: Basis): Double {
        var sum = 0.0
        for (y in 0 until b.n) {
            val cyA = b.norm[COEFF_A_V] * b.cosine[y][COEFF_A_V]
            val cyB = b.norm[COEFF_B_V] * b.cosine[y][COEFF_B_V]
            for (x in 0 until b.n) {
                val cxA = b.norm[COEFF_A_U] * b.cosine[x][COEFF_A_U]
                val cxB = b.norm[COEFF_B_U] * b.cosine[x][COEFF_B_U]
                sum += values[y * b.n + x] * (cxA * cyA - cxB * cyB)
            }
        }
        return sum
    }

    private fun matchPartialCodeword(
        observed: IntArray,
        used: Int,
        encodedTokens: List<Pair<Long, Long>>
    ): Extraction? {
        if (used < 36 || encodedTokens.isEmpty()) return null
        val maxErrors = when {
            used >= 56 -> 3
            used >= 48 -> 2
            used >= 40 -> 1
            else -> 0
        }
        var best: Extraction? = null
        for (shiftY in 0 until 8) {
            for (shiftX in 0 until 8) {
                var observedWord = 0L
                var validMask = 0L
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val sourceBit = ((y + shiftY) % 8) * 8 + ((x + shiftX) % 8)
                        val actual = observed[sourceBit]
                        if (actual < 0) continue
                        val destinationMask = 1L shl (y * 8 + x)
                        validMask = validMask or destinationMask
                        if (actual == 1) observedWord = observedWord or destinationMask
                    }
                }
                var topToken = 0L
                var topMatches = -1
                var secondMatches = -1
                for ((token, codeword) in encodedTokens) {
                    val errors = java.lang.Long.bitCount((observedWord xor codeword) and validMask)
                    val matches = used - errors
                    if (matches > topMatches) {
                        secondMatches = topMatches
                        topMatches = matches
                        topToken = token
                    } else if (matches > secondMatches) {
                        secondMatches = matches
                    }
                }
                val errors = used - topMatches
                val uniqueMargin = if (secondMatches < 0) Int.MAX_VALUE else topMatches - secondMatches
                if (errors <= maxErrors && uniqueMargin >= 3) {
                    return Extraction(topToken, topMatches.toDouble() / used, used)
                }
            }
        }
        return best
    }

    private fun sampleScaledBlock(
        luminance: FloatArray,
        width: Int,
        height: Int,
        left: Double,
        top: Double,
        scale: Double,
        out: DoubleArray
    ): Boolean {
        for (y in 0 until EMBED_BLOCK) {
            for (x in 0 until EMBED_BLOCK) {
                val px = left + (x + 0.5) * scale - 0.5
                val py = top + (y + 0.5) * scale - 0.5
                if (px < 0.0 || py < 0.0 || px > width - 1.0 || py > height - 1.0) return false
                val x0 = px.toInt()
                val y0 = py.toInt()
                val x1 = minOf(x0 + 1, width - 1)
                val y1 = minOf(y0 + 1, height - 1)
                val fx = px - x0
                val fy = py - y0
                val c00 = luminance[y0 * width + x0].toDouble()
                val c10 = luminance[y0 * width + x1].toDouble()
                val c01 = luminance[y1 * width + x0].toDouble()
                val c11 = luminance[y1 * width + x1].toDouble()
                val topValue = c00 * (1.0 - fx) + c10 * fx
                val bottomValue = c01 * (1.0 - fx) + c11 * fx
                out[y * EMBED_BLOCK + x] = topValue * (1.0 - fy) + bottomValue * fy
            }
        }
        return true
    }

    private fun luma(color: Int): Double =
        0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)

    private fun decodeVotes(ones: IntArray, zeros: IntArray, used: Int, encodedTokens: List<Pair<Long, Long>>): Extraction? {
        if (used < 64) return null
        var observed = 0L
        var decisive = 0
        for (bit in 0 until 64) {
            val total = ones[bit] + zeros[bit]
            if (total == 0) return null
            if (ones[bit] > zeros[bit]) observed = observed or (1L shl bit)
            if (abs(ones[bit] - zeros[bit]).toDouble() / total >= 0.15) decisive++
        }
        val confidence = decisive / 64.0
        if (confidence < 0.45) return null

        var best: Extraction? = null
        // A crop may begin at any position inside the repeated 8x8 tile.
        // Try all 2-D cyclic phases, then correct bit errors with Hamming(7,4).
        for (shiftY in 0 until 8) {
            for (shiftX in 0 until 8) {
                var codeword = 0L
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val sourceBit = ((y + shiftY) % 8) * 8 + ((x + shiftX) % 8)
                        if (((observed ushr sourceBit) and 1L) != 0L) {
                            codeword = codeword or (1L shl (y * 8 + x))
                        }
                    }
                }
                // The fixed marker bit moves with the cyclic grid phase.
                // Validate it only after the candidate grid has been rotated.
                if (((codeword ushr 63) and 1L) == 0L) continue
                val decoded = decodeHammingPayload(codeword) ?: continue
                if (encodedTokens.none { it.first == decoded.first }) continue
                val candidate = Extraction(decoded.first, confidence, used - decoded.second)
                if (best == null || candidate.blocksUsed > best!!.blocksUsed) best = candidate
            }
        }
        return best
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
                d1 xor d2 xor d4,
                d1 xor d3 xor d4,
                d1,
                d2 xor d3 xor d4,
                d2,
                d3,
                d4
            )
            for (i in 0 until 7) if (bits[i] != 0) {
                codeword = codeword or (1L shl (group * 7 + i))
            }
        }
        return codeword or (1L shl 63)
    }

    /** Returns payload and the number of corrected Hamming bits, or null on CRC failure. */
    private fun decodeHammingPayload(codeword: Long): Pair<Long, Int>? {
        var payload = 0L
        var corrections = 0
        for (group in 0 until 9) {
            val bits = IntArray(7) { i -> ((codeword ushr (group * 7 + i)) and 1L).toInt() }
            val s1 = bits[0] xor bits[2] xor bits[4] xor bits[6]
            val s2 = bits[1] xor bits[2] xor bits[5] xor bits[6]
            val s4 = bits[3] xor bits[4] xor bits[5] xor bits[6]
            val errorPosition = s1 + (s2 shl 1) + (s4 shl 2)
            if (errorPosition in 1..7) {
                bits[errorPosition - 1] = bits[errorPosition - 1] xor 1
                corrections++
            }
            val nibble = bits[2] or (bits[4] shl 1) or (bits[5] shl 2) or (bits[6] shl 3)
            payload = payload or (nibble.toLong() shl (group * 4))
        }
        val id = payload and 0x000FFFFFL
        val storedCrc = ((payload ushr 20) and 0xFFFFL).toInt()
        if (storedCrc != crc16(id)) return null
        return id to corrections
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

}
