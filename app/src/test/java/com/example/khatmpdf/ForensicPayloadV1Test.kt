package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForensicPayloadV1Test {
    @Test fun allRepresentativeIdentifiersRoundTrip() {
        listOf("K7M4P9X2", "00000000", "ZZZZZZZZ").forEach { id ->
            val encoded = ForensicPayloadV1.encode(id)
            val decoded = ForensicPayloadV1.decode(encoded)
            assertNotNull(decoded)
            assertEquals(id, decoded!!.recipientId)
            assertArrayEquals(encoded, ForensicPayloadV1.encode(decoded.recipientId))
        }
    }

    @Test fun corruptedPayloadIsRejected() {
        val encoded = ForensicPayloadV1.encode("A1B2C3D4")
        encoded[3] = (encoded[3].toInt() xor 0x20).toByte()
        assertNull(ForensicPayloadV1.decode(encoded))
    }

    @Test fun identifierMustBeExactlyEightBase36Characters() {
        assertFalse(ForensicPayloadV1.isValidRecipientId("ABC123"))
        assertFalse(ForensicPayloadV1.isValidRecipientId("ABC1234_"))
        assertFalse(ForensicPayloadV1.isValidRecipientId("abcdef12"))
        assertEquals(true, ForensicPayloadV1.isValidRecipientId("ABC12345"))
    }
}
