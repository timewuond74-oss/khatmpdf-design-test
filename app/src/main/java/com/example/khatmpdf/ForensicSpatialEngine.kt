package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Robust, screenshot-resilient spatial forensic engine.
 * Uses 4x4 homogeneous macro-blocks and dense multi-scale search to survive
 * screen capture downscaling, cropping, and WhatsApp/Facebook/Signal compression.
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

        // Dense non-overlapping tiling across the entire page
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
     * Blind extraction across full or cropped screenshots without needing the original file.
     */
    fun extract(source: Bitmap): ScanResult? {
        if (source.width < 64 || source.height < 64) return null
        val maxDim = max(source.width, source.height)
        val searchBitmap = if (maxDim > 1600) {
            val scale = 1600f / maxDim
            Bitmap.createScaledBitmap(
                source,
                max(64, (source.width * scale).roundToInt()),
                max(64, (source.height * scale).roundToInt()),
                true
            )
        } else source

        val owned = searchBitmap !== source
        val width = searchBitmap.width
        val height = searchBitmap.height
        val pixels = IntArray(width * height)
        searchBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        try {
            // Dense scale pyramid covering 300DPI PDF -> phone screen -> WhatsApp compression
            val candidateTileSizes = buildList {
                var s = 256
                while (s >= 64) {
                    add(s)
                    s -= 8
                }
                add(272)
                add(288)
                add(304)
                add(320)
            }.filter { it <= width && it <= height }

            for (tileSize in candidateTileSizes) {
                val maxX = width - tileSize
                val maxY = height - tileSize
                val coarseStep = max(4, tileSize / 20)

                // Stage 1: Coarse search by total sync energy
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

                // Stage 2: Fine 1-pixel alignment around top energy peak
                val fineResult = searchNeighborhood(
                    pixels, width, height, bestX, bestY, coarseStep + 2, tileSize,
                    "استخراج مباشر متعدد المقاييس"
                )
                if (fineResult != null) return fineResult

                // Stage 3: Full grid sweep with 3px step if high-contrast text skewed the energy peak
                var fy = 0
                while (fy <= maxY) {
                    var fx = 0
                    while (fx <= maxX) {
                        val res = scanTile(pixels, width, height, fx, fy, tileSize, "استخراج مباشر شامل")
                        if (res != null) return res
                        fx += 3
                    }
                    fy += 3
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
     * and scale ratio, then extracts the forensic signal.
     */
    fun extractWithReference(croppedScreenshot: Bitmap, referencePage: Bitmap): ScanResult? {
        if (croppedScreenshot.width < 64 || croppedScreenshot.height < 64) return null

        // Try direct blind extraction first
        extract(croppedScreenshot)?.let { return it }

        val baseRatio = min(
            croppedScreenshot.width.toFloat() / referencePage.width.toFloat(),
            croppedScreenshot.height.toFloat() / referencePage.height.toFloat()
        )
        val scaleFactors = listOf(
            1.0f, 0.96f, 1.04f, 0.92f, 1.08f, 0.88f, 1.12f, 0.80f, 1.20f,
            0.70f, 0.60f, 0.50f, 0.43f, 0.35f, 0.28f
        ).map { (baseRatio * it).coerceIn(0.15f, 1.5f) }.distinct()

        val shotW = croppedScreenshot.width
        val shotH = croppedScreenshot.height
        val shotPixels = IntArray(shotW * shotH)
        croppedScreenshot.getPixels(shotPixels, 0, shotW, 0, 0, shotW, shotH)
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

                val match = locateCropInReference(shotNorm, shotW, shotH, refNorm, scaledRefW, scaledRefH)
                    ?: continue

                val (cropX, cropY) = match
                val effectiveTileSize = (TILE * scale).roundToInt()
                if (effectiveTileSize < 56) continue

                val origCropX = (cropX / scale).roundToInt()
                val origCropY = (cropY / scale).roundToInt()
                val tileOffsetX = ((TILE - (origCropX % TILE)) % TILE * scale).roundToInt()
                val tileOffsetY = ((TILE - (origCropY % TILE)) % TILE * scale).roundToInt()

                val result = searchNeighborhood(
                    shotPixels, shotW, shotH,
                    tileOffsetX, tileOffsetY,
                    radius = 14,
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
            val quadSigns = quadrantPattern(bitIndex)

            // Each 8x8 cell has four 4x4 homogeneous blocks: two (+amp) and two (-amp).
            // Homogeneous 4x4 blocks survive heavy JPEG compression & screenshot downscaling,
            // while balanced +/- pairs keep the visual appearance clean and unnoticeable.
            for (quadrant in 0..3) {
                val patchX = left + cellX + (quadrant % 2) * PATCH
                val patchY = top + cellY + (quadrant / 2) * PATCH
                val qSign = sign * quadSigns[quadrant]

                for (dy in 0 until PATCH) {
                    for (dx in 0 until PATCH) {
                        val x = patchX + dx
                        val y = patchY + dy
                        val old = bitmap.getPixel(x, y)
                        val luma = luminance(old)

                        // Strong enough to survive WhatsApp JPEG (amp=7 on white, 10 on midtones)
                        // while remaining visually clean and free of artifacts.
                        val adaptiveAmp = when {
                            luma >= 245 -> 7
                            luma <= 20 -> 7
                            else -> 10
                        }

                        val delta = qSign * adaptiveAmp
                        val red = (Color.red(old) + delta).coerceIn(0, 255)
                        val green = (Color.green(old) + delta).coerceIn(0, 255)
                        val blue = (Color.blue(old) + delta).coerceIn(0, 255)
                        bitmap.setPixel(x, y, Color.argb(Color.alpha(old), red, green, blue))
                    }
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
            totalEnergy += abs(cellCorrelation(pixels, bitmapWidth, bitmapHeight, left, top, cellX, cellY, scale, bitIndex))
            bitIndex += 3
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
            val corr = cellCorrelation(pixels, bitmapWidth, bitmapHeight, left, top, cellX, cellY, scale, bitIndex)
            received[bitIndex] = corr >= 0.0
        }

        val decoded = ForensicErrorCorrection.decode(received, 16) ?: return null
        val envelope = decoded.payload
        val frame = envelope.copyOfRange(0, 8)
        val expectedExtension = sha256(frame).copyOfRange(0, 8)
        if (!MessageDigest.isEqual(expectedExtension, envelope.copyOfRange(8, 16))) return null
        val id = ForensicRecipientIdCodec.decode(frame)?.recipientId ?: return null
        val confidence = 1.0 - decoded.weakBits.toDouble() / received.size
        // Cryptographic SHA-256 + CRC-16 already eliminates false positives; allow lower confidence under heavy compression
        if (confidence < 0.42) return null
        return ScanResult(id, confidence, decoded.correctedCopies, decoded.weakBits, method)
    }

    private fun cellCorrelation(
        pixels: IntArray,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Int,
        top: Int,
        cellX: Int,
        cellY: Int,
        scale: Float,
        bitIndex: Int
    ): Double {
        val quadMeans = DoubleArray(4)
        for (quadrant in 0..3) {
            val originX = cellX + (quadrant % 2) * PATCH
            val originY = cellY + (quadrant / 2) * PATCH
            // Sample the interior center of each 4x4 block (offsets 1.0 and 2.0) to avoid boundary blurring
            val l0 = bilinearLuminance(pixels, bitmapWidth, bitmapHeight, left + (originX + 1.0f) * scale, top + (originY + 1.0f) * scale)
            val l1 = bilinearLuminance(pixels, bitmapWidth, bitmapHeight, left + (originX + 2.0f) * scale, top + (originY + 1.0f) * scale)
            val l2 = bilinearLuminance(pixels, bitmapWidth, bitmapHeight, left + (originX + 1.0f) * scale, top + (originY + 2.0f) * scale)
            val l3 = bilinearLuminance(pixels, bitmapWidth, bitmapHeight, left + (originX + 2.0f) * scale, top + (originY + 2.0f) * scale)
            quadMeans[quadrant] = (l0 + l1 + l2 + l3) * 0.25
        }

        val cellMean = quadMeans.average()
        val signs = quadrantPattern(bitIndex)
        var corr = 0.0
        for (q in 0..3) {
            corr += (quadMeans[q] - cellMean) * signs[q]
        }
        return corr
    }

    /**
     * Zero-mean 4-quadrant checkerboard/diagonal pattern for each 8x8 cell.
     */
    private fun quadrantPattern(bitIndex: Int): IntArray {
        val state = (bitIndex * -1640531527 + 0x13579BDF) ushr 1
        return when (state % 6) {
            0 -> intArrayOf(1, -1, -1, 1)
            1 -> intArrayOf(-1, 1, 1, -1)
            2 -> intArrayOf(1, 1, -1, -1)
            3 -> intArrayOf(-1, -1, 1, 1)
            4 -> intArrayOf(1, -1, 1, -1)
            else -> intArrayOf(-1, 1, -1, 1)
        }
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
