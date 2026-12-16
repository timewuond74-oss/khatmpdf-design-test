package com.example.khatmpdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ForensicRecipientRegistryTest {
    private lateinit var registry: ForensicRecipientRegistry

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("forensic_recipient_registry_v2", 0).edit().clear().commit()
        registry = ForensicRecipientRegistry(app)
    }

    @Test
    fun renamingAndChangingPhoneKeepThePermanentIdentifier() {
        val original = registry.addRecipient("المستلم الأول")
        val renamed = registry.renameRecipient(original.id, "المستلم المعدل")
        val withPhone = registry.updateRecipientPhone(renamed.id, "+967700000000")

        assertEquals(original.id, renamed.id)
        assertEquals(original.id, withPhone.id)
        assertEquals("المستلم المعدل", registry.findByName("  المستلم   المعدل ")?.name)
        assertEquals("+967700000000", registry.findById(original.id)?.phone)
    }

    @Test
    fun clearingOptionalPhoneDoesNotChangeIdentifier() {
        val original = registry.addRecipient("مستلم")
        val withPhone = registry.updateRecipientPhone(original.id, "12345")
        val withoutPhone = registry.updateRecipientPhone(withPhone.id, "  ")

        assertEquals(original.id, withoutPhone.id)
        assertNull(withoutPhone.phone)
    }

    @Test
    fun differentRecipientsReceiveDifferentValidIdentifiers() {
        val first = registry.addRecipient("الأول")
        val second = registry.addRecipient("الثاني")

        assertNotEquals(first.id, second.id)
        assertTrue(ForensicPayloadV1.isValidRecipientId(first.id))
        assertTrue(ForensicPayloadV1.isValidRecipientId(second.id))
        assertNotNull(registry.findById(first.id))
        assertNotNull(registry.findById(second.id))
    }

    @Test
    fun backupRestorePreservesPermanentIdAndPhone() {
        val recipient = registry.addRecipient("مستلم النسخة")
        registry.updateRecipientPhone(recipient.id, "+967700000000")
        val backup = registry.exportBackupJson()
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("forensic_recipient_registry_v2", 0).edit().clear().commit()
        val restored = ForensicRecipientRegistry(RuntimeEnvironment.getApplication())
        assertEquals(1, restored.restoreBackupJson(backup))
        assertEquals(recipient.id, restored.findByName("مستلم النسخة")?.id)
        assertEquals("+967700000000", restored.findById(recipient.id)?.phone)
    }

    @Test
    fun duplicateNamesAreRejectedIgnoringCaseAndWhitespace() {
        registry.addRecipient("Recipient One")
        val rejected = runCatching { registry.addRecipient("  recipient   one ") }.isFailure
        assertTrue(rejected)
    }
}
