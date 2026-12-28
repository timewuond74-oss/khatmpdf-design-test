package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

private val NAVY = Color.rgb(16, 27, 53)
private val MUTED = Color.rgb(100, 112, 135)
private val TRACK = Color.rgb(230, 235, 245)
private val BLUE = Color.rgb(37, 99, 235)
private val CYAN = Color.rgb(6, 182, 212)

private fun Activity.dpx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

private fun Activity.label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    gravity = Gravity.CENTER
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

private fun Activity.flatButton(value: String, background: Int, textColor: Int) = Button(this).apply {
    text = value
    textSize = 15f
    isAllCaps = false
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(textColor)
    this.background = rounded(background, dpx(14).toFloat())
    stateListAnimator = null
}

private fun Activity.cardDialog(content: View): Dialog = Dialog(this).apply {
    requestWindowFeature(Window.FEATURE_NO_TITLE)
    setCancelable(false)
    setContentView(content)
    window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
}

private fun Dialog.showWide(activity: Activity) {
    show()
    val width = minOf(activity.resources.displayMetrics.widthPixels - activity.dpx(40), activity.dpx(420))
    window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
}

private fun durationText(millis: Long): String {
    val seconds = millis / 1000.0
    return if (seconds < 60) String.format(Locale.US, "%.1f ثانية", seconds)
    else "${(seconds / 60).toInt()} دقيقة و ${(seconds % 60).toInt()} ثانية"
}

/** حلقة دائرية متدرجة وفي وسطها النسبة المئوية. */
private class ProgressRing(activity: Activity) : View(activity) {
    var percent: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 100f)
            invalidate()
        }
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 11 * density; color = TRACK
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 11 * density; strokeCap = Paint.Cap.ROUND
    }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = NAVY; textSize = 30 * density; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val bounds = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = 8 * density
        bounds.set(inset, inset, w - inset, h - inset)
        arc.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(CYAN, BLUE, CYAN), null)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawOval(bounds, track)
        canvas.save()
        canvas.rotate(-90f, width / 2f, height / 2f)
        canvas.drawArc(bounds, 0f, percent * 3.6f, false, arc)
        canvas.restore()
        val baseline = height / 2f - (number.ascent() + number.descent()) / 2f
        canvas.drawText("${percent.toInt()}%", width / 2f, baseline, number)
    }
}

/** شريط تقدم مستدير متدرج يمتلئ من اليمين. */
private class GradientBar(activity: Activity) : View(activity) {
    var percent: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 100f)
            invalidate()
        }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TRACK }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        fill.shader = LinearGradient(w.toFloat(), 0f, 0f, 0f, BLUE, CYAN, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(bounds, radius, radius, track)
        if (percent <= 0f) return
        bounds.left = width - width * percent / 100f
        canvas.drawRoundRect(bounds, radius, radius, fill)
    }
}

/** نافذة تقدم العمليات. تُستدعى دوالها من خيط الواجهة. */
internal class ForensicProgressDialog(
    private val activity: Activity,
    title: String,
    message: String,
    onCancel: (() -> Unit)? = null
) {
    private val ring = ProgressRing(activity)
    private val bar = GradientBar(activity)
    private val stage = activity.label(message, 14f, MUTED)
    private val elapsed = activity.label("", 13f, MUTED)
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private val dialog: Dialog

    private val ticker = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000L
            elapsed.text = String.format(Locale.US, "الوقت المنقضي  %02d:%02d", seconds / 60, seconds % 60)
            handler.postDelayed(this, 500L)
        }
    }

    init {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, activity.dpx(26).toFloat())
            setPadding(activity.dpx(24), activity.dpx(24), activity.dpx(24), activity.dpx(20))
        }
        fun params(width: Int, height: Int, top: Int) =
            LinearLayout.LayoutParams(width, height).apply { topMargin = activity.dpx(top) }
        card.addView(activity.label(title, 19f, NAVY, bold = true), params(-1, -2, 0))
        card.addView(ring, params(activity.dpx(138), activity.dpx(138), 18))
        card.addView(stage.apply { minLines = 2 }, params(-1, -2, 14))
        card.addView(bar, params(-1, activity.dpx(10), 10))
        card.addView(elapsed, params(-1, -2, 10))
        if (onCancel != null) {
            val cancel = activity.flatButton("إلغاء العملية", Color.rgb(254, 235, 235), Color.rgb(190, 40, 40))
            cancel.setOnClickListener {
                cancel.isEnabled = false
                stage.text = "جارٍ الإلغاء..."
                onCancel()
            }
            card.addView(cancel, params(-1, activity.dpx(48), 16))
        }
        dialog = activity.cardDialog(card)
    }

    val isShowing: Boolean get() = dialog.isShowing

    fun show() {
        startedAt = SystemClock.elapsedRealtime()
        dialog.showWide(activity)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ticker.run()
    }

    fun update(percent: Int, message: String) {
        ring.percent = percent.toFloat()
        bar.percent = percent.toFloat()
        stage.text = message
    }

    fun dismiss() {
        handler.removeCallbacks(ticker)
        if (dialog.isShowing) dialog.dismiss()
    }
}

/** نافذة نتيجة الفحص: نجاح أو ترشيح غير مؤكد أو فشل. */
internal object ForensicResultDialog {
    private val GREEN = Color.rgb(22, 140, 80)
    private val AMBER = Color.rgb(196, 120, 0)
    private val RED = Color.rgb(196, 48, 48)

    fun show(activity: Activity, result: ForensicScanResult, recipientName: (String) -> String?) {
        val verified = result.recipientId
        val id = verified ?: result.suggestedRecipientId
        val rows = mutableListOf<Pair<String, String>>()
        if (id != null) {
            rows.add("المعرف" to id)
            rows.add("اسم المستلم" to (recipientName(id) ?: "غير موجود في سجل هذا الجهاز"))
            result.signalAgreement?.let { rows.add("نسبة توافق الإشارة" to "$it%") }
        } else {
            rows.add("سبب الفشل" to (result.reason ?: "غير معروف"))
        }
        rows.add("مدة الفحص" to durationText(result.elapsedMillis))
        // ترجيح من السجل بتوافق 61% فأكثر يُعرض كنجاح، مع بيان طريقة الاستخراج
        val strong = verified == null && id != null && (result.signalAgreement ?: 0) >= 61
        if (strong) rows.add(rows.size - 1, "طريقة الاستخراج" to "ترجيح من سجل المستلمين")
        when {
            verified != null || strong ->
                card(activity, GREEN, "✓", "تم استخراج البصمة الجنائية", rows, null)
            id != null -> card(
                activity, AMBER, "؟", "ترشيح غير مؤكد", rows,
                "البصمة تالفة ولم تجتز التحقق. لا تعتمد على هذا الترشيح وحده دليلاً."
            )
            else -> card(activity, RED, "✕", "فشل استخراج البصمة الجنائية", rows, null)
        }
    }

    fun showFailure(activity: Activity, reason: String, elapsedMillis: Long) = card(
        activity, RED, "✕", "فشل استخراج البصمة الجنائية",
        listOf("سبب الفشل" to reason, "مدة الفحص" to durationText(elapsedMillis)), null
    )

    private fun card(
        activity: Activity, accent: Int, icon: String, title: String,
        rows: List<Pair<String, String>>, note: String?
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(activity.dpx(22), activity.dpx(22), activity.dpx(22), activity.dpx(18))
        }
        content.addView(
            activity.label(icon, 30f, Color.WHITE, bold = true).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            },
            LinearLayout.LayoutParams(activity.dpx(64), activity.dpx(64))
        )
        content.addView(
            activity.label(title, 19f, accent, bold = true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dpx(12); bottomMargin = activity.dpx(6) }
        )
        for ((name, value) in rows) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(Color.rgb(245, 247, 251), activity.dpx(14).toFloat())
                setPadding(activity.dpx(14), activity.dpx(8), activity.dpx(14), activity.dpx(10))
            }
            row.addView(activity.label(name, 12f, MUTED))
            row.addView(activity.label(value, 16f, NAVY, bold = true).apply { setTextIsSelectable(true) })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dpx(8) })
        }
        if (note != null) {
            content.addView(
                activity.label(note, 13f, accent),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dpx(10) }
            )
        }
        val close = activity.flatButton("حسناً", accent, Color.WHITE)
        content.addView(close, LinearLayout.LayoutParams(-1, activity.dpx(48)).apply { topMargin = activity.dpx(16) })
        val scroll = ScrollView(activity).apply {
            background = rounded(Color.WHITE, activity.dpx(26).toFloat())
            addView(content)
        }
        val dialog = activity.cardDialog(scroll)
        close.setOnClickListener { dialog.dismiss() }
        dialog.showWide(activity)
    }
}

/** توسيط النص والتلميح داخل حقل الإدخال. */
internal fun EditText.centerText() {
    gravity = Gravity.CENTER
    textAlignment = View.TEXT_ALIGNMENT_CENTER
}

/** يعرض نافذة AlertDialog بالتصميم الموحد: بطاقة مستديرة وعنوان في الوسط وأزرار ملونة. */
internal fun AlertDialog.showStyled() {
    show()
    val density = context.resources.displayMetrics.density
    fun px(value: Int) = (value * density).toInt()

    val card = rounded(Color.WHITE, 24 * density)
    window?.setBackgroundDrawable(InsetDrawable(card, px(16)))
    window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL

    val titleId = context.resources.getIdentifier("alertTitle", "id", "android")
    findViewById<TextView>(titleId)?.apply {
        layoutParams = layoutParams.apply { width = ViewGroup.LayoutParams.MATCH_PARENT }
        setSingleLine(false)
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        textSize = 19f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(NAVY)
    }
    findViewById<TextView>(android.R.id.message)?.apply {
        gravity = Gravity.CENTER_HORIZONTAL
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        textSize = 15f
        setTextColor(MUTED)
    }

    fun styleInputs(view: View) {
        if (view is EditText) {
            view.centerText()
            view.textSize = 16f
            view.setTextColor(NAVY)
            view.setHintTextColor(MUTED)
            view.background = rounded(Color.rgb(248, 250, 252), 14 * density).apply {
                setStroke(px(1), Color.rgb(148, 163, 184))
            }
            view.setPadding(px(14), px(12), px(14), px(12))
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.bottomMargin = px(10)
                view.layoutParams = it
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) styleInputs(view.getChildAt(i))
        }
    }
    window?.decorView?.let { styleInputs(it) }

    val positive: Button? = getButton(AlertDialog.BUTTON_POSITIVE)
    val negative: Button? = getButton(AlertDialog.BUTTON_NEGATIVE)
    val neutral: Button? = getButton(AlertDialog.BUTTON_NEUTRAL)
    val bar = (positive ?: negative)?.parent as? LinearLayout ?: return

    // الأزرار تبقى في صفها الأصلي بعرض متساوٍ: ترتيبها عمودياً كان يُخفي بعضها
    for (i in 0 until bar.childCount) {
        val child = bar.getChildAt(i)
        if (child !is Button) child.visibility = View.GONE
    }
    bar.gravity = Gravity.CENTER
    bar.setPadding(px(16), px(8), px(16), px(16))
    for (button in listOfNotNull(positive, negative, neutral)) {
        if (button.visibility == View.GONE) continue
        val main = button === positive
        val destructive = main && button.text.toString() == "حذف"
        button.isAllCaps = false
        button.textSize = 14f
        button.typeface = Typeface.DEFAULT_BOLD
        button.gravity = Gravity.CENTER
        button.maxLines = 2
        button.minHeight = px(48)
        button.minimumHeight = px(48)
        button.setPadding(px(6), px(8), px(6), px(8))
        button.setTextColor(if (main) Color.WHITE else NAVY)
        button.background = rounded(
            when {
                destructive -> Color.rgb(196, 48, 48)
                main -> BLUE
                else -> TRACK
            },
            14 * density
        )
        button.stateListAnimator = null
        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = px(4)
            marginEnd = px(4)
        }
    }
}
