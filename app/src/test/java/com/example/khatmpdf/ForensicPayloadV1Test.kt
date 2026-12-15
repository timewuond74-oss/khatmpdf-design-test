package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForensicRecipientIdCodecTest {
    @Test fun representativeIdentifiersRoundTripAsExactlySixBytes() {
        listOf("K7M4P9X2", "00000000", "ZZZZZZZZ").forEach { id ->
            val encoded = ForensicRecipientIdCodec.encode(id)
            assertEquals(6, encoded.size)
            val decoded = ForensicRecipientIdCodec.decode(encoded)
            assertNotNull(decoded)
            assertEquals(id, decoded!!.recipientId)
            assertArrayEquals(encoded, ForensicRecipientIdCodec.encode(decoded.recipientId))
        }
    }

    @Test fun decoderRejectsWrongEncodedLength() {
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(5)))
        assertNull(ForensicRecipientIdCodec.decode(ByteArray(7)))
    }

    @Test fun decoderRejectsValuesOutsideEightCharacterBase36Space() {
        // 36^8 does not fit in 6 bytes; this is the first out-of-range value.
        val outOfRange = byteArrayOf(0x01, 0x00, 0x00, 0x00, 0x00, 0x00)
        assertNull(ForensicRecipientIdCodec.decode(outOfRange))
    }

    @Test fun identifierMustBeExactlyEightUppercaseBase36Characters() {
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("ABC123"))
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("ABC1234_"))
        assertFalse(ForensicRecipientIdCodec.isValidRecipientId("abcdef12"))
        assertEquals(true, ForensicRecipientIdCodec.isValidRecipientId("ABC12345"))
    }
}
