package com.example.khatmpdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.View

/**
 * مكوّنات رسم النصوص ثلاثية الأبعاد (3D) المتناسقة مع هوية التطبيق:
 * 1. ThreeDGoldSubtitleView: لشاشة البداية (خط arialbd بتدرج ذهبي لامع ولمعة علوية).
 * 2. ThreeDRoyalTitleView: لواجهة تسجيل الدخول (خط jaridaheavy بتدرج أزرق ملكي عميق ولمعة بيضاء).
 * 3. ThreeDMainSubtitleView: للواجهة الرئيسية (خط jaridaheavy بتدرج أبيض ثلجي وسماوي فاتح وعمق كحلي).
 */
class ThreeDGoldSubtitleView(context: Context, private val label: String) : View(context) {
    private val density = resources.displayMetrics.density
    private val customTypeface: Typeface = loadFontSafe(context, R.font.arialbd, Typeface.DEFAULT_BOLD)

    private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        color = Color.argb(190, 255, 253, 240)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        var textSizePx = 22f * density
        facePaint.textSize = textSizePx
        val maxTextWidth = width * 0.92f
        val measured = facePaint.measureText(label)
        if (measured > maxTextWidth && measured > 0f) {
            textSizePx *= (maxTextWidth / measured)
        }

        extrudePaint.textSize = textSizePx
        strokePaint.textSize = textSizePx
        facePaint.textSize = textSizePx
        highlightPaint.textSize = textSizePx
        strokePaint.strokeWidth = 1.6f * density

        val cx = width / 2f
        val fm = facePaint.fontMetrics
        val baseline = (height / 2f) - ((fm.ascent + fm.descent) / 2f)

        extrudePaint.setShadowLayer(10f * density, 0f, 5f * density, Color.argb(190, 15, 8, 0))
        extrudePaint.color = Color.parseColor("#241200")
        canvas.drawText(label, cx + 3.0f * density, baseline + 3.8f * density, extrudePaint)
        extrudePaint.clearShadowLayer()

        val layers = 7
        for (i in layers downTo 1) {
            val ratio = i.toFloat() / layers.toFloat()
            val dx = i * 0.35f * density
            val dy = i * 0.45f * density
            val r = (95 + (85 * (1f - ratio))).toInt()
            val g = (52 + (68 * (1f - ratio))).toInt()
            val b = (8 + (16 * (1f - ratio))).toInt()
            extrudePaint.color = Color.rgb(r, g, b)
            canvas.drawText(label, cx + dx, baseline + dy, extrudePaint)
        }

        strokePaint.color = Color.parseColor("#451A03")
        canvas.drawText(label, cx, baseline, strokePaint)

        canvas.drawText(label, cx - 0.5f * density, baseline - 0.7f * density, highlightPaint)

        facePaint.shader = LinearGradient(
            0f, baseline + fm.ascent, 0f, baseline + fm.descent,
            intArrayOf(
                Color.parseColor("#FFFBEB"),
                Color.parseColor("#FDE047"),
                Color.parseColor("#D97706"),
                Color.parseColor("#FEF08A")
            ),
            floatArrayOf(0f, 0.40f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawText(label, cx, baseline, facePaint)
    }
}

class ThreeDRoyalTitleView(context: Context, private val label: String) : View(context) {
    private val density = resources.displayMetrics.density
    private val customTypeface: Typeface = loadFontSafe(context, R.font.spbldjut0, Typeface.DEFAULT_BOLD)

    private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        color = Color.argb(215, 255, 255, 255)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        var textSizePx = 25f * density
        facePaint.textSize = textSizePx
        val maxTextWidth = width * 0.94f
        val measured = facePaint.measureText(label)
        if (measured > maxTextWidth && measured > 0f) {
            textSizePx *= (maxTextWidth / measured)
        }

        extrudePaint.textSize = textSizePx
        strokePaint.textSize = textSizePx
        facePaint.textSize = textSizePx
        highlightPaint.textSize = textSizePx
        strokePaint.strokeWidth = 1.8f * density

        val cx = width / 2f
        val fm = facePaint.fontMetrics
        val baseline = (height / 2f) - ((fm.ascent + fm.descent) / 2f)

        extrudePaint.setShadowLayer(10f * density, 0f, 5f * density, Color.argb(120, 10, 25, 65))
        extrudePaint.color = Color.parseColor("#0A1942")
        canvas.drawText(label, cx + 3.0f * density, baseline + 3.8f * density, extrudePaint)
        extrudePaint.clearShadowLayer()

        val layers = 7
        for (i in layers downTo 1) {
            val ratio = i.toFloat() / layers.toFloat()
            val dx = i * 0.35f * density
            val dy = i * 0.45f * density
            val r = (12 + (22 * (1f - ratio))).toInt()
            val g = (32 + (50 * (1f - ratio))).toInt()
            val b = (95 + (85 * (1f - ratio))).toInt()
            extrudePaint.color = Color.rgb(r, g, b)
            canvas.drawText(label, cx + dx, baseline + dy, extrudePaint)
        }

        strokePaint.color = Color.parseColor("#0F2557")
        canvas.drawText(label, cx, baseline, strokePaint)

        canvas.drawText(label, cx - 0.5f * density, baseline - 0.8f * density, highlightPaint)

        facePaint.shader = LinearGradient(
            0f, baseline + fm.ascent, 0f, baseline + fm.descent,
            intArrayOf(
                Color.parseColor("#93C5FD"),
                Color.parseColor("#2563EB"),
                Color.parseColor("#1E3A8A"),
                Color.parseColor("#3B82F6")
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawText(label, cx, baseline, facePaint)
    }
}

class ThreeDMainSubtitleView(context: Context, private val label: String) : View(context) {
    private val density = resources.displayMetrics.density
    private val customTypeface: Typeface = loadFontSafe(context, R.font.jaridaheavy, Typeface.DEFAULT_BOLD)

    private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        color = Color.argb(230, 255, 255, 255)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        var textSizePx = 22f * density
        facePaint.textSize = textSizePx
        val maxTextWidth = width * 0.94f
        val measured = facePaint.measureText(label)
        if (measured > maxTextWidth && measured > 0f) {
            textSizePx *= (maxTextWidth / measured)
        }

        extrudePaint.textSize = textSizePx
        strokePaint.textSize = textSizePx
        facePaint.textSize = textSizePx
        highlightPaint.textSize = textSizePx
        strokePaint.strokeWidth = 2.0f * density

        val cx = width / 2f
        val fm = facePaint.fontMetrics
        val baseline = (height / 2f) - ((fm.ascent + fm.descent) / 2f)

        // ظل إسقاطي ناعم لإبراز النص الثلجي فوق الخلفية الفاتحة
        extrudePaint.setShadowLayer(10f * density, 0f, 5f * density, Color.argb(115, 7, 17, 36))
        extrudePaint.color = Color.parseColor("#071124")
        canvas.drawText(label, cx + 3.2f * density, baseline + 4.2f * density, extrudePaint)
        extrudePaint.clearShadowLayer()

        // عمق كحلي ثلاثي الأبعاد بارز
        val layers = 7
        for (i in layers downTo 1) {
            val ratio = i.toFloat() / layers.toFloat()
            val dx = i * 0.36f * density
            val dy = i * 0.48f * density
            val r = (10 + (18 * (1f - ratio))).toInt()
            val g = (24 + (44 * (1f - ratio))).toInt()
            val b = (56 + (82 * (1f - ratio))).toInt()
            extrudePaint.color = Color.rgb(r, g, b)
            canvas.drawText(label, cx + dx, baseline + dy, extrudePaint)
        }

        // إطار كحلي محيط لإعطاء تباين حاد وواضح
        strokePaint.color = Color.parseColor("#0B1B3A")
        canvas.drawText(label, cx, baseline, strokePaint)

        // لمعة علوية بيضاء ساطعة
        canvas.drawText(label, cx - 0.5f * density, baseline - 0.8f * density, highlightPaint)

        // الواجهة الأمامية: تدرج أبيض ثلجي وسماوي فاتح
        facePaint.shader = LinearGradient(
            0f, baseline + fm.ascent, 0f, baseline + fm.descent,
            intArrayOf(
                Color.parseColor("#FFFFFF"),
                Color.parseColor("#F0F9FF"),
                Color.parseColor("#BAE6FD"),
                Color.parseColor("#7DD3FC")
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawText(label, cx, baseline, facePaint)
    }
}

private fun loadFontSafe(context: Context, fontResId: Int, fallback: Typeface): Typeface {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.resources.getFont(fontResId)
        } else {
            fallback
        }
    } catch (_: Exception) {
        fallback
    }
}
