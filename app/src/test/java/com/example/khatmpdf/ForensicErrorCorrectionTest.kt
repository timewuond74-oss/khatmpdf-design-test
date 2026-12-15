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
        // The interleaver maps source position i to transmitted position (i * 5) mod N.
        val damaged = encoded.copyOf()
        val bitCount = original.size * 8
        for (bit in 0 until bitCount) {
            for (copy in 0 until 3) {
                val sourceIndex = bit * ForensicErrorCorrection.REPETITIONS + copy
                val transmittedIndex = (sourceIndex * 5) % damaged.size
                damaged[transmittedIndex] = !damaged[transmittedIndex]
            }
        }
        val decoded = ForensicErrorCorrection.decode(damaged, original.size)
        assertNotNull(decoded)
        assertArrayEquals(original, decoded!!.payload)
    }

    @Test fun rejectsWrongEncodedLength() {
        assertNull(ForensicErrorCorrection.decode(BooleanArray(12), 1))
    }
}
