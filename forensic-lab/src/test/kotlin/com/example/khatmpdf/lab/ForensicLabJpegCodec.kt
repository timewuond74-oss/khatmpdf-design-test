package com.example.khatmpdf.lab

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Real JVM JPEG codec round-trip for test-only raster fixtures.
 * This uses the JDK ImageIO JPEG encoder/decoder, not the app's Android pipeline.
 */
internal object ForensicLabJpegCodec {
    fun roundTrip(image: ForensicLabImage, quality: Float): ForensicLabImage {
        require(quality in 0.01f..1.0f)
        val input = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                input.setRGB(x, y, image[x, y] and 0x00ffffff)
            }
        }

        val bytes = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull()
            ?: error("No JDK JPEG ImageIO writer is available")
        try {
            ImageIO.createImageOutputStream(bytes).use { output ->
                writer.output = output
                val parameters = writer.defaultWriteParam
                if (parameters.canWriteCompressed()) {
                    parameters.compressionMode = ImageWriteParam.MODE_EXPLICIT
                    parameters.compressionQuality = quality
                }
                writer.write(null, IIOImage(input, null, null), parameters)
                output.flush()
            }
        } finally {
            writer.dispose()
        }

        val decoded = ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
            ?: error("JDK JPEG decoder could not read its own output")
        val pixels = IntArray(decoded.width * decoded.height)
        for (y in 0 until decoded.height) {
            for (x in 0 until decoded.width) {
                pixels[y * decoded.width + x] = 0xff000000.toInt() or
                    (decoded.getRGB(x, y) and 0x00ffffff)
            }
        }
        return ForensicLabImage(decoded.width, decoded.height, pixels)
    }
}
