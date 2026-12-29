package com.example.khatmpdf

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File

internal object AppStorageManager {
    const val ROOT_FOLDER = "حماية الصور والمستندات"
    const val IMAGES_SUBFOLDER = "الصور"
    const val DOCS_SUBFOLDER = "المستندات"
    const val BACKUP_SUBFOLDER = "النسخ الاحتياطي"
    const val STORAGE_PERM_CODE = 950

    fun hasStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun ensureAppDirectories(context: Context): Boolean {
        if (!hasStoragePermission(context)) return false
        return try {
            val root = File(Environment.getExternalStorageDirectory(), ROOT_FOLDER)
            val dirs = listOf(
                root,
                File(root, IMAGES_SUBFOLDER),
                File(root, DOCS_SUBFOLDER),
                File(root, BACKUP_SUBFOLDER)
            )
            dirs.forEach { if (!it.exists()) it.mkdirs() }
            root.exists()
        } catch (_: Exception) {
            false
        }
    }

    fun getSubfolder(subfolderName: String): File {
        val root = File(Environment.getExternalStorageDirectory(), ROOT_FOLDER)
        val target = File(root, subfolderName)
        if (!target.exists()) target.mkdirs()
        return target
    }

    fun requestStoragePermissionIfNeeded(activity: Activity) {
        if (hasStoragePermission(activity)) {
            ensureAppDirectories(activity)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AlertDialog.Builder(activity)
                .setTitle("إذن الوصول إلى التخزين")
                .setMessage("يحتاج التطبيق إلى إذن الوصول إلى جميع الملفات لإنشاء مجلد \"$ROOT_FOLDER\" في المسار الرئيسي وحفظ الصور والمستندات والنسخ الاحتياطية بداخله.")
                .setPositiveButton("منح الإذن") { _, _ ->
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                            data = Uri.parse("package:${activity.packageName}")
                        }
                        activity.startActivity(intent)
                    } catch (_: Exception) {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
                .setNegativeButton("لاحقاً", null)
                .show()
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), STORAGE_PERM_CODE)
        }
    }
}
