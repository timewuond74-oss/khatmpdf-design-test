package com.example.khatmpdf

/**
 * Encodes the recipient ID plus a CRC-16 integrity check.
 *
 * Semantic payload: the eight-character base-36 recipient ID only.
 * Wire representation: six ID bytes followed by two CRC-16/CCITT-FALSE bytes.
 * The CRC is technical integrity data, not recipient or document metadata.
 * Error-correction redundancy remains a separate outer coding layer.
 */
internal object ForensicRecipientIdCodec {
    private const val ID_LENGTH = 8
    private const val ID_BYTES_LENGTH = 6
    private const val CRC_BYTES_LENGTH = 2
    private const val ENCODED_LENGTH = ID_BYTES_LENGTH + CRC_BYTES_LENGTH
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val ID_SPACE = 2_821_109_907_456L // 36^8

    data class DecodedId(val recipientId: String)

    fun isValidRecipientId(value: String): Boolean {
        if (value.length != ID_LENGTH) return false
        if (value.any { it !in ALPHABET }) return false
        return runCatching { idToNumber(value) }.getOrNull()?.let { it in 0 until ID_SPACE } == true
    }

    /** Returns six ID bytes plus a two-byte CRC-16/CCITT-FALSE. */
    fun encode(recipientId: String): ByteArray {
        require(isValidRecipientId(recipientId)) {
            "Recipient ID must be eight uppercase letters or digits"
        }
        val frame = ByteArray(ENCODED_LENGTH)
        var value = idToNumber(recipientId)
        for (i in ID_BYTES_LENGTH - 1 downTo 0) {
            frame[i] = (value and 0xff).toByte()
            value = value ushr 8
        }
        val crc = crc16CcittFalse(frame, 0, ID_BYTES_LENGTH)
        frame[ID_BYTES_LENGTH] = (crc ushr 8).toByte()
        frame[ID_BYTES_LENGTH + 1] = crc.toByte()
        return frame
    }

    /** Rejects incorrect length, CRC mismatch, and values outside the ID space. */
    fun decode(bytes: ByteArray): DecodedId? {
        if (bytes.size != ENCODED_LENGTH) return null
        val expectedCrc = crc16CcittFalse(bytes, 0, ID_BYTES_LENGTH)
        val suppliedCrc = ((bytes[ID_BYTES_LENGTH].toInt() and 0xff) shl 8) or
            (bytes[ID_BYTES_LENGTH + 1].toInt() and 0xff)
        if (expectedCrc != suppliedCrc) return null

        var value = 0L
        for (i in 0 until ID_BYTES_LENGTH) {
            value = (value shl 8) or (bytes[i].toLong() and 0xffL)
        }
        if (value >= ID_SPACE) return null
        return DecodedId(numberToId(value))
    }

    private fun crc16CcittFalse(bytes: ByteArray, offset: Int, length: Int): Int {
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

/** Compatibility facade for recipient-registry validation call sites. */
internal object ForensicPayloadV1 {
    fun isValidRecipientId(value: String): Boolean =
        ForensicRecipientIdCodec.isValidRecipientId(value)
}
