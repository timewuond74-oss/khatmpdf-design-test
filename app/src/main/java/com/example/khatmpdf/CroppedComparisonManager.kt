package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.exifinterface.media.ExifInterface
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone screen & helper for comparing a cropped screenshot against a protected reference PDF.
 * Place this file in app/src/main/java/com/example/khatmpdf/ alongside MainActivity.kt.
 */
internal object CroppedComparisonManager {
    const val REQ_PICK_REF_PDF = 108
    const val REQ_PICK_CROPPED_SHOT = 109

    private val worker = Executors.newSingleThreadExecutor()
    private var refPdfUri: Uri? = null
    private var shotUri: Uri? = null
    private var refPdfLabel: TextView? = null
    private var shotLabel: TextView? = null
    private var statusLabel: TextView? = null
    private var runButton: Button? = null

    fun handleActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (resultCode != Activity.RESULT_OK || data?.data == null) return false
        val uri = data.data!!
        return when (requestCode) {
            REQ_PICK_REF_PDF -> {
                refPdfUri = uri
                val name = queryName(activity, uri) ?: "protected.pdf"
                refPdfLabel?.text = "ملف PDF المرجعي: $name"
                true
            }
            REQ_PICK_CROPPED_SHOT -> {
                shotUri = uri
                val name = queryName(activity, uri) ?: "screenshot.jpg"
                shotLabel?.text = "اللقطة المقصوصة: $name"
                true
            }
            else -> false
        }
    }

    fun showScreen(activity: Activity, onBackHome: () -> Unit) {
        refPdfUri = null
        shotUri = null

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        fun title(text: String) = TextView(activity).apply {
            this.text = text
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(27, 42, 72))
            setPadding(dp(2), dp(12), dp(2), dp(7))
        }
        fun label(text: String) = TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTextColor(Color.rgb(37, 99, 235))
            setPadding(dp(3), dp(4), dp(3), dp(8))
        }
        fun primaryBtn(text: String) = Button(activity).apply {
            this.text = text
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(37, 99, 235))
            minHeight = dp(50)
        }
        fun secondaryBtn(text: String) = Button(activity).apply {
            this.text = text
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.rgb(27, 42, 72))
            setBackgroundColor(Color.rgb(224, 232, 245))
            minHeight = dp(44)
        }

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        scroll.addView(content)

        content.addView(title("استخراج البصمة من لقطة شاشة مقصوصة"))
        content.addView(label("ارفع اللقطة المقصوصة، ويمكنك إرفاق ملف PDF المحمي الأصلي لزيادة دقة المطابقة وتحديد موقع القص تلقائياً."))

        content.addView(title("1. ملف PDF الأصلي المحمي (اختياري للمقارنة المرجعية)"))
        content.addView(secondaryBtn("اختيار ملف PDF المحمي").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQ_PICK_REF_PDF)
            }
        }, matchWrap())
        refPdfLabel = label("ملف PDF المرجعي: لم يتم الاختيار (سيتم الفحص المباشر)")
        content.addView(refPdfLabel)

        content.addView(title("2. اللقطة المقصوصة (من واتساب / فيسبوك / سيجنال)"))
        content.addView(secondaryBtn("اختيار صورة اللقطة المقصوصة").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQ_PICK_CROPPED_SHOT)
            }
        }, matchWrap())
        shotLabel = label("اللقطة المقصوصة: لم يتم اختيار صورة")
        content.addView(shotLabel)

        statusLabel = label("")
        content.addView(statusLabel)

        runButton = primaryBtn("إجراء المقارنة والفحص").apply {
            setOnClickListener { executeComparison(activity) }
        }
        content.addView(runButton, matchWrap())

        content.addView(secondaryBtn("العودة إلى الرئيسية").apply {
            setOnClickListener { onBackHome() }
        }, matchWrap())

        activity.setContentView(scroll)
    }

    private fun executeComparison(activity: Activity) {
        val currentShotUri = shotUri ?: run {
            Toast.makeText(activity, "يرجى اختيار صورة اللقطة المقصوصة أولاً", Toast.LENGTH_LONG).show()
            return
        }
        val currentRefUri = refPdfUri
        runButton?.isEnabled = false
        statusLabel?.text = "جارٍ تحليل اللقطة ومطابقة المقياس واستخراج البصمة..."

        worker.execute {
            var found: ForensicSpatialEngine.ScanResult? = null
            var pagesChecked = 0
            var failure: String? = null

            try {
                val shotBitmap = decodeBitmap(activity, currentShotUri, 2400)
                    ?: throw IllegalStateException("تعذر قراءة صورة اللقطة المقصوصة")

                try {
                    found = ForensicSpatialEngine.extract(shotBitmap)

                    if (found == null && currentRefUri != null) {
                        val pfd = activity.contentResolver.openFileDescriptor(currentRefUri, "r")
                            ?: throw IllegalStateException("تعذر فتح ملف PDF المرجعي")
                        val renderer = PdfRenderer(pfd)
                        try {
                            for (index in 0 until renderer.pageCount) {
                                val page = renderer.openPage(index)
                                try {
                                    val refBitmap = renderPage(page, 4000)
                                    try {
                                        pagesChecked++
                                        found = ForensicSpatialEngine.extractWithReference(shotBitmap, refBitmap)
                                        if (found != null) break
                                    } finally { refBitmap.recycle() }
                                } finally { page.close() }
                            }
                        } finally {
                            renderer.close()
                            pfd.close()
                        }
                    }
                } finally {
                    shotBitmap.recycle()
                }
            } catch (e: Exception) {
                failure = e.localizedMessage ?: e.javaClass.simpleName
            }

            val result = found
            val checked = pagesChecked
            val errorText = failure

            activity.runOnUiThread {
                runButton?.isEnabled = true
                statusLabel?.text = if (result != null) "اكتمل الفحص بنجاح" else "انتهى الفحص"

                val message = when {
                    result != null -> {
                        val recipient = ForensicRecipientRegistry(activity).findById(result.recipientId)
                        "تم العثور على بصمة مؤكدة!\n\n" +
                        "المعرف: ${result.recipientId}\n" +
                        "المستلم: ${recipient?.name ?: "غير موجود في السجل المحلي"}\n" +
                        "طريقة الكشف: ${result.method}\n" +
                        "نسبة الثقة: ${(result.confidence * 100).toInt()}%\n" +
                        "البتات المصححة: ${result.correctedCopies}" +
                        if (checked > 0) "\nالصفحات المرجعية المفحوصة: $checked" else ""
                    }
                    errorText != null -> "تعذر إكمال الفحص: $errorText"
                    else -> "لم يتم العثور على تطابق موثوق.\n" +
                        (if (currentRefUri == null) "نصيحة: أرفق ملف PDF المحمي الأصلي في الحقل الأول لتمكين المطابقة المرجعية للقطات الصغيرة."
                         else "تم فحص $checked صفحة مرجعية ولم يتطابق الجزء المقصوص (قد تكون مساحة القص أصغر من مربع واحد 256×256).")
                }

                AlertDialog.Builder(activity)
                    .setTitle(if (result != null) "تم التعرف على المستلم" else "نتيجة المقارنة والفحص")
                    .setMessage(message)
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }
    }

    private fun renderPage(page: PdfRenderer.Page, maxDimension: Int): Bitmap {
        val scale = min(300f / 72f, maxDimension.toFloat() / max(page.width, page.height).toFloat())
        val width = max(1, (page.width * scale).toInt())
        val height = max(1, (page.height * scale).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    private fun decodeBitmap(activity: Activity, uri: Uri, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(activity.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val longest = max(info.size.width, info.size.height).coerceAtLeast(1)
                val factor = min(1f, maxDimension.toFloat() / longest.toFloat())
                if (factor < 1f) {
                    decoder.setTargetSize(
                        max(1, (info.size.width * factor).toInt()),
                        max(1, (info.size.height * factor).toInt())
                    )
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val decoded = activity.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null

        val rotation = try {
            activity.contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (_: Exception) { 0 }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }

    private fun queryName(activity: Activity, uri: Uri): String? {
        return try {
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            }
        } catch (_: Exception) { null }
    }
}
