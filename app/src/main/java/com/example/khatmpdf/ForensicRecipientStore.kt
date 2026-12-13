package com.example.khatmpdf

import android.content.ContentValues
import android.content.Context
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom

/** Recipient IDs are mirrored to shared storage so they survive app reinstalls. */
internal class ForensicRecipientStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("forensic_recipients_v1", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    data class ImportResult(val added: Int, val skipped: Int, val conflicts: Int, val total: Int)

    init {
        synchronized(this) {
            val local = readEntries()
            val archived = try { readArchiveEntries() } catch (_: Exception) { JSONObject() }
            val merged = mergeEntries(local, archived)
            if (merged.toString() != local.toString()) prefs.edit().putString(KEY_ENTRIES, merged.toString()).apply()
            if (merged.length() > 0 && merged.toString() != archived.toString()) {
                try { persistArchive(merged) } catch (_: Exception) { /* Local registry remains usable. */ }
            }
        }
    }

    @Synchronized
    fun tokenFor(recipient: String): Long {
        val label = normalize(recipient)
        require(label.isNotEmpty()) { "Recipient is required" }
        val entries = readEntries()
        val existing = entries.optString(label)
        if (existing.isNotBlank()) {
            try { persistArchive(entries) } catch (_: Exception) { /* Keep the local registry usable if shared storage is unavailable. */ }
            return java.lang.Long.parseUnsignedLong(existing, 16)
        }
        val used = entries.keys().asSequence().mapNotNull {
            try { java.lang.Long.parseUnsignedLong(entries.optString(it), 16) } catch (_: Exception) { null }
        }.toSet()
        if (used.size >= 0x000FFFFE) throw IllegalStateException("Recipient ID space is full")
        var token: Long
        do { token = random.nextLong() and 0x000FFFFFL } while (token == 0L || used.contains(token))
        entries.put(label, java.lang.Long.toUnsignedString(token, 16))
        prefs.edit().putString(KEY_ENTRIES, entries.toString()).apply()
        try { persistArchive(entries) } catch (_: Exception) { /* The local registry is authoritative until backup succeeds. */ }
        return token
    }

    @Synchronized
    fun recipientFor(token: Long): String? {
        val wanted = java.lang.Long.toUnsignedString(token and 0x000FFFFFL, 16)
        val entries = readEntries()
        val keys = entries.keys()
        while (keys.hasNext()) {
            val label = keys.next()
            if (entries.optString(label) == wanted) return label
        }
        return null
    }

    @Synchronized
    fun allTokens(): Set<Long> {
        val entries = readEntries()
        return entries.keys().asSequence().mapNotNull { key ->
            try { java.lang.Long.parseUnsignedLong(entries.optString(key), 16) } catch (_: Exception) { null }
        }.toSet()
    }

    @Synchronized
    fun exportArchive(): Int {
        val entries = readEntries()
        persistArchive(entries)
        return entries.length()
    }

    /** Import by merging only conflict-free entries; no recipient ID is regenerated. */
    @Synchronized
    fun importArchive(uri: Uri): ImportResult {
        val importedText = appContext.contentResolver.openInputStream(uri)?.use {
            it.bufferedReader(Charsets.UTF_8).readText()
        } ?: throw IllegalStateException("تعذر فتح ملف سجل المستلمين")
        val root = JSONObject(importedText)
        val incoming = root.optJSONObject("entries") ?: root
        val current = readEntries()
        val usedIds = HashMap<Long, String>()
        val currentKeys = current.keys()
        while (currentKeys.hasNext()) {
            val label = currentKeys.next()
            try { usedIds[java.lang.Long.parseUnsignedLong(current.optString(label), 16)] = label } catch (_: Exception) {}
        }
        var added = 0
        var skipped = 0
        var conflicts = 0
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val rawLabel = keys.next()
            val label = normalize(rawLabel)
            val rawId = incoming.optString(rawLabel).lowercase().removePrefix("0x")
            val id = try { java.lang.Long.parseUnsignedLong(rawId, 16) } catch (_: Exception) { 0L }
            val existingId = current.optString(label)
            val existingLabel = usedIds[id]
            when {
                label.isBlank() || id !in 1L..0x000FFFFFL -> skipped++
                existingId == rawId -> skipped++
                existingId.isNotBlank() || (existingLabel != null && existingLabel != label) -> conflicts++
                else -> {
                    current.put(label, java.lang.Long.toUnsignedString(id, 16))
                    usedIds[id] = label
                    added++
                }
            }
        }
        prefs.edit().putString(KEY_ENTRIES, current.toString()).apply()
        persistArchive(current)
        return ImportResult(added, skipped, conflicts, current.length())
    }

    private fun readEntries(): JSONObject = try {
        JSONObject(prefs.getString(KEY_ENTRIES, "{}") ?: "{}")
    } catch (_: Exception) { JSONObject() }

    private fun mergeEntries(local: JSONObject, archived: JSONObject): JSONObject {
        val result = JSONObject(local.toString())
        val used = HashMap<Long, String>()
        val localKeys = result.keys()
        while (localKeys.hasNext()) {
            val label = localKeys.next()
            try { used[java.lang.Long.parseUnsignedLong(result.optString(label), 16)] = label } catch (_: Exception) {}
        }
        val keys = archived.keys()
        while (keys.hasNext()) {
            val rawLabel = keys.next()
            val label = normalize(rawLabel)
            val idText = archived.optString(rawLabel).lowercase().removePrefix("0x")
            val id = try { java.lang.Long.parseUnsignedLong(idText, 16) } catch (_: Exception) { 0L }
            if (label.isNotBlank() && id in 1L..0x000FFFFFL &&
                !result.has(label) && (used[id] == null || used[id] == label)) {
                result.put(label, java.lang.Long.toUnsignedString(id, 16))
                used[id] = label
            }
        }
        return result
    }

    private fun readArchiveEntries(): JSONObject {
        val text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = findArchiveUri() ?: return JSONObject()
            appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return JSONObject()
        } else {
            val file = legacyArchiveFile()
            if (!file.isFile) return JSONObject()
            file.readText(Charsets.UTF_8)
        }
        val root = JSONObject(text)
        return root.optJSONObject("entries") ?: JSONObject()
    }

    private fun persistArchive(entries: JSONObject) {
        val document = JSONObject()
            .put("format", "khatmpdf-recipient-registry")
            .put("version", 1)
            .put("updatedAt", System.currentTimeMillis())
            .put("entries", entries)
            .toString(2)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val oldUri = findArchiveUri()
            val temporaryName = "recipient_registry_${System.currentTimeMillis()}.json"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, temporaryName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, ARCHIVE_RELATIVE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val tempUri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: throw IllegalStateException("تعذر إنشاء ملف سجل المستلمين داخل أرشيف نظام الحماية")
            try {
                resolver.openOutputStream(tempUri, "w")?.use { it.write(document.toByteArray(Charsets.UTF_8)) }
                    ?: throw IllegalStateException("تعذر كتابة سجل المستلمين")
                val publish = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, ARCHIVE_FILE_NAME)
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                if (resolver.update(tempUri, publish, null, null) <= 0) {
                    throw IllegalStateException("تعذر اعتماد ملف سجل المستلمين")
                }
                if (oldUri != null && oldUri != tempUri) resolver.delete(oldUri, null, null)
            } catch (error: Exception) {
                try { resolver.delete(tempUri, null, null) } catch (_: Exception) {}
                throw error
            }
        } else {
            val target = legacyArchiveFile()
            val folder = target.parentFile ?: throw IllegalStateException("مسار سجل المستلمين غير صالح")
            if (!folder.exists() && !folder.mkdirs()) {
                throw IllegalStateException("تعذر إنشاء مجلد سجل المستلمين. تحقق من منح إذن الوصول إلى الملفات.")
            }
            if (!folder.isDirectory || !folder.canWrite()) {
                throw IllegalStateException("لا يمكن الكتابة داخل مجلد سجل المستلمين. تحقق من إذن التخزين.")
            }
            val temp = File(folder, ARCHIVE_FILE_NAME + ".tmp")
            FileOutputStream(temp).use { it.write(document.toByteArray(Charsets.UTF_8)); it.fd.sync() }
            if (target.exists()) {
                val backup = File(folder, ARCHIVE_FILE_NAME + ".bak")
                if (backup.exists() && !backup.delete()) throw IllegalStateException("تعذر تجهيز النسخة الاحتياطية السابقة")
                if (!target.renameTo(backup)) throw IllegalStateException("تعذر حماية النسخة السابقة من سجل المستلمين")
                if (!temp.renameTo(target)) {
                    backup.renameTo(target)
                    throw IllegalStateException("تعذر حفظ سجل المستلمين")
                }
                backup.delete()
            } else if (!temp.renameTo(target)) {
                throw IllegalStateException("تعذر حفظ سجل المستلمين")
            }
        }
    }

    private fun findArchiveUri(): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?"
        appContext.contentResolver.query(
            collection, projection, selection,
            arrayOf(ARCHIVE_RELATIVE_PATH, ARCHIVE_FILE_NAME),
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) return ContentUris.withAppendedId(collection, cursor.getLong(0))
        }
        return null
    }

    private fun legacyArchiveFile(): File =
        File(Environment.getExternalStorageDirectory(), "أرشيف نظام الحماية/سجل المستلمين/$ARCHIVE_FILE_NAME")

    private fun normalize(value: String): String = value.trim().replace(Regex("\\s+"), " ")

    companion object {
        private const val KEY_ENTRIES = "recipient_tokens"
        private const val ARCHIVE_RELATIVE_PATH = "أرشيف نظام الحماية/سجل المستلمين/"
        private const val ARCHIVE_FILE_NAME = "سجل_المستلمين.json"
    }
}
