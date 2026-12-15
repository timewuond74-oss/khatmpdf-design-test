package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForensicRecipientIdCodecTest {
    @Test fun representativeIdentifiersRoundTripWithCrc() {
        listOf("K7M4P9X2", "00000000", "ZZZZZZZZ").forEach { id ->
            val encoded = ForensicRecipientIdCodec.encode(id)
            assertEquals(8, encoded.size) // six ID bytes + two CRC bytes
            val decoded = ForensicRecipientIdCodec.decode(encoded)
            assertNotNull(decoded)
            assertEquals(id, decoded!!.recipientId)
            assertArrayEquals(encoded, ForensicRecipientIdCodec.encode(decoded.recipientId))
        }
    }

    @Test fun decoderRejectsWrongEncodedLength() {
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(5)))
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(6)))
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(7)))
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(9)))
    }

    @Test fun decoderRejectsCrcMismatch() {
        val encoded = ForensicRecipientIdCodec.encode("K7M4P9X2")
        encoded[2] = (encoded[2].toInt() xor 0x01).toByte()
        assertNull(ForensicRecipientIdCodec.decode(encoded))
    }

    @Test fun decoderRejectsValuesOutsideEightCharacterBase36Space() {
        // All six ID bytes set: definitely greater than 36^8.
        val invalidIdBytes = ByteArray(8) { 0xff.toByte() }
        // Build a frame with a valid CRC over the out-of-range six-byte value.
        val frame = invalidIdBytes.copyOf()
        val crc = crc16CcittFalseForTest(frame, 0, 6)
        frame[6] = (crc ushr 8).toByte()
        frame[7] = crc.toByte()
        assertNull(ForensicRecipientIdCodec.decode(frame))
    }

    @Test fun identifierMustBeExactlyEightUppercaseBase36Characters() {
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("ABC123"))
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("ABC1234_"))
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("abcdef12"))
        assertTrue(ForensicRecipientIdCodec.isValidRecipientId("ABC12345"))
    }

    private fun crc16CcittFalseForTest(bytes: ByteArray, offset: Int, length: Int): Int {
        var crc = 0xffff
        for (i in offset until offset + length) {
            crc = crc xor ((bytes[i].toInt() and 0xff) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xffff
                } else {
                    (crc shl 1) and 0xffff
                }
            }
        }
        return crc
    }
}
