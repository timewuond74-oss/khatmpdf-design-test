package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Current forensic watermark format.
 *
 * A 64-bit error-corrected recipient word is embedded in 8x8 blocks of
 * 16x16 pixels. The complete 128x128 tile is repeated over the image.
 * Extraction searches scale and block phase, then validates the decoded
 * recipient ID against the locally registered token set and CRC.
 */
internal object ForensicWatermarkV2 {
    private const val BLOCK = 16
    private const val BLOCKS_PER_TILE = 8
    private const val TILE = BLOCK * BLOCKS_PER_TILE
    private const val A_U = 1
    private const val A_V = 0
    private const val B_U = 0
    private const val B_V = 1
    private const val EMBED_MARGIN = 13.0
    private const val MIN_READ_MARGIN = 2.0
    private const val MAX_SEARCH_CANDIDATES = 1800
    private const val SEARCH_BUDGET_NS = 5_000_000_000L

    data class Extraction(val token: Long, val confidence: Double, val blocksUsed: Int)
    private data class Basis(val cosine: Array<DoubleArray>, val norm: DoubleArray)
    private data class SearchPlan(val scale: Double, val phaseStep: Double, val phaseCount: Int, val includeNeighbor: Boolean)

    private val basis: Basis by lazy {
        val cosine = Array(BLOCK) { x ->
            DoubleArray(BLOCK) { f ->
                cos((2.0 * x + 1.0) * f * PI / (2.0 * BLOCK))
            }
        }
        val norm = DoubleArray(BLOCK) { f ->
            if (f == 0) 1.0 / sqrt(BLOCK.toDouble()) else sqrt(2.0 / BLOCK.toDouble())
        }
        Basis(cosine, norm)
    }

    /**
     * Returns the number of complete 128x128 tiles whose 64 payload blocks
     * were all written and read back with the requested coefficient polarity.
     */
    fun embed(bitmap: Bitmap, token: Long): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        require(bitmap.width >= TILE && bitmap.height >= TILE) {
            "الصورة أصغر من الحد الأدنى اللازم لزرع البصمة الجنائية (128×128)"
        }

        val encoded = encodeToken(token)
        val tilePixels = IntArray(TILE * TILE)
        var completeTiles = 0
        var top = 0
        while (top + TILE <= bitmap.height) {
            var left = 0
            while (left + TILE <= bitmap.width) {
                bitmap.getPixels(tilePixels, 0, TILE, left, top, TILE, TILE)
                var tileComplete = true
                for (by in 0 until BLOCKS_PER_TILE) {
                    for (bx in 0 until BLOCKS_PER_TILE) {
                        val bitIndex = by * BLOCKS_PER_TILE + bx
                        val bit = ((encoded ushr bitIndex) and 1L) != 0L
                        if (!embedBlock(tilePixels, TILE, bx * BLOCK, by * BLOCK, bit)) {
                            tileComplete = false
                        }
                    }
                }
                bitmap.setPixels(tilePixels, 0, TILE, left, top, TILE, TILE)
                if (tileComplete) completeTiles++
                left += TILE
            }
            top += TILE
        }
        require(completeTiles > 0) {
            "تعذر زرع كتلة كاملة من البصمة؛ تفاصيل الصورة أو تباينها غير كافٍ"
        }
        return completeTiles
    }

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        preferredScale: Double = 1.0,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled ||
            bitmap.width < 48 || bitmap.height < 48) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("تعذر بدء التحليل: لا توجد رموز مستلمين أو أن أبعاد المنطقة غير كافية")
            return null
        }

        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val samples = DoubleArray(BLOCK * BLOCK)

        // Put the two expected original-file ratios first:
        // 3600px -> 2400px and 4800px -> 2400px images, and
        // 3x PDF embedding rendered at 2x (approximately 0.667).
        // Broader scales follow for resized screenshots and cropped copies.
        // Coarse search covers the full scale range with 2-pixel phase steps.
        // Fine search checks the two nearest scales plus 0.50 (common for PDF screenshots).
        // Every V3 tile is repeated in the protected inner region, so probes stay centered.
        val scales = doubleArrayOf(0.40, 0.50, 0.56, 0.63, 2.0 / 3.0, 0.80, 1.00, 1.25)
        val coarsePlans: List<SearchPlan> = scales.toList().mapNotNull { scale ->
            val tileSize = TILE * scale
            if (width < tileSize || height < tileSize) null
            else {
                val phaseStep = max(2.0, scale)
                val phaseCount = kotlin.math.ceil(BLOCK * scale / phaseStep).toInt()
                SearchPlan(scale, phaseStep, phaseCount, includeNeighbor = false)
            }
        }
        val fineScales = (scales.sortedBy { abs(it - preferredScale) }.take(2) + 0.50).distinct()
        val finePlans: List<SearchPlan> = fineScales.mapNotNull { scale ->
            val tileSize = TILE * scale
            if (width < tileSize || height < tileSize) null
            else {
                val phaseStep = max(1.0, scale)
                val phaseCount = kotlin.math.ceil(BLOCK * scale / phaseStep).toInt()
                SearchPlan(scale, phaseStep, phaseCount, includeNeighbor = true)
            }
        }
        val plans = coarsePlans + finePlans
        if (plans.isEmpty()) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("تعذر تكوين بلاطة علامة كاملة 128×128 ضمن المقاييس المدعومة")
            return null
        }

        val totalPhases = plans.fold(0) { total, plan -> total + plan.phaseCount * plan.phaseCount }.coerceAtLeast(1)
        val deadline = System.nanoTime() + SEARCH_BUDGET_NS
        var completedPhases = 0
        var checkedTiles = 0
        val maxTileChecks = MAX_SEARCH_CANDIDATES
        val startedAt = System.nanoTime()
        var lastProgressCallbackNs = 0L
        var lastProgressValue = -1
        var lastDiagnosticCallbackNs = 0L

        fun reportProgress(value: Int, force: Boolean = false) {
            val now = System.nanoTime()
            if (force || (value != lastProgressValue &&
                    now - lastProgressCallbackNs >= 200_000_000L)) {
                lastProgressValue = value
                lastProgressCallbackNs = now
                onProgress?.invoke(value)
            }
        }

        fun reportDiagnostic(scale: Double, force: Boolean = false) {
            val now = System.nanoTime()
            if (force || now - lastDiagnosticCallbackNs >= 600_000_000L) {
                val elapsedSeconds = (now - startedAt) / 1_000_000_000.0
                onDiagnostic?.invoke(
                    "المقياس ${"%.3f".format(java.util.Locale.US, scale)} — " +
                        "المراحل: $completedPhases من $totalPhases — " +
                        "الوحدات المحللة: $checkedTiles — " +
                        "الوقت: ${"%.1f".format(java.util.Locale.US, elapsedSeconds)} ث"
                )
                lastDiagnosticCallbackNs = now
            }
        }

        for (plan in plans) {
            val scale = plan.scale
            val phaseStep = plan.phaseStep
            val phaseCount = plan.phaseCount
            reportDiagnostic(scale, force = true)
            val tileSize = TILE * scale
            for (phaseYIndex in 0 until phaseCount) {
                val phaseY = phaseYIndex * phaseStep
                for (phaseXIndex in 0 until phaseCount) {
                    val phaseX = phaseXIndex * phaseStep
                    if (System.nanoTime() >= deadline || checkedTiles >= maxTileChecks) {
                        // A value below 100 tells the caller that the bounded search
                        // ended early; it must not be reported as a completed negative scan.
                        val partial = (completedPhases * 100 / totalPhases).coerceIn(0, 99)
                        reportProgress(partial, force = true)
                        reportDiagnostic(scale, force = true)
                        val stopReason = if (System.nanoTime() >= deadline) {
                            "بلغ الفحص الحد الزمني الآمن البالغ 5 ثوانٍ"
                        } else {
                            "بلغ الفحص سقف 1800 مرشح"
                        }
                        onDiagnostic?.invoke(
                            "$stopReason قبل إكمال جميع المقاييس — " +
                                "المراحل المنجزة: $completedPhases من $totalPhases — " +
                                "الوحدات المفحوصة: $checkedTiles"
                        )
                        return null
                    }

                    val rows = kotlin.math.floor((height - phaseY) / tileSize).toInt()
                    val columns = kotlin.math.floor((width - phaseX) / tileSize).toInt()
                    if (rows > 0 && columns > 0) {
                        // Repeated tiles carry the same payload. Probe representative
                        // positions instead of exhaustively decoding every tile at every phase.
                        // V3 supplies only the protected inner region.
                        // Probe the center and one distant tile as a texture fallback.
                        val centerRow = rows / 2
                        val centerColumn = columns / 2
                        val positions = linkedSetOf(centerRow to centerColumn)
                        if (plan.includeNeighbor) {
                            val neighbor = if (columns > 1) {
                                centerRow to (centerColumn - 1).coerceAtLeast(0)
                            } else {
                                (centerRow - 1).coerceAtLeast(0) to centerColumn
                            }
                            positions.add(neighbor)
                        }
                        for ((tileRow, tileColumn) in positions) {
                            if (checkedTiles >= maxTileChecks ||
                                System.nanoTime() >= deadline) break
                            checkedTiles++
                            val tileTop = phaseY + tileRow * tileSize
                            val tileLeft = phaseX + tileColumn * tileSize
                            val ones = IntArray(64)
                            val zeros = IntArray(64)
                            var readable = 0
                            var confidenceSum = 0.0

                            for (by in 0 until BLOCKS_PER_TILE) {
                                for (bx in 0 until BLOCKS_PER_TILE) {
                                    val x = tileLeft + bx * BLOCK * scale
                                    val y = tileTop + by * BLOCK * scale
                                    if (!sampleBlock(pixels, width, height, x, y, scale, samples)) continue
                                    val difference = coefficientDifference(samples)
                                    val bitIndex = by * BLOCKS_PER_TILE + bx
                                    if (difference >= 0.0) ones[bitIndex]++ else zeros[bitIndex]++
                                    if (abs(difference) >= MIN_READ_MARGIN) confidenceSum++
                                    readable++
                                }
                            }

                            if (readable == 64) {
                                val decoded = decodeTile(ones, zeros, confidenceSum / 64.0, knownTokens)
                                if (decoded != null) {
                                    reportProgress(100, force = true)
                                    reportDiagnostic(scale, force = true)
                                    return decoded
                                }
                            }
                        }
                    }

                    completedPhases++
                    val percent = (completedPhases * 100 / totalPhases).coerceIn(0, 99)
                    reportProgress(percent)
                    reportDiagnostic(scale)
                    if (System.nanoTime() >= deadline || checkedTiles >= maxTileChecks) {
                        reportProgress(percent, force = true)
                        reportDiagnostic(scale, force = true)
                        val stopReason = if (System.nanoTime() >= deadline) {
                            "بلغ الفحص الحد الزمني الآمن البالغ 5 ثوانٍ"
                        } else {
                            "بلغ الفحص سقف 1800 مرشح"
                        }
                        onDiagnostic?.invoke(
                            "$stopReason — المراحل المنجزة: $completedPhases من $totalPhases — " +
                                "الوحدات المفحوصة: $checkedTiles"
                        )
                        return null
                    }
                }
            }
        }
        // 100 is reserved for a genuinely completed search or a confirmed match.
        reportProgress(100, force = true)
        val finalElapsed = (System.nanoTime() - startedAt) / 1_000_000_000.0
        onDiagnostic?.invoke(
            "اكتمل فحص المنطقة الداخلية دون العثور على رمز صالح يطابق مستلماً مسجلاً " +
                "(تحقق الرمز وCRC لم ينتج تطابقاً) — المراحل: $completedPhases من $totalPhases — " +
                "الوحدات المحللة: $checkedTiles — " +
                "الوقت: ${"%.1f".format(java.util.Locale.US, finalElapsed)} ث"
        )
        return null
    }

    private fun embedBlock(
        pixels: IntArray,
        stride: Int,
        left: Int,
        top: Int,
        bit: Boolean
    ): Boolean {
        val values = DoubleArray(BLOCK * BLOCK)
        val targetSign = if (bit) 1.0 else -1.0
        val target = targetSign * EMBED_MARGIN

        // Re-measure after integer RGB quantization/clipping. A requested
        // coefficient change is not counted as written unless it survives.
        repeat(4) { pass ->
            readLuma(pixels, stride, left, top, values)
            val current = coefficient(values, A_U, A_V) -
                coefficient(values, B_U, B_V)
            if (targetSign * current >= EMBED_MARGIN * 0.78) return true

            val adjustment = (target - current) * (if (pass == 0) 1.0 else 1.20)
            val deltaA = adjustment / 2.0
            val deltaB = -adjustment / 2.0
            val b = basis

            for (y in 0 until BLOCK) {
                for (x in 0 until BLOCK) {
                    val delta = deltaA * b.norm[A_U] * b.norm[A_V] *
                        b.cosine[x][A_U] * b.cosine[y][A_V] +
                        deltaB * b.norm[B_U] * b.norm[B_V] *
                        b.cosine[x][B_U] * b.cosine[y][B_V]
                    val index = (top + y) * stride + left + x
                    val old = pixels[index]
                    val shift = delta.roundToInt()
                    pixels[index] = Color.argb(
                        Color.alpha(old),
                        (Color.red(old) + shift).coerceIn(0, 255),
                        (Color.green(old) + shift).coerceIn(0, 255),
                        (Color.blue(old) + shift).coerceIn(0, 255)
                    )
                }
            }
        }

        readLuma(pixels, stride, left, top, values)
        val finalDifference = coefficient(values, A_U, A_V) -
            coefficient(values, B_U, B_V)
        return targetSign * finalDifference >= EMBED_MARGIN * 0.65
    }

    private fun sampleBlock(
        pixels: IntArray,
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
                val fx = px - x0
                val fy = py - y0
                val c00 = luma(pixels[y0 * width + x0])
                val c10 = luma(pixels[y0 * width + x0 + 1])
                val c01 = luma(pixels[(y0 + 1) * width + x0])
                val c11 = luma(pixels[(y0 + 1) * width + x0 + 1])
                val topValue = c00 * (1.0 - fx) + c10 * fx
                val bottomValue = c01 * (1.0 - fx) + c11 * fx
                out[y * BLOCK + x] = topValue * (1.0 - fy) + bottomValue * fy
            }
        }
        return true
    }

    private fun decodeTile(
        ones: IntArray,
        zeros: IntArray,
        signalConfidence: Double,
        knownTokens: Set<Long>
    ): Extraction? {
        if (signalConfidence < 0.45) return null
        var observed = 0L
        var decisive = 0
        for (i in 0 until 64) {
            val total = ones[i] + zeros[i]
            if (total == 0) return null
            if (ones[i] > zeros[i]) observed = observed or (1L shl i)
            if (abs(ones[i] - zeros[i]) == total) decisive++
        }
        val confidence = signalConfidence
        if (decisive < 52) return null

        // A crop may begin at any block within the repeated 8x8 payload tile.
        for (shiftY in 0 until 8) {
            for (shiftX in 0 until 8) {
                var word = 0L
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val source = ((y + shiftY) % 8) * 8 + ((x + shiftX) % 8)
                        if (((observed ushr source) and 1L) != 0L) {
                            word = word or (1L shl (y * 8 + x))
                        }
                    }
                }
                if (((word ushr 63) and 1L) == 0L) continue
                val decoded = decodeHammingPayload(word) ?: continue
                if (knownTokens.contains(decoded.first)) {
                    return Extraction(decoded.first, confidence, 64)
                }
            }
        }
        return null
    }

    /**
     * Computes the A-B DCT decision in one pass instead of traversing
     * all 256 samples twice for every candidate block.
     */
    private fun coefficientDifference(values: DoubleArray): Double {
        val b = basis
        val norm = b.norm[A_U] * b.norm[A_V]
        var sum = 0.0
        for (y in 0 until BLOCK) {
            val cyA = b.cosine[y][A_V]
            val cyB = b.cosine[y][B_V]
            val row = y * BLOCK
            for (x in 0 until BLOCK) {
                val weight = b.cosine[x][A_U] * cyA -
                    b.cosine[x][B_U] * cyB
                sum += values[row + x] * weight
            }
        }
        return norm * sum
    }

    private fun coefficient(values: DoubleArray, u: Int, v: Int): Double {
        val b = basis
        var sum = 0.0
        for (y in 0 until BLOCK) {
            val cy = b.cosine[y][v]
            val row = y * BLOCK
            for (x in 0 until BLOCK) {
                sum += values[row + x] * b.cosine[x][u] * cy
            }
        }
        return b.norm[u] * b.norm[v] * sum
    }

    private fun readLuma(
        pixels: IntArray,
        stride: Int,
        left: Int,
        top: Int,
        out: DoubleArray
    ) {
        var i = 0
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                out[i++] = luma(pixels[(top + y) * stride + left + x])
            }
        }
    }

    private fun luma(color: Int): Double =
        0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)

    private fun encodeToken(token: Long): Long {
        val id = token and 0x000FFFFFL
        val payload = id or (crc16(id).toLong() shl 20)
        var word = 0L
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
            for (i in 0 until 7) {
                if (bits[i] != 0) word = word or (1L shl (group * 7 + i))
            }
        }
        return word or (1L shl 63)
    }

    private fun decodeHammingPayload(word: Long): Pair<Long, Int>? {
        var payload = 0L
        var corrections = 0
        for (group in 0 until 9) {
            val bits = IntArray(7) { i -> ((word ushr (group * 7 + i)) and 1L).toInt() }
            val s1 = bits[0] xor bits[2] xor bits[4] xor bits[6]
            val s2 = bits[1] xor bits[2] xor bits[5] xor bits[6]
            val s4 = bits[3] xor bits[4] xor bits[5] xor bits[6]
            val error = s1 + (s2 shl 1) + (s4 shl 2)
            if (error in 1..7) {
                bits[error - 1] = bits[error - 1] xor 1
                corrections++
            }
            val nibble = bits[2] or (bits[4] shl 1) or (bits[5] shl 2) or (bits[6] shl 3)
            payload = payload or (nibble.toLong() shl (group * 4))
        }
        val id = payload and 0x000FFFFFL
        if (((payload ushr 20) and 0xFFFFL).toInt() != crc16(id)) return null
        return id to corrections
    }

    private fun crc16(value: Long): Int {
        var crc = 0xA5C3
        for (shift in intArrayOf(16, 8, 0)) {
            crc = crc xor (((value ushr shift) and 0xFFL).toInt() shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }
}
