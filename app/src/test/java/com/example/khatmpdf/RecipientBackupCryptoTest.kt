package com.example.khatmpdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test

class RecipientBackupCryptoTest {
    @Test fun encryptsAndDecryptsWithTheSamePassword() {
        val plain = """{"schema":1,"recipients":{},"retired_ids":[]}""".toByteArray()
        val encrypted = RecipientBackupCrypto.encrypt(plain, "strong-pass-1".toCharArray())
        assertNotEquals(String(plain), String(encrypted))
        assertArrayEquals(plain, RecipientBackupCrypto.decrypt(encrypted, "strong-pass-1".toCharArray()))
    }

    @Test fun rejectsWrongPasswordAndTamperedData() {
        val encrypted = RecipientBackupCrypto.encrypt("registry".toByteArray(), "strong-pass-1".toCharArray())
        try { RecipientBackupCrypto.decrypt(encrypted, "wrong-pass".toCharArray()); fail("Wrong password must not decrypt") }
        catch (_: IllegalArgumentException) { }
        val tampered = encrypted.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        try { RecipientBackupCrypto.decrypt(tampered, "strong-pass-1".toCharArray()); fail("Tampered data must not decrypt") }
        catch (_: IllegalArgumentException) { }
    }
}
