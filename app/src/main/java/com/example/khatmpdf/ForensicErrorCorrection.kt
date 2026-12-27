package com.example.khatmpdf

/**
 * Sevenfold repetition code with deterministic interleaving.
 * Corrects up to three inverted copies for each encoded payload bit.
 * It is a payload coding layer only, not an image watermarking engine.
 */
internal object ForensicErrorCorrection {
    const val REPETITIONS = 7
    /**
     * أقصى عدد نسخ مصححة يُقبل معه التطابق (من 448). البيانات العشوائية تعطي نحو 154،
     * وبدون هذا الحد قد ينتج البحث الواسع معرفاً خاطئاً يجتاز CRC-16 بالمصادفة.
     */
    const val MAX_CORRECTED_COPIES = 110
    private const val INTERLEAVE_MULTIPLIER = 5

    data class DecodeResult(val payload: ByteArray, val correctedCopies: Int, val weakBits: Int)

    /** موضع النسخة رقم index داخل الإطار المشذَّر. */
    fun interleavedPosition(index: Int, size: Int): Int = (index * interleaveMultiplier(size)) % size

    /**
     * فك بالقرار اللين: يجمع قوة الإشارة للنسخ السبع بدلاً من التصويت، فيتحمل ضغطاً أشد.
     * correctedCopies = عدد النسخ المخالفة للقرار.
     */
    fun decodeSoft(evidence: DoubleArray, payloadByteCount: Int): DecodeResult? {
        val bitCount = payloadByteCount * 8
        if (payloadByteCount <= 0 || evidence.size != bitCount * REPETITIONS) return null
        val output = ByteArray(payloadByteCount)
        var disagreeing = 0
        for (bit in 0 until bitCount) {
            var total = 0.0
            for (copy in 0 until REPETITIONS) total += evidence[interleavedPosition(bit * REPETITIONS + copy, evidence.size)]
            val value = total > 0.0
            for (copy in 0 until REPETITIONS) {
                if ((evidence[interleavedPosition(bit * REPETITIONS + copy, evidence.size)] > 0.0) != value) disagreeing++
            }
            if (value) {
                output[bit / 8] = (output[bit / 8].toInt() or (1 shl (7 - bit % 8))).toByte()
            }
        }
        return DecodeResult(output, disagreeing, 0)
    }

    /** نسبة مواضع الإشارة التي توافق ترميز الحمولة. */
    fun agreementPercent(evidence: DoubleArray, payload: ByteArray): Int {
        val coded = encode(payload)
        if (coded.size != evidence.size) return 0
        return evidence.indices.count { (evidence[it] > 0.0) == coded[it] } * 100 / evidence.size
    }

    fun encode(payload: ByteArray): BooleanArray {
        require(payload.isNotEmpty()) { "Payload cannot be empty" }
        val bitCount = payload.size * 8
        val repeated = BooleanArray(bitCount * REPETITIONS)
        for (bitIndex in 0 until bitCount) {
            val value = ((payload[bitIndex / 8].toInt() ushr (7 - bitIndex % 8)) and 1) != 0
            for (copy in 0 until REPETITIONS) repeated[bitIndex * REPETITIONS + copy] = value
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
            if (ones == 3 || ones == 4) weak++
            val decodedBit = ones >= 4
            corrected += if (decodedBit) REPETITIONS - ones else ones
            if (decodedBit) {
                output[bitIndex / 8] = (output[bitIndex / 8].toInt() or
                    (1 shl (7 - bitIndex % 8))).toByte()
            }
        }
        return DecodeResult(output, corrected, weak)
    }

    private fun interleave(input: BooleanArray): BooleanArray {
        val output = BooleanArray(input.size)
        val multiplier = interleaveMultiplier(input.size)
        for (index in input.indices) output[(index * multiplier) % input.size] = input[index]
        return output
    }

    private fun deinterleave(input: BooleanArray): BooleanArray {
        val output = BooleanArray(input.size)
        val multiplier = interleaveMultiplier(input.size)
        for (index in input.indices) output[index] = input[(index * multiplier) % input.size]
        return output
    }

    /**
     * The stride must be coprime with the stream length or the mapping is not
     * a permutation. A fixed stride of five silently collided for payload
     * lengths whose encoded bit count was divisible by five.
     */
    private fun interleaveMultiplier(size: Int): Int {
        var candidate = INTERLEAVE_MULTIPLIER
        while (greatestCommonDivisor(candidate, size) != 1) candidate++
        return candidate
    }

    private fun greatestCommonDivisor(left: Int, right: Int): Int {
        var a = left
        var b = right
        while (b != 0) {
            val remainder = a % b
            a = b
            b = remainder
        }
        return a
    }
}
