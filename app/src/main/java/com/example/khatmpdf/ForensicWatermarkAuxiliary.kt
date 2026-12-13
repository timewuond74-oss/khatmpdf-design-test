package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

internal object ForensicWatermarkAuxiliary {
    private const val BLOCK = 32
    private const val GRID = 8
    private const val TILE = BLOCK * GRID
    private const val COEFF_A_U = 1
    private const val COEFF_A_V = 2
    private const val COEFF_B_U = 2
    private const val COEFF_B_V = 1
    private const val TARGET_DIFFERENCE = 135.0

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

    fun embed(bitmap: Bitmap, token: Long, marginPx: Int): Int {
        require(!bitmap.isRecycled && bitmap.isMutable) { "Bitmap must be mutable and available" }
        val margin = minOf(marginPx.coerceAtLeast(0), 48)
        val right = bitmap.width - margin
        val bottom = bitmap.height - margin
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

    fun extract(
        bitmap: Bitmap,
        knownTokens: Set<Long>,
        onProgress: ((Int) -> Unit)? = null,
        onDiagnostic: ((String) -> Unit)? = null,
        maxDurationMs: Long = 20_000L
    ): Extraction? {
        if (knownTokens.isEmpty() || bitmap.isRecycled || bitmap.width < 64 || bitmap.height < 64) {
            onProgress?.invoke(100)
            onDiagnostic?.invoke("الصورة صغيرة جدًا أو لا توجد سجلات مستلمين")
            return null
        }

        val startedNs = System.nanoTime()
        val deadline = startedNs + maxDurationMs * 1_000_000L
        val transform = basis()
        val width = bitmap.width
        val height = bitmap.height
        val rowPixels = IntArray(width)
        val luminance = FloatArray(width * height)
        for (y in 0 until height) {
            bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
            val rowOffset = y * width
            for (x in 0 until width) luminance[rowOffset + x] = luma(rowPixels[x]).toFloat()
        }

        val encoded = knownTokens.map { it to encodeToken(it) }
        val page = detectPageBounds(luminance, width, height)

        val priorityScales = mutableListOf<Double>()
        var s = 0.22
        while (s <= 1.02) {
            priorityScales.add(s)
            s += 0.015
        }
        // Native-resolution originals and the common PDF-to-phone scale are
        // tested first. The previous ordering spent most of the time budget
        // exploring unrelated scales before reaching either exact test geometry.
        val sortedScales = priorityScales.sortedWith(
            compareBy<Double> {
                when {
                    abs(it - 1.0) <= 0.008 -> 0
                    abs(it - 0.37) <= 0.008 -> 1
                    else -> 2
                }
            }.thenBy {
                when {
                    abs(it - 1.0) <= 0.008 -> abs(it - 1.0)
                    abs(it - 0.37) <= 0.008 -> abs(it - 0.37)
                    else -> abs(it - 0.37) + 1.0
                }
            }
        )

        var probes = 0

        for ((idx, scale) in sortedScales.withIndex()) {
            if (System.nanoTime() >= deadline) break
            val tileSpan = TILE * scale
            val blockSpan = BLOCK * scale
            if (page.width() < tileSpan * 0.75 || page.height() < tileSpan * 0.75) continue

            // Quarter-block phase steps include the 24px planting margin at
            // native scale and its scaled counterpart (~9px) in phone captures.
            val step = maxOf(1.0, blockSpan * 0.25)
            // Probe the expected planting-margin phase first. The former
            // zero-origin quarter-block sweep could permanently miss the exact
            // planted phase (113px at native scale is not divisible by 8px).
            // Keep every legacy phase as a fallback for arbitrary screenshot crops.
            val preferredPhase = (ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX * scale) % tileSpan
            val phaseCandidates = auxiliaryPhaseCandidates(tileSpan, step, preferredPhase)
            for (phaseY in phaseCandidates) {
                if (System.nanoTime() >= deadline) break
                for (phaseX in phaseCandidates) {
                    if (System.nanoTime() >= deadline) break
                    val ones = IntArray(64)
                    val zeros = IntArray(64)
                    var tilesVoted = 0

                    var ty = page.top + phaseY
                    while (ty + tileSpan * 0.6 <= page.bottom) {
                        var tx = page.left + phaseX
                        while (tx + tileSpan * 0.6 <= page.right) {
                            probes++
                            val read = readTile(luminance, width, height, tx, ty, scale, transform)
                            if (read != null) {
                                tilesVoted++
                                for (bitIdx in 0 until 64) {
                                    if (((read.validMask ushr bitIdx) and 1L) != 0L) {
                                        if (((read.bits ushr bitIdx) and 1L) != 0L) ones[bitIdx]++
                                        else zeros[bitIdx]++
                                    }
                                }
                                val singleMatch = match(read.bits, read.validMask, encoded)
                                if (singleMatch != null) {
                                    onProgress?.invoke(100)
                                    onDiagnostic?.invoke("تم استخراج البصمة بنجاح (مقياس ${String.format("%.2f", scale)}، بلاطات: $tilesVoted)")
                                    return singleMatch
                                }
                            }
                            tx += tileSpan
                        }
                        ty += tileSpan
                    }

                    if (tilesVoted >= 2) {
                        var votedBits = 0L
                        var votedMask = 0L
                        var votedCount = 0
                        for (i in 0 until 64) {
                            if (ones[i] + zeros[i] > 0) {
                                votedMask = votedMask or (1L shl i)
                                votedCount++
                                if (ones[i] > zeros[i]) votedBits = votedBits or (1L shl i)
                            }
                        }
                        val votedMatch = match(votedBits, votedMask, encoded)
                        if (votedMatch != null) {
                            onProgress?.invoke(100)
                            onDiagnostic?.invoke("تم استخراج البصمة بالتصويت الجماعي من $tilesVoted بلاطات (مقياس ${String.format("%.2f", scale)})")
                            return Extraction(votedMatch.token, votedMatch.confidence, votedCount)
                        }
                    }
                }
            }
            onProgress?.invoke(((idx + 1) * 100 / sortedScales.size).coerceIn(1, 99))
        }

        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
        onDiagnostic?.invoke("اكتمل الفحص المقاوم للقص خلال ${elapsedMs}ms (محاولات: $probes) دون تطابق")
        onProgress?.invoke(100)
        return null
    }

    internal fun detectPageBounds(luminance: FloatArray, width: Int, height: Int): Rect {
        if (width < 32 || height < 32) return Rect(0, 0, width, height)
        fun longestBrightRun(projection: IntArray, orthogonalSize: Int): IntRange? {
            val threshold = (orthogonalSize * 0.50).toInt()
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
                if (luminance[offset + x] >= 175f) {
                    brightColumns[x]++
                    brightRows[y]++
                }
            }
        }
        val brightX = longestBrightRun(brightColumns, height)
        val brightY = longestBrightRun(brightRows, width)
        if (brightX != null && brightY != null) {
            val candidate = Rect(brightX.first, brightY.first, brightX.last + 1, brightY.last + 1)
            if (candidate.width() >= width * 0.25 && candidate.height() >= height * 0.25) {
                return candidate
            }
        }
        return Rect(0, 0, width, height)
    }

    private fun auxiliaryPhaseCandidates(
        tileSpan: Double,
        step: Double,
        preferredPhase: Double
    ): List<Double> {
        val phases = ArrayList<Double>()
        val preferred = preferredPhase.coerceIn(0.0, tileSpan - 1e-6)
        phases.add(preferred)
        var phase = 0.0
        while (phase < tileSpan) {
            if (kotlin.math.abs(phase - preferred) > 1e-6) phases.add(phase)
            phase += step
        }
        return phases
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
                    continue
                }
                var diff = 0.0
                for (i in values.indices) diff += values[i] * b.difference[i]
                validMask = validMask or (1L shl bitIndex)
                validBlocks++
                if (diff >= 0.0) word = word or (1L shl bitIndex)
            }
        }
        return if (validBlocks >= 42) TileRead(word, validMask, validBlocks) else null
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
                val fx = px - x0
                val fy = py - y0
                val p00 = luminance[y0 * width + x0].toDouble()
                val p10 = luminance[y0 * width + x0 + 1].toDouble()
                val p01 = luminance[(y0 + 1) * width + x0].toDouble()
                val p11 = luminance[(y0 + 1) * width + x0 + 1].toDouble()
                val topValue = p00 * (1.0 - fx) + p10 * fx
                val bottomValue = p01 * (1.0 - fx) + p11 * fx
                out[y * BLOCK + x] = topValue * (1.0 - fy) + bottomValue * fy
            }
        }
        return true
    }

    private fun match(observed: Long, validMask: Long, encoded: List<Pair<Long, Long>>): Extraction? {
        val available = java.lang.Long.bitCount(validMask)
        if (available < 42) return null

        for (shiftY in 0 until GRID) {
            for (shiftX in 0 until GRID) {
                var rotatedWord = 0L
                var rotatedMask = 0L
                for (y in 0 until GRID) {
                    for (x in 0 until GRID) {
                        val srcBit = ((y + shiftY) % GRID) * GRID + ((x + shiftX) % GRID)
                        if (((validMask ushr srcBit) and 1L) != 0L) {
                            val dstMask = 1L shl (y * GRID + x)
                            rotatedMask = rotatedMask or dstMask
                            if (((observed ushr srcBit) and 1L) != 0L) {
                                rotatedWord = rotatedWord or dstMask
                            }
                        }
                    }
                }

                var bestToken = 0L
                var bestErrors = 65
                var secondErrors = 65
                for ((token, codeword) in encoded) {
                    val errors = java.lang.Long.bitCount((rotatedWord xor codeword) and rotatedMask)
                    if (errors < bestErrors) {
                        secondErrors = bestErrors
                        bestErrors = errors
                        bestToken = token
                    } else if (errors < secondErrors) {
                        secondErrors = errors
                    }
                }
                val allowedErrors = minOf(6, (available * 0.10).toInt())
                if (bestErrors <= allowedErrors && secondErrors - bestErrors >= 3) {
                    return Extraction(bestToken, (available - bestErrors).toDouble() / available, available - bestErrors)
                }
            }
        }
        return null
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
