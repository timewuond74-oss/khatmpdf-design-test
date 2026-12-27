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
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.exifinterface.media.ExifInterface
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone UI & execution helper for comparing a cropped screenshot against
 * a protected reference PDF in the `fix-spatial-engine-review` branch.
 */
internal object CroppedComparisonManager {
    const val REQ_PICK_REF_PDF = 113
    const val REQ_PICK_CROPPED_SHOT = 114

    private val worker = Executors.newSingleThreadExecutor()
    private var refPdfUri: Uri? = null
    private var shotUri: Uri? = null
    private var refPdfLabel: TextView? = null
    private var shotLabel: TextView? = null
    private var statusLabel: TextView? = null
    private var runButton: Button? = null
    private var progressDialog: AlertDialog? = null
    private var activeToken: ForensicCancellationToken? = null

    fun clearUiReferences() {
        refPdfLabel = null
        shotLabel = null
        statusLabel = null
        runButton = null
        activeToken?.cancel()
        activeToken = null
        progressDialog?.dismiss()
        progressDialog = null
    }

    fun handleActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (resultCode != Activity.RESULT_OK || data?.data == null) return false
        val uri = data.data!!
        return when (requestCode) {
            REQ_PICK_REF_PDF -> {
                refPdfUri = uri
                try {
                    activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                val name = queryName(activity, uri) ?: "protected.pdf"
                refPdfLabel?.text = "الملف المرجعي: $name"
                true
            }
            REQ_PICK_CROPPED_SHOT -> {
                shotUri = uri
                try {
                    activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                val name = queryName(activity, uri) ?: "screenshot.jpg"
                shotLabel?.text = "اللقطة المقصوصة: $name"
                true
            }
            else -> false
        }
    }

    fun showScreen(activity: Activity, reset: Boolean = true, onBackHome: () -> Unit) {
        if (reset) {
            refPdfUri = null
            shotUri = null
        }

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }

        fun title(text: String) = TextView(activity).apply {
            this.text = text
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(27, 42, 72))
            setPadding(dp(2), dp(10), dp(2), dp(6))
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
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(76, 142, 255), Color.rgb(25, 83, 205))
            ).apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(22, 73, 180))
            }
            elevation = dp(5).toFloat()
            minHeight = dp(50)
        }

        fun colorBtn(text: String, top: String, bottom: String, stroke: String) = primaryBtn(text).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor(top), Color.parseColor(bottom))
            ).apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor(stroke))
            }
        }

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(24), dp(18), dp(24))
        }
        scroll.addView(content)

        content.addView(title("استخراج العلامة من لقطة شاشة مقصوصة"))
        content.addView(label("ارفع اللقطة المقصوصة، وأرفق الملف المحمي الأصلي لمقارنة اللقطة به وتحديد موقع القص والمقياس بدقة."))

        content.addView(colorBtn("اختيار الملف المحمي (PDF أو صورة)", "#EF5350", "#C62828", "#A51F1F").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*"))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQ_PICK_REF_PDF)
            }
        }, matchWrap())
        refPdfLabel = label("الملف المرجعي: لم يتم الاختيار (سيتم الفحص المباشر)")
        refPdfUri?.let { refPdfLabel?.text = "الملف المرجعي: ${queryName(activity, it) ?: "protected.pdf"}" }
        content.addView(refPdfLabel)

        content.addView(colorBtn("اختيار صورة اللقطة المقصوصة", "#3D8BFF", "#1958CD", "#164AB4").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQ_PICK_CROPPED_SHOT)
            }
        }, matchWrap())
        shotLabel = label("اللقطة المقصوصة: لم يتم اختيار صورة")
        shotUri?.let { shotLabel?.text = "اللقطة المقصوصة: ${queryName(activity, it) ?: "screenshot.jpg"}" }
        content.addView(shotLabel)

        statusLabel = label("")
        content.addView(statusLabel)

        runButton = colorBtn("إجراء المقارنة والفحص", "#32CD32", "#228B22", "#176B17").apply {
            setOnClickListener { executeComparison(activity) }
        }
        content.addView(runButton, matchWrap())

        activity.setContentView(scroll)
    }

    private fun isAlive(activity: Activity): Boolean {
        return !activity.isFinishing && !activity.isDestroyed
    }

    private fun executeComparison(activity: Activity) {
        val currentShotUri = shotUri ?: run {
            Toast.makeText(activity, "يرجى اختيار صورة اللقطة المقصوصة أولاً", Toast.LENGTH_LONG).show()
            return
        }
        val currentRefUri = refPdfUri
        runButton?.isEnabled = false
        statusLabel?.text = "جارٍ التحليل ومطابقة المقياس واستخراج البصمة..."

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val progressLabel = TextView(activity).apply {
            text = "جارٍ تهيئة اللقطة المقصوصة..."
            textSize = 14f
            setTextColor(Color.rgb(35, 48, 72))
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 5
        }
        val percentLabel = TextView(activity).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(27, 42, 72))
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            addView(progressLabel, LinearLayout.LayoutParams(-1, -2))
            addView(progressBar, LinearLayout.LayoutParams(-1, -2))
            addView(percentLabel, LinearLayout.LayoutParams(-1, -2))
        }
        val token = ForensicCancellationToken()
        activeToken = token
        val dialog = AlertDialog.Builder(activity)
            .setTitle("فحص والمقارنة الجنائية")
            .setView(body)
            .setCancelable(false)
            .setNegativeButton("إلغاء العملية") { _, _ ->
                token.cancel()
                statusLabel?.text = "جارٍ الإلغاء..."
            }
            .create()
        dialog.show()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progressDialog = dialog

        // عداد يُظهر النسبة والوقت المنقضي حتى أثناء المراحل الطويلة
        val startedAt = SystemClock.elapsedRealtime()
        val handler = Handler(Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L
                percentLabel.text = "${progressBar.progress}%  •  ${seconds / 60} د ${seconds % 60} ث"
                handler.postDelayed(this, 1000L)
            }
        }
        ticker.run()

        fun updateProgress(percent: Int, msg: String) {
            activity.runOnUiThread {
                if (isAlive(activity) && dialog.isShowing) {
                    progressBar.progress = percent.coerceIn(0, 100)
                    progressLabel.text = msg
                    val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L
                    percentLabel.text = "${progressBar.progress}%  •  ${seconds / 60} د ${seconds % 60} ث"
                }
            }
        }

        worker.execute {
            var shotBitmap: Bitmap? = null
            try {
                shotBitmap = decodeBitmap(activity, currentShotUri, 3600)
                    ?: throw IllegalStateException("تعذر فك ترميز صورة اللقطة المقصوصة")

                val bitmapEngine = ForensicBitmapProductionEngine()

                val pdfEngine = ForensicPdfProductionEngine(bitmapEngine)
                pdfEngine.registeredRecipients = ForensicRecipientRegistry(activity)
                    .allRecipients().associate { it.id to it.name }
                val onProgress: (ForensicProgress) -> Unit = { p ->
                    updateProgress(p.percent, p.detail ?: p.stage.name)
                }
                val scanResult: ForensicScanResult = when {
                    currentRefUri == null -> bitmapEngine.recoverScreenshot(
                        screenshot = shotBitmap!!,
                        cancellation = token,
                        onProgress = onProgress
                    )
                    activity.contentResolver.getType(currentRefUri)?.startsWith("image/") == true -> {
                        val reference = decodeBitmap(activity, currentRefUri, 4800)
                            ?: throw IllegalStateException("تعذر فتح الصورة المرجعية")
                        try {
                            pdfEngine.recoverScreenshotAgainstImage(shotBitmap!!, reference, token, onProgress)
                        } finally {
                            reference.recycle()
                        }
                    }
                    else -> {
                        val pfd = activity.contentResolver.openFileDescriptor(currentRefUri, "r")
                            ?: throw IllegalStateException("تعذر فتح الملف المرجعي")
                        pfd.use { descriptor ->
                            pdfEngine.recoverScreenshotAgainstPdf(
                                screenshot = shotBitmap!!,
                                referencePdf = descriptor,
                                cancellation = token,
                                onProgress = onProgress
                            )
                        }
                    }
                }

                val recipient = scanResult.recipientId?.let { ForensicRecipientRegistry(activity).findById(it) }

                activity.runOnUiThread {
                    if (!isAlive(activity)) return@runOnUiThread
                    if (dialog.isShowing) dialog.dismiss()
                    runButton?.isEnabled = true
                    statusLabel?.text = if (scanResult.status == ForensicScanStatus.MATCH) "تم العثور على البصمة" else "انتهى الفحص"

                    val title = when (scanResult.status) {
                        ForensicScanStatus.MATCH -> "نجح استخراج البصمة الجنائية"
                        ForensicScanStatus.NO_MATCH -> "لم يتم العثور على تطابق"
                        ForensicScanStatus.INSUFFICIENT_EVIDENCE -> "الأدلة غير كافية"
                        ForensicScanStatus.CANCELLED -> "أُلغيت العملية"
                        ForensicScanStatus.ERROR -> "تعذر إكمال الفحص"
                    }
                    val message = if (scanResult.status == ForensicScanStatus.MATCH) {
                        "المعرف: ${scanResult.recipientId}\nالمستلم: ${recipient?.name ?: "المعرف غير موجود في سجل هذا الجهاز"}"
                    } else {
                        val tip = if (currentRefUri == null) "\n\nنصيحة: أرفق الملف المحمي ثم أعد الفحص." else ""
                        "سبب الفشل: ${scanResult.reason ?: "غير معروف"}$tip"
                    }

                    AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setMessage(message)
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            } catch (error: OutOfMemoryError) {
                activity.runOnUiThread {
                    if (!isAlive(activity)) return@runOnUiThread
                    if (dialog.isShowing) dialog.dismiss()
                    runButton?.isEnabled = true
                    statusLabel?.text = "الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى."
                }
            } catch (error: Exception) {
                activity.runOnUiThread {
                    if (!isAlive(activity)) return@runOnUiThread
                    if (dialog.isShowing) dialog.dismiss()
                    runButton?.isEnabled = true
                    statusLabel?.text = "حدث خطأ أثناء الفحص"
                    AlertDialog.Builder(activity)
                        .setTitle("تعذر إكمال المقارنة")
                        .setMessage(error.localizedMessage ?: "حدث خطأ غير معروف")
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            } finally {
                shotBitmap?.recycle()
            }
        }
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
