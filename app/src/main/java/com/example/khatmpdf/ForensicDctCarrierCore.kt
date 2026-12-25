package com.example.khatmpdf

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin DCT carrier core with low/mid-frequency JPEG-resilient carriers
 * and perceptual white-clipping protection so PDF pages remain visually clean.
 */
internal data class ForensicArgbRaster(
    val width: Int,
    val height: Int,
    val pixels: IntArray
) {
    init {
        require(width >= 8 && height >= 8)
        require(pixels.size == width * height)
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]
}

internal enum class ForensicDctChannel {
    SPREAD_SPECTRUM,
    DIFFERENTIAL
}

internal data class ForensicDctCarrierExtraction(
    val channel: ForensicDctChannel,
    /** Raw signed accumulated carrier scores for the 448 FEC-coded bits. */
    val codedBitEvidence: DoubleArray,
    val blocksUsed: Int
) {
    init {
        require(codedBitEvidence.size == ForensicErrorCorrection.REPETITIONS * 64)
        require(blocksUsed >= 0)
    }

    fun decodeVerifiedPayload(): ForensicRecipientIdCodec.DecodedId? {
        if (blocksUsed == 0 || codedBitEvidence.any { !it.isFinite() }) return null
        val hardBits = BooleanArray(codedBitEvidence.size) { codedBitEvidence[it] > 0.0 }
        val corrected = ForensicErrorCorrection.decode(hardBits, 8) ?: return null
        if (corrected.correctedCopies > ForensicErrorCorrection.MAX_CORRECTED_COPIES) return null
        return ForensicRecipientIdCodec.decode(corrected.payload)
    }
}

internal object ForensicDctCarrierCore {
    private const val BLOCK = 8
    private const val CODED_BITS = 8 * 8 * ForensicErrorCorrection.REPETITIONS
    private const val DEFAULT_SEED = 0x51A7

    private val basis: Array<DoubleArray> = Array(BLOCK) { k ->
        DoubleArray(BLOCK) { n ->
            val scale = if (k == 0) sqrt(1.0 / BLOCK) else sqrt(2.0 / BLOCK)
            scale * cos((PI * (2 * n + 1) * k) / (2.0 * BLOCK))
        }
    }

    // Low-to-mid frequency DCT positions that survive WhatsApp, Facebook, and Signal JPEG quantization.
    // Higher frequencies like (4,2) or (2,4) are wiped out by heavy social media compression.
    private val spreadCarriers = arrayOf(
        1 to 1, 1 to 2, 2 to 1, 2 to 2,
        3 to 1, 1 to 3, 3 to 2, 2 to 3
    )

    fun embedSpreadSpectrum(
        source: ForensicArgbRaster,
        recipientId: String,
        strength: Double,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicArgbRaster = embed(source, recipientId, strength, ForensicDctChannel.SPREAD_SPECTRUM, cancellation)

    fun embedDifferential(
        source: ForensicArgbRaster,
        recipientId: String,
        strength: Double,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicArgbRaster = embed(source, recipientId, strength, ForensicDctChannel.DIFFERENTIAL, cancellation)

    fun extractSpreadSpectrum(
        image: ForensicArgbRaster,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctCarrierExtraction = extract(image, ForensicDctChannel.SPREAD_SPECTRUM, cancellation)

    fun extractDifferential(
        image: ForensicArgbRaster,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctCarrierExtraction = extract(image, ForensicDctChannel.DIFFERENTIAL, cancellation)

    internal fun extractSpreadSpectrumAtGeometry(
        image: ForensicArgbRaster,
        pixelPhaseX: Int,
        pixelPhaseY: Int,
        sequenceRowStrideMod: Int,
        sequenceOffset: Int,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): ForensicDctCarrierExtraction {
        require(pixelPhaseX in 0..7 && pixelPhaseY in 0..7)
        require(sequenceRowStrideMod in 0 until CODED_BITS)
        require(sequenceOffset in 0 until CODED_BITS)
        return extract(
            image, ForensicDctChannel.SPREAD_SPECTRUM, cancellation,
            pixelPhaseX, pixelPhaseY, sequenceRowStrideMod, sequenceOffset
        )
    }

    /**
     * Precomputes block correlation scores across the entire 8x8 grid for a fixed (phaseX, phaseY)
     * so rowStride and sequenceOffset searches run in microseconds without recomputing DCTs.
     */
    internal fun computeBlockScores(
        image: ForensicArgbRaster,
        phaseX: Int,
        phaseY: Int,
        cancellation: ForensicCancellationToken = ForensicCancellationToken()
    ): BlockScoreGrid {
        val blocksWide = (image.width - phaseX) / BLOCK
        val blocksHigh = (image.height - phaseY) / BLOCK
        if (blocksWide <= 0 || blocksHigh <= 0) {
            return BlockScoreGrid(0, 0, Array(0) { DoubleArray(0) })
        }
        // For each block (by, bx), store its correlation against each of the 448 PN sequences
        // Only needed when searching unknown offsets; for fast search we compute per-block DCT once.
        val blockDcts = Array(blocksHigh * blocksWide) { DoubleArray(spreadCarriers.size) }
        var idx = 0
        for (by in 0 until blocksHigh) {
            cancellation.throwIfCancelled()
            for (bx in 0 until blocksWide) {
                val coeff = forward(readLuma(image, phaseX + bx * BLOCK, phaseY + by * BLOCK))
                val arr = blockDcts[idx++]
                for (i in spreadCarriers.indices) {
                    val (u, v) = spreadCarriers[i]
                    arr[i] = coeff[v][u]
                }
            }
        }
        return BlockScoreGrid(blocksWide, blocksHigh, blockDcts)
    }

    internal class BlockScoreGrid(
        val blocksWide: Int,
        val blocksHigh: Int,
        val blockCarrierCoeffs: Array<DoubleArray>
    ) {
        private val invSqrtCarriers = 1.0 / sqrt(spreadCarriers.size.toDouble())

        fun extractAt(rowStrideMod: Int, sequenceOffset: Int): ForensicDctCarrierExtraction {
            val evidence = DoubleArray(CODED_BITS)
            var idx = 0
            for (by in 0 until blocksHigh) {
                var seq = (sequenceOffset + by * rowStrideMod) % CODED_BITS
                for (bx in 0 until blocksWide) {
                    val coeffs = blockCarrierCoeffs[idx++]
                    var correlation = 0.0
                    for (i in coeffs.indices) {
                        correlation += coeffs[i] * pn(seq, i)
                    }
                    evidence[seq] += correlation * invSqrtCarriers
                    seq++
                    if (seq == CODED_BITS) seq = 0
                }
            }
            return ForensicDctCarrierExtraction(
                ForensicDctChannel.SPREAD_SPECTRUM,
                evidence,
                blocksWide * blocksHigh
            )
        }
    }

    internal fun resizeBilinear(source: ForensicArgbRaster, newWidth: Int, newHeight: Int): ForensicArgbRaster {
        val dstW = max(8, newWidth)
        val dstH = max(8, newHeight)
        if (dstW == source.width && dstH == source.height) return source

        val out = IntArray(dstW * dstH)
        val scaleX = source.width.toFloat() / dstW.toFloat()
        val scaleY = source.height.toFloat() / dstH.toFloat()

        for (y in 0 until dstH) {
            val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (source.height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, source.height - 1)
            val wy = fy - y0
            val row0 = y0 * source.width
            val row1 = y1 * source.width
            val outRow = y * dstW

            for (x in 0 until dstW) {
                val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (source.width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, source.width - 1)
                val wx = fx - x0

                val p00 = source.pixels[row0 + x0]
                val p10 = source.pixels[row0 + x1]
                val p01 = source.pixels[row1 + x0]
                val p11 = source.pixels[row1 + x1]

                val w00 = (1f - wx) * (1f - wy)
                val w10 = wx * (1f - wy)
                val w01 = (1f - wx) * wy
                val w11 = wx * wy

                val r = (((p00 ushr 16) and 0xff) * w00 + ((p10 ushr 16) and 0xff) * w10 +
                    ((p01 ushr 16) and 0xff) * w01 + ((p11 ushr 16) and 0xff) * w11).roundToInt().coerceIn(0, 255)
                val g = (((p00 ushr 8) and 0xff) * w00 + ((p10 ushr 8) and 0xff) * w10 +
                    ((p01 ushr 8) and 0xff) * w01 + ((p11 ushr 8) and 0xff) * w11).roundToInt().coerceIn(0, 255)
                val b = ((p00 and 0xff) * w00 + (p10 and 0xff) * w10 +
                    (p01 and 0xff) * w01 + (p11 and 0xff) * w11).roundToInt().coerceIn(0, 255)

                out[outRow + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return ForensicArgbRaster(dstW, dstH, out)
    }

    internal fun codedFrameLength(): Int = CODED_BITS

    private fun embed(
        source: ForensicArgbRaster,
        recipientId: String,
        strength: Double,
        channel: ForensicDctChannel,
        cancellation: ForensicCancellationToken
    ): ForensicArgbRaster {
        require(ForensicRecipientIdCodec.isValidRecipientId(recipientId))
        require(strength > 0.0 && strength.isFinite())
        val coded = ForensicErrorCorrection.encode(ForensicRecipientIdCodec.encode(recipientId))
        require(coded.size == CODED_BITS) { "Unexpected forensic FEC frame length" }

        val output = source.pixels.copyOf()
        val blocksWide = source.width / BLOCK
        val blocksHigh = source.height / BLOCK
        var blockIndex = 0
        for (by in 0 until blocksHigh) {
            cancellation.throwIfCancelled()
            for (bx in 0 until blocksWide) {
                val blockLuma = readLuma(source, bx * BLOCK, by * BLOCK)
                val meanLuma = blockMean(blockLuma)
                val coeff = forward(blockLuma)
                val bit = coded[blockIndex % CODED_BITS]
                val polarity = if (bit) 1.0 else -1.0

                // Perceptual masking: keep pure white backgrounds clean (no visible speckles)
                // while maintaining strong signal in text and mid-tone regions.
                val adaptiveStrength = when {
                    meanLuma >= 250.0 -> strength * 0.58
                    meanLuma >= 235.0 -> strength * 0.78
                    meanLuma <= 15.0 -> strength * 0.65
                    else -> strength * 1.15
                }

                when (channel) {
                    ForensicDctChannel.SPREAD_SPECTRUM -> {
                        for (i in spreadCarriers.indices) {
                            val (u, v) = spreadCarriers[i]
                            coeff[v][u] += polarity * adaptiveStrength * pn(blockIndex % CODED_BITS, i)
                        }
                    }
                    ForensicDctChannel.DIFFERENTIAL -> {
                        val midpoint = (coeff[3][2] + coeff[2][3]) / 2.0
                        coeff[3][2] = midpoint + polarity * adaptiveStrength
                        coeff[2][3] = midpoint - polarity * adaptiveStrength
                    }
                }
                writeLuma(source, output, bx * BLOCK, by * BLOCK, inverse(coeff), meanLuma >= 250.0)
                blockIndex++
            }
        }
        return ForensicArgbRaster(source.width, source.height, output)
    }

    private fun extract(
        image: ForensicArgbRaster,
        channel: ForensicDctChannel,
        cancellation: ForensicCancellationToken,
        phaseX: Int = 0,
        phaseY: Int = 0,
        sequenceRowStrideMod: Int = image.width / BLOCK,
        sequenceOffset: Int = 0
    ): ForensicDctCarrierExtraction {
        val blocksWide = (image.width - phaseX) / BLOCK
        val blocksHigh = (image.height - phaseY) / BLOCK
        val evidence = DoubleArray(CODED_BITS)
        var blocksUsed = 0
        for (by in 0 until blocksHigh) {
            cancellation.throwIfCancelled()
            for (bx in 0 until blocksWide) {
                val sequenceIndex = (sequenceOffset + by * sequenceRowStrideMod + bx) % CODED_BITS
                val coeff = forward(readLuma(image, phaseX + bx * BLOCK, phaseY + by * BLOCK))
                val score = when (channel) {
                    ForensicDctChannel.SPREAD_SPECTRUM -> {
                        var correlation = 0.0
                        for (i in spreadCarriers.indices) {
                            val (u, v) = spreadCarriers[i]
                            correlation += coeff[v][u] * pn(sequenceIndex, i)
                        }
                        correlation / sqrt(spreadCarriers.size.toDouble())
                    }
                    ForensicDctChannel.DIFFERENTIAL -> coeff[3][2] - coeff[2][3]
                }
                evidence[sequenceIndex] += score
                blocksUsed++
            }
        }
        return ForensicDctCarrierExtraction(channel, evidence, blocksUsed)
    }

    internal fun pn(block: Int, carrier: Int): Double {
        var x = DEFAULT_SEED * 31 + block * 0x45d9f3b + carrier * 0x119de1f3
        x = x xor (x ushr 16)
        x *= 0x45d9f3b
        x = x xor (x ushr 16)
        return if ((x and 1) == 0) 1.0 else -1.0
    }

    private fun blockMean(luma: Array<DoubleArray>): Double {
        var sum = 0.0
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) sum += luma[y][x]
        return sum / (BLOCK * BLOCK)
    }

    private fun readLuma(image: ForensicArgbRaster, left: Int, top: Int): Array<DoubleArray> =
        Array(BLOCK) { y ->
            DoubleArray(BLOCK) { x ->
                val pixel = image[left + x, top + y]
                0.299 * ((pixel ushr 16) and 0xff) +
                    0.587 * ((pixel ushr 8) and 0xff) +
                    0.114 * (pixel and 0xff)
            }
        }

    private fun writeLuma(
        source: ForensicArgbRaster,
        output: IntArray,
        left: Int,
        top: Int,
        luma: Array<DoubleArray>,
        isNearWhite: Boolean
    ) {
        // On pure white pages (255), shift the block baseline down slightly so both + and -
        // swings fit inside [244..255] without hard-clipping half the waveform or creating harsh dots.
        val baselineShift = if (isNearWhite) -4.0 else 0.0

        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            val index = (top + y) * source.width + left + x
            val original = source.pixels[index]
            val oldY = 0.299 * ((original ushr 16) and 0xff) +
                0.587 * ((original ushr 8) and 0xff) + 0.114 * (original and 0xff)
            val delta = (luma[y][x] + baselineShift) - oldY
            fun channel(shift: Int): Int =
                ((((original ushr shift) and 0xff) + delta).roundToInt()).coerceIn(0, 255)
            output[index] = (original and -0x1000000) or
                (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }

    private fun forward(input: Array<DoubleArray>): Array<DoubleArray> {
        val temp = Array(BLOCK) { DoubleArray(BLOCK) }
        val output = Array(BLOCK) { DoubleArray(BLOCK) }
        for (y in 0 until BLOCK) for (u in 0 until BLOCK) {
            var sum = 0.0
            for (x in 0 until BLOCK) sum += input[y][x] * basis[u][x]
            temp[y][u] = sum
        }
        for (v in 0 until BLOCK) for (u in 0 until BLOCK) {
            var sum = 0.0
            for (y in 0 until BLOCK) sum += basis[v][y] * temp[y][u]
            output[v][u] = sum
        }
        return output
    }

    private fun inverse(coeff: Array<DoubleArray>): Array<DoubleArray> {
        val temp = Array(BLOCK) { DoubleArray(BLOCK) }
        val output = Array(BLOCK) { DoubleArray(BLOCK) }
        for (y in 0 until BLOCK) for (u in 0 until BLOCK) {
            var sum = 0.0
            for (v in 0 until BLOCK) sum += basis[v][y] * coeff[v][u]
            temp[y][u] = sum
        }
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            var sum = 0.0
            for (u in 0 until BLOCK) sum += temp[y][u] * basis[u][x]
            output[y][x] = sum
        }
        return output
    }
}
