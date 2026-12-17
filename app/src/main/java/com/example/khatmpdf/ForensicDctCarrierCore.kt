package com.example.khatmpdf

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin DCT carrier core for the replacement forensic pipeline.
 *
 * This is an application-source implementation, not yet wired to Bitmap/PDF
 * or the UI. It embeds the unchanged 8-byte recipient frame after the existing
 * sevenfold FEC/interleaver. It deliberately exposes raw channel evidence;
 * raw scores are NOT calibrated log-likelihoods and must not be passed to the
 * adaptive fusion policy until calibration has been measured.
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

    private val spreadCarriers = arrayOf(
        1 to 2, 2 to 1, 2 to 2, 3 to 1, 1 to 3, 3 to 2,
        2 to 3, 4 to 1, 1 to 4, 3 to 3, 4 to 2, 2 to 4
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

    /**
     * Extracts from a crop whose 8x8 DCT grid origin is displaced from the
     * crop's top-left. sequenceRowStrideMod and sequenceOffset describe the
     * original row-major coded-bit address modulo the 448-bit frame.
     */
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
                val coeff = forward(readLuma(source, bx * BLOCK, by * BLOCK))
                val bit = coded[blockIndex % CODED_BITS]
                val polarity = if (bit) 1.0 else -1.0
                when (channel) {
                    ForensicDctChannel.SPREAD_SPECTRUM -> {
                        for (i in spreadCarriers.indices) {
                            val (u, v) = spreadCarriers[i]
                            // The carrier sequence repeats with the 448-bit coded frame.
                            // Extraction addresses the same frame slot, so PN must
                            // use that slot rather than the unbounded raster block index.
                            coeff[v][u] += polarity * strength * pn(blockIndex % CODED_BITS, i)
                        }
                    }
                    ForensicDctChannel.DIFFERENTIAL -> {
                        val midpoint = (coeff[3][2] + coeff[2][3]) / 2.0
                        coeff[3][2] = midpoint + polarity * strength
                        coeff[2][3] = midpoint - polarity * strength
                    }
                }
                writeLuma(source, output, bx * BLOCK, by * BLOCK, inverse(coeff))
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

    private fun pn(block: Int, carrier: Int): Double {
        var x = DEFAULT_SEED * 31 + block * 0x45d9f3b + carrier * 0x119de1f3
        x = x xor (x ushr 16)
        x *= 0x45d9f3b
        x = x xor (x ushr 16)
        return if ((x and 1) == 0) 1.0 else -1.0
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
        luma: Array<DoubleArray>
    ) {
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            val index = (top + y) * source.width + left + x
            val original = source.pixels[index]
            val oldY = 0.299 * ((original ushr 16) and 0xff) +
                0.587 * ((original ushr 8) and 0xff) + 0.114 * (original and 0xff)
            val delta = luma[y][x] - oldY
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
