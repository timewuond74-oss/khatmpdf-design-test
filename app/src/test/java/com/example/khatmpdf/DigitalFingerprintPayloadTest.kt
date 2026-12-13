package com.example.khatmpdf

import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalFingerprintPayloadTest {
    @Test
    fun roundTripsVersionAnd128BitRecipientId() {
        val id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        val encoded = DigitalFingerprintPayload.encode(id)

        assertEquals(DigitalFingerprintPayload.PAYLOAD_BYTES, encoded.size)
        val decoded = DigitalFingerprintPayload.decode(encoded)
        assertEquals(DigitalFingerprintPayload.VERSION, decoded?.version)
        assertEquals(id, decoded?.recipientId)
    }

    @Test
    fun rejectsTruncatedAndExtendedPayloads() {
        val encoded = DigitalFingerprintPayload.encode(UUID.randomUUID())
        assertNull(DigitalFingerprintPayload.decode(encoded.copyOf(encoded.size - 1)))
        assertNull(DigitalFingerprintPayload.decode(encoded + byteArrayOf(0)))
    }

    @Test
    fun rejectsWrongMagicAndUnsupportedVersion() {
        val encoded = DigitalFingerprintPayload.encode(UUID.randomUUID())

        val wrongMagic = encoded.copyOf().also { it[0] = 0 }
        assertNull(DigitalFingerprintPayload.decode(wrongMagic))

        val wrongVersion = encoded.copyOf().also { it[4] = 2 }
        assertNull(DigitalFingerprintPayload.decode(wrongVersion))
    }

    @Test
    fun rejectsAnySingleBitCorruptionThroughCrc() {
        val encoded = DigitalFingerprintPayload.encode(UUID.randomUUID())
        for (index in encoded.indices) {
            val corrupted = encoded.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertNull("Corruption at byte $index must be rejected", DigitalFingerprintPayload.decode(corrupted))
        }
    }

    @Test
    fun bitConversionUsesMsbFirstAndRoundTrips() {
        val bytes = byteArrayOf(0x80.toByte(), 0x01, 0xA5.toByte())
        val bits = DigitalFingerprintPayload.toBits(bytes)

        assertTrue(bits[0])
        assertFalse(bits[1])
        assertTrue(bits[15])
        assertArrayEquals(bytes, DigitalFingerprintPayload.fromBits(bits))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIncompleteBitByte() {
        DigitalFingerprintPayload.fromBits(booleanArrayOf(true, false, true))
    }
}
