package com.example.khatmpdf

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class LoginActivity : Activity() {

    private lateinit var licenseStore: LicenseStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        licenseStore = LicenseStore(this)
        val status = licenseStore.status()
        if (!status.active) {
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
            return
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 901)
        }

        val prefs = getSharedPreferences("KhatmAuthPrefs", Context.MODE_PRIVATE)
        if (!prefs.contains("username")) {
            prefs.edit().putString("username", "admin").putString("password", "1234").apply()
        }

        buildLoginUI(prefs, status)
    }

    override fun onResume() {
        super.onResume()
        if (::licenseStore.isInitialized && !licenseStore.status().active) {
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
        }
    }

    private fun buildLoginUI(prefs: android.content.SharedPreferences, status: LicenseStore.Status) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        scroll.addView(root)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(220, 228, 239))
            }
            elevation = dp(4).toFloat()
        }

        card.addView(ImageView(this).apply {
            setImageResource(R.drawable.home_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(120), dp(120)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(12)
        })

        card.addView(TextView(this).apply {
            text = "تسجيل الدخول"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 27, 53))
            gravity = Gravity.CENTER
        }, matchWrap())

        val banner = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            if (!status.licensed) {
                setTextColor(Color.rgb(20, 125, 80))
                text = "الفترة التجريبية المجانية — متبقي ${status.daysRemaining} يوماً"
            } else if (status.daysRemaining <= 15) {
                setTextColor(Color.parseColor("#B31807"))
                text = "تنبيه: ستنتهي فترة الاستخدام المدفوعة خلال ${status.daysRemaining} يوماً"
            } else {
                visibility = View.GONE
            }
        }
        card.addView(banner, matchWrap())

        val etUser = EditText(this).apply {
            hint = "اسم المستخدم"
            setSingleLine(true)
            textSize = 16f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = inputBg()
        }
        card.addView(etUser, matchWrap().apply { topMargin = dp(10) })

        val etPass = EditText(this).apply {
            hint = "كلمة المرور"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            textSize = 16f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = inputBg()
        }
        card.addView(etPass, matchWrap())

        val btnLogin = primaryButton("دخول إلى النظام").apply {
            setOnClickListener {
                if (!licenseStore.status().active) {
                    startActivity(Intent(this@LoginActivity, LicenseActivity::class.java))
                    finish()
                    return@setOnClickListener
                }
                val savedUser = prefs.getString("username", "admin")
                val savedPass = prefs.getString("password", "1234")
                if (etUser.text.toString().trim() == savedUser && etPass.text.toString().trim() == savedPass) {
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                    finish()
                } else {
                    Toast.makeText(this@LoginActivity, "اسم المستخدم أو كلمة المرور غير صحيحة", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(btnLogin, matchWrap().apply { topMargin = dp(10) })

        val btnChange = secondaryButton("تغيير اسم المستخدم وكلمة المرور").apply {
            setOnClickListener { showChangeCredentialsDialog(prefs) }
        }
        card.addView(btnChange, matchWrap())

        val btnLicense = secondaryButton("إدارة الترخيص / إدخال رمز تفعيل").apply {
            setOnClickListener {
                startActivity(Intent(this@LoginActivity, LicenseActivity::class.java))
                finish()
            }
        }
        card.addView(btnLicense, matchWrap())

        root.addView(card, matchWrap())
        setContentView(scroll)
    }

    private fun showChangeCredentialsDialog(prefs: android.content.SharedPreferences) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val oldPassEt = EditText(this).apply {
            hint = "كلمة المرور الحالية"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val newUserEt = EditText(this).apply {
            hint = "اسم المستخدم الجديد"
            setSingleLine(true)
        }
        val newPassEt = EditText(this).apply {
            hint = "كلمة المرور الجديدة"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        layout.addView(oldPassEt, matchWrap())
        layout.addView(newUserEt, matchWrap())
        layout.addView(newPassEt, matchWrap())

        AlertDialog.Builder(this)
            .setTitle("تغيير بيانات الدخول")
            .setView(layout)
            .setPositiveButton("حفظ") { _, _ ->
                val currentPass = prefs.getString("password", "1234")
                val newUser = newUserEt.text.toString().trim()
                val newPass = newPassEt.text.toString().trim()
                if (oldPassEt.text.toString().trim() != currentPass) {
                    Toast.makeText(this, "كلمة المرور الحالية غير صحيحة", Toast.LENGTH_SHORT).show()
                } else if (newUser.isEmpty() || newPass.isEmpty()) {
                    Toast.makeText(this, "يرجى ملء جميع الحقول", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putString("username", newUser).putString("password", newPass).apply()
                    Toast.makeText(this, "تم تحديث بيانات الدخول بنجاح", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(10)
    }

    private fun inputBg() = GradientDrawable().apply {
        setColor(Color.rgb(248, 250, 252))
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), Color.rgb(203, 213, 225))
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
