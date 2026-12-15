package com.example.khatmpdf

import java.nio.ByteBuffer

/**
 * Compact logical payload for the new forensic signal.
 *
 * The recipient identifier is exactly eight uppercase base-36 characters.
 * This class only serializes and validates the payload; it is not an image
 * watermarking or error-correction implementation.
 */
internal object ForensicPayloadV1 {
    private const val VERSION: Int = 1
    private const val ID_LENGTH = 8
    private const val BODY_LENGTH = 6 // version + 5-byte recipient ID
    private const val PAYLOAD_LENGTH = 8 // body + CRC-16
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val ID_SPACE = 2_821_109_907_456L // 36^8

    data class Payload(val recipientId: String, val version: Int = VERSION)

    fun isValidRecipientId(value: String): Boolean {
        if (value.length != ID_LENGTH) return false
        if (value.any { it !in ALPHABET }) return false
        return runCatching { idToNumber(value) }.getOrNull()?.let { it in 0 until ID_SPACE } == true
    }

    fun encode(recipientId: String): ByteArray {
        require(isValidRecipientId(recipientId)) { "Recipient ID must be eight uppercase letters or digits" }
        val body = ByteArray(BODY_LENGTH)
        body[0] = VERSION.toByte()
        var value = idToNumber(recipientId)
        for (i in 5 downTo 1) {
            body[i] = (value and 0xff).toByte()
            value = value ushr 8
        }
        val crc = crc16(body)
        return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    fun decode(bytes: ByteArray): Payload? {
        if (bytes.size != PAYLOAD_LENGTH) return null
        val body = bytes.copyOfRange(0, BODY_LENGTH)
        if ((body[0].toInt() and 0xff) != VERSION) return null
        val expected = ((bytes[6].toInt() and 0xff) shl 8) or (bytes[7].toInt() and 0xff)
        if (crc16(body) != expected) return null
        var value = 0L
        for (i in 1..5) value = (value shl 8) or (body[i].toLong() and 0xffL)
        if (value >= ID_SPACE) return null
        return Payload(numberToId(value))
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

    private fun crc16(data: ByteArray): Int {
        var crc = 0xffff
        for (byte in data) {
            crc = crc xor ((byte.toInt() and 0xff) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) else (crc shl 1)
                crc = crc and 0xffff
            }
        }
        return crc
    }
}
