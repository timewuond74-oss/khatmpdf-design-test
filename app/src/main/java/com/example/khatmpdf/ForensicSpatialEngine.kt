package com.example.khatmpdf

import android.graphics.Bitmap
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Spatial, content-adaptive forensic mark.
 *
 * The 128-bit transport envelope is the existing 8-byte recipient-ID+CRC frame
 * followed by an 8-byte SHA-256 check extension. The recipient identifier itself
 * remains the registry's existing eight-character Base36 value.
 */
internal object ForensicSpatialEngine {
    private const val TILE = 256
    private const val GRID_COLUMNS = 32
    private const val GRID_ROWS = 28
    private const val CELL = 8
    private const val PATCH = 4
    private const val AMPLITUDE = 2

    data class ScanResult(
        val recipientId: String,
        val confidence: Double,
        val correctedCopies: Int,
        val weakBits: Int
    )

    fun embed(source: Bitmap, recipientId: String): Bitmap {
        require(ForensicRecipientIdCodec.isValidRecipientId(recipientId)) {
            "معرف المستلم غير صالح"
        }
        require(source.width >= TILE && source.height >= TILE) {
            "أبعاد الصورة صغيرة جداً لزرع العلامة المكانية (الحد الأدنى 256×256)"
        }
        val frame = ForensicRecipientIdCodec.encode(recipientId)
        val envelope = frame + sha256(frame).copyOfRange(0, 8)
        check(envelope.size == 16)
        val coded = ForensicErrorCorrection.encode(envelope)
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("تعذر إنشاء نسخة عمل للصورة")
        val positions = tilePositions(output)
        if (positions.isEmpty()) {
            output.recycle()
            throw IllegalStateException("لا توجد مساحة كافية لزرع العلامة")
        }
        try {
            // Process one 256px tile at a time: fewer Bitmap API calls without a
            // full-image pixel buffer that could exhaust memory on lower-end phones.
            positions.forEach { (left, top) ->
                val tilePixels = IntArray(TILE * TILE)
                output.getPixels(tilePixels, 0, TILE, left, top, TILE, TILE)
                embedTile(tilePixels, coded)
                output.setPixels(tilePixels, 0, TILE, left, top, TILE, TILE)
            }
            return output
        } catch (error: Exception) {
            output.recycle()
            throw error
        }
    }

    /** Fast no-offset verification for freshly embedded output tiles. */
    fun extractAligned(source: Bitmap): ScanResult? {
        if (source.width < TILE || source.height < TILE) return null
        // Reuse one tile-sized buffer; never allocate a full-resolution pixel array.
        val tilePixels = IntArray(TILE * TILE)
        var top = 0
        while (top + TILE <= source.height) {
            var left = 0
            while (left + TILE <= source.width) {
                source.getPixels(tilePixels, 0, TILE, left, top, TILE, TILE)
                val result = scanTile(tilePixels, TILE, TILE, 0, 0, TILE)
                if (result != null) return result
                left += TILE
            }
            top += TILE
        }
        return null
    }

    /**
     * Bounded PDF-page scan. PDF protection and inspection use the same
     * PdfRenderer sizing rule, so the planting grid is known; only small
     * rasterization scale deviations are searched. Never falls back to a
     * pixel-by-pixel exhaustive scan.
     */
    fun extractPdf(source: Bitmap, onProgress: ((Int) -> Unit)? = null): ScanResult? {
        if (source.width < TILE || source.height < TILE) {
            onProgress?.invoke(100)
            return null
        }
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val tileSizes = listOf(0.98f, 1.0f, 1.02f)
            .map { (TILE * it).roundToInt() }
            .distinct()
            .filter { it <= source.width && it <= source.height }
        val totalRows = tileSizes.sumOf { size ->
            ((source.height - size) / size) + 1
        }.coerceAtLeast(1)
        var completedRows = 0
        for (size in tileSizes) {
            var top = 0
            while (top + size <= source.height) {
                var left = 0
                while (left + size <= source.width) {
                    val result = scanTile(pixels, source.width, source.height, left, top, size)
                    if (result != null) {
                        onProgress?.invoke(100)
                        return result
                    }
                    left += size
                }
                completedRows++
                onProgress?.invoke((completedRows * 100 / totalRows).coerceIn(0, 100))
                top += size
            }
        }
        onProgress?.invoke(100)
        return null
    }

    fun extract(source: Bitmap, onProgress: ((Int) -> Unit)? = null): ScanResult? {
        if (source.width < 64 || source.height < 64) {
            onProgress?.invoke(100)
            return null
        }
        // Protected originals and PDF pages retain the planting grid. Check those
        // exact tile positions first, avoiding the expensive arbitrary-offset scan.
        val alignedResult = extractAligned(source)
        if (alignedResult != null) {
            onProgress?.invoke(100)
            return alignedResult
        }
        // A bounded working copy keeps the search practical on phones with modest RAM.
        val searchBitmap = if (max(source.width, source.height) > 1200) {
            val largest = max(source.width, source.height).toFloat()
            val smallest = minOf(source.width, source.height).toFloat()
            // Keep a complete embedded 256px tile large enough to decode. For very
            // panoramic images this may exceed 1200px on the long axis, but avoids
            // distorting the aspect ratio or shrinking the marker below its grid.
            val scale = minOf(1f, max(1200f / largest, TILE / smallest))
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else source
        val owned = searchBitmap !== source
        val pixels = IntArray(searchBitmap.width * searchBitmap.height)
        searchBitmap.getPixels(pixels, 0, searchBitmap.width, 0, 0, searchBitmap.width, searchBitmap.height)
        try {
            // The marker is embedded as a 256px tile before any later resize.
            // Search at the corresponding tile size after our bounded working resize.
            val resizeScale = searchBitmap.width.toFloat() / source.width.toFloat()
            val expectedTile = (TILE * resizeScale).roundToInt().coerceAtLeast(64)
            val tileCandidates = listOf(1.0f, 0.8f, 1.2f).map { factor ->
                val stride = expectedTile * factor
                stride.roundToInt() to stride
            }.filter { (tileSize, _) ->
                tileSize >= 64 && tileSize <= searchBitmap.width && tileSize <= searchBitmap.height
            }.distinctBy { it.first }
            val validSizes = tileCandidates.map { it.first }

            // PDF pages and resized protected images preserve the planting grid:
            // each embedded 256px tile scales to a predictable stride. Keep the
            // fractional stride for tile origins to avoid cumulative rounding drift.
            val alignedRowCount = tileCandidates.sumOf { (tileSize, stride) ->
                ((searchBitmap.height - tileSize) / stride).toInt() + 1
            }.coerceAtLeast(1)
            var alignedRowsDone = 0
            for ((tileSize, stride) in tileCandidates) {
                val alignedMaxX = searchBitmap.width - tileSize
                val alignedMaxY = searchBitmap.height - tileSize
                var rowIndex = 0
                while (true) {
                    val alignedY = (rowIndex * stride).roundToInt()
                    if (alignedY > alignedMaxY) break
                    var columnIndex = 0
                    while (true) {
                        val alignedX = (columnIndex * stride).roundToInt()
                        if (alignedX > alignedMaxX) break
                        val result = scanTile(
                            pixels, searchBitmap.width, searchBitmap.height,
                            alignedX, alignedY, tileSize
                        )
                        if (result != null) {
                            onProgress?.invoke(100)
                            return result
                        }
                        columnIndex++
                    }
                    alignedRowsDone++
                    onProgress?.invoke((alignedRowsDone * 15 / alignedRowCount).coerceIn(0, 15))
                    rowIndex++
                }
            }

            // Cropped screenshots may have arbitrary offsets, so retain the dense
            // fallback scan. It runs only after the cheap planting-grid probes fail.
            val step = if (max(searchBitmap.width, searchBitmap.height) <= 640) 2 else max(1, expectedTile / 32)
            val totalRows = validSizes.sumOf { tileSize ->
                ((searchBitmap.height - tileSize) / step) + 1
            }.coerceAtLeast(1)
            var completedRows = 0
            for (tileSize in validSizes) {
                val maxX = searchBitmap.width - tileSize
                val maxY = searchBitmap.height - tileSize
                var y = 0
                while (y <= maxY) {
                    var x = 0
                    while (x <= maxX) {
                        val result = scanTile(pixels, searchBitmap.width, searchBitmap.height, x, y, tileSize)
                        if (result != null) {
                            onProgress?.invoke(100)
                            return result
                        }
                        x += step
                    }
                    completedRows++
                    onProgress?.invoke((15 + completedRows * 85 / totalRows).coerceIn(15, 100))
                    if (x - step != maxX && maxY - y < step) {
                        // The final edge-aligned candidate is checked below.
                    }
                    y += step
                }
                if (maxX % step != 0 || maxY % step != 0) {
                    val edgeXs = listOf(maxX)
                    val edgeYs = listOf(maxY)
                    for (ey in (0..maxY step step).plus(edgeYs).distinct()) {
                        for (ex in (0..maxX step step).plus(edgeXs).distinct()) {
                            if (ex == maxX || ey == maxY) {
                                val result = scanTile(pixels, searchBitmap.width, searchBitmap.height, ex, ey, tileSize)
                                if (result != null) return result
                            }
                        }
                    }
                }
            }
            onProgress?.invoke(100)
            return null
        } finally {
            if (owned) searchBitmap.recycle()
        }
    }

    private fun tilePositions(bitmap: Bitmap): List<Pair<Int, Int>> {
        // Rank complete spatial tiles by image texture; flat tiles are avoided when textured
        // alternatives exist. Non-overlapping cells prevent adjacent copies from cancelling.
        val candidates = buildList {
            var y = 0
            while (y + TILE <= bitmap.height) {
                var x = 0
                while (x + TILE <= bitmap.width) {
                    add(x to y)
                    x += TILE
                }
                y += TILE
            }
        }
        if (candidates.isEmpty()) return emptyList()
        val scored = candidates.map { (x, y) ->
            val samples = IntArray(16 * 16)
            var index = 0
            for (sampleY in 0 until 16) {
                for (sampleX in 0 until 16) {
                    samples[index++] = luminance(bitmap.getPixel(x + sampleX * 16, y + sampleY * 16))
                }
            }
            val mean = samples.average()
            val variance = samples.sumOf { value ->
                val delta = value - mean
                delta * delta
            } / samples.size
            Triple(x, y, variance)
        }
        val maximum = scored.maxOf { it.third }
        val threshold = max(1.0, maximum * 0.02)
        val selected = scored.filter { it.third >= threshold }.map { it.first to it.second }
        return selected.ifEmpty {
            val best = scored.maxByOrNull { it.third }!!
            listOf(best.first to best.second)
        }
    }

    private fun embedTile(pixels: IntArray, coded: BooleanArray) {
        for (bitIndex in coded.indices) {
            val cellX = (bitIndex % GRID_COLUMNS) * CELL
            val cellY = (bitIndex / GRID_COLUMNS) * CELL
            val sign = if (coded[bitIndex]) 1 else -1
            val pattern = pattern(bitIndex)
            // Four spatial sub-patches carry the same bit; majority voting absorbs local damage.
            // Two diagonally separated replicas retain majority decoding while
            // reducing the modified area from 87.5% to 43.75% of each tile.
            for (quadrant in intArrayOf(0, 3)) {
                val patchX = cellX + (quadrant % 2) * PATCH
                val patchY = cellY + (quadrant / 2) * PATCH
                for (sample in 0 until PATCH * PATCH) {
                    val x = patchX + sample % PATCH
                    val y = patchY + sample / PATCH
                    val pixelIndex = y * TILE + x
                    val old = pixels[pixelIndex]
                    val delta = sign * pattern[sample] * AMPLITUDE
                    val red = (android.graphics.Color.red(old) + delta).coerceIn(0, 255)
                    val green = (android.graphics.Color.green(old) + delta).coerceIn(0, 255)
                    val blue = (android.graphics.Color.blue(old) + delta).coerceIn(0, 255)
                    pixels[pixelIndex] = android.graphics.Color.argb(
                        android.graphics.Color.alpha(old), red, green, blue
                    )
                }
            }
        }
    }

    private fun scanTile(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Int,
        top: Int,
        tileSize: Int
    ): ScanResult? {
        val scale = tileSize.toFloat() / TILE
        val received = BooleanArray(GRID_COLUMNS * GRID_ROWS)
        var coherentBits = 0
        for (bitIndex in received.indices) {
            val cellX = (bitIndex % GRID_COLUMNS) * CELL
            val cellY = (bitIndex / GRID_COLUMNS) * CELL
            var positiveVotes = 0
            for (quadrant in 0..3) {
                val correlation = quadrantCorrelation(
                    pixels, bitmapWidth, bitmapHeight, left, top, cellX, cellY,
                    scale, quadrant, bitIndex
                )
                if (correlation >= 0.0) positiveVotes++
            }
            received[bitIndex] = positiveVotes >= 2
            // Reject almost all random windows cheaply before running the full
            // error-correction and checksum pipeline. A real tile repeats each
            // bit's spatial polarity across its four sub-patches.
            if (bitIndex < 64 && (positiveVotes <= 1 || positiveVotes >= 3)) {
                coherentBits++
            }
            if (bitIndex == 63 && coherentBits < 44) return null
        }
        val decoded = ForensicErrorCorrection.decode(received, 16) ?: return null
        val envelope = decoded.payload
        val frame = envelope.copyOfRange(0, 8)
        val expectedExtension = sha256(frame).copyOfRange(0, 8)
        if (!MessageDigest.isEqual(expectedExtension, envelope.copyOfRange(8, 16))) return null
        val id = ForensicRecipientIdCodec.decode(frame)?.recipientId ?: return null
        val confidence = 1.0 - decoded.weakBits.toDouble() / received.size
        if (confidence < 0.62) return null
        return ScanResult(id, confidence, decoded.correctedCopies, decoded.weakBits)
    }

    private fun quadrantCorrelation(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Int,
        top: Int,
        cellX: Int,
        cellY: Int,
        scale: Float,
        quadrant: Int,
        bitIndex: Int
    ): Double {
        val originX = cellX + (quadrant % 2) * PATCH
        val originY = cellY + (quadrant / 2) * PATCH
        val signs = pattern(bitIndex)
        var sum = 0
        var signedSum = 0
        for (sample in 0 until PATCH * PATCH) {
            val localX = originX + sample % PATCH
            val localY = originY + sample / PATCH
            val x = (left + (localX * scale).roundToInt()).coerceIn(0, bitmapWidth - 1)
            val y = (top + (localY * scale).roundToInt()).coerceIn(0, bitmapHeight - 1)
            val value = luminance(pixels[y * bitmapWidth + x])
            sum += value
            signedSum += value * signs[sample]
        }
        val mean = sum.toDouble() / (PATCH * PATCH)
        return signedSum - mean * PATTERN_SUMS[bitIndex]
    }

    private fun bestQuadrant(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        cellX: Int,
        cellY: Int,
        scale: Float
    ): Int {
        var best = 0
        var bestVariance = Double.NEGATIVE_INFINITY
        for (quadrant in 0..3) {
            val values = IntArray(PATCH * PATCH)
            for (sample in values.indices) {
                val localX = cellX + (quadrant % 2) * PATCH + sample % PATCH
                val localY = cellY + (quadrant / 2) * PATCH + sample / PATCH
                val x = (left + (localX * scale).roundToInt()).coerceIn(0, bitmap.width - 1)
                val y = (top + (localY * scale).roundToInt()).coerceIn(0, bitmap.height - 1)
                values[sample] = luminance(bitmap.getPixel(x, y))
            }
            val mean = values.average()
            val variance = values.sumOf { value ->
                val delta = value - mean
                delta * delta
            }
            if (variance > bestVariance) {
                bestVariance = variance
                best = quadrant
            }
        }
        return best
    }

    private val PATTERNS: Array<IntArray> =
        Array(GRID_COLUMNS * GRID_ROWS) { bitIndex ->
            var state = bitIndex * -1640531527 + 0x13579BDF
            IntArray(PATCH * PATCH) {
                state = state * 1664525 + 1013904223
                if (state < 0) -1 else 1
            }
        }

    private val PATTERN_SUMS: IntArray =
        IntArray(GRID_COLUMNS * GRID_ROWS) { PATTERNS[it].sum() }

    private fun pattern(bitIndex: Int): IntArray = PATTERNS[bitIndex]

    private fun luminance(pixel: Int): Int =
        (android.graphics.Color.red(pixel) * 299 +
            android.graphics.Color.green(pixel) * 587 +
            android.graphics.Color.blue(pixel) * 114) / 1000

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)
}
