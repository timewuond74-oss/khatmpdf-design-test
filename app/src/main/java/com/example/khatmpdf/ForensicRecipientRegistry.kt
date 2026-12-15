package com.example.khatmpdf

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * App-private recipient registry for the new eight-character identifiers.
 * No shared-storage mirror or automatic import/export is performed here.
 * Deleted IDs are retained as tombstones and are never issued again.
 */
internal class ForensicRecipientRegistry(context: Context) {
    data class Recipient(val name: String, val id: String)

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Synchronized
    fun addRecipient(name: String): Recipient {
        val normalized = normalizeName(name)
        require(normalized.isNotEmpty()) { "أدخل اسم المستلم" }
        val records = readRecords()
        require(records.values().none { it.name.equals(normalized, ignoreCase = true) }) {
            "اسم المستلم مسجل مسبقاً"
        }
        val retired = readRetiredIds()
        var id: String
        do {
            id = buildString(ID_LENGTH) {
                repeat(ID_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
            }
        } while (records.containsKey(id) || retired.contains(id))
        records[id] = Recipient(normalized, id)
        writeRecords(records)
        return records.getValue(id)
    }

    @Synchronized
    fun renameRecipient(id: String, newName: String): Recipient {
        val normalized = normalizeName(newName)
        require(normalized.isNotEmpty()) { "أدخل اسم المستلم" }
        val records = readRecords()
        val current = records[id] ?: throw IllegalArgumentException("المستلم غير موجود")
        require(records.values.none { it.id != id && it.name.equals(normalized, ignoreCase = true) }) {
            "اسم المستلم مسجل مسبقاً"
        }
        val updated = current.copy(name = normalized)
        records[id] = updated
        writeRecords(records)
        return updated
    }

    @Synchronized
    fun deleteRecipient(id: String) {
        val records = readRecords()
        require(records.remove(id) != null) { "المستلم غير موجود" }
        val retired = readRetiredIds()
        retired.add(id)
        val recordsJson = JSONObject()
        records.values.forEach { recordsJson.put(it.id, it.name) }
        val retiredJson = JSONArray()
        retired.sorted().forEach { retiredJson.put(it) }
        check(
            prefs.edit()
                .putString(KEY_RECORDS, recordsJson.toString())
                .putString(KEY_RETIRED, retiredJson.toString())
                .commit()
        ) { "تعذر حفظ حذف المستلم وتثبيت معرفه ضمن المعرفات المحظورة" }
    }

    @Synchronized
    fun findById(id: String): Recipient? = readRecords()[id]

    @Synchronized
    fun allRecipients(): List<Recipient> =
        readRecords().values.sortedBy { it.name.lowercase() }

    @Synchronized
    fun count(): Int = readRecords().size

    private fun readRecords(): LinkedHashMap<String, Recipient> {
        val result = linkedMapOf<String, Recipient>()
        val json = try { JSONObject(prefs.getString(KEY_RECORDS, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val keys = json.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val name = json.optString(id).trim()
            if (ForensicPayloadV1.isValidRecipientId(id) && name.isNotEmpty()) {
                result[id] = Recipient(name, id)
            }
        }
        return result
    }

    private fun writeRecords(records: Map<String, Recipient>) {
        val json = JSONObject()
        records.values.forEach { json.put(it.id, it.name) }
        check(prefs.edit().putString(KEY_RECORDS, json.toString()).commit()) {
            "تعذر حفظ سجل المستلمين محلياً"
        }
    }

    private fun readRetiredIds(): MutableSet<String> {
        val array = try { JSONArray(prefs.getString(KEY_RETIRED, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(ForensicPayloadV1::isValidRecipientId) }.toMutableSet()
    }

    private fun writeRetiredIds(ids: Set<String>) {
        val array = JSONArray()
        ids.sorted().forEach { array.put(it) }
        check(prefs.edit().putString(KEY_RETIRED, array.toString()).commit()) {
            "تعذر حفظ سجل المعرفات المحذوفة"
        }
    }

    private fun normalizeName(value: String): String = value.trim().replace(Regex("\\s+"), " ")

    companion object {
        private const val PREFS_NAME = "forensic_recipient_registry_v2"
        private const val KEY_RECORDS = "recipients"
        private const val KEY_RETIRED = "retired_ids"
        private const val ID_LENGTH = 8
        private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    }
}
