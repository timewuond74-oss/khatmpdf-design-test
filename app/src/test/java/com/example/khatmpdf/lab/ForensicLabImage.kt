package com.example.khatmpdf.lab

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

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

    /** JPEG round-trip used only to model lossy screenshot/share transformations. */
    fun jpegRoundTrip(quality: Float): ForensicLabImage {
        require(quality in 0f..1f)
        val source = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        source.setRGB(0, 0, width, height, pixels, 0, width)

        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull()
            ?: error("JDK JPEG writer is unavailable")
        val bytes = ByteArrayOutputStream()
        val output = ImageIO.createImageOutputStream(bytes)
        try {
            writer.output = output
            val params = writer.defaultWriteParam
            if (params.canWriteCompressed()) {
                params.compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT
                params.compressionQuality = quality
            }
            writer.write(null, javax.imageio.IIOImage(source, null, null), params)
            output.flush()
        } finally {
            writer.dispose()
            output.close()
        }

        val decoded = ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
            ?: error("JPEG round-trip could not be decoded")
        val result = IntArray(width * height)
        decoded.getRGB(0, 0, width, height, result, 0, width)
        return ForensicLabImage(width, height, result)
    }

    companion object {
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
