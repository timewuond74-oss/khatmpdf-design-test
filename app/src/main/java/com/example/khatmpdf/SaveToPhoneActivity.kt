package com.example.khatmpdf

import android.app.Activity
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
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
        private const val ROOT_FOLDER_NAME = AppStorageManager.ROOT_FOLDER
    }

    private var sources: ArrayList<Uri> = arrayListOf()
    private var names: ArrayList<String> = arrayListOf()
    private var mimeType: String = "application/octet-stream"
    private var subfolder: String = AppStorageManager.DOCS_SUBFOLDER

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
        subfolder = intent.getStringExtra(EXTRA_SUBFOLDER)
            ?: if (mimeType.startsWith("image/")) AppStorageManager.IMAGES_SUBFOLDER else AppStorageManager.DOCS_SUBFOLDER
        if (subfolder != AppStorageManager.IMAGES_SUBFOLDER && subfolder != AppStorageManager.DOCS_SUBFOLDER) {
            subfolder = if (mimeType.startsWith("image/")) AppStorageManager.IMAGES_SUBFOLDER else AppStorageManager.DOCS_SUBFOLDER
        }
        if (sources.isEmpty() || sources.size != names.size) {
            toast("تعذر تحديد الملفات المراد حفظها")
            finish()
            return
        }
        if (!AppStorageManager.hasStoragePermission(this)) {
            toast("يرجى منح التطبيق إذن الوصول إلى الملفات من الشاشة الرئيسية أولاً")
            finish()
            return
        }
        saveFiles()
    }

    private fun saveFiles() {
        Thread {
            var saved = 0
            var lastError: String? = null
            val reservedNames = mutableSetOf<String>()
            val folder = AppStorageManager.getSubfolder(subfolder)

            for (index in sources.indices) {
                try {
                    val requestedName = names[index]
                    val dot = requestedName.lastIndexOf('.')
                    val base = if (dot > 0) requestedName.substring(0, dot) else requestedName
                    val extension = if (dot > 0) requestedName.substring(dot) else ""

                    var outputName = requestedName
                    var collision = 1
                    while (outputName in reservedNames || File(folder, outputName).exists()) {
                        outputName = "$base ($collision)$extension"
                        collision++
                    }
                    reservedNames.add(outputName)

                    val target = File(folder, outputName)
                    contentResolver.openInputStream(sources[index])?.use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("تعذر قراءة الملف")

                    MediaScannerConnection.scanFile(this, arrayOf(target.absolutePath), arrayOf(mimeType), null)
                    saved++
                } catch (error: Exception) {
                    lastError = error.localizedMessage ?: error.javaClass.simpleName
                }
            }
            runOnUiThread {
                toast(
                    if (saved == sources.size)
                        "تم حفظ $saved ملفاً بنجاح في $ROOT_FOLDER_NAME/$subfolder"
                    else
                        "تم حفظ $saved من ${sources.size} ملفات. ${lastError ?: "تعذر حفظ بعض الملفات"}"
                )
                finish()
            }
        }.start()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
