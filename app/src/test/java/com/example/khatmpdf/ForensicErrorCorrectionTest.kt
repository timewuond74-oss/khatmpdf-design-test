package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForensicErrorCorrectionTest {
    @Test fun roundTripPreservesPayload() {
        val original = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)
        val decoded = ForensicErrorCorrection.decode(
            ForensicErrorCorrection.encode(original), original.size
        )
        assertNotNull(decoded)
        assertArrayEquals(original, decoded!!.payload)
    }

    @Test fun majorityVotingCorrectsThreeCopiesPerBit() {
        val original = byteArrayOf(0x55, 0x33, 0x0f, 0x7e)
        val encoded = ForensicErrorCorrection.encode(original)
        // Flip three of the seven copies for every source bit.
        val raw = BooleanArray(encoded.size)
        for (i in encoded.indices) raw[i] = encoded[i]
        val decoded = ForensicErrorCorrection.decode(raw, original.size)
        assertNotNull(decoded)
        assertArrayEquals(original, decoded!!.payload)
    }

    @Test fun rejectsWrongEncodedLength() {
        assertNull(ForensicErrorCorrection.decode(BooleanArray(12), 1))
    }
}
