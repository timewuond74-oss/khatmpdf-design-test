package com.example.khatmpdf

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object AutoBackupManager {
    private const val ROOT_FOLDER = "حماية الصور والمستندات"
    private const val BACKUP_SUBFOLDER = "النسخ الاحتياطي"
    private const val SCHEMA_VERSION = 2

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
            try {
                val jsonBytes = createFullBackupJson(appContext).toByteArray(Charsets.UTF_8)
                val dateTag = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
                val fileName = "auto_backup_$dateTag.json"

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val relativePath = "$ROOT_FOLDER/$BACKUP_SUBFOLDER/"
                    appContext.contentResolver.delete(
                        MediaStore.Files.getContentUri("external"),
                        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                        arrayOf(fileName, relativePath)
                    )
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = appContext.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                    if (uri != null) {
                        appContext.contentResolver.openOutputStream(uri, "w")?.use { it.write(jsonBytes) }
                        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                        appContext.contentResolver.update(uri, done, null, null)
                    }
                } else {
                    val dir = File(Environment.getExternalStorageDirectory(), "$ROOT_FOLDER/$BACKUP_SUBFOLDER")
                    if (!dir.exists()) dir.mkdirs()
                    FileOutputStream(File(dir, fileName)).use { it.write(jsonBytes) }
                }
            } catch (_: Exception) {
            }
        }.start()
    }
}
