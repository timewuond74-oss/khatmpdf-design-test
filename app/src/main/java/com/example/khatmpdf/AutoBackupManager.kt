package com.example.khatmpdf

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object AutoBackupManager {
    private const val ROOT_FOLDER = "حماية الصور والمستندات"
    private const val BACKUP_SUBFOLDER = "النسخ الاحتياطي"
    private const val SCHEMA_VERSION = 2

    private const val PREFS = "khatm_auto_backup"
    private const val KEY_PASSWORD_DATA = "password_data"
    private const val KEY_LAST_FILE = "last_file"
    private const val KEYSTORE_ALIAS = "khatm_auto_backup_key"
    private const val FILE_PREFIX = "auto_backup_"
    private val lock = Any()

    /** يحفظ كلمة مرور النسخ مشفرةً بمفتاح لا يغادر مخزن مفاتيح أندرويد. */
    fun rememberPassword(context: Context, password: String) {
        if (password.length < 8) return
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
            val data = cipher.iv + cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PASSWORD_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
                .apply()
        } catch (_: Exception) {
        }
    }

    fun isEnabled(context: Context): Boolean = storedPassword(context) != null

    private fun storedPassword(context: Context): CharArray? = try {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PASSWORD_DATA, null)?.let {
            val data = Base64.decode(it, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8).toCharArray()
        }
    } catch (_: Exception) {
        null
    }

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    /**
     * النسخة السابقة التي أنشأها هذا التثبيت تُحذف دائماً. أما نسخة غيره فلا تُحذف إن كان
     * فيها مستلمون أكثر من الحاليين، حتى لا تضيع بعد إعادة التثبيت وقبل الاستعادة.
     */
    private fun isObsolete(name: String, previous: String?, count: Int): Boolean {
        if (!name.startsWith(FILE_PREFIX) || !name.endsWith(".krb")) return false
        if (name == previous) return true
        val oldCount = name.removeSuffix(".krb").substringAfterLast("_n", "").toIntOrNull()
        return oldCount != null && oldCount <= count
    }

    fun createFullBackupJson(context: Context): String {
        val registryJson = JSONObject(ForensicRecipientRegistry(context).exportBackupJson())
        val authPrefs = context.getSharedPreferences("KhatmAuthPrefs", Context.MODE_PRIVATE)
        val authJson = JSONObject().apply {
            put("username", authPrefs.getString("username", "admin"))
            put("password", authPrefs.getString("password", "1234"))
        }
        return JSONObject().apply {
            put("full_schema", SCHEMA_VERSION)
            put("timestamp", System.currentTimeMillis())
            put("auth", authJson)
            put("registry", registryJson)
        }.toString()
    }

    fun restoreFullBackupJson(context: Context, jsonText: String): Int {
        val root = JSONObject(jsonText)
        return if (root.has("full_schema") && root.has("registry")) {
            root.optJSONObject("auth")?.let { auth ->
                val user = auth.optString("username").trim()
                val pass = auth.optString("password").trim()
                if (user.isNotEmpty() && pass.isNotEmpty()) {
                    context.getSharedPreferences("KhatmAuthPrefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("username", user)
                        .putString("password", pass)
                        .apply()
                }
            }
            val registryString = root.getJSONObject("registry").toString()
            ForensicRecipientRegistry(context).restoreBackupJson(registryString)
        } else {
            ForensicRecipientRegistry(context).restoreBackupJson(jsonText)
        }
    }

    fun performAutoBackupOnExit(context: Context) {
        val appContext = context.applicationContext
        Thread {
            synchronized(lock) {
                try {
                    writeEncryptedBackup(appContext)
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    private fun writeEncryptedBackup(context: Context) {
        val password = storedPassword(context) ?: return
        val count = ForensicRecipientRegistry(context).count()
        if (count == 0) return

        val bytes = try {
            RecipientBackupCrypto.encrypt(createFullBackupJson(context).toByteArray(Charsets.UTF_8), password)
        } finally {
            password.fill('\u0000')
        }
        val dateTag = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val fileName = "$FILE_PREFIX${dateTag}_n$count.krb"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getString(KEY_LAST_FILE, null)

        // تُكتب النسخة الجديدة كاملةً أولاً، ولا يُحذف ما قبلها إلا بعد نجاحها
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri("external")
            val relativePath = "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER/$BACKUP_SUBFOLDER/"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return
            try {
                resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                    ?: throw IllegalStateException("تعذر فتح ملف النسخة")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
            prefs.edit().putString(KEY_LAST_FILE, fileName).apply()
            val newId = ContentUris.parseId(uri)
            val obsolete = mutableListOf<Long>()
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(relativePath), null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (id != newId && isObsolete(cursor.getString(1).orEmpty(), previous, count)) obsolete.add(id)
                }
            }
            obsolete.forEach { resolver.delete(ContentUris.withAppendedId(collection, it), null, null) }
        } else {
            val dir = File(Environment.getExternalStorageDirectory(), "$ROOT_FOLDER/$BACKUP_SUBFOLDER")
            if (!dir.exists() && !dir.mkdirs()) return
            val target = File(dir, fileName)
            val temporary = File(dir, "$fileName.tmp")
            FileOutputStream(temporary).use { it.write(bytes) }
            if (!temporary.renameTo(target)) return
            prefs.edit().putString(KEY_LAST_FILE, fileName).apply()
            dir.listFiles()?.forEach {
                if (it.name != fileName && isObsolete(it.name, previous, count)) it.delete()
            }
        }
    }
}
