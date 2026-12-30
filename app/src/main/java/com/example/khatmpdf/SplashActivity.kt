package com.example.khatmpdf

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class SplashActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var navigated = false

    private val goNextRunnable = Runnable {
        proceedToLogin()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        window.statusBarColor = Color.parseColor("#071124")
        window.navigationBarColor = Color.parseColor("#0B1B3A")

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(28), dp(24), dp(28))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#071124"),
                    Color.parseColor("#0E2247"),
                    Color.parseColor("#091630")
                )
            )
        }

        // إطار الصورة بتوهج سيبراني أزرق مع لمسة ذهبية أنيقة
        val imageFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#1D4ED8"),
                    Color.parseColor("#D97706")
                )
            ).apply {
                cornerRadius = dp(28).toFloat()
            }
            elevation = dp(14).toFloat()
            alpha = 0f
            scaleX = 0.86f
            scaleY = 0.86f
        }

        val screenMin = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val imageSize = (screenMin * 0.68f).toInt().coerceIn(dp(220), dp(330))

        val splashImage = ImageView(this).apply {
            setImageResource(R.drawable.splash_brand)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1B3A"))
                cornerRadius = dp(24).toFloat()
            }
            clipToOutline = true
        }
        imageFrame.addView(splashImage, LinearLayout.LayoutParams(imageSize, imageSize))
        root.addView(imageFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(26)
        })

        // اسم Ameen Alkazme بتصميم 3D ذهبي معدني احترافي
        val name3DView = ThreeDNameView(this, "Ameen Alkazme").apply {
            alpha = 0f
            translationY = dp(28).toFloat()
        }
        root.addView(name3DView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(68)
        ).apply {
            bottomMargin = dp(6)
        })

        // عنوان فرعي أنيق
        val subtitleView = TextView(this).apply {
            text = "حماية الصور والمستندات"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FDE68A"))
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            alpha = 0f
            translationY = dp(18).toFloat()
        }
        root.addView(subtitleView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

        // حركات دخول انسيابية احترافية
        imageFrame.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(750L)
            .setInterpolator(OvershootInterpolator(1.08f))
            .start()

        name3DView.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(260L)
            .setDuration(700L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        subtitleView.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(450L)
            .setDuration(600L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        handler.postDelayed(goNextRunnable, 5000L)
    }

    private fun proceedToLogin() {
        if (navigated || isFinishing) return
        navigated = true
        val loginIntent = Intent(this, LoginActivity::class.java).apply {
            val incoming = intent
            if (incoming != null && (incoming.action == Intent.ACTION_SEND || incoming.action == Intent.ACTION_VIEW)) {
                action = incoming.action
                type = incoming.type
                data = incoming.data
                clipData = incoming.clipData
                incoming.extras?.let { putExtras(it) }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(loginIntent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(goNextRunnable)
        super.onDestroy()
    }

    /**
     * مكوّن رسم مخصص لعرض الاسم بتأثير ثلاثي الأبعاد ذهبي معدني (3D Extrusion + Metallic Gold Gradient + Rim Highlight)
     */
    private class ThreeDNameView(context: Context, private val label: String) : View(context) {
        private val density = resources.displayMetrics.density
        private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            color = Color.argb(175, 255, 251, 235)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return

            var textSizePx = 36f * density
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
            strokePaint.strokeWidth = 2.2f * density

            val cx = width / 2f
            val fm = facePaint.fontMetrics
            val baseline = (height / 2f) - ((fm.ascent + fm.descent) / 2f)

            // 1. ظل إسقاطي ناعم خلف المجسم الثلاثي الأبعاد
            extrudePaint.setShadowLayer(14f * density, 0f, 8f * density, Color.argb(200, 12, 6, 0))
            extrudePaint.color = Color.parseColor("#1A0D00")
            canvas.drawText(label, cx + 4.5f * density, baseline + 5.5f * density, extrudePaint)
            extrudePaint.clearShadowLayer()

            // 2. طبقات البثق ثلاثي الأبعاد (3D Depth Layers) بتدرج برونزي-ذهبي داكن
            val layers = 10
            for (i in layers downTo 1) {
                val ratio = i.toFloat() / layers.toFloat()
                val dx = i * 0.42f * density
                val dy = i * 0.52f * density
                val r = (78 + (92 * (1f - ratio))).toInt()
                val g = (42 + (68 * (1f - ratio))).toInt()
                val b = (6 + (16 * (1f - ratio))).toInt()
                extrudePaint.color = Color.rgb(r, g, b)
                canvas.drawText(label, cx + dx, baseline + dy, extrudePaint)
            }

            // 3. إطار تحديد برونزي داكن لفصل الواجهة الأمامية عن العمق
            strokePaint.color = Color.parseColor("#451A03")
            canvas.drawText(label, cx, baseline, strokePaint)

            // 4. لمعة علوية ذهبية ساطعة (Top Bevel Highlight)
            canvas.drawText(label, cx - 0.6f * density, baseline - 0.8f * density, highlightPaint)

            // 5. الواجهة الأمامية بتدرج ذهبي معدني لامع (Metallic Gold Chrome)
            facePaint.shader = LinearGradient(
                0f,
                baseline + fm.ascent,
                0f,
                baseline + fm.descent,
                intArrayOf(
                    Color.parseColor("#FFFBEB"),
                    Color.parseColor("#FDE047"),
                    Color.parseColor("#D97706"),
                    Color.parseColor("#FEF08A")
                ),
                floatArrayOf(0f, 0.40f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawText(label, cx, baseline, facePaint)
        }
    }
}
