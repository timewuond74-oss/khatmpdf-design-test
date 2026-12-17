package com.example.khatmpdf.lab

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Public-domain real photograph evaluation.
 * The workflow downloads a single CC0/public-domain Commons fixture into test resources.
 * It is never packaged into the Android app and is never fetched at runtime by the app.
 */
class ForensicLabPublicPhotoTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )

    @Test
    fun publicDomainPhotographJpegAndCropResizeJpegAreMeasured() {
        val file = File("src/test/resources/forensic-lab/Landscape_picture.JPG")
        assumeTrue("Public photo fixture is downloaded by the CI workflow", file.isFile)
        val decoded = ImageIO.read(file) ?: error("Could not decode public-domain JPEG fixture")
        val source = toLabImage(decoded.resizeForLab(320, 240))

        val failures = mutableListOf<String>()
        for (candidate in listOf(DctDifferentialCandidate(), SpreadSpectrumCandidate())) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            for (quality in listOf(0.95f, 0.85f, 0.70f)) {
                val compressed = ForensicLabJpegCodec.roundTrip(marked, quality)
                val reference = ForensicLabJpegCodec.roundTrip(source, quality)
                val extracted = candidate.extract(compressed, payload.size)
                val visual = ForensicLabMetrics.compare(reference, compressed)
                val bits = recoveredBits(payload, extracted.bitEvidence)
                println(
                    "FORENSIC_LAB_PUBLIC_PHOTO candidate=${candidate.name} quality=$quality " +
                        "bits=$bits/64 exact=${extracted.payload.contentEquals(payload)} " +
                        "MAE=${visual.meanAbsoluteError} PSNR_dB=${visual.peakSignalToNoiseRatioDb} " +
                        "maxDelta=${visual.maximumChannelDelta} " +
                        "status=${if (extracted.payload.contentEquals(payload)) "PASS" else "FAIL"}"
                )
                assertEquals(64, extracted.bitEvidence.size)
                assertArrayEquals(
                    "Direct JPEG photograph must recover the complete payload: " + candidate.name +
                        ", quality=" + quality,
                    payload,
                    extracted.payload
                )
                if (!extracted.payload.contentEquals(payload)) {
                    failures += "${candidate.name}/public-photo/JPEG-$quality bits=$bits/64"
                }
            }

            val markedPipeline = ForensicLabJpegCodec.roundTrip(
                marked.crop(31, 23, 240, 180).resizeNearest(180, 135), 0.82f
            )
            val synchronized = ForensicLabAutoGeometrySearch.search(
                image = markedPipeline,
                candidate = candidate,
                payloadSizeBytes = payload.size,
                minCellSize = 5.5,
                maxCellSize = 6.5,
                cellSizeStep = 0.5,
                maxOriginBlocksX = 6,
                maxOriginBlocksY = 6
            )
            val extractedPipeline = synchronized.extraction
            println(
                "FORENSIC_LAB_PUBLIC_PHOTO_PIPELINE candidate=${candidate.name} " +
                    "bits=${recoveredBits(payload, extractedPipeline.bitEvidence)}/64 " +
                    "exact=${extractedPipeline.payload.contentEquals(payload)} " +
                    "status=${if (extractedPipeline.payload.contentEquals(payload)) "PASS" else if (candidate is SpreadSpectrumCandidate) "FAIL" else "REFERENCE-BASELINE-FAIL"} " +
                    "grid=${synchronized.cellSize} phase=${synchronized.phaseX},${synchronized.phaseY} " +
                    "origin=${synchronized.originBlockX},${synchronized.originBlockY} " +
                    "score=${synchronized.evidenceScore} margin=${synchronized.scoreMargin}"
            )
            assertTrue(markedPipeline.width > 0 && markedPipeline.height > 0)
            // DCT is a measured reference baseline here, not the robust carrier
            // selected for crop/resize acceptance. Spread spectrum remains a
            // strict 64/64 requirement; its failure still blocks the gate.
            if (candidate is SpreadSpectrumCandidate &&
                !extractedPipeline.payload.contentEquals(payload)
            ) {
                failures += "${candidate.name}/public-photo/crop-resize-JPEG " +
                    "bits=${recoveredBits(payload, extractedPipeline.bitEvidence)}/64"
            }
        }
        assertTrue(
            "Exact public-photo recovery gate failed: ${failures.joinToString()}",
            failures.isEmpty()
        )
    }

    private fun toLabImage(image: BufferedImage): ForensicLabImage {
        val pixels = IntArray(image.width * image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) {
            pixels[y * image.width + x] = 0xff000000.toInt() or (image.getRGB(x, y) and 0x00ffffff)
        }
        return ForensicLabImage(image.width, image.height, pixels)
    }

    private fun BufferedImage.resizeForLab(width: Int, height: Int): BufferedImage {
        val output = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = output.createGraphics()
        try {
            graphics.drawImage(this, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return output
    }

    private fun recoveredBits(expected: ByteArray, evidence: DoubleArray): Int =
        evidence.indices.count { index ->
            val expectedBit = ((expected[index / 8].toInt() ushr (7 - index % 8)) and 1) != 0
            (evidence[index] > 0.0) == expectedBit
        }
}
