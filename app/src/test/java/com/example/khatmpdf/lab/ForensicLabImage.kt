package com.example.khatmpdf.lab

import kotlin.random.Random

/**
 * Test-only raster model. It is deliberately separate from Android production
 * code and contains no watermarking or recipient-registry behavior.
 */
internal data class ForensicLabImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray
) {
    init {
        require(width > 0 && height > 0)
        require(pixels.size == width * height)
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]

    fun crop(left: Int, top: Int, cropWidth: Int, cropHeight: Int): ForensicLabImage {
        require(left >= 0 && top >= 0)
        require(cropWidth > 0 && cropHeight > 0)
        require(left + cropWidth <= width && top + cropHeight <= height)
        val output = IntArray(cropWidth * cropHeight)
        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                output[y * cropWidth + x] = get(left + x, top + y)
            }
        }
        return ForensicLabImage(cropWidth, cropHeight, output)
    }

    /** Deterministic nearest-neighbour resampling for repeatable geometry tests. */
    fun resizeNearest(newWidth: Int, newHeight: Int): ForensicLabImage {
        require(newWidth > 0 && newHeight > 0)
        val output = IntArray(newWidth * newHeight)
        for (y in 0 until newHeight) {
            val sourceY = ((y.toLong() * height) / newHeight).toInt().coerceAtMost(height - 1)
            for (x in 0 until newWidth) {
                val sourceX = ((x.toLong() * width) / newWidth).toInt().coerceAtMost(width - 1)
                output[y * newWidth + x] = get(sourceX, sourceY)
            }
        }
        return ForensicLabImage(newWidth, newHeight, output)
    }

    /**
     * Deterministic scalar quantization approximation for a lossy pipeline.
     * This is NOT a JPEG encoder and must not be reported as a JPEG test.
     */
    fun lossyQuantizationApproximation(quality: Float): ForensicLabImage {
        require(quality in 0f..1f)
        val step = (1 + ((1f - quality) * 31f).toInt()).coerceAtLeast(1)
        val output = IntArray(pixels.size)
        for (index in pixels.indices) {
            val argb = pixels[index]
            fun quantize(shift: Int): Int {
                val channel = (argb ushr shift) and 0xff
                return (((channel + step / 2) / step) * step).coerceIn(0, 255)
            }
            output[index] = (0xff shl 24) or
                (quantize(16) shl 16) or
                (quantize(8) shl 8) or
                quantize(0)
        }
        return ForensicLabImage(width, height, output)
    }

    companion object {
        fun randomizedTexture(width: Int, height: Int, seed: Int): ForensicLabImage {
            require(width > 0 && height > 0)
            val random = Random(seed)
            val pixels = IntArray(width * height) {
                val red = random.nextInt(256)
                val green = random.nextInt(256)
                val blue = random.nextInt(256)
                (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
            return ForensicLabImage(width, height, pixels)
        }

        fun deterministic(width: Int, height: Int, seed: Int = 1): ForensicLabImage {
            require(width > 0 && height > 0)
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val red = (x * 13 + y * 3 + seed * 17) and 0xff
                    val green = (x * 5 + y * 11 + seed * 29) and 0xff
                    val blue = (x * 7 + y * 19 + seed * 37) and 0xff
                    pixels[y * width + x] =
                        (0xff shl 24) or (red shl 16) or (green shl 8) or blue
                }
            }
            return ForensicLabImage(width, height, pixels)
        }
    }
}
