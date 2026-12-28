package com.example.khatmpdf

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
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

    companion object {
        private const val REQ_RESTORE_BACKUP = 201
    }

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
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        scroll.addView(root)

        // العناصر مباشرة على خلفية الشاشة دون بطاقة أو إطار
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // حجم الأيقونة يتناسب مع ارتفاع الشاشة حتى تظهر الواجهة كلها دون سحب
        val iconSize = dp((resources.configuration.screenHeightDp - 490).coerceIn(72, 180))
        card.addView(ImageView(this).apply {
            setImageResource(R.drawable.login_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(iconSize, iconSize).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        card.addView(TextView(this).apply {
            text = "حماية الصور والمستندات"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 41, 66))
            gravity = Gravity.CENTER
        }, matchWrap().apply { bottomMargin = dp(2) })

        val banner = TextView(this).apply {
            textSize = 15f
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

        val etUser = loginField("اسم المستخدم", R.drawable.ic_person)
        card.addView(etUser, matchWrap().apply { topMargin = dp(10); bottomMargin = dp(14) })

        val etPass = loginField("كلمة المرور", R.drawable.ic_lock).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        card.addView(etPass, matchWrap())

        val btnLogin = coloredButton("تسجيل الدخول", "#2F74F5", "#1953CD", "#1243A6").apply {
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
        card.addView(btnLogin, matchWrap().apply { topMargin = dp(16) })

        val btnChange = coloredButton("تغيير اسم المستخدم وكلمة المرور", "#2F74F5", "#1953CD", "#1243A6").apply {
            setOnClickListener { showChangeCredentialsDialog(prefs) }
        }
        card.addView(btnChange, matchWrap())

        val btnRestore = coloredButton("استعادة نسخة احتياطية", "#34A866", "#21784A", "#175A37").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_RESTORE_BACKUP)
            }
        }
        card.addView(btnRestore, matchWrap())

        root.addView(card, matchWrap())
        setContentView(scroll)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_RESTORE_BACKUP && resultCode == RESULT_OK) {
            data?.data?.let { handleRestoreFile(it) }
        }
    }

    private fun handleRestoreFile(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية")
            val text = String(bytes, Charsets.UTF_8).trim()

            if (text.startsWith("{")) {
                val count = AutoBackupManager.restoreFullBackupJson(this, text)
                Toast.makeText(this, "تمت استعادة النسخة بنجاح ($count مستلم) وتحديث بيانات الدخول", Toast.LENGTH_LONG).show()
                return
            }

            val passInput = EditText(this).apply {
                hint = "كلمة مرور النسخة الاحتياطية"
                centerText()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setSingleLine(true)
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(10), dp(20), dp(4))
                addView(passInput, matchWrap())
            }
            AlertDialog.Builder(this)
                .setTitle("فك تشفير النسخة الاحتياطية")
                .setView(box)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("استعادة") { _, _ ->
                    try {
                        val plain = RecipientBackupCrypto.decrypt(bytes, passInput.text.toString().toCharArray())
                        val count = AutoBackupManager.restoreFullBackupJson(this, String(plain, Charsets.UTF_8))
                        AutoBackupManager.rememberPassword(this, passInput.text.toString())
                        Toast.makeText(this, "تمت استعادة $count مستلماً بنجاح", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this, e.localizedMessage ?: "كلمة المرور غير صحيحة", Toast.LENGTH_LONG).show()
                    }
                }
                .create().showStyled()
        } catch (e: Exception) {
            Toast.makeText(this, e.localizedMessage ?: "ملف النسخة الاحتياطية غير صالح", Toast.LENGTH_LONG).show()
        }
    }

    private fun showChangeCredentialsDialog(prefs: android.content.SharedPreferences) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val oldPassEt = EditText(this).apply {
            hint = "كلمة المرور الحالية"
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val newUserEt = EditText(this).apply {
            hint = "اسم المستخدم الجديد"
            gravity = Gravity.CENTER
            setSingleLine(true)
        }
        val newPassEt = EditText(this).apply {
            hint = "كلمة المرور الجديدة"
            gravity = Gravity.CENTER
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
            .create().showStyled()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(10)
    }

    private fun fieldShape(stroke: Int) = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = dp(16).toFloat()
        setStroke(dp(2), stroke)
    }

    private fun loginField(hintText: String, iconRes: Int) = EditText(this).apply {
        hint = hintText
        centerText()
        setSingleLine(true)
        textSize = 17f
        minHeight = dp(52)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), fieldShape(Color.rgb(29, 78, 216)))
            addState(intArrayOf(), fieldShape(Color.rgb(100, 116, 139)))
        }
        // الأيقونة في بداية الحقل (يمين)، ومساحة مماثلة في نهايته ليبقى النص في الوسط
        val icon = getDrawable(iconRes)?.apply { setBounds(0, 0, dp(26), dp(26)) }
        val spacer = ColorDrawable(Color.TRANSPARENT).apply { setBounds(0, 0, dp(26), dp(26)) }
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setCompoundDrawablesRelative(icon, null, spacer, null)
    }

    /** زر متدرج بحافة سفلية داكنة. */
    private fun coloredButton(text: String, topColor: String, bottomColor: String, edgeColor: String) = Button(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        isAllCaps = false
        setTextColor(Color.WHITE)
        val edge = GradientDrawable().apply {
            setColor(Color.parseColor(edgeColor))
            cornerRadius = dp(18).toFloat()
        }
        val face = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topColor), Color.parseColor(bottomColor))
        ).apply { cornerRadius = dp(18).toFloat() }
        background = LayerDrawable(arrayOf(edge, face)).apply {
            setLayerInset(0, 0, 0, 0, 0)
            setLayerInset(1, dp(1), dp(1), dp(1), dp(4))
        }
        stateListAnimator = null
        elevation = dp(2).toFloat()
        minHeight = dp(52)
    }
}
