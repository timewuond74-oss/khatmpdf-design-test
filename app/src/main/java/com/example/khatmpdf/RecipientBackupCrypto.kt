package com.example.khatmpdf

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Offline password-encrypted backup container: AES-256-GCM with PBKDF2-HMAC-SHA256. */
internal object RecipientBackupCrypto {
    private val random = SecureRandom()
    private val magic = byteArrayOf(0x4B, 0x52, 0x42, 0x31)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val ITERATIONS = 180_000
    private const val KEY_BITS = 256

    fun encrypt(plainText: ByteArray, password: CharArray): ByteArray {
        require(password.size >= 8) { "كلمة المرور يجب أن تتكون من 8 أحرف على الأقل" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(magic)
        val encrypted = cipher.doFinal(plainText)
        return ByteArrayOutputStream().apply { write(magic); write(salt); write(iv); write(encrypted) }.toByteArray()
    }

    fun decrypt(container: ByteArray, password: CharArray): ByteArray {
        require(password.isNotEmpty()) { "أدخل كلمة مرور النسخة الاحتياطية" }
        require(container.size > magic.size + SALT_BYTES + IV_BYTES + 16) { "ملف النسخة الاحتياطية غير صالح أو تالف" }
        require(container.copyOfRange(0, magic.size).contentEquals(magic)) { "صيغة ملف النسخة الاحتياطية غير معروفة" }
        val saltStart = magic.size
        val ivStart = saltStart + SALT_BYTES
        val dataStart = ivStart + IV_BYTES
        val salt = container.copyOfRange(saltStart, ivStart)
        val iv = container.copyOfRange(ivStart, dataStart)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(magic)
        return try {
            cipher.doFinal(container.copyOfRange(dataStart, container.size))
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("كلمة المرور غير صحيحة أو أن الملف تعرض للتلف")
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeySpec(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,
                "AES"
            )
        } finally { spec.clearPassword() }
    }
}
