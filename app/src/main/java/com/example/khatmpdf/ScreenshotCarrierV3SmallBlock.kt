package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Engine B's independent 16px screenshot carrier for protected PDF pages.
 *
 * It has its own block geometry, synchronization search, Hamming/CRC decoding
 * and recipient-registry check. It is not used for ordinary image files or
 * original-PDF extraction. Resize/JPEG/social-platform resilience must be
 * established by the integration tests; it is not inferred from native tests.
 */
internal object ScreenshotCarrierV3SmallBlock {
    private const val BLOCK = 16
    private const val GRID = 8
    private const val TILE = BLOCK * GRID
    private const val MAX_PIXEL_SHIFT = 0.50
    private const val MAX_COEFFICIENT_ADJUSTMENT = 4.0
    private const val FLAT_TARGET = 24.0
    private const val TEXTURED_TARGET = 52.0

    private data class Basis(val difference: DoubleArray)

    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int, val offsetX: Int = 0, val offsetY: Int = 0)

    private fun basis(): Basis {
        val cosine = Array(BLOCK) { x ->
            DoubleArray(BLOCK) { f -> cos((2.0 * x + 1.0) * f * PI / (2.0 * BLOCK)) }
        }
        val norm = DoubleArray(BLOCK) { f ->
            if (f == 0) 1.0 / sqrt(BLOCK.toDouble()) else sqrt(2.0 / BLOCK.toDouble())
        }
        val diff = DoubleArray(BLOCK * BLOCK)
        for (y in 0 until BLOCK) {
            val aY = norm[2] * cosine[y][2]
            val bY = norm[1] * cosine[y][1]
            for (x in 0 until BLOCK) {
                val aX = norm[1] * cosine[x][1]
                val bX = norm[2] * cosine[x][2]
                diff[y * BLOCK + x] = aX * aY - bX * bY
            }
        }
        return Basis(diff)
    }

    /**
     * Plants only inside the supplied B screenshot region. Flat blocks are not
     * forced to carry a strong mark; all channel changes are bounded.
     */
    fun embedColumn(bitmap: Bitmap, token: Long, marginPx: Int = 0): Int {
        val margin = marginPx.coerceAtLeast(0)
        return embedRegion(bitmap, token, margin, margin, bitmap.width - margin, bitmap.height - margin)
    }

    /** Embed B only inside the dedicated central zone of a protected PDF page. */
    fun embedRegion(
        bitmap: Bitmap,
        token: Long,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int
    ): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        require(token in 1L..0x000F_FFFFL) { "Screenshot recipient ID is outside the supported range" }
        require(left >= 0 && top >= 0 && right <= bitmap.width && bottom <= bitmap.height &&
            right - left >= TILE && bottom - top >= BLOCK * 4) { "B screenshot region is too small" }
        val basis = basis()
        val code = encodeToken(token)
        val blockPixels = IntArray(BLOCK * BLOCK)
        var planted = 0
        var y = top
        var blockRow = 0
        while (y + BLOCK <= bottom) {
            var x = left
            var blockColumn = 0
            while (x + BLOCK <= right) {
                bitmap.getPixels(blockPixels, 0, BLOCK, x, y, BLOCK, BLOCK)
                val bitIndex = (blockRow % GRID) * GRID + (blockColumn % GRID)
                val bit = ((code ushr bitIndex) and 1L) != 0L
                if (embedBlock(blockPixels, basis, bit)) {
                    bitmap.setPixels(blockPixels, 0, BLOCK, x, y, BLOCK, BLOCK)
                    planted++
                }
                x += BLOCK
                blockColumn++
            }
            y += BLOCK
            blockRow++
        }
        require(planted >= 64) {
            "لم تتوفر وحدات كافية لزرع بصمة Screenshot V3-SB بأمان"
        }
        return planted
    }

    private fun embedBlock(pixels: IntArray, basis: Basis, bit: Boolean): Boolean {
        var mean = 0.0
        val carrier = DoubleArray(BLOCK * BLOCK)
        for (i in pixels.indices) {
            val c = pixels[i]
            val v = luma(c)
            carrier[i] = v
            mean += v
        }
        mean /= carrier.size
        var variance = 0.0
        var current = 0.0
        for (i in carrier.indices) {
            val d = carrier[i] - mean
            variance += d * d
            current += carrier[i] * basis.difference[i]
        }
        val contrast = sqrt(variance / carrier.size)
        // Low-texture blocks receive a lower target. This is intentionally
        // conservative: a later crop decoder must prove that the weaker signal
        // remains recoverable before the carrier can be integrated.
        val fraction = (contrast / 48.0).coerceIn(0.0, 1.0)
        val targetMagnitude = FLAT_TARGET + (TEXTURED_TARGET - FLAT_TARGET) * fraction
        val target = if (bit) targetMagnitude else -targetMagnitude
        // Bound the coefficient adjustment so symmetric integer quantization
        // does not turn the sub-pixel carrier into a high-density visible raster.
        val delta = ((target - current) / 2.0).coerceIn(
            -MAX_COEFFICIENT_ADJUSTMENT, MAX_COEFFICIENT_ADJUSTMENT
        )

        var changedPixels = 0
        var achievedCorrelation = 0.0
        for (i in pixels.indices) {
            val old = pixels[i]
            val shift = (delta * basis.difference[i]).coerceIn(-MAX_PIXEL_SHIFT, MAX_PIXEL_SHIFT)
            // Quantize sub-pixel shifts symmetrically. Double.toInt() truncates
            // toward zero and would turn -0.5 into -1 but +0.5 into 0,
            // creating a one-sided darkening bias in the embedded raster.
            val quantizedShift = if (shift >= 0.0) {
                kotlin.math.floor(shift + 0.5).toInt()
            } else {
                kotlin.math.ceil(shift - 0.5).toInt()
            }
            val r = (Color.red(old) + quantizedShift).coerceIn(0, 255)
            val g = (Color.green(old) + quantizedShift).coerceIn(0, 255)
            val b = (Color.blue(old) + quantizedShift).coerceIn(0, 255)
            val updated = Color.argb(Color.alpha(old), r, g, b)
            if (updated != old) changedPixels++
            pixels[i] = updated
            achievedCorrelation += luma(updated) * basis.difference[i]
        }
        // Do not count a block merely because an embedding attempt was made.
        // It must contain a real pixel change and move the coefficient toward
        // the requested bit. This is a minimum integrity check, not a robustness
        // guarantee; the visual and transformed-image gates remain mandatory.
        val direction = if (bit) 1.0 else -1.0
        return changedPixels > 0 && direction * achievedCorrelation > direction * current &&
            direction * achievedCorrelation > 0.0
    }

    /**
     * Independent V3-SB decoder with bounded pixel-origin synchronization.
     * Searches every integer x/y offset in [0,15], then all 64 repetition phases.
     * Scale, rotation, perspective, JPEG and social-platform resilience are not claimed.
     */
    fun extractScreenshot(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 30_000L
    ): Extraction? {
        val minimumDimension = BLOCK * GRID + BLOCK - 1
        if (bitmap.isRecycled || bitmap.width < minimumDimension ||
            bitmap.height < minimumDimension || knownTokens.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("V3-SB: الصورة أصغر من الحد اللازم لمزامنة الإزاحة الجزئية أو لا توجد معرفات مسجلة")
            return null
        }
        val registered = knownTokens.filter { it in 1L..0x000F_FFFFL }.toSet()
        if (registered.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("V3-SB: لا توجد معرفات ضمن نطاق الترميز")
            return null
        }

        val started = System.nanoTime()
        val deadline = if (maxDurationMs > 0L) started + maxDurationMs * 1_000_000L else Long.MAX_VALUE
        val width = bitmap.width
        val height = bitmap.height
        val maxBaseX = width - minimumDimension
        val maxBaseY = height - minimumDimension
        val centerX = (maxBaseX / 2 / BLOCK) * BLOCK
        val centerY = (maxBaseY / 2 / BLOCK) * BLOCK
        val farX = (maxBaseX / BLOCK) * BLOCK
        val farY = (maxBaseY / BLOCK) * BLOCK

        // Center-first fast path, followed by two windows along the raster's
        // longer axis. This is bounded fallback, not exhaustive whole-image scanning.
        val windows = if (width >= height) {
            listOf(
                intArrayOf(centerX, centerY),
                intArrayOf(0, centerY),
                intArrayOf(farX, centerY)
            )
        } else {
            listOf(
                intArrayOf(centerX, centerY),
                intArrayOf(centerX, 0),
                intArrayOf(centerX, farY)
            )
        }.distinctBy { it[0].toString() + ":" + it[1].toString() }

        data class CoarseMatch(
            val token: Long, val confidence: Double,
            val offsetX: Int, val offsetY: Int,
            val baseX: Int, val baseY: Int
        )

        var windowsTested = 0
        for ((windowIndex, base) in windows.withIndex()) {
            val baseX = base[0]
            val baseY = base[1]
            val samplePixels = IntArray(minimumDimension * minimumDimension)
            bitmap.getPixels(samplePixels, 0, minimumDimension, baseX, baseY, minimumDimension, minimumDimension)
            val sampleLuma = DoubleArray(samplePixels.size) { luma(samplePixels[it]) }
            val basis = basis()
            // The 16x16 carrier basis is rank two (a separable DCT-pair
            // difference). Precompute every sliding block correlation once,
            // instead of recalculating 64 overlapping 16x16 blocks for
            // each of the 1,024 possible pixel-origin offsets.
            val sliding = precomputeSlidingCorrelations(sampleLuma, minimumDimension)
            var matched: CoarseMatch? = null
            var tested = 0

            for (offsetY in 0 until BLOCK) {
                for (offsetX in 0 until BLOCK) {
                    if (System.nanoTime() >= deadline) {
                        onProgress?.invoke(99)
                        onDiagnostic?.invoke(
                            "V3-SB: انتهت المهلة أثناء البحث المكاني؛ اكتمل فحص " +
                                windowsTested + " نافذة جزئياً فقط، والنتيجة غير مكتملة."
                        )
                        return null
                    }
                    val correlations = readGridCorrelations(
                        sliding, GRID, GRID, offsetX, offsetY
                    )
                    val candidate = decodeSampledGrid(correlations, GRID, GRID, registered)
                    if (candidate != null) {
                        if (matched != null && matched.token != candidate.token) {
                            onProgress?.invoke(100)
                            onDiagnostic?.invoke("V3-SB: تعارض معرفات مسجلة داخل نافذة البحث الواحدة؛ رُفضت النتيجة")
                            return null
                        }
                        if (matched == null || candidate.confidence > matched.confidence) {
                            matched = CoarseMatch(
                                candidate.token, candidate.confidence, offsetX, offsetY, baseX, baseY
                            )
                        }
                    }
                    tested++
                    val progress = ((windowIndex * BLOCK * BLOCK + tested) * 80 /
                        (windows.size * BLOCK * BLOCK)).coerceIn(1, 80)
                    if (tested % 32 == 0) onProgress?.invoke(progress)
                }
            }
            windowsTested++

            val coarse = matched ?: continue
            // Expand around the tile that actually yielded the candidate.
            val verifyRows = minOf(16, (height - (BLOCK - 1)) / BLOCK)
            val verifyCols = minOf(16, (width - (BLOCK - 1)) / BLOCK)
            val verifyHeight = verifyRows * BLOCK + BLOCK - 1
            val verifyWidth = verifyCols * BLOCK + BLOCK - 1
            val maxVerifyBaseX = ((width - verifyWidth) / BLOCK) * BLOCK
            val maxVerifyBaseY = ((height - verifyHeight) / BLOCK) * BLOCK
            val expandX = ((verifyWidth - minimumDimension) / 2 / BLOCK) * BLOCK
            val expandY = ((verifyHeight - minimumDimension) / 2 / BLOCK) * BLOCK
            val verifyBaseX = (coarse.baseX - expandX).coerceIn(0, maxVerifyBaseX)
            val verifyBaseY = (coarse.baseY - expandY).coerceIn(0, maxVerifyBaseY)
            val verifyPixels = IntArray(verifyWidth * verifyHeight)
            bitmap.getPixels(verifyPixels, 0, verifyWidth, verifyBaseX, verifyBaseY, verifyWidth, verifyHeight)
            val verifyLuma = DoubleArray(verifyPixels.size) { luma(verifyPixels[it]) }
            val verifiedCorrelations = computeGridCorrelations(
                verifyLuma, verifyWidth, verifyRows, verifyCols,
                coarse.offsetX, coarse.offsetY, basis
            )
            val verified = decodeSampledGrid(verifiedCorrelations, verifyRows, verifyCols, registered)
            if (verified == null || verified.token != coarse.token) continue

            val result = verified.copy(
                blocksUsed = verifyRows * verifyCols,
                offsetX = coarse.offsetX,
                offsetY = coarse.offsetY
            )
            // A candidate is returned only after independent multi-block
            // confirmation around its own spatial tile. Stop here to keep the
            // fallback bounded; additional windows are searched only if this
            // candidate fails confirmation.
            onProgress?.invoke(100)
            onDiagnostic?.invoke(
                "V3-SB: تأكد المعرف عبر Hamming وCRC16 والسجل في النافذة المكانية رقم " +
                    (windowIndex + 1) + "؛ جُمعت " + result.blocksUsed +
                    " كتلة، إزاحة أصل الكتل (" + result.offsetX + ", " +
                    result.offsetY + ") بكسل، ثقة " +
                    "%.3f".format(java.util.Locale.US, result.confidence) +
                    ". يتولى منسق B الخارجي إعادة التحجيم؛ ويظل ضغط المنصات قيد الاختبار العملي."
            )
            return result
        }

        onProgress?.invoke(100)
        onDiagnostic?.invoke(
            "V3-SB: لم يتم تأكيد معرف مسجل في النوافذ المكانية المختبرة (" +
                windowsTested + "/" + windows.size + "). الإزاحة تعالج أصل كتل 16×16 فقط؛ " +
                "تتولى طبقة B الخارجية تجارب إعادة التحجيم؛ أما ضغط واتساب وفيسبوك فيحتاج إلى تحقق عملي."
        )
        return null
    }

    private data class SlidingCorrelationMap(
        val startsX: Int,
        val startsY: Int,
        val values: DoubleArray
    )

    /**
     * Compute the DCT-pair response for every 16x16 window in one raster.
     * The basis is separable, so two horizontal projections followed by two
     * vertical projections replace a full 1,024-pixel dot product per window.
     */
    private fun precomputeSlidingCorrelations(
        sampleLuma: DoubleArray,
        sampleWidth: Int
    ): SlidingCorrelationMap {
        val sampleHeight = sampleLuma.size / sampleWidth
        val startsX = sampleWidth - BLOCK + 1
        val startsY = sampleHeight - BLOCK + 1
        require(startsX > 0 && startsY > 0)

        val norm1 = sqrt(2.0 / BLOCK.toDouble())
        val norm2 = sqrt(2.0 / BLOCK.toDouble())
        val cosine1 = DoubleArray(BLOCK) { x ->
            cos((2.0 * x + 1.0) * PI / (2.0 * BLOCK))
        }
        val cosine2 = DoubleArray(BLOCK) { x ->
            cos((2.0 * x + 1.0) * 2.0 * PI / (2.0 * BLOCK))
        }

        val horizontal1 = DoubleArray(sampleHeight * startsX)
        val horizontal2 = DoubleArray(sampleHeight * startsX)
        for (y in 0 until sampleHeight) {
            val rowOffset = y * sampleWidth
            val projectedOffset = y * startsX
            for (x0 in 0 until startsX) {
                var first = 0.0
                var second = 0.0
                for (px in 0 until BLOCK) {
                    val value = sampleLuma[rowOffset + x0 + px]
                    first += value * norm1 * cosine1[px]
                    second += value * norm2 * cosine2[px]
                }
                horizontal1[projectedOffset + x0] = first
                horizontal2[projectedOffset + x0] = second
            }
        }

        val values = DoubleArray(startsX * startsY)
        for (y0 in 0 until startsY) {
            val outOffset = y0 * startsX
            for (x0 in 0 until startsX) {
                var first = 0.0
                var second = 0.0
                for (py in 0 until BLOCK) {
                    val index = (y0 + py) * startsX + x0
                    first += horizontal1[index] * norm2 * cosine2[py]
                    second += horizontal2[index] * norm1 * cosine1[py]
                }
                values[outOffset + x0] = first - second
            }
        }
        return SlidingCorrelationMap(startsX, startsY, values)
    }

    private fun readGridCorrelations(
        sliding: SlidingCorrelationMap,
        blockRows: Int,
        blockCols: Int,
        offsetX: Int,
        offsetY: Int
    ): DoubleArray {
        val correlations = DoubleArray(blockRows * blockCols)
        var index = 0
        for (by in 0 until blockRows) {
            for (bx in 0 until blockCols) {
                val x = offsetX + bx * BLOCK
                val y = offsetY + by * BLOCK
                require(x < sliding.startsX && y < sliding.startsY) {
                    "Requested carrier grid exceeds precomputed sliding raster"
                }
                correlations[index++] = sliding.values[y * sliding.startsX + x]
            }
        }
        return correlations
    }

    internal fun slidingCorrelationParityErrorForTest(
        sampleLuma: DoubleArray,
        sampleWidth: Int,
        offsetX: Int,
        offsetY: Int
    ): Double {
        val transform = basis()
        val sliding = precomputeSlidingCorrelations(sampleLuma, sampleWidth)
        val fast = readGridCorrelations(sliding, GRID, GRID, offsetX, offsetY)
        val direct = computeGridCorrelations(
            sampleLuma, sampleWidth, GRID, GRID, offsetX, offsetY, transform
        )
        return fast.indices.maxOf { kotlin.math.abs(fast[it] - direct[it]) }
    }

    private fun computeGridCorrelations(
        sampleLuma: DoubleArray,
        sampleWidth: Int,
        blockRows: Int,
        blockCols: Int,
        offsetX: Int,
        offsetY: Int,
        basis: Basis
    ): DoubleArray {
        val correlations = DoubleArray(blockRows * blockCols)
        var index = 0
        for (by in 0 until blockRows) {
            for (bx in 0 until blockCols) {
                var correlation = 0.0
                for (py in 0 until BLOCK) {
                    val rowStart = (offsetY + by * BLOCK + py) * sampleWidth +
                        offsetX + bx * BLOCK
                    val basisStart = py * BLOCK
                    for (px in 0 until BLOCK) {
                        correlation += sampleLuma[rowStart + px] * basis.difference[basisStart + px]
                    }
                }
                correlations[index++] = correlation
            }
        }
        return correlations
    }

    /**
     * Aggregate repeated observations by modulo-8 cell, then require the same
     * registered token to pass Hamming decoding and CRC16 for a phase.
     */
    private fun decodeSampledGrid(
        correlations: DoubleArray,
        blockRows: Int,
        blockCols: Int,
        registered: Set<Long>
    ): Extraction? {
        var match: Extraction? = null
        val votes = DoubleArray(64)
        val weights = DoubleArray(64)
        val observations = IntArray(64)
        val observed = IntArray(64)
        val minimumRepeatsPerCell = if (blockRows * blockCols >= 256) 2 else 1
        for (phaseY in 0 until GRID) {
            for (phaseX in 0 until GRID) {
                java.util.Arrays.fill(votes, 0.0)
                java.util.Arrays.fill(weights, 0.0)
                java.util.Arrays.fill(observations, 0)
                java.util.Arrays.fill(observed, -1)
                for (by in 0 until blockRows) {
                    for (bx in 0 until blockCols) {
                        val correlation = correlations[by * blockCols + bx]
                        val magnitude = kotlin.math.abs(correlation)
                        if (magnitude > 0.01) {
                            val cell = ((by + phaseY) % GRID) * GRID + ((bx + phaseX) % GRID)
                            votes[cell] += if (correlation >= 0.0) magnitude else -magnitude
                            weights[cell] += magnitude
                            observations[cell]++
                        }
                    }
                }

                for (index in 0 until 64) {
                    observed[index] = if (observations[index] < minimumRepeatsPerCell) -1
                    else if (votes[index] >= 0.0) 1 else 0
                }
                if (observed.count { it >= 0 } < 56 || observed[63] != 1) continue
                val decoded = decodeToken(observed) ?: continue
                if (decoded !in registered) continue

                var confidence = 0.0
                for (i in 0 until 64) {
                    if (weights[i] > 0.0) {
                        confidence += (kotlin.math.abs(votes[i]) / weights[i]).coerceIn(0.0, 1.0)
                    }
                }
                val candidate = Extraction(decoded, confidence / 64.0, blockRows * blockCols)
                if (match != null && match.token != decoded) return null
                if (match == null || candidate.confidence > match.confidence) match = candidate
            }
        }
        return match
    }

    /**
     * Bounded-distance Hamming decoder with erasure support.
     * It corrects one known-bit error, or up to two erased bits per 7-bit
     * group, but never guesses when the distance bound is exceeded.
     */
    internal fun decodeToken(observed: IntArray): Long? {
        if (observed.size != 64 || observed[63] != 1) return null
        var payload = 0L
        for (group in 0 until 9) {
            val start = group * 7
            val received = IntArray(7) { observed[start + it] }
            if (received.any { it !in -1..1 }) return null
            val erasures = received.count { it == -1 }
            if (erasures > 2) return null

            var selectedNibble = -1
            var selectedCandidates = 0
            for (candidate in 0 until 16) {
                val candidateBits = encodeNibble(candidate)
                var errors = 0
                for (i in 0 until 7) {
                    if (received[i] != -1 && received[i] != candidateBits[i]) errors++
                }
                // Hamming distance 3: uniquely correct only when 2e+s < 3.
                if (2 * errors + erasures < 3) {
                    selectedNibble = candidate
                    selectedCandidates++
                }
            }
            if (selectedCandidates != 1 || selectedNibble < 0) return null
            payload = payload or (selectedNibble.toLong() shl (group * 4))
        }
        val id = payload and 0x000F_FFFFL
        val storedCrc = ((payload ushr 20) and 0xFFFFL).toInt()
        if (id == 0L || crc16(id) != storedCrc) return null
        return id
    }

    private fun encodeNibble(nibble: Int): IntArray {
        val d1 = nibble and 1
        val d2 = (nibble ushr 1) and 1
        val d3 = (nibble ushr 2) and 1
        val d4 = (nibble ushr 3) and 1
        return intArrayOf(
            d1 xor d2 xor d4, d1 xor d3 xor d4, d1,
            d2 xor d3 xor d4, d2, d3, d4
        )
    }

    internal fun encodeToken(token: Long): Long {
        require(token in 1L..0x000F_FFFFL) { "Recipient ID is outside the V3-SB 20-bit range" }
        val payload = token or (crc16(token).toLong() shl 20)
        var codeword = 0L
        for (group in 0 until 9) {
            val nibble = ((payload ushr (group * 4)) and 0xFL).toInt()
            val bits = encodeNibble(nibble)
            for (i in 0 until 7) {
                if (bits[i] != 0) codeword = codeword or (1L shl (group * 7 + i))
            }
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
