package com.example.khatmpdf

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

/**
 * Versioned identity payload for the next-generation forensic mark.
 *
 * This codec deliberately contains no image-processing code. Error correction
 * and the image carrier are separate layers and must not change this wire format.
 * CRC32 detects accidental corruption; it is not a cryptographic signature.
 */
internal object DigitalFingerprintPayload {
    const val VERSION: Int = 1
    const val ID_BYTES: Int = 16
    const val PAYLOAD_BYTES: Int = 25
    const val PAYLOAD_BITS: Int = PAYLOAD_BYTES * 8

    private val MAGIC = byteArrayOf(0x4B, 0x44, 0x46, 0x50) // "KDFP"
    private const val HEADER_BYTES = 5
    private const val CRC_BYTES = 4

    data class Decoded(val version: Int, val recipientId: UUID)

    fun encode(recipientId: UUID): ByteArray {
        val body = ByteBuffer.allocate(HEADER_BYTES + ID_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(VERSION.toByte())
            .putLong(recipientId.mostSignificantBits)
            .putLong(recipientId.leastSignificantBits)
            .array()
        val crc = CRC32().apply { update(body) }.value
        return ByteBuffer.allocate(PAYLOAD_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(body)
            .putInt(crc.toInt())
            .array()
    }

    fun decode(payload: ByteArray): Decoded? {
        if (payload.size != PAYLOAD_BYTES) return null
        for (index in MAGIC.indices) {
            if (payload[index] != MAGIC[index]) return null
        }
        val version = payload[MAGIC.size].toInt() and 0xFF
        if (version != VERSION) return null

        val bodyLength = payload.size - CRC_BYTES
        val expectedCrc = ByteBuffer.wrap(payload, bodyLength, CRC_BYTES)
            .order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val actualCrc = CRC32().apply { update(payload, 0, bodyLength) }.value
        if (actualCrc != expectedCrc) return null

        val buffer = ByteBuffer.wrap(payload, HEADER_BYTES, ID_BYTES).order(ByteOrder.BIG_ENDIAN)
        return Decoded(
            version = version,
            recipientId = UUID(buffer.long, buffer.long)
        )
    }

    /** Stable MSB-first bit order for the carrier and its test vectors. */
    fun toBits(payload: ByteArray): BooleanArray {
        return BooleanArray(payload.size * 8) { bitIndex ->
            val byte = payload[bitIndex / 8].toInt() and 0xFF
            ((byte ushr (7 - bitIndex % 8)) and 1) != 0
        }
    }

    /** Converts an MSB-first bit stream back to bytes; incomplete bytes are rejected. */
    fun fromBits(bits: BooleanArray): ByteArray {
        require(bits.isNotEmpty() && bits.size % 8 == 0) {
            "Bit stream length must be a non-zero multiple of eight"
        }
        return ByteArray(bits.size / 8) { byteIndex ->
            var value = 0
            for (bit in 0 until 8) {
                if (bits[byteIndex * 8 + bit]) value = value or (1 shl (7 - bit))
            }
            value.toByte()
        }
    }
}
