package com.example.khatmpdf.lab

import com.example.khatmpdf.ForensicErrorCorrection
import com.example.khatmpdf.ForensicRecipientIdCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * First end-to-end protocol integration check for the isolated carrier lab.
 *
 * Uses the real application recipient-ID frame (six Base36 bytes + CRC-16)
 * and the real sevenfold FEC/interleaver. The carrier remains test-only.
 */
class ForensicLabProtocolIntegrationTest {
    @Test
    fun spreadSpectrumCarriesRealRecipientFrameThroughApplicationFec() {
        val recipientId = "A1B2C3D4"
        val frame = ForensicRecipientIdCodec.encode(recipientId)
        assertEquals(8, frame.size)

        val fecBits = ForensicErrorCorrection.encode(frame)
        assertEquals(8 * 8 * 7, fecBits.size)
        val carrierPayload = packBits(fecBits)

        // Representative dimensions from the user's previously tested image.
        val source = naturalisticScene(923, 638)
        val candidate = SpreadSpectrumCandidate()
        val marked = candidate.embed(source, carrierPayload, strength = 18.0)
        val extracted = candidate.extract(marked, carrierPayload.size)

        val receivedBits = BooleanArray(extracted.bitEvidence.size) {
            extracted.bitEvidence[it] > 0.0
        }
        val decoded = ForensicErrorCorrection.decode(receivedBits, frame.size)
        val resolved = decoded?.let { ForensicRecipientIdCodec.decode(it.payload) }

        val correctCarrierBits = receivedBits.indices.count { receivedBits[it] == fecBits[it] }
        println(
            "FORENSIC_LAB_PROTOCOL_DIRECT id=$recipientId " +
                "carrierBits=$correctCarrierBits/${fecBits.size} " +
                "fecCorrected=${decoded?.correctedCopies} weakBits=${decoded?.weakBits} " +
                "crcVerified=${resolved != null} blocks=${extracted.blocksUsed}"
        )

        assertEquals(fecBits.size, extracted.bitEvidence.size)
        assertNotNull("FEC and CRC must recover the real recipient frame", resolved)
        assertEquals(recipientId, resolved?.recipientId)
    }

    @Test
    fun unmarkedImageMustNotResolveToAnyRecipientThroughRealFecAndCrc() {
        val source = naturalisticScene(923, 638)
        val candidate = SpreadSpectrumCandidate()
        val extracted = candidate.extract(source, 392)
        val receivedBits = BooleanArray(extracted.bitEvidence.size) {
            extracted.bitEvidence[it] > 0.0
        }
        val decoded = ForensicErrorCorrection.decode(receivedBits, 8)
        val resolved = decoded?.let { ForensicRecipientIdCodec.decode(it.payload) }

        println(
            "FORENSIC_LAB_PROTOCOL_NEGATIVE carrierBits=${receivedBits.size} " +
                "fecDecoded=${decoded != null} crcVerified=${resolved != null}"
        )
        assertNull("An unmarked image must not resolve to a recipient ID", resolved)
    }

    private fun packBits(bits: BooleanArray): ByteArray {
        require(bits.isNotEmpty() && bits.size % 8 == 0)
        return ByteArray(bits.size / 8).also { output ->
            bits.forEachIndexed { index, bit ->
                if (bit) {
                    output[index / 8] = (
                        output[index / 8].toInt() or (1 shl (7 - index % 8))
                    ).toByte()
                }
            }
        }
    }

    private fun naturalisticScene(width: Int, height: Int): ForensicLabImage {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val xf = x.toDouble() / width
                val yf = y.toDouble() / height
                val wave = sin(2.0 * PI * (xf * 3.1 + yf * 1.7))
                val detail = sin(2.0 * PI * (xf * 17.0 - yf * 11.0))
                val red = (92 + 48 * wave + 13 * detail).toInt().coerceIn(0, 255)
                val green = (112 + 39 * sin(2.0 * PI * yf * 2.2) + 9 * detail)
                    .toInt().coerceIn(0, 255)
                val blue = (78 + 52 * cosLike(xf, yf) + 11 * detail)
                    .toInt().coerceIn(0, 255)
                pixels[y * width + x] =
                    (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return ForensicLabImage(width, height, pixels)
    }

    private fun cosLike(x: Double, y: Double): Double =
        sin(2.0 * PI * (x * 1.3 + y * 2.8 + 0.25))
}
