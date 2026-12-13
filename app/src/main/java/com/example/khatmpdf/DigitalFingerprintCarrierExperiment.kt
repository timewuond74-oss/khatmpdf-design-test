package com.example.khatmpdf

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Isolated carrier experiment for the project's JPEG image and rasterized-PDF path.
 *
 * The logical carrier occupies a centered 648x432 pixel region, arranged as
 * six 216x216 tiles (3 columns x 2 rows). Each tile carries three interleaved
 * copies of the 200-bit payload. Extraction combines votes from all six tiles.
 *
 * A tile is never committed on its own: all six tiles are written only after
 * every payload bit has at least three successfully embedded copies globally.
 * This keeps incomplete planting transactional while allowing mixed-content
 * pages to contribute usable blocks from different central locations.
 *
 * This remains an isolated prototype. It does not claim crop/scale synchronization.
 */
internal object DigitalFingerprintCarrierExperiment {
    private const val BLOCK = 8
    private const val GRID = 27
    private const val TILE = BLOCK * GRID
    private const val TILE_COLUMNS = 3
    private const val TILE_ROWS = 2
    private const val CARRIER_WIDTH = TILE * TILE_COLUMNS
    private const val CARRIER_HEIGHT = TILE * TILE_ROWS
    private const val REPEATS_PER_TILE = 3
    private const val BLOCKS_PER_TILE = DigitalFingerprintPayload.PAYLOAD_BITS * REPEATS_PER_TILE
    private const val TOTAL_REPEATS = REPEATS_PER_TILE * TILE_COLUMNS * TILE_ROWS

    private const val COEFF_A_U = 2
    private const val COEFF_A_V = 3
    private const val COEFF_B_U = 3
    private const val COEFF_B_V = 2
    private const val TARGET_MARGIN = 10.0
    private const val ACCEPT_MARGIN = TARGET_MARGIN * 0.55
    private const val MIN_VARIANCE = 12.0
    private const val MAX_PIXEL_DELTA = 18

    data class EmbedReport(
        val completeTiles: Int,
        val embeddedBlocks: Int,
        val skippedLowTextureBlocks: Int,
        val maxPixelDeltaRejectedBlocks: Int,
        val channelRangeRejectedBlocks: Int,
        val marginRejectedBlocks: Int,
        val minimumCopiesPerBit: Int,
        val meanAbsoluteChannelDelta: Double,
        val peakChannelDelta: Int
    )

    data class DecodeReport(
        val decoded: DigitalFingerprintPayload.Decoded,
        val bitAgreement: Double,
        val usableBits: Int,
        val tilesChecked: Int
    )

    private data class TilePosition(val left: Int, val top: Int)
    private data class TilePatch(val position: TilePosition, val pixels: IntArray)

    private enum class BlockResult {
        EMBEDDED,
        LOW_TEXTURE,
        MAX_PIXEL_DELTA,
        CHANNEL_RANGE,
        INSUFFICIENT_MARGIN
    }

    private data class Basis(
        val cosine: Array<DoubleArray>,
        val norm: DoubleArray,
        val differenceWeights: DoubleArray
    )

    private val basis: Basis by lazy {
        val cosine = Array(BLOCK) { x ->
            DoubleArray(BLOCK) { f ->
                cos((2.0 * x + 1.0) * f * PI / (2.0 * BLOCK))
            }
        }
        val norm = DoubleArray(BLOCK) { f ->
            if (f == 0) 1.0 / sqrt(BLOCK.toDouble()) else sqrt(2.0 / BLOCK)
        }
        val weights = DoubleArray(BLOCK * BLOCK)
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            weights[y * BLOCK + x] =
                norm[COEFF_A_U] * norm[COEFF_A_V] *
                    cosine[x][COEFF_A_U] * cosine[y][COEFF_A_V] -
                norm[COEFF_B_U] * norm[COEFF_B_V] *
                    cosine[x][COEFF_B_U] * cosine[y][COEFF_B_V]
        }
        Basis(cosine, norm, weights)
    }

    fun embed(bitmap: Bitmap, recipientId: java.util.UUID): EmbedReport {
        require(!bitmap.isRecycled && bitmap.isMutable) {
            "Bitmap must be mutable and available"
        }
        val positions = centralTilePositions(bitmap)
        val bits = DigitalFingerprintPayload.toBits(
            DigitalFingerprintPayload.encode(recipientId)
        )
        require(bits.size == DigitalFingerprintPayload.PAYLOAD_BITS) {
            "Unexpected forensic payload length"
        }

        val aggregateCopies = IntArray(bits.size)
        val coverageHistogram = IntArray(TOTAL_REPEATS + 1)
        val patches = ArrayList<TilePatch>(positions.size)
        var embeddedBlocks = 0
        var lowTexture = 0
        var maxPixelDeltaRejected = 0
        var channelRangeRejected = 0
        var marginRejected = 0
        var absoluteDelta = 0L
        var channelSamples = 0L
        var peakDelta = 0

        for (position in positions) {
            val tilePixels = IntArray(TILE * TILE)
            bitmap.getPixels(
                tilePixels, 0, TILE,
                position.left, position.top, TILE, TILE
            )
            val originalTile = tilePixels.copyOf()

            for (sequenceIndex in 0 until BLOCKS_PER_TILE) {
                val payloadIndex = sequenceIndex % bits.size
                val spatialIndex = spatialIndex(sequenceIndex)
                val bx = spatialIndex % GRID
                val by = spatialIndex / GRID
                when (embedBlock(
                    tilePixels, bx * BLOCK, by * BLOCK, bits[payloadIndex]
                )) {
                    BlockResult.EMBEDDED -> {
                        embeddedBlocks++
                        aggregateCopies[payloadIndex]++
                    }
                    BlockResult.LOW_TEXTURE -> lowTexture++
                    BlockResult.MAX_PIXEL_DELTA -> maxPixelDeltaRejected++
                    BlockResult.CHANNEL_RANGE -> channelRangeRejected++
                    BlockResult.INSUFFICIENT_MARGIN -> marginRejected++
                }
            }

            for (i in tilePixels.indices) {
                val old = originalTile[i]
                val now = tilePixels[i]
                val deltas = intArrayOf(
                    abs(Color.red(now) - Color.red(old)),
                    abs(Color.green(now) - Color.green(old)),
                    abs(Color.blue(now) - Color.blue(old))
                )
                for (delta in deltas) {
                    absoluteDelta += delta
                    channelSamples++
                    if (delta > peakDelta) peakDelta = delta
                }
            }
            patches += TilePatch(position, tilePixels)
        }

        val minimumCopiesPerBit = aggregateCopies.minOrNull() ?: 0
        aggregateCopies.forEach { copies ->
            coverageHistogram[copies.coerceIn(0, TOTAL_REPEATS)]++
        }

        if (minimumCopiesPerBit < 3) {
            throw IllegalArgumentException(
                "No complete central carrier. Tiles=${positions.size}, " +
                    "embedded=$embeddedBlocks, lowTexture=$lowTexture, " +
                    "maxPixelDelta=$maxPixelDeltaRejected, " +
                    "channelRange=$channelRangeRejected, margin=$marginRejected, " +
                    "minimumCopiesPerBit=$minimumCopiesPerBit, " +
                    "copyCoverage[0..$TOTAL_REPEATS]=${coverageHistogram.joinToString("/")}. " +
                    "Each payload bit needs at least 3 valid copies across the central tiles."
            )
        }

        // Commit only after the complete payload has sufficient global coverage.
        for (patch in patches) {
            bitmap.setPixels(
                patch.pixels, 0, TILE,
                patch.position.left, patch.position.top, TILE, TILE
            )
        }

        val meanDelta = if (channelSamples == 0L) 0.0
            else absoluteDelta.toDouble() / channelSamples
        return EmbedReport(
            completeTiles = 1,
            embeddedBlocks = embeddedBlocks,
            skippedLowTextureBlocks = lowTexture,
            maxPixelDeltaRejectedBlocks = maxPixelDeltaRejected,
            channelRangeRejectedBlocks = channelRangeRejected,
            marginRejectedBlocks = marginRejected,
            minimumCopiesPerBit = minimumCopiesPerBit,
            meanAbsoluteChannelDelta = meanDelta,
            peakChannelDelta = peakDelta
        )
    }

    /**
     * Decode the centered six-tile carrier and combine evidence across tiles.
     * No arbitrary crop/scale synchronization is implemented in this prototype.
     */
    fun decodeNative(bitmap: Bitmap): DecodeReport? {
        if (bitmap.isRecycled ||
            bitmap.width < CARRIER_WIDTH ||
            bitmap.height < CARRIER_HEIGHT
        ) return null

        val positions = centralTilePositionsOrNull(bitmap) ?: return null
        val votes = IntArray(DigitalFingerprintPayload.PAYLOAD_BITS)
        val totals = IntArray(DigitalFingerprintPayload.PAYLOAD_BITS)
        val tilePixels = IntArray(TILE * TILE)

        for (position in positions) {
            bitmap.getPixels(
                tilePixels, 0, TILE,
                position.left, position.top, TILE, TILE
            )
            for (sequenceIndex in 0 until BLOCKS_PER_TILE) {
                val payloadIndex = sequenceIndex % votes.size
                val spatialIndex = spatialIndex(sequenceIndex)
                val bx = spatialIndex % GRID
                val by = spatialIndex / GRID
                val decision = readBlock(tilePixels, bx * BLOCK, by * BLOCK) ?: continue
                votes[payloadIndex] += if (decision >= 0.0) 1 else -1
                totals[payloadIndex]++
            }
        }

        var usable = 0
        var agreements = 0
        val bits = BooleanArray(DigitalFingerprintPayload.PAYLOAD_BITS)
        for (i in bits.indices) {
            if (totals[i] < 3 || votes[i] == 0) continue
            if (abs(votes[i]) * 2 < totals[i]) continue
            usable++
            agreements++
            bits[i] = votes[i] > 0
        }

        if (usable != bits.size) return null
        val agreement = agreements.toDouble() / bits.size
        if (agreement < 0.90) return null

        val decoded = DigitalFingerprintPayload.decode(
            DigitalFingerprintPayload.fromBits(bits)
        ) ?: return null
        return DecodeReport(decoded, agreement, usable, positions.size)
    }

    private fun centralTilePositions(bitmap: Bitmap): List<TilePosition> {
        require(bitmap.width >= CARRIER_WIDTH && bitmap.height >= CARRIER_HEIGHT) {
            "Image or rendered PDF page must be at least ${CARRIER_WIDTH}x${CARRIER_HEIGHT} pixels"
        }
        return centralTilePositionsOrNull(bitmap)
            ?: throw IllegalArgumentException("Unable to place the central forensic carrier")
    }

    private fun centralTilePositionsOrNull(bitmap: Bitmap): List<TilePosition>? {
        if (bitmap.width < CARRIER_WIDTH || bitmap.height < CARRIER_HEIGHT) return null
        val startLeft = (bitmap.width - CARRIER_WIDTH) / 2
        val startTop = (bitmap.height - CARRIER_HEIGHT) / 2
        return buildList(TILE_COLUMNS * TILE_ROWS) {
            for (row in 0 until TILE_ROWS) {
                for (column in 0 until TILE_COLUMNS) {
                    add(
                        TilePosition(
                            startLeft + column * TILE,
                            startTop + row * TILE
                        )
                    )
                }
            }
        }
    }

    /**
     * A coprime affine permutation spreads the 600 used blocks over all 729
     * positions in each tile instead of clustering them in the upper rows.
     */
    private fun spatialIndex(sequenceIndex: Int): Int =
        (sequenceIndex * 313 + 97) % (GRID * GRID)

    private fun embedBlock(
        pixels: IntArray,
        left: Int,
        top: Int,
        bit: Boolean
    ): BlockResult {
        val values = DoubleArray(BLOCK * BLOCK)
        readLuma(pixels, left, top, values)
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        if (variance < MIN_VARIANCE) return BlockResult.LOW_TEXTURE

        val sign = if (bit) 1.0 else -1.0
        var current = coefficientDifference(values)
        if (sign * current >= TARGET_MARGIN) return BlockResult.EMBEDDED

        val weights = basis.differenceWeights
        val normSquared = weights.sumOf { it * it }
        val originalBlock = IntArray(BLOCK * BLOCK)
        var cursor = 0
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            originalBlock[cursor++] = pixels[(top + y) * TILE + left + x]
        }

        var rejectedForDelta = false
        var rejectedForRange = false
        val requiredChange = sign * TARGET_MARGIN - current
        cursor = 0
        for (y in 0 until BLOCK) {
            for (x in 0 until BLOCK) {
                val index = (top + y) * TILE + left + x
                val old = originalBlock[cursor++]
                val requested =
                    (requiredChange * weights[y * BLOCK + x] / normSquared).roundToInt()
                val minChannel = minOf(
                    Color.red(old), Color.green(old), Color.blue(old)
                )
                val maxChannel = maxOf(
                    Color.red(old), Color.green(old), Color.blue(old)
                )
                val minAllowed = maxOf(-MAX_PIXEL_DELTA, -minChannel)
                val maxAllowed = minOf(MAX_PIXEL_DELTA, 255 - maxChannel)
                if (requested < -MAX_PIXEL_DELTA || requested > MAX_PIXEL_DELTA) {
                    rejectedForDelta = true
                }
                if (requested < minAllowed || requested > maxAllowed) {
                    rejectedForRange = true
                }
                val applied = requested.coerceIn(minAllowed, maxAllowed)
                pixels[index] = Color.argb(
                    Color.alpha(old),
                    Color.red(old) + applied,
                    Color.green(old) + applied,
                    Color.blue(old) + applied
                )
            }
        }

        readLuma(pixels, left, top, values)
        current = coefficientDifference(values)
        if (sign * current >= ACCEPT_MARGIN) return BlockResult.EMBEDDED

        val order = weights.indices.sortedByDescending { sign * weights[it] }
        var madeProgress = true
        while (sign * current < ACCEPT_MARGIN && madeProgress) {
            madeProgress = false
            for (pixelIndex in order) {
                val y = pixelIndex / BLOCK
                val x = pixelIndex % BLOCK
                val index = (top + y) * TILE + left + x
                val original = originalBlock[pixelIndex]
                val now = pixels[index]
                val direction = if (sign * weights[pixelIndex] >= 0.0) 1 else -1
                val totalRed = Color.red(now) - Color.red(original)
                val totalGreen = Color.green(now) - Color.green(original)
                val totalBlue = Color.blue(now) - Color.blue(original)
                if (abs(totalRed + direction) > MAX_PIXEL_DELTA ||
                    abs(totalGreen + direction) > MAX_PIXEL_DELTA ||
                    abs(totalBlue + direction) > MAX_PIXEL_DELTA
                ) {
                    rejectedForDelta = true
                    continue
                }
                val red = Color.red(now) + direction
                val green = Color.green(now) + direction
                val blue = Color.blue(now) + direction
                if (red !in 0..255 || green !in 0..255 || blue !in 0..255) {
                    rejectedForRange = true
                    continue
                }
                pixels[index] = Color.argb(Color.alpha(now), red, green, blue)
                current += direction * weights[pixelIndex]
                madeProgress = true
                if (sign * current >= ACCEPT_MARGIN) return BlockResult.EMBEDDED
            }
        }

        // Rejected blocks remain unchanged inside the uncommitted tile patch.
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            pixels[(top + y) * TILE + left + x] = originalBlock[y * BLOCK + x]
        }
        return when {
            rejectedForDelta -> BlockResult.MAX_PIXEL_DELTA
            rejectedForRange -> BlockResult.CHANNEL_RANGE
            else -> BlockResult.INSUFFICIENT_MARGIN
        }
    }

    private fun readBlock(pixels: IntArray, left: Int, top: Int): Double? {
        val values = DoubleArray(BLOCK * BLOCK)
        readLuma(pixels, left, top, values)
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        if (variance < MIN_VARIANCE * 0.35) return null
        return coefficientDifference(values)
    }

    private fun readLuma(pixels: IntArray, left: Int, top: Int, out: DoubleArray) {
        var index = 0
        for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
            val color = pixels[(top + y) * TILE + left + x]
            out[index++] = 0.299 * Color.red(color) +
                0.587 * Color.green(color) + 0.114 * Color.blue(color)
        }
    }

    private fun coefficientDifference(values: DoubleArray): Double {
        var sum = 0.0
        val weights = basis.differenceWeights
        for (i in values.indices) sum += values[i] * weights[i]
        return sum
    }
}
