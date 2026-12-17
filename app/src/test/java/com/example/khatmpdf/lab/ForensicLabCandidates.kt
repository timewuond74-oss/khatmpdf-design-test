package com.example.khatmpdf.lab

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Experimental, test-only carriers. These are deliberately simple baselines,
 * not production forensic watermark engines and not geometrically synchronized.
 */
internal interface ForensicLabCandidate {
    val name: String
    fun embed(image: ForensicLabImage, payload: ByteArray, strength: Double): ForensicLabImage
    fun extract(image: ForensicLabImage, payloadSizeBytes: Int): ForensicLabExtraction
    fun extractIndexed(image: ForensicLabImage, payloadSizeBytes: Int, sourceBlockIndices: IntArray): ForensicLabExtraction
}

internal data class ForensicLabExtraction(
    val payload: ByteArray,
    /** Signed accumulated evidence for each payload bit; positive means bit 1. */
    val bitEvidence: DoubleArray,
    val blocksUsed: Int
)

internal class DctDifferentialCandidate : ForensicLabCandidate {
    override val name = "DCT differential pair"

    override fun embed(image: ForensicLabImage, payload: ByteArray, strength: Double): ForensicLabImage =
        BlockDct.embed(image, payload, strength) { coeff, bit, _ ->
            val a = coeff[3][2]
            val b = coeff[2][3]
            val midpoint = (a + b) / 2.0
            val sign = if (bit) 1.0 else -1.0
            coeff[3][2] = midpoint + sign * strength
            coeff[2][3] = midpoint - sign * strength
        }

    override fun extract(image: ForensicLabImage, payloadSizeBytes: Int): ForensicLabExtraction =
        BlockDct.extract(image, payloadSizeBytes) { coeff, _ ->
            coeff[3][2] - coeff[2][3]
        }

    override fun extractIndexed(
        image: ForensicLabImage,
        payloadSizeBytes: Int,
        sourceBlockIndices: IntArray
    ): ForensicLabExtraction =
        BlockDct.extract(image, payloadSizeBytes, sourceBlockIndices) { coeff, _ ->
            coeff[3][2] - coeff[2][3]
        }
}

internal class SpreadSpectrumCandidate(private val seed: Int = 0x51A7) : ForensicLabCandidate {
    override val name = "DCT spread spectrum"

    private val carriers = arrayOf(
        1 to 2, 2 to 1, 2 to 2, 3 to 1, 1 to 3, 3 to 2,
        2 to 3, 4 to 1, 1 to 4, 3 to 3, 4 to 2, 2 to 4
    )

    override fun embed(image: ForensicLabImage, payload: ByteArray, strength: Double): ForensicLabImage =
        BlockDct.embed(image, payload, strength) { coeff, bit, blockIndex ->
            val polarity = if (bit) 1.0 else -1.0
            for (i in carriers.indices) {
                val (u, v) = carriers[i]
                coeff[v][u] += polarity * strength * pn(blockIndex, i)
            }
        }

    override fun extract(image: ForensicLabImage, payloadSizeBytes: Int): ForensicLabExtraction =
        BlockDct.extract(image, payloadSizeBytes) { coeff, blockIndex ->
            correlation(coeff, blockIndex)
        }

    override fun extractIndexed(
        image: ForensicLabImage,
        payloadSizeBytes: Int,
        sourceBlockIndices: IntArray
    ): ForensicLabExtraction =
        BlockDct.extract(image, payloadSizeBytes, sourceBlockIndices) { coeff, blockIndex ->
            correlation(coeff, blockIndex)
        }

    private fun correlation(coeff: Array<DoubleArray>, blockIndex: Int): Double {
        var correlation = 0.0
        for (i in carriers.indices) {
            val (u, v) = carriers[i]
            correlation += coeff[v][u] * pn(blockIndex, i)
        }
        return correlation / sqrt(carriers.size.toDouble())
    }

    private fun pn(block: Int, carrier: Int): Double {
        var x = seed * 31 + block * 0x45d9f3b + carrier * 0x119de1f3
        x = x xor (x ushr 16)
        x *= 0x45d9f3b
        x = x xor (x ushr 16)
        return if ((x and 1) == 0) 1.0 else -1.0
    }
}

private object BlockDct {
    private const val SIZE = 8
    private val basis: Array<DoubleArray> = Array(SIZE) { k ->
        DoubleArray(SIZE) { n ->
            val scale = if (k == 0) sqrt(1.0 / SIZE) else sqrt(2.0 / SIZE)
            scale * cos((PI * (2 * n + 1) * k) / (2.0 * SIZE))
        }
    }

    fun embed(
        image: ForensicLabImage,
        payload: ByteArray,
        strength: Double,
        update: (Array<DoubleArray>, Boolean, Int) -> Unit
    ): ForensicLabImage {
        require(payload.isNotEmpty())
        require(strength > 0.0 && strength.isFinite())
        val blocksWide = image.width / SIZE
        val blocksHigh = image.height / SIZE
        require(blocksWide > 0 && blocksHigh > 0) { "Image must contain at least one 8x8 block" }
        val output = image.pixels.copyOf()
        var blockIndex = 0
        for (by in 0 until blocksHigh) for (bx in 0 until blocksWide) {
            val block = readLuma(image, bx * SIZE, by * SIZE)
            val coeff = forward(block)
            val bitIndex = blockIndex % (payload.size * 8)
            val bit = ((payload[bitIndex / 8].toInt() ushr (7 - bitIndex % 8)) and 1) != 0
            update(coeff, bit, blockIndex)
            writeLuma(image, output, bx * SIZE, by * SIZE, inverse(coeff))
            blockIndex++
        }
        return ForensicLabImage(image.width, image.height, output)
    }

    fun extract(
        image: ForensicLabImage,
        payloadSizeBytes: Int,
        score: (Array<DoubleArray>, Int) -> Double
    ): ForensicLabExtraction = extract(image, payloadSizeBytes, null, score)

    fun extract(
        image: ForensicLabImage,
        payloadSizeBytes: Int,
        sourceBlockIndices: IntArray?,
        score: (Array<DoubleArray>, Int) -> Double
    ): ForensicLabExtraction {
        require(payloadSizeBytes > 0)
        val blocksWide = image.width / SIZE
        val blocksHigh = image.height / SIZE
        require(blocksWide > 0 && blocksHigh > 0) { "Image must contain at least one 8x8 block" }
        val blockCount = blocksWide * blocksHigh
        require(sourceBlockIndices == null || sourceBlockIndices.size == blockCount) {
            "Source block index count must match sampled 8x8 blocks"
        }
        val evidence = DoubleArray(payloadSizeBytes * 8)
        var blockIndex = 0
        for (by in 0 until blocksHigh) for (bx in 0 until blocksWide) {
            val coeff = forward(readLuma(image, bx * SIZE, by * SIZE))
            val sourceIndex = sourceBlockIndices?.get(blockIndex) ?: blockIndex
            evidence[sourceIndex % evidence.size] += score(coeff, sourceIndex)
            blockIndex++
        }
        val payload = ByteArray(payloadSizeBytes)
        for (bit in evidence.indices) {
            if (evidence[bit] > 0.0) {
                val byteIndex = bit / 8
                payload[byteIndex] = (payload[byteIndex].toInt() or (1 shl (7 - bit % 8))).toByte()
            }
        }
        return ForensicLabExtraction(payload, evidence, blockIndex)
    }

    private fun readLuma(image: ForensicLabImage, left: Int, top: Int): Array<DoubleArray> =
        Array(SIZE) { y ->
            DoubleArray(SIZE) { x ->
                val pixel = image[left + x, top + y]
                val r = (pixel ushr 16) and 0xff
                val g = (pixel ushr 8) and 0xff
                val b = pixel and 0xff
                0.299 * r + 0.587 * g + 0.114 * b
            }
        }

    private fun writeLuma(
        source: ForensicLabImage,
        output: IntArray,
        left: Int,
        top: Int,
        luma: Array<DoubleArray>
    ) {
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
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
        val temp = Array(SIZE) { DoubleArray(SIZE) }
        val output = Array(SIZE) { DoubleArray(SIZE) }
        for (y in 0 until SIZE) for (u in 0 until SIZE) {
            var sum = 0.0
            for (x in 0 until SIZE) sum += input[y][x] * basis[u][x]
            temp[y][u] = sum
        }
        for (v in 0 until SIZE) for (u in 0 until SIZE) {
            var sum = 0.0
            for (y in 0 until SIZE) sum += basis[v][y] * temp[y][u]
            output[v][u] = sum
        }
        return output
    }

    private fun inverse(coeff: Array<DoubleArray>): Array<DoubleArray> {
        val temp = Array(SIZE) { DoubleArray(SIZE) }
        val output = Array(SIZE) { DoubleArray(SIZE) }
        for (y in 0 until SIZE) for (u in 0 until SIZE) {
            var sum = 0.0
            for (v in 0 until SIZE) sum += basis[v][y] * coeff[v][u]
            temp[y][u] = sum
        }
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            var sum = 0.0
            for (u in 0 until SIZE) sum += temp[y][u] * basis[u][x]
            output[y][x] = sum
        }
        return output
    }
}
