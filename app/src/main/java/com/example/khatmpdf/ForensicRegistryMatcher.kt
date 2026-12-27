package com.example.khatmpdf

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * عندما تتلف البصمة فلا تجتاز CRC: تُقارَن الإشارة المتبقية بمعرفات المستلمين المسجلين فقط.
 * النتيجة ترجيح يحتاج إلى تأكيد، وليست تحققاً.
 */
internal object ForensicRegistryMatcher {
    private const val MIN_Z = 4.8
    private const val MIN_AGREEMENT = 0.7
    private const val MIN_MARGIN = 1.0

    // أول 6 بتات صفرية في كل المعرفات (36^8 < 2^42) فلا تميّز أحداً
    private const val FIRST_BIT = 6

    data class Suggestion(val recipientId: String, val z: Double, val agreement: Double, val copiesPercent: Int = 0)

    fun match(evidence: DoubleArray, recipientIds: Collection<String>): Suggestion? {
        val copies = ForensicErrorCorrection.REPETITIONS
        val bits = evidence.size / copies
        val sums = DoubleArray(bits) { bit ->
            var total = 0.0
            for (copy in 0 until copies) {
                total += evidence[ForensicErrorCorrection.interleavedPosition(bit * copies + copy, evidence.size)]
            }
            total
        }
        var squares = 0.0
        var magnitude = 0.0
        for (bit in FIRST_BIT until bits) {
            squares += sums[bit] * sums[bit]
            magnitude += abs(sums[bit])
        }
        if (squares <= 0.0) return null

        var best: Suggestion? = null
        var second = 0.0
        for (id in recipientIds) {
            if (!ForensicRecipientIdCodec.isValidRecipientId(id)) continue
            val coded = ForensicErrorCorrection.encode(ForensicRecipientIdCodec.encode(id))
            var dot = 0.0
            for (bit in FIRST_BIT until bits) {
                val value = coded[ForensicErrorCorrection.interleavedPosition(bit * copies, evidence.size)]
                dot += if (value) sums[bit] else -sums[bit]
            }
            val z = dot / sqrt(squares)
            if (best == null || z > best.z) {
                second = best?.z ?: second
                best = Suggestion(id, z, dot / magnitude)
            } else if (z > second) {
                second = z
            }
        }
        return best?.takeIf { it.z >= MIN_Z && it.agreement >= MIN_AGREEMENT && it.z - second >= MIN_MARGIN }
            ?.let {
                val payload = ForensicRecipientIdCodec.encode(it.recipientId)
                it.copy(copiesPercent = ForensicErrorCorrection.agreementPercent(evidence, payload))
            }
    }
}
