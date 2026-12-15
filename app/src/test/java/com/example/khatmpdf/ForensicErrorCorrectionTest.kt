package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForensicErrorCorrectionTest {
    @Test fun roundTripPreservesPayload() {
        val original = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)
        val decoded = ForensicErrorCorrection.decode(ForensicErrorCorrection.encode(original), original.size)
        assertNotNull(decoded)
        assertArrayEquals(original, decoded!!.payload)
    }

    @Test fun majorityVotingCorrectsThreeCopiesPerBit() {
        val original = byteArrayOf(0x55, 0x33, 0x0f, 0x7e)
        val damaged = ForensicErrorCorrection.encode(original)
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

    @Test fun interleavingIsReversibleForPayloadLengthsDivisibleByFive() {
        // These lengths previously produced a non-permutation with the fixed stride of five.
        for (length in listOf(5, 10, 15, 20)) {
            val original = ByteArray(length) { index -> (index * 37 + length).toByte() }
            val encoded = ForensicErrorCorrection.encode(original)
            val decoded = ForensicErrorCorrection.decode(encoded, original.size)
            assertNotNull("length=$length", decoded)
            assertArrayEquals("length=$length", original, decoded!!.payload)
        }
    }

    @Test fun rejectsWrongEncodedLength() {
        assertNull(ForensicErrorCorrection.decode(BooleanArray(12), 1))
    }
}
