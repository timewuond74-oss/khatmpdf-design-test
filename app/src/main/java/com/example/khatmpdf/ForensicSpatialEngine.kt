package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Perceptually masked, multi-scale spatial forensic engine.
 * Supports both blind extraction and reference-assisted extraction (comparing cropped screenshot against original PDF).
 */
internal object ForensicSpatialEngine {
    private const val TILE = 256
    private const val GRID_COLUMNS = 32
    private const val GRID_ROWS = 28
    private const val CELL = 8
    private const val PATCH = 4

    data class ScanResult(
        val recipientId: String,
        val confidence: Double,
        val correctedCopies: Int,
        val weakBits: Int,
        val method: String = "فحص مباشر"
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

        // Dense tiling across the page so any cropped region captures at least one full tile
        val positions = buildList {
            var y = 0
            while (y + TILE <= output.height) {
                var x = 0
                while (x + TILE <= output.width) {
                    add(x to y)
                    x += TILE
                }
                y += TILE
            }
        }

        if (positions.isEmpty()) {
            output.recycle()
            throw IllegalStateException("لا توجد مساحة كافية لزرع العلامة")
        }

        try {
            positions.forEach { (left, top) -> embedTile(output, left, top, coded) }
            return output
        } catch (error: Exception) {
            output.recycle()
            throw error
        }
    }

    /**
     * Blind extraction (without original file) using multi-scale pyramid and 1px alignment refinement.
     */
    fun extract(source: Bitmap): ScanResult? {
        if (source.width < 96 || source.height < 96) return null
        val maxDim = max(source.width, source.height)
        val searchBitmap = if (maxDim > 1400) {
            val scale = 1400f / maxDim
            Bitmap.createScaledBitmap(
                source,
                max(96, (source.width * scale).roundToInt()),
                max(96, (source.height * scale).roundToInt()),
                true
            )
        } else source

        val owned = searchBitmap !== source
        val width = searchBitmap.width
        val height = searchBitmap.height
        val pixels = IntArray(width * height)
        searchBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        try {
            // Cover screenshot downscaling ratios (e.g., 300DPI PDF -> 1080p phone screen -> WhatsApp compression)
            val candidateTileSizes = listOf(256, 224, 192, 160, 144, 128, 112, 96, 288, 320)
                .filter { it <= width && it <= height }

            for (tileSize in candidateTileSizes) {
                val maxX = width - tileSize
                val maxY = height - tileSize
                val coarseStep = max(4, tileSize / 24)

                // Stage 1: Coarse search by total signal energy
                var bestX = 0
                var bestY = 0
                var bestEnergy = Double.NEGATIVE_INFINITY

                var y = 0
                while (y <= maxY) {
                    var x = 0
                    while (x <= maxX) {
                        val energy = tileSyncEnergy(pixels, width, height, x, y, tileSize)
                        if (energy > bestEnergy) {
                            bestEnergy = energy
                            bestX = x
                            bestY = y
                        }
                        x += coarseStep
                    }
                    y += coarseStep
                }

                // Stage 2: Fine 1-pixel alignment around top candidate
                val fineResult = searchNeighborhood(pixels, width, height, bestX, bestY, coarseStep, tileSize, "استخراج مباشر متعدد المقاييس")
                if (fineResult != null) return fineResult

                // Stage 3: Full grid fallback if coarse energy was misled by heavy text edges
                var fy = 0
                while (fy <= maxY) {
                    var fx = 0
                    while (fx <= maxX) {
                        val res = scanTile(pixels, width, height, fx, fy, tileSize, "استخراج مباشر شامل")
                        if (res != null) return res
                        fx += 4
                    }
                    fy += 4
                }
            }
            return null
        } finally {
            if (owned) searchBitmap.recycle()
        }
    }

    /**
     * Reference-assisted extraction:
     * Aligns the cropped screenshot against the reference PDF page bitmap to find the exact crop location
     * and scale ratio, then extracts the forensic signal cleanly.
     */
    fun extractWithReference(croppedScreenshot: Bitmap, referencePage: Bitmap): ScanResult? {
        if (croppedScreenshot.width < 64 || croppedScreenshot.height < 64) return null

        // First try direct blind extraction on the screenshot itself
        extract(croppedScreenshot)?.let { return it }

        // Estimate scale candidates by comparing screenshot dimensions to reference page dimensions
        val baseRatio = min(
            croppedScreenshot.width.toFloat() / referencePage.width.toFloat(),
            croppedScreenshot.height.toFloat() / referencePage.height.toFloat()
        )
        val scaleFactors = listOf(1.0f, 0.95f, 1.05f, 0.90f, 1.10f, 0.85f, 1.15f, 0.75f, 1.25f, 0.5f, 0.35f)
            .map { (baseRatio * it).coerceIn(0.15f, 1.5f) }
            .distinct()

        val shotW = croppedScreenshot.width
        val shotH = croppedScreenshot.height
        val shotPixels = IntArray(shotW * shotH)
        croppedScreenshot.getPixels(shotPixels, 0, shotW, 0, 0, shotW, shotH)

        // Normalize screenshot luminance (zero-mean, unit variance) to handle WhatsApp contrast/brightness shifts
        val shotNorm = normalizeLuminance(shotPixels)

        for (scale in scaleFactors) {
            val scaledRefW = (referencePage.width * scale).roundToInt()
            val scaledRefH = (referencePage.height * scale).roundToInt()
            if (scaledRefW < shotW || scaledRefH < shotH) continue

            val scaledRef = Bitmap.createScaledBitmap(referencePage, scaledRefW, scaledRefH, true)
            try {
                val refPixels = IntArray(scaledRefW * scaledRefH)
                scaledRef.getPixels(refPixels, 0, scaledRefW, 0, 0, scaledRefW, scaledRefH)
                val refNorm = normalizeLuminance(refPixels)

                // Find where the cropped screenshot sits inside the scaled reference page
                val match = locateCropInReference(shotNorm, shotW, shotH, refNorm, scaledRefW, scaledRefH)
                    ?: continue

                val (cropX, cropY) = match
                // The tile size in this scaled space is TILE * scale
                val effectiveTileSize = (TILE * scale).roundToInt()
                if (effectiveTileSize < 64) continue

                // Calculate offset inside the original 256x256 tile grid
                val origCropX = (cropX / scale).roundToInt()
                val origCropY = (cropY / scale).roundToInt()
                val tileOffsetX = ((TILE - (origCropX % TILE)) % TILE * scale).roundToInt()
                val tileOffsetY = ((TILE - (origCropY % TILE)) % TILE * scale).roundToInt()

                // Search a tight 12px window around the exact predicted tile coordinates
                val result = searchNeighborhood(
                    shotPixels, shotW, shotH,
                    tileOffsetX, tileOffsetY,
                    radius = 12,
                    tileSize = effectiveTileSize,
                    method = "مطابقة مرجعية مع ملف PDF"
                )
                if (result != null) return result
            } finally {
                scaledRef.recycle()
            }
        }
        return null
    }

    private fun searchNeighborhood(
        pixels: IntArray,
        width: Int,
        height: Int,
        centerX: Int,
        centerY: Int,
        radius: Int,
        tileSize: Int,
        method: String
    ): ScanResult? {
        val maxX = width - tileSize
        val maxY = height - tileSize
        if (maxX < 0 || maxY < 0) return null

        val startX = (centerX - radius).coerceIn(0, maxX)
        val endX = (centerX + radius).coerceIn(0, maxX)
        val startY = (centerY - radius).coerceIn(0, maxY)
        val endY = (centerY + radius).coerceIn(0, maxY)

        for (y in startY..endY) {
            for (x in startX..endX) {
                val res = scanTile(pixels, width, height, x, y, tileSize, method)
                if (res != null) return res
            }
        }
        return null
    }

    private fun embedTile(bitmap: Bitmap, left: Int, top: Int, coded: BooleanArray) {
        for (bitIndex in coded.indices) {
            val cellX = (bitIndex % GRID_COLUMNS) * CELL
            val cellY = (bitIndex / GRID_COLUMNS) * CELL
            val sign = if (coded[bitIndex]) 1 else -1
            val pattern = macroPattern(bitIndex)

            for (quadrant in 0..3) {
                val patchX = left + cellX + (quadrant % 2) * PATCH
                val patchY = top + cellY + (quadrant / 2) * PATCH

                for (sample in 0 until PATCH * PATCH) {
                    val x = patchX + sample % PATCH
                    val y = patchY + sample / PATCH
                    val old = bitmap.getPixel(x, y)
                    val luma = luminance(old)

                    // Perceptual masking: keep pure white backgrounds completely invisible (amp = 2)
                    // while boosting signal inside text/gray/colored regions (amp = 6..9)
                    val adaptiveAmp = when {
                        luma >= 248 -> 2
                        luma >= 220 -> 4
                        luma <= 20 -> 3
                        else -> 7
                    }

                    val delta = sign * pattern[sample] * adaptiveAmp
                    val red = (Color.red(old) + delta).coerceIn(0, 255)
                    val green = (Color.green(old) + delta).coerceIn(0, 255)
                    val blue = (Color.blue(old) + delta).coerceIn(0, 255)
                    bitmap.setPixel(x, y, Color.argb(Color.alpha(old), red, green, blue))
                }
            }
        }
    }

    private fun tileSyncEnergy(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Int,
        top: Int,
        tileSize: Int
    ): Double {
        val scale = tileSize.toFloat() / TILE
        var totalEnergy = 0.0
        var bitIndex = 0
        while (bitIndex < GRID_COLUMNS * GRID_ROWS) {
            val cellX = (bitIndex % GRID_COLUMNS) * CELL
            val cellY = (bitIndex / GRID_COLUMNS) * CELL
            var cellCorr = 0.0
            for (quadrant in 0..3) {
                cellCorr += quadrantCorrelation(
                    pixels, bitmapWidth, bitmapHeight, left, top, cellX, cellY, scale, quadrant, bitIndex
                )
            }
            totalEnergy += abs(cellCorr)
            bitIndex += 4
        }
        return totalEnergy
    }

    private fun scanTile(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Int,
        top: Int,
        tileSize: Int,
        method: String
    ): ScanResult? {
        val scale = tileSize.toFloat() / TILE
        val received = BooleanArray(GRID_COLUMNS * GRID_ROWS)

        for (bitIndex in received.indices) {
            val cellX = (bitIndex % GRID_COLUMNS) * CELL
            val cellY = (bitIndex / GRID_COLUMNS) * CELL
            var sumCorrelation = 0.0
            for (quadrant in 0..3) {
                sumCorrelation += quadrantCorrelation(
                    pixels, bitmapWidth, bitmapHeight, left, top, cellX, cellY,
                    scale, quadrant, bitIndex
                )
            }
            received[bitIndex] = sumCorrelation >= 0.0
        }

        val decoded = ForensicErrorCorrection.decode(received, 16) ?: return null
        val envelope = decoded.payload
        val frame = envelope.copyOfRange(0, 8)
        val expectedExtension = sha256(frame).copyOfRange(0, 8)
        if (!MessageDigest.isEqual(expectedExtension, envelope.copyOfRange(8, 16))) return null
        val id = ForensicRecipientIdCodec.decode(frame)?.recipientId ?: return null
        val confidence = 1.0 - decoded.weakBits.toDouble() / received.size
        if (confidence < 0.55) return null
        return ScanResult(id, confidence, decoded.correctedCopies, decoded.weakBits, method)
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
        val values = DoubleArray(PATCH * PATCH)
        val originX = cellX + (quadrant % 2) * PATCH
        val originY = cellY + (quadrant / 2) * PATCH

        for (sample in values.indices) {
            val localX = originX + sample % PATCH
            val localY = originY + sample / PATCH
            val fx = left + localX * scale
            val fy = top + localY * scale
            values[sample] = bilinearLuminance(pixels, bitmapWidth, bitmapHeight, fx, fy)
        }

        val mean = values.average()
        val signs = macroPattern(bitIndex)
        var correlation = 0.0
        for (index in values.indices) {
            correlation += (values[index] - mean) * signs[index]
        }
        return correlation
    }

    private fun bilinearLuminance(
        pixels: IntArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float
    ): Double {
        val x0 = fx.toInt().coerceIn(0, width - 1)
        val y0 = fy.toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceIn(0, width - 1)
        val y1 = (y0 + 1).coerceIn(0, height - 1)
        val dx = (fx - x0).coerceIn(0f, 1f)
        val dy = (fy - y0).coerceIn(0f, 1f)

        val l00 = luminance(pixels[y0 * width + x0])
        val l10 = luminance(pixels[y0 * width + x1])
        val l01 = luminance(pixels[y1 * width + x0])
        val l11 = luminance(pixels[y1 * width + x1])

        val top = l00 * (1f - dx) + l10 * dx
        val bottom = l01 * (1f - dx) + l11 * dx
        return (top * (1f - dy) + bottom * dy).toDouble()
    }

    private fun macroPattern(bitIndex: Int): IntArray {
        val state = bitIndex * -1640531527 + 0x13579BDF
        val s0 = if ((state and 1) == 0) 1 else -1
        val s1 = -s0
        return intArrayOf(
            s0, s0, s1, s1,
            s0, s0, s1, s1,
            s1, s1, s0, s0,
            s1, s1, s0, s0
        )
    }

    private fun normalizeLuminance(pixels: IntArray): FloatArray {
        val out = FloatArray(pixels.size)
        var sum = 0.0
        for (i in pixels.indices) {
            val l = luminance(pixels[i]).toFloat()
            out[i] = l
            sum += l
        }
        val mean = (sum / pixels.size).toFloat()
        var sqSum = 0.0
        for (i in out.indices) {
            out[i] -= mean
            sqSum += out[i] * out[i]
        }
        val std = kotlin.math.sqrt(sqSum / pixels.size).toFloat().coerceAtLeast(1f)
        for (i in out.indices) out[i] /= std
        return out
    }

    private fun locateCropInReference(
        shot: FloatArray, shotW: Int, shotH: Int,
        ref: FloatArray, refW: Int, refH: Int
    ): Pair<Int, Int>? {
        val step = 8
        val sampleStep = 4
        var bestX = 0
        var bestY = 0
        var bestScore = Float.NEGATIVE_INFINITY

        var y = 0
        while (y <= refH - shotH) {
            var x = 0
            while (x <= refW - shotW) {
                var score = 0f
                var sy = 0
                while (sy < shotH) {
                    val shotRow = sy * shotW
                    val refRow = (y + sy) * refW + x
                    var sx = 0
                    while (sx < shotW) {
                        score += shot[shotRow + sx] * ref[refRow + sx]
                        sx += sampleStep
                    }
                    sy += sampleStep
                }
                if (score > bestScore) {
                    bestScore = score
                    bestX = x
                    bestY = y
                }
                x += step
            }
            y += step
        }

        val minX = (bestX - step).coerceIn(0, refW - shotW)
        val maxX = (bestX + step).coerceIn(0, refW - shotW)
        val minY = (bestY - step).coerceIn(0, refH - shotH)
        val maxY = (bestY + step).coerceIn(0, refH - shotH)

        for (ry in minY..maxY) {
            for (rx in minX..maxX) {
                var score = 0f
                var sy = 0
                while (sy < shotH) {
                    val shotRow = sy * shotW
                    val refRow = (ry + sy) * refW + rx
                    var sx = 0
                    while (sx < shotW) {
                        score += shot[shotRow + sx] * ref[refRow + sx]
                        sx += 2
                    }
                    sy += 2
                }
                if (score > bestScore) {
                    bestScore = score
                    bestX = rx
                    bestY = ry
                }
            }
        }
        return if (bestScore > 0f) (bestX to bestY) else null
    }

    private fun luminance(pixel: Int): Int =
        (Color.red(pixel) * 299 +
            Color.green(pixel) * 587 +
            Color.blue(pixel) * 114) / 1000

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)
}
