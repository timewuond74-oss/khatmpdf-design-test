package com.example.khatmpdf

/**
 * Bit-level repetition and interleaving for the forensic payload.
 *
 * This layer protects payload bits against a limited number of independent
 * bit errors. It does not provide geometric synchronization or image
 * watermark embedding by itself.
 */
internal object ForensicErrorCorrection {
    const val REPETITIONS = 7
    private const val INTERLEAVE_MULTIPLIER = 5

    data class DecodeResult(
        val payload: ByteArray,
        val correctedBits: Int,
        val weakBits: Int
    )

    fun encode(payload: ByteArray): BooleanArray {
        require(payload.isNotEmpty()) { "Payload cannot be empty" }
        val bitCount = payload.size * 8
        val repeated = BooleanArray(bitCount * REPETITIONS)
        for (bitIndex in 0 until bitCount) {
            val value = ((payload[bitIndex / 8].toInt() ushr (7 - bitIndex % 8)) and 1) != 0
            for (copy in 0 until REPETITIONS) {
                repeated[bitIndex * REPETITIONS + copy] = value
            }
        }
        return interleave(repeated)
    }

    fun decode(received: BooleanArray, payloadByteCount: Int): DecodeResult? {
        if (payloadByteCount <= 0) return null
        val bitCount = payloadByteCount * 8
        if (received.size != bitCount * REPETITIONS) return null
        val ordered = deinterleave(received)
        val output = ByteArray(payloadByteCount)
        var corrected = 0
        var weak = 0
        for (bitIndex in 0 until bitCount) {
            var ones = 0
            for (copy in 0 until REPETITIONS) {
                if (ordered[bitIndex * REPETITIONS + copy]) ones++
            }
            if (ones == REPETITIONS / 2) weak++
            val decodedBit = ones > REPETITIONS / 2
            val expectedCopies = if (decodedBit) REPETITIONS else 0
            corrected += if (decodedBit) REPETITIONS - ones else ones
            if (expectedCopies > 0) {
                output[bitIndex / 8] = (output[bitIndex / 8].toInt() or
                    ((if (decodedBit) 1 else 0) shl (7 - bitIndex % 8))).toByte()
            }
        }
        return DecodeResult(output, corrected, weak)
    }

    private fun interleave(input: BooleanArray): BooleanArray {
        val output = BooleanArray(input.size)
        for (index in input.indices) {
            output[(index * INTERLEAVE_MULTIPLIER) % input.size] = input[index]
        }
        return output
    }

    private fun deinterleave(input: BooleanArray): BooleanArray {
        val output = BooleanArray(input.size)
        for (index in input.indices) {
            output[index] = input[(index * INTERLEAVE_MULTIPLIER) % input.size]
        }
        return output
    }
}
