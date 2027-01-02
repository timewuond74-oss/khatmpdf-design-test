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
import android.view.DragEvent
import android.view.Gravity
import android.view.ViewGroup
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
        val all = pages()
        root.addView(title(if (all.isEmpty()) "صوّر المستند على خلفية تختلف عن لون الورقة" else "اضغط مطولاً واسحب لتغيير الترتيب"))
        val grid = GridLayout(this).apply { columnCount = 2 }
        val cell = (resources.displayMetrics.widthPixels - dp(32)) / 2
        all.forEachIndexed { index, file ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(ImageView(context).apply {
                    setImageBitmap(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 3 }))
                    setBackgroundColor(Color.WHITE)
                    elevation = dp(4).toFloat()
                }, LinearLayout.LayoutParams(-1, cell * 4 / 3))
                addView(title("${index + 1}"))
                setOnClickListener { pageMenu(file, index + 1) }
                setOnLongClickListener { it.startDragAndDrop(null, View.DragShadowBuilder(it), index, 0); true }
                setOnDragListener { _, event ->
                    if (event.action == DragEvent.ACTION_DROP) move(event.localState as Int, index)
                    true
                }
            }
            grid.addView(card, ViewGroup.LayoutParams(cell, -2))
        }
        root.addView(ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this)
        row.button("📷 الكاميرا", "#0F9D8A", true) {
            val uri = uriOf(capture)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            intent.clipData = ClipData.newRawUri("scan", uri)
            try { startActivityForResult(intent, 1) } catch (_: Exception) { toast("لا يوجد تطبيق كاميرا") }
        }
        row.button("🖼 المعرض", "#1953CD", true) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 2)
        }
        root.addView(row)
        if (all.isNotEmpty()) root.button("إنشاء PDF (${all.size})", "#C62828") { askName() }
        setContentView(root)
    }

    private fun title(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(16, 27, 53))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun move(from: Int, to: Int) {
        if (from == to) return
        val order = pages().toMutableList()
        order.add(to, order.removeAt(from))
        val staged = order.mapIndexed { i, file -> File(folder, "tmp_$i").also { file.renameTo(it) } }
        staged.forEachIndexed { i, file -> file.renameTo(File(folder, String.format(Locale.US, "page_%04d.jpg", i))) }
        window.decorView.post { showPages() }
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
                    file.outputStream().use { turned.compress(Bitmap.CompressFormat.JPEG, 96, it) }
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
                val scale = minOf(1f, 3400f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
            val f = 600f / maxOf(bitmap.width, bitmap.height)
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

    private val filterNames = listOf("أصلي", "تلقائي", "تفتيح", "ألوان سحرية", "بدون ظل", "رمادي", "أبيض وأسود", "توفير الحبر")

    private fun showCrop(bitmap: Bitmap, corners: FloatArray) {
        val root = column().apply { setBackgroundColor(Color.rgb(24, 28, 36)) }
        root.addView(CropView(bitmap, corners), LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this)
        row.button("إعادة", "#5B6B8C", true) { showPages() }
        row.button("الصورة كاملة", "#5B6B8C", true) {
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            showCrop(bitmap, floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h))
        }
        row.button("التالي ✓", "#0F9D8A", true) {
            var flat: Bitmap? = null
            work({ flat = flatten(bitmap, corners) }) { showFilters(flat!!) }
        }
        root.addView(row)
        setContentView(root)
    }

    private fun showFilters(source: Bitmap) {
        var page = source
        var selected = 1
        val root = column().apply { setBackgroundColor(Color.rgb(24, 28, 36)) }
        val preview = ImageView(this)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        val strip = LinearLayout(this)
        root.addView(HorizontalScrollView(this).apply { addView(strip) })
        fun render() {
            var shown: Bitmap? = null
            work({ shown = enhance(page, selected) }) { preview.setImageBitmap(shown) }
        }
        fun thumbnails() {
            strip.removeAllViews()
            val f = 180f / maxOf(page.width, page.height)
            val small = Bitmap.createScaledBitmap(page, (page.width * f).toInt().coerceAtLeast(1), (page.height * f).toInt().coerceAtLeast(1), true)
            filterNames.forEachIndexed { i, name ->
                val item = column().apply {
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    setBackgroundColor(Color.TRANSPARENT)
                    addView(ImageView(context).apply { setImageBitmap(enhance(small, i)) }, LinearLayout.LayoutParams(dp(64), dp(80)))
                    addView(title(name).apply { setTextColor(Color.WHITE); textSize = 11f })
                    setOnClickListener { selected = i; render() }
                }
                strip.addView(item, dp(80), -2)
            }
        }
        val row = LinearLayout(this)
        row.button("⟳ تدوير", "#5B6B8C", true) {
            page = Bitmap.createBitmap(page, 0, 0, page.width, page.height, Matrix().apply { postRotate(90f) }, true)
            thumbnails()
            render()
        }
        row.button("حفظ الصفحة ✓", "#0F9D8A", true) {
            work({
                File(folder, "page_${System.currentTimeMillis()}.jpg").outputStream()
                    .use { enhance(page, selected).compress(Bitmap.CompressFormat.JPEG, 96, it) }
            }) { showPages() }
        }
        root.addView(row)
        setContentView(root)
        thumbnails()
        render()
    }

    /** أربع زوايا وأربع نقاط وسط لسحب الضلع كاملاً، مع عدسة مكبرة. */
    private inner class CropView(val bitmap: Bitmap, val q: FloatArray) : View(this@ScannerActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shown = RectF()
        private var active = -1
        private var scale = 1f
        private var lastX = 0f
        private var lastY = 0f

        /** المقابض 0..3 زوايا، و4..7 منتصفات الأضلاع. */
        private fun handle(i: Int): PointF =
            if (i < 4) PointF(q[i * 2], q[i * 2 + 1])
            else PointF((q[(i - 4) * 2] + q[(i - 3) % 4 * 2]) / 2, (q[(i - 4) * 2 + 1] + q[(i - 3) % 4 * 2 + 1]) / 2)

        override fun onDraw(canvas: Canvas) {
            val pad = dp(18).toFloat()
            scale = minOf((width - 2 * pad) / bitmap.width, (height - 2 * pad) / bitmap.height)
            val left = (width - bitmap.width * scale) / 2
            val top = (height - bitmap.height * scale) / 2
            shown.set(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
            canvas.drawBitmap(bitmap, null, shown, paint)
            paint.color = Color.rgb(20, 200, 170)
            paint.strokeWidth = dp(2).toFloat()
            for (i in 0 until 4) {
                val a = handle(i)
                val b = handle((i + 1) % 4)
                canvas.drawLine(left + a.x * scale, top + a.y * scale, left + b.x * scale, top + b.y * scale, paint)
            }
            for (i in 0 until 8) {
                val p = handle(i)
                canvas.drawCircle(left + p.x * scale, top + p.y * scale, dp(if (i < 4) 11 else 8).toFloat(), paint)
            }
            if (active >= 0) {
                val p = handle(active)
                val radius = dp(56).toFloat()
                val cx = if (left + p.x * scale < width / 2) width - radius - pad else radius + pad
                canvas.save()
                canvas.clipPath(Path().apply { addCircle(cx, radius + pad, radius, Path.Direction.CW) })
                canvas.translate(cx - p.x * scale * 3, radius + pad - p.y * scale * 3)
                canvas.scale(scale * 3, scale * 3)
                canvas.drawBitmap(bitmap, 0f, 0f, paint)
                canvas.restore()
                canvas.drawCircle(cx, radius + pad, dp(4).toFloat(), paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val x = (event.x - shown.left) / scale
            val y = (event.y - shown.top) / scale
            when (event.action) {
                MotionEvent.ACTION_DOWN -> active = (0 until 8).minByOrNull { handle(it).let { p -> hypot(p.x - x, p.y - y) } } ?: -1
                MotionEvent.ACTION_MOVE -> {
                    val corners = if (active < 4) listOf(active) else listOf(active - 4, (active - 3) % 4)
                    corners.forEach {
                        q[it * 2] = (q[it * 2] + x - lastX).coerceIn(0f, bitmap.width.toFloat())
                        q[it * 2 + 1] = (q[it * 2 + 1] + y - lastY).coerceIn(0f, bitmap.height.toFloat())
                    }
                }
                else -> active = -1
            }
            lastX = x
            lastY = y
            invalidate()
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

    /** فلاتر المسح: إزالة الظل بقسمة البكسل على إضاءة الورقة، ثم التباين والحدة. */
    private fun enhance(page: Bitmap, mode: Int): Bitmap {
        if (mode == 0) return page
        val w = page.width
        val h = page.height
        val pixels = IntArray(w * h)
        page.getPixels(pixels, 0, w, 0, 0, w, h)
        val block = maxOf(8, maxOf(w, h) / 60)
        val tw = w / block + 1
        val th = h / block + 1
        val paper = IntArray(tw * th) { 64 }
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val i = y / block * tw + x / block
            paper[i] = maxOf(paper[i], luma(pixels[y * w + x]))
        }
        val grid = Bitmap.createBitmap(IntArray(tw * th) { Color.rgb(paper[it], paper[it], paper[it]) }, tw, th, Bitmap.Config.ARGB_8888)
        val light = Bitmap.createScaledBitmap(grid, w, h, true)
        val row = IntArray(w)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            light.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val i = y * w + x
                val p = pixels[i]
                // الحدة: الفرق بين البكسل ومتوسط جيرانه
                val detail = if (x > 0 && y > 0 && x < w - 1 && y < h - 1)
                    (4 * luma(p) - luma(pixels[i - 1]) - luma(pixels[i + 1]) - luma(pixels[i - w]) - luma(pixels[i + w])) / 5 else 0
                val bg = if (mode == 2) 225 else Color.red(row[x]).coerceAtLeast(64)
                var r = Color.red(p) * 255 / bg
                var g = Color.green(p) * 255 / bg
                var b = Color.blue(p) * 255 / bg
                fun curve(v: Int, black: Int, white: Int) = ((v + detail - black) * 255 / (white - black)).coerceIn(0, 255)
                val gray = (r * 77 + g * 150 + b * 29) shr 8
                out[i] = when (mode) {
                    1 -> Color.rgb(curve(r, 25, 238), curve(g, 25, 238), curve(b, 25, 238))
                    2, 4 -> Color.rgb(curve(r, 0, 250), curve(g, 0, 250), curve(b, 0, 250))
                    3 -> {
                        r += (r - gray) / 2
                        g += (g - gray) / 2
                        b += (b - gray) / 2
                        Color.rgb(curve(r, 50, 225), curve(g, 50, 225), curve(b, 50, 225))
                    }
                    else -> {
                        val v = when (mode) {
                            5 -> curve(gray, 20, 240)
                            6 -> curve(gray, 150, 215)
                            else -> curve(gray, 60, 180) / 2 + 128
                        }
                        Color.rgb(v, v, v)
                    }
                }
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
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
