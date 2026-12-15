package com.example.khatmpdf

import android.app.Activity
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.content.pm.PackageManager
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

class SaveToPhoneActivity : Activity() {
    companion object {
        const val ACTION_SAVE = "com.example.khatmpdf.action.SAVE_TO_PHONE"
        const val EXTRA_URIS = "save_uris"
        const val EXTRA_NAMES = "save_names"
        const val EXTRA_MIME = "save_mime"
        const val EXTRA_SUBFOLDER = "save_subfolder"
        private const val STORAGE_PERMISSION_REQUEST = 701
    }

    private var sources: ArrayList<Uri> = arrayListOf()
    private var names: ArrayList<String> = arrayListOf()
    private var mimeType: String = "application/octet-stream"
    private var subfolder: String = "المستندات"

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != ACTION_SAVE) {
            finish()
            return
        }
        sources = intent.getParcelableArrayListExtra(EXTRA_URIS) ?: arrayListOf()
        names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: arrayListOf()
        mimeType = intent.getStringExtra(EXTRA_MIME) ?: "application/octet-stream"
        subfolder = intent.getStringExtra(EXTRA_SUBFOLDER) ?: if (mimeType.startsWith("image/")) "الصور" else "المستندات"
        if (subfolder != "الصور" && subfolder != "المستندات") subfolder = if (mimeType.startsWith("image/")) "الصور" else "المستندات"
        if (sources.isEmpty() || sources.size != names.size) {
            toast("تعذر تحديد الملفات المراد حفظها")
            finish()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), STORAGE_PERMISSION_REQUEST)
        } else {
            saveFiles()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == STORAGE_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) saveFiles()
            else {
                toast("يلزم السماح بالوصول إلى التخزين لحفظ الملفات")
                finish()
            }
        }
    }

    private fun saveFiles() {
        Thread {
            var saved = 0
            var lastError: String? = null
            val reservedNames = mutableSetOf<String>()
            for (index in sources.indices) {
                try {
                    val requestedName = names[index]
                    val dot = requestedName.lastIndexOf('.')
                    val base = if (dot > 0) requestedName.substring(0, dot) else requestedName
                    val extension = if (dot > 0) requestedName.substring(dot) else ""
                    val root = File(Environment.getExternalStorageDirectory(), "أرشيف نظام الحماية")
                    val folder = File(root, subfolder)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        if (!folder.exists() && !folder.mkdirs()) {
                            throw IllegalStateException("تعذر إنشاء مجلد أرشيف نظام الحماية")
                        }
                    }
                    val relativePath = "أرشيف نظام الحماية/$subfolder/"
                    var outputName = requestedName
                    var collision = 1
                    while (outputName in reservedNames || if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            mediaStoreNameExists(outputName, relativePath)
                        } else {
                            File(folder, outputName).exists()
                        }) {
                        outputName = "$base ($collision)$extension"
                        collision++
                    }
                    reservedNames.add(outputName)

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, outputName)
                            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "أرشيف نظام الحماية/" + subfolder + "/")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val collection = MediaStore.Files.getContentUri("external")
                        val destination = contentResolver.insert(collection, values)
                            ?: throw IllegalStateException("تعذر إنشاء ملف الوجهة")
                        try {
                            val input = contentResolver.openInputStream(sources[index])
                                ?: throw IllegalStateException("تعذر قراءة الملف")
                            val output = contentResolver.openOutputStream(destination, "w")
                                ?: throw IllegalStateException("تعذر الكتابة إلى الملف")
                            input.use { src -> output.use { dst -> src.copyTo(dst) } }
                            val completed = ContentValues().apply {
                                put(MediaStore.MediaColumns.IS_PENDING, 0)
                            }
                            contentResolver.update(destination, completed, null, null)
                            saved++
                        } catch (error: Exception) {
                            contentResolver.delete(destination, null, null)
                            throw error
                        }
                    } else {
                        val root = File(Environment.getExternalStorageDirectory(), "أرشيف نظام الحماية")
                        val folder = File(root, subfolder)
                        val target = File(folder, outputName)
                        contentResolver.openInputStream(sources[index])?.use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException("تعذر قراءة الملف")
                        saved++
                    }
                } catch (error: Exception) {
                    lastError = error.localizedMessage ?: error.javaClass.simpleName
                }
            }
            runOnUiThread {
                toast(if (saved == sources.size) "تم حفظ $saved ملفاً بنجاح في الذاكرة الداخلية/أرشيف نظام الحماية/$subfolder" else "تم حفظ $saved من ${sources.size} ملفات في أرشيف نظام الحماية/$subfolder. ${lastError ?: "تعذر حفظ بعض الملفات"}")
                finish()
            }
        }.start()
    }

    private fun mediaStoreNameExists(displayName: String, relativePath: String): Boolean {
        val cursor = contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(displayName, relativePath),
            null
        )
        return cursor?.use { it.moveToFirst() } ?: false
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
