package com.example.khatmpdf

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class LicenseActivity : Activity() {

    private lateinit var licenseStore: LicenseStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        licenseStore = LicenseStore(this)
        buildLicenseUI()
    }

    private fun buildLicenseUI() {
        val state = licenseStore.status()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(28), dp(22), dp(24))
        }
        scroll.addView(root)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(22))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(220, 228, 239))
            }
            elevation = dp(4).toFloat()
        }

        card.addView(TextView(this).apply {
            text = "تفعيل وتجديد الترخيص"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 27, 53))
            gravity = Gravity.CENTER
        }, matchWrap())

        val statusText = state.message +
            (if (state.daysRemaining > 0) "\nالمدة المتبقية: ${state.daysRemaining} يوماً" else "") +
            (if (state.expiresAt > 0L) "\nتاريخ الانتهاء: " + DateFormat.format("yyyy-MM-dd", state.expiresAt) else "")

        card.addView(TextView(this).apply {
            text = statusText
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (state.active) Color.rgb(20, 125, 80) else Color.rgb(170, 65, 45))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setBackgroundColor(Color.rgb(248, 250, 252))
        }, matchWrap())

        card.addView(TextView(this).apply {
            text = "معرّف هذا الجهاز (أرسله للحصول على رمز التفعيل):"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(55, 67, 88))
        }, matchWrap())

        card.addView(TextView(this).apply {
            text = state.deviceId
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(25, 45, 80))
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setBackgroundColor(Color.rgb(241, 245, 249))
        }, matchWrap())

        card.addView(secondaryButton("نسخ معرّف الجهاز").apply {
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("KhatmPDF Device ID", state.deviceId))
                Toast.makeText(this@LicenseActivity, "تم نسخ معرّف الجهاز بنجاح", Toast.LENGTH_SHORT).show()
            }
        }, matchWrap())

        card.addView(TextView(this).apply {
            text = "رمز التفعيل أو التجديد:"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(55, 67, 88))
        }, matchWrap().apply { topMargin = dp(8) })

        val tokenInput = EditText(this).apply {
            hint = "الصق رمز الترخيص هنا..."
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(248, 250, 252))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(203, 213, 225))
            }
        }
        card.addView(tokenInput, matchWrap())

        card.addView(primaryButton("تفعيل الترخيص").apply {
            setOnClickListener {
                val token = tokenInput.text.toString().trim()
                if (token.isBlank()) {
                    tokenInput.error = "يرجى لصق رمز الترخيص أولاً"
                } else if (licenseStore.activate(token)) {
                    Toast.makeText(this@LicenseActivity, "تم تفعيل الترخيص بنجاح!", Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@LicenseActivity, LoginActivity::class.java))
                    finish()
                } else {
                    Toast.makeText(this@LicenseActivity, "الرمز غير صالح أو مخصص لجهاز آخر أو انتهت صلاحيته", Toast.LENGTH_LONG).show()
                }
            }
        }, matchWrap())

        if (state.active) {
            card.addView(secondaryButton("متابعة إلى تسجيل الدخول").apply {
                setOnClickListener {
                    startActivity(Intent(this@LicenseActivity, LoginActivity::class.java))
                    finish()
                }
            }, matchWrap())
        }

        root.addView(card, matchWrap())
        setContentView(scroll)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(10)
    }

    private fun primaryButton(text: String) = Button(this).apply {
        this.text = text
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(76, 142, 255), Color.rgb(25, 83, 205))
        ).apply {
            cornerRadius = dp(14).toFloat()
        }
        minHeight = dp(48)
    }

    private fun secondaryButton(text: String) = Button(this).apply {
        this.text = text
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        isAllCaps = false
        setTextColor(Color.rgb(27, 42, 72))
        background = GradientDrawable().apply {
            setColor(Color.rgb(241, 245, 249))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.rgb(203, 213, 225))
        }
        minHeight = dp(44)
    }
}
