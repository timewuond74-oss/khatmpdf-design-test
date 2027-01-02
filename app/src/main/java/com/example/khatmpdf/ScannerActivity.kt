package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

/** ماسح مستندات يعمل دون إنترنت: التقاط، قص تلقائي، تحسين، وملف PDF. */
class ScannerActivity : Activity() {
    private val folder by lazy { File(cacheDir, "scan").apply { mkdirs() } }
    private val capture by lazy { File(folder, "capture.jpg") }
    private var mode = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) pages().forEach { it.delete() }
        showPages()
    }

    private fun pages() = folder.listFiles()?.filter { it.name.startsWith("page_") }?.sortedBy { it.name }.orEmpty()
    private fun uriOf(file: File) = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        setBackgroundColor(Color.rgb(245, 247, 251))
    }

    private fun LinearLayout.button(label: String, color: String, weight: Boolean = false, action: () -> Unit) {
        val view = Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = dp(14).toFloat() }
            setOnClickListener { action() }
        }
        val params = LinearLayout.LayoutParams(if (weight) 0 else -1, dp(50), if (weight) 1f else 0f)
        params.setMargins(dp(4), dp(4), dp(4), dp(4))
        addView(view, params)
    }

    private fun showPages() {
        val root = column()
        val list = column()
        val all = pages()
        if (all.isEmpty()) list.addView(TextView(this).apply {
            text = "صوّر المستند على خلفية تختلف عن لون الورقة"
            textSize = 16f
            gravity = Gravity.CENTER
        })
        all.forEachIndexed { index, file ->
            list.addView(ImageView(this).apply {
                setImageBitmap(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 }))
                adjustViewBounds = true
                contentDescription = "صفحة ${index + 1}"
                setOnClickListener { pageMenu(file, index + 1) }
            }, LinearLayout.LayoutParams(-1, -2))
            val order = LinearLayout(this)
            if (index > 0) order.button("▲ تقديم", "#5B6B8C", true) { swap(file, all[index - 1]) }
            if (index < all.size - 1) order.button("▼ تأخير", "#5B6B8C", true) { swap(file, all[index + 1]) }
            list.addView(order, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this)
        row.button("الكاميرا", "#1953CD", true) {
            val uri = uriOf(capture)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri("scan", uri)
            try { startActivityForResult(intent, 1) } catch (_: Exception) { toast("لا يوجد تطبيق كاميرا") }
        }
        row.button("المعرض", "#21784A", true) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 2)
        }
        root.addView(row)
        if (all.isNotEmpty()) root.button("إنشاء PDF (${all.size})", "#C62828") { askName() }
        setContentView(root)
    }

    /** يتبادل ترتيب صفحتين بتبادل اسمي ملفيهما. */
    private fun swap(first: File, second: File) {
        val temporary = File(folder, "swap.tmp")
        val ok = first.renameTo(temporary) && second.renameTo(first) && temporary.renameTo(second)
        if (!ok) toast("تعذر تغيير الترتيب")
        showPages()
    }

    private fun askName() {
        val input = EditText(this).apply {
            setText("مسح_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()))
            setSingleLine(true)
            setSelectAllOnFocus(true)
            centerText()
        }
        val box = column().apply { setBackgroundColor(Color.TRANSPARENT); addView(input, LinearLayout.LayoutParams(-1, -2)) }
        AlertDialog.Builder(this).setTitle("اسم الملف").setView(box)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("إنشاء") { _, _ ->
                val clean = input.text.toString().replace(Regex("[\\\\/:*?\"<>|\\n]"), "_").trim().trim('.')
                    .removeSuffix(".pdf").take(60)
                if (clean.isEmpty()) toast("أدخل اسماً للملف") else makePdf("$clean.pdf")
            }
            .create().showStyled()
    }

    private fun pageMenu(file: File, number: Int) {
        AlertDialog.Builder(this).setTitle("صفحة $number")
            .setPositiveButton("تدوير") { _, _ ->
                work({
                    val source = BitmapFactory.decodeFile(file.path)
                    val turned = Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(90f) }, true)
                    file.outputStream().use { turned.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                }) { showPages() }
            }
            .setNegativeButton("حذف") { _, _ -> file.delete(); showPages() }
            .create().showStyled()
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = (if (requestCode == 1) uriOf(capture) else data?.data) ?: return
        var corners = floatArrayOf()
        var image: Bitmap? = null
        work({
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = minOf(1f, 2600f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
            val f = 400f / maxOf(bitmap.width, bitmap.height)
            val small = Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt(), (bitmap.height * f).toInt(), true)
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            val gray = IntArray(pixels.size) { luma(pixels[it]) }
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            corners = DocumentDetector.detect(gray, small.width, small.height)
                ?.let { q -> FloatArray(8) { (q[it] / f).coerceIn(0f, if (it % 2 == 0) w else h) } }
                ?: floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
            image = bitmap
        }) { showCrop(image!!, corners) }
    }

    private fun showCrop(bitmap: Bitmap, corners: FloatArray) {
        val root = column()
        root.addView(CropView(bitmap, corners), LinearLayout.LayoutParams(-1, 0, 1f))
        val names = listOf("أصلي", "محسّن", "أبيض وأسود")
        val row = LinearLayout(this)
        fun filters() {
            row.removeAllViews()
            names.forEachIndexed { i, name -> row.button(name, if (i == mode) "#1953CD" else "#8A96AD", true) { mode = i; filters() } }
        }
        filters()
        root.addView(row)
        root.button("اعتماد الصفحة", "#21784A") {
            work({
                val flat = enhance(flatten(bitmap, corners), mode)
                File(folder, "page_${System.currentTimeMillis()}.jpg").outputStream()
                    .use { flat.compress(Bitmap.CompressFormat.JPEG, 94, it) }
            }) { showPages() }
        }
        root.button("إلغاء", "#C62828") { showPages() }
        setContentView(root)
    }

    /** صورة مع أربع زوايا قابلة للسحب. */
    private inner class CropView(val bitmap: Bitmap, val q: FloatArray) : View(this@ScannerActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shown = RectF()
        private var active = -1
        private var scale = 1f

        override fun onDraw(canvas: Canvas) {
            val pad = dp(14).toFloat()
            scale = minOf((width - 2 * pad) / bitmap.width, (height - 2 * pad) / bitmap.height)
            val left = (width - bitmap.width * scale) / 2
            val top = (height - bitmap.height * scale) / 2
            shown.set(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
            canvas.drawBitmap(bitmap, null, shown, paint)
            paint.color = Color.rgb(255, 193, 7)
            paint.strokeWidth = dp(3).toFloat()
            for (i in 0 until 4) {
                val j = (i + 1) % 4
                val x = left + q[i * 2] * scale
                val y = top + q[i * 2 + 1] * scale
                canvas.drawLine(x, y, left + q[j * 2] * scale, top + q[j * 2 + 1] * scale, paint)
                canvas.drawCircle(x, y, dp(11).toFloat(), paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val x = (event.x - shown.left) / scale
            val y = (event.y - shown.top) / scale
            if (event.action == MotionEvent.ACTION_DOWN) {
                active = (0 until 4).minByOrNull { hypot(q[it * 2] - x, q[it * 2 + 1] - y) } ?: -1
            }
            if (active >= 0) {
                q[active * 2] = x.coerceIn(0f, bitmap.width.toFloat())
                q[active * 2 + 1] = y.coerceIn(0f, bitmap.height.toFloat())
                invalidate()
            }
            return true
        }
    }

    private fun luma(p: Int) = (Color.red(p) * 77 + Color.green(p) * 150 + Color.blue(p) * 29) shr 8

    /** تصحيح المنظور. */
    private fun flatten(source: Bitmap, q: FloatArray): Bitmap {
        fun side(a: Int, b: Int) = hypot(q[a * 2] - q[b * 2], q[a * 2 + 1] - q[b * 2 + 1])
        val w = maxOf(side(0, 1), side(3, 2)).toInt().coerceAtLeast(16)
        val h = maxOf(side(0, 3), side(1, 2)).toInt().coerceAtLeast(16)
        val matrix = Matrix()
        val target = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        check(matrix.setPolyToPoly(q, 0, target, 0, 4)) { "زوايا غير صالحة" }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
        return out
    }

    /** يزيل الظلال بقسمة كل بكسل على إضاءة الورقة حوله. */
    private fun enhance(page: Bitmap, mode: Int): Bitmap {
        if (mode == 0) return page
        val w = page.width
        val h = page.height
        val pixels = IntArray(w * h)
        page.getPixels(pixels, 0, w, 0, 0, w, h)
        val tw = w / 48 + 1
        val th = h / 48 + 1
        val paper = IntArray(tw * th) { 64 }
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val i = y / 48 * tw + x / 48
            paper[i] = maxOf(paper[i], luma(pixels[y * w + x]))
        }
        val grid = Bitmap.createBitmap(IntArray(tw * th) { Color.rgb(paper[it], paper[it], paper[it]) }, tw, th, Bitmap.Config.ARGB_8888)
        val light = Bitmap.createScaledBitmap(grid, w, h, true)
        val row = IntArray(w)
        for (y in 0 until h) {
            light.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val i = y * w + x
                val bg = Color.red(row[x]).coerceAtLeast(64)
                fun fix(v: Int) = ((v * 255 / bg - 35) * 255 / 190).coerceIn(0, 255)
                val p = pixels[i]
                pixels[i] = if (mode == 1) Color.rgb(fix(Color.red(p)), fix(Color.green(p)), fix(Color.blue(p)))
                else {
                    val v = ((luma(p) * 255 / bg - 150) * 4).coerceIn(0, 255)
                    Color.rgb(v, v, v)
                }
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun makePdf(name: String) {
        // مجلد منفصل حتى لا يتعارض اسم الملف مع ملفات الصفحات
        val file = File(File(folder, "pdf").apply { mkdirs() }, name)
        work({
            val pdf = PdfDocument()
            try {
                pages().forEachIndexed { index, source ->
                    val bitmap = BitmapFactory.decodeFile(source.path)
                    val wide = bitmap.width > bitmap.height
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(if (wide) 842 else 595, if (wide) 595 else 842, index + 1).create())
                    val s = minOf(page.info.pageWidth.toFloat() / bitmap.width, page.info.pageHeight.toFloat() / bitmap.height)
                    val x = (page.info.pageWidth - bitmap.width * s) / 2
                    val y = (page.info.pageHeight - bitmap.height * s) / 2
                    page.canvas.drawBitmap(bitmap, null, RectF(x, y, x + bitmap.width * s, y + bitmap.height * s), Paint(Paint.FILTER_BITMAP_FLAG))
                    pdf.finishPage(page)
                }
                file.outputStream().use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
        }) { offer(file) }
    }

    private fun offer(file: File) {
        val uri = uriOf(file)
        val save = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri))
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(file.name))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "application/pdf")
            putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "المستندات")
        }
        val share = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        share.clipData = ClipData.newRawUri(file.name, uri)
        val dialog = AlertDialog.Builder(this).setTitle("ملف PDF جاهز")
            .setPositiveButton("حفظ", null).setNegativeButton("مشاركة", null).setNeutralButton("إغلاق", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { startActivity(save) }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { startActivity(Intent.createChooser(share, "مشاركة PDF")) }
        }
        dialog.showStyled()
    }

    /** ينفذ العمل خارج خيط الواجهة مع نافذة انتظار. */
    private fun work(task: () -> Unit, done: () -> Unit) {
        val wait = AlertDialog.Builder(this).setMessage("جارٍ المعالجة...").setCancelable(false).show()
        Thread {
            val error = try { task(); null } catch (e: Throwable) { e }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                wait.dismiss()
                if (error == null) done() else toast("تعذرت المعالجة: ${error.localizedMessage}")
            }
        }.start()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
