package com.example.khatmpdf

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** App-private recipient registry. Recipient IDs are permanent and never recycled. */
internal class ForensicRecipientRegistry(context: Context) {
    data class Recipient(val name: String, val id: String, val phone: String? = null)
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Synchronized fun addRecipient(name: String): Recipient {
        val normalized = normalizeName(name)
        require(normalized.isNotEmpty()) { "أدخل اسم المستلم" }
        val records = readRecords()
        require(records.values.none { it.name.equals(normalized, ignoreCase = true) }) { "اسم المستلم مسجل مسبقاً" }
        val retired = readRetiredIds()
        var id: String
        do {
            id = buildString(ID_LENGTH) { repeat(ID_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }
        } while (records.containsKey(id) || retired.contains(id))
        records[id] = Recipient(normalized, id, null)
        writeRecords(records)
        return records.getValue(id)
    }

    @Synchronized fun renameRecipient(id: String, newName: String): Recipient {
        val normalized = normalizeName(newName)
        require(normalized.isNotEmpty()) { "أدخل اسم المستلم" }
        val records = readRecords()
        val current = records[id] ?: throw IllegalArgumentException("المستلم غير موجود")
        require(records.values.none { it.id != id && it.name.equals(normalized, ignoreCase = true) }) { "اسم المستلم مسجل مسبقاً" }
        val updated = current.copy(name = normalized)
        records[id] = updated
        writeRecords(records)
        return updated
    }

    @Synchronized fun deleteRecipient(id: String) {
        val records = readRecords()
        require(records.remove(id) != null) { "المستلم غير موجود" }
        val retired = readRetiredIds().apply { add(id) }
        writeRegistry(records, retired)
    }

    /** Phone is local metadata only; it is never passed to the forensic marker engine. */
    @Synchronized fun updateRecipientPhone(id: String, phone: String?): Recipient {
        val records = readRecords()
        val current = records[id] ?: throw IllegalArgumentException("المستلم غير موجود")
        val updated = current.copy(phone = phone?.trim()?.takeIf { it.isNotEmpty() })
        records[id] = updated
        writeRecords(records)
        return updated
    }

    @Synchronized fun findById(id: String): Recipient? = readRecords()[id]
    @Synchronized fun findByName(name: String): Recipient? {
        val normalized = normalizeName(name)
        if (normalized.isEmpty()) return null
        return readRecords().values.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
    }
    @Synchronized fun allRecipients(): List<Recipient> = readRecords().values.sortedBy { it.name.lowercase() }
    @Synchronized fun count(): Int = readRecords().size

    @Synchronized fun exportBackupJson(): String {
        val records = JSONObject()
        readRecords().values.forEach { recipient ->
            records.put(recipient.id, JSONObject().apply {
                put("name", recipient.name)
                put("phone", recipient.phone ?: JSONObject.NULL)
            })
        }
        val retired = JSONArray()
        readRetiredIds().sorted().forEach { retired.put(it) }
        return JSONObject().apply {
            put("schema", BACKUP_SCHEMA)
            put("recipients", records)
            put("retired_ids", retired)
        }.toString()
    }

    /** Restore a manual backup without reviving locally retired IDs or reissuing replaced IDs. */
    @Synchronized fun restoreBackupJson(jsonText: String): Int {
        val root = JSONObject(jsonText)
        require(root.optInt("schema", -1) == BACKUP_SCHEMA) { "صيغة النسخة الاحتياطية غير مدعومة" }
        val incoming = linkedMapOf<String, Recipient>()
        val sourceRecords = root.optJSONObject("recipients") ?: throw IllegalArgumentException("سجل المستلمين غير موجود في النسخة")
        val keys = sourceRecords.keys()
        val names = mutableSetOf<String>()
        while (keys.hasNext()) {
            val id = keys.next()
            require(ForensicPayloadV1.isValidRecipientId(id)) { "تحتوي النسخة على معرف غير صالح" }
            val value = sourceRecords.optJSONObject(id) ?: throw IllegalArgumentException("بيانات مستلم غير صالحة")
            val name = normalizeName(value.optString("name"))
            require(name.isNotEmpty()) { "تحتوي النسخة على اسم مستلم فارغ" }
            require(names.add(name.lowercase())) { "تحتوي النسخة على أسماء مستلمين مكررة" }
            val phone = value.optString("phone").takeIf { it.isNotBlank() && it != "null" }
            incoming[id] = Recipient(name, id, phone)
        }
        val incomingRetired = mutableSetOf<String>()
        val retiredArray = root.optJSONArray("retired_ids") ?: JSONArray()
        for (index in 0 until retiredArray.length()) {
            val id = retiredArray.optString(index)
            require(ForensicPayloadV1.isValidRecipientId(id)) { "تحتوي النسخة على معرف محذوف غير صالح" }
            incomingRetired.add(id)
        }
        require(incoming.keys.none { it in incomingRetired }) { "معرف مستخدم ومحذوف في النسخة نفسها" }
        val current = readRecords()
        val currentRetired = readRetiredIds()
        require(incoming.keys.none { it in currentRetired }) {
            "تتضمن النسخة معرفاً محذوفاً سابقاً على هذا الجهاز؛ أوقفنا الاستعادة لمنع إعادة استخدامه"
        }
        val mergedRetired = currentRetired.apply { addAll(incomingRetired) }
        current.keys.filter { it !in incoming }.forEach { mergedRetired.add(it) }
        writeRegistry(incoming, mergedRetired)
        return incoming.size
    }

    private fun readRecords(): LinkedHashMap<String, Recipient> {
        val result = linkedMapOf<String, Recipient>()
        val json = try { JSONObject(prefs.getString(KEY_RECORDS, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val keys = json.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val value = json.opt(id)
            val name: String
            val phone: String?
            if (value is JSONObject) {
                name = value.optString("name").trim()
                phone = value.optString("phone").takeIf { it.isNotBlank() && it != "null" }
            } else {
                name = value?.toString()?.trim().orEmpty()
                phone = null
            }
            if (ForensicPayloadV1.isValidRecipientId(id) && name.isNotEmpty()) result[id] = Recipient(name, id, phone)
        }
        return result
    }

    private fun writeRecords(records: Map<String, Recipient>) = writeRegistry(records, readRetiredIds())
    private fun writeRegistry(records: Map<String, Recipient>, retired: Set<String>) {
        val json = JSONObject()
        records.values.forEach { recipient ->
            json.put(recipient.id, JSONObject().apply {
                put("name", recipient.name)
                put("phone", recipient.phone ?: JSONObject.NULL)
            })
        }
        val retiredJson = JSONArray()
        retired.sorted().forEach { retiredJson.put(it) }
        check(prefs.edit().putString(KEY_RECORDS, json.toString()).putString(KEY_RETIRED, retiredJson.toString()).commit()) {
            "تعذر حفظ سجل المستلمين محلياً"
        }
    }
    private fun readRetiredIds(): MutableSet<String> {
        val array = try { JSONArray(prefs.getString(KEY_RETIRED, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(ForensicPayloadV1::isValidRecipientId) }.toMutableSet()
    }
    private fun normalizeName(value: String): String = value.trim().replace(Regex("\\s+"), " ")

    companion object {
        private const val PREFS_NAME = "forensic_recipient_registry_v2"
        private const val KEY_RECORDS = "recipients"
        private const val KEY_RETIRED = "retired_ids"
        private const val ID_LENGTH = 8
        private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val BACKUP_SCHEMA = 1
    }
}
