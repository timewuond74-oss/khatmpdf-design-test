package com.example.khatmpdf.lab

import org.junit.Assert.assertTrue
import org.junit.Test

class ForensicLabGeometrySearchTest {
    private val payload = byteArrayOf(
        0x31, 0x72, 0xA5.toByte(), 0xC6.toByte(),
        0x09, 0x5B, 0xDE.toByte(), 0xE1.toByte()
    )

    @Test
    fun reportsBestGridHypothesisForCropAndResizeWithoutAssumingRecovery() {
        val source = ForensicLabImage.deterministic(320, 240, seed = 23)
        val transforms = listOf(
            "center-crop" to { image: ForensicLabImage -> image.crop(40, 32, 240, 176) },
            "resize-75" to { image: ForensicLabImage -> image.resizeNearest(240, 180) }
        )
        val candidates = listOf(DctDifferentialCandidate(), SpreadSpectrumCandidate())

        for (candidate in candidates) {
            val marked = candidate.embed(source, payload, strength = 18.0)
            for ((transformName, transform) in transforms) {
                val transformed = transform(marked)
                val baseline = candidate.extract(transformed, payload.size)
                val synchronized = ForensicLabGeometrySearch.searchCentered(
                    image = transformed,
                    candidate = candidate,
                    payloadSizeBytes = payload.size,
                    minCellSize = 6.0,
                    maxCellSize = 11.0,
                    cellSizeStep = 2.5
                )
                val baselineBits = recoveredBits(payload, baseline.bitEvidence)
                val synchronizedBits = recoveredBits(payload, synchronized.extraction.bitEvidence)
                println(
                    "FORENSIC_LAB_GEOMETRY candidate=${candidate.name} transform=$transformName " +
                        "baselineBits=$baselineBits/64 synchronizedBits=$synchronizedBits/64 " +
                        "cellSize=${synchronized.cellSize} phase=${synchronized.phaseX},${synchronized.phaseY} " +
                        "visibleGrid=${synchronized.visibleColumns}x${synchronized.visibleRows} " +
                        "score=${synchronized.evidenceScore} margin=${synchronized.scoreMargin}"
                )
                assertTrue(synchronized.extraction.blocksUsed > 0)
                assertTrue(synchronized.cellSize in 6.0..11.0)
                assertTrue(synchronized.evidenceScore >= 0.0)
            }
        }
    }

    private fun recoveredBits(expected: ByteArray, evidence: DoubleArray): Int {
        var count = 0
        for (index in evidence.indices) {
            val expectedBit = ((expected[index / 8].toInt() ushr (7 - index % 8)) and 1) != 0
            if ((evidence[index] > 0.0) == expectedBit) count++
        }
        return count
    }
}
