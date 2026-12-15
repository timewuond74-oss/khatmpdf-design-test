package com.example.khatmpdf

/**
 * Encodes only the recipient identifier as semantic payload.
 *
 * The eight-character base-36 ID is packed into six bytes. No version,
 * recipient name, phone, timestamp, file metadata, checksum, or device data
 * is included. Error-correction redundancy is handled separately.
 */
internal object ForensicRecipientIdCodec {
    private const val ID_LENGTH = 8
    private const val ENCODED_LENGTH = 6
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val ID_SPACE = 2_821_109_907_456L // 36^8

    data class DecodedId(val recipientId: String)

    fun isValidRecipientId(value: String): Boolean {
        if (value.length != ID_LENGTH) return false
        if (value.any { it !in ALPHABET }) return false
        return runCatching { idToNumber(value) }.getOrNull()?.let { it in 0 until ID_SPACE } == true
    }

    fun encode(recipientId: String): ByteArray {
        require(isValidRecipientId(recipientId)) {
            "Recipient ID must be eight uppercase letters or digits"
        }
        val bytes = ByteArray(ENCODED_LENGTH)
        var value = idToNumber(recipientId)
        for (i in ENCODED_LENGTH - 1 downTo 0) {
            bytes[i] = (value and 0xff).toByte()
            value = value ushr 8
        }
        return bytes
    }

    fun decode(bytes: ByteArray): DecodedId? {
        if (bytes.size != ENCODED_LENGTH) return null
        var value = 0L
        for (byte in bytes) value = (value shl 8) or (byte.toLong() and 0xffL)
        if (value >= ID_SPACE) return null
        return DecodedId(numberToId(value))
    }

    private fun idToNumber(id: String): Long {
        var value = 0L
        id.forEach { ch -> value = value * 36L + ALPHABET.indexOf(ch) }
        return value
    }

    private fun numberToId(number: Long): String {
        var value = number
        val chars = CharArray(ID_LENGTH)
        for (i in ID_LENGTH - 1 downTo 0) {
            chars[i] = ALPHABET[(value % 36L).toInt()]
            value /= 36L
        }
        return String(chars)
    }
}
