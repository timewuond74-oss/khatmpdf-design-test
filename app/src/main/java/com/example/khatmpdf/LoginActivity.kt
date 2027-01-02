package com.example.khatmpdf

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileInputStream

class LoginActivity : Activity() {

    private lateinit var licenseStore: LicenseStore
    private var biometricCancellationSignal: CancellationSignal? = null
    private var btnFingerprintView: LinearLayout? = null
    private var incomingShareUri: Uri? = null
    private var incomingShareMime: String? = null

    companion object {
        private const val REQ_RESTORE_BACKUP = 201
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        const val EXTRA_SHARED_URI = "extra_shared_uri"
        const val EXTRA_SHARED_MIME = "extra_shared_mime"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        extractIncomingShare(intent)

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
        if (!prefs.contains(KEY_BIOMETRIC_ENABLED)) {
            prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, true).apply()
        }

        buildLoginUI(prefs, status)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingShare(intent)
    }

    private fun extractIncomingShare(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (uri != null) {
                incomingShareUri = uri
                incomingShareMime = intent.type ?: contentResolver.getType(uri)
            }
        } else if (action == Intent.ACTION_VIEW) {
            val uri = intent.data
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (uri != null) {
                incomingShareUri = uri
                incomingShareMime = intent.type ?: contentResolver.getType(uri)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::licenseStore.isInitialized && !licenseStore.status().active) {
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        biometricCancellationSignal?.cancel()
        biometricCancellationSignal = null
    }

    private fun updateFingerprintButtonState(enabled: Boolean) {
        btnFingerprintView?.apply {
            alpha = if (enabled) 1.0f else 0.45f
            isEnabled = true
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

        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val iconSize = dp((resources.configuration.screenHeightDp - 490).coerceIn(72, 180))
        card.addView(ImageView(this).apply {
            setImageResource(R.drawable.login_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(iconSize, iconSize).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        card.addView(ThreeDRoyalTitleView(this, "حماية الصور والمستندات"), matchWrap().apply {
            height = dp(52)
            bottomMargin = dp(4)
        })

        if (incomingShareUri != null) {
            card.addView(TextView(this).apply {
                text = "سجّل الدخول للمتابعة مع الملف المُشارك"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(29, 78, 216))
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }, matchWrap())
        }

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

        val credentialsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }

        val fieldsColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val etUser = loginField("اسم المستخدم", R.drawable.ic_person)
        fieldsColumn.addView(etUser, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val etPass = loginField("كلمة المرور", R.drawable.ic_lock).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        fieldsColumn.addView(etPass, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        credentialsRow.addView(fieldsColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })

        val isBioEnabled = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
        val btnFingerprint = buildFingerprintButton().apply {
            setOnClickListener { startBiometricLogin(prefs) }
        }
        btnFingerprintView = btnFingerprint
        updateFingerprintButtonState(isBioEnabled)
        credentialsRow.addView(btnFingerprint, LinearLayout.LayoutParams(dp(56), dp(56)))

        card.addView(credentialsRow, matchWrap().apply { topMargin = dp(10); bottomMargin = dp(4) })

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
                    openMainScreen()
                } else {
                    Toast.makeText(this@LoginActivity, "اسم المستخدم أو كلمة المرور غير صحيحة", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(btnLogin, matchWrap().apply { topMargin = dp(12) })

        val btnChange = coloredButton("تغيير اسم المستخدم وكلمة المرور", "#2F74F5", "#1953CD", "#1243A6").apply {
            setOnClickListener { showChangeCredentialsDialog(prefs) }
        }
        card.addView(btnChange, matchWrap())

        val btnRestore = coloredButton("استعادة نسخة احتياطية", "#34A866", "#21784A", "#175A37").apply {
            setOnClickListener { openBackupFolder() }
        }
        card.addView(btnRestore, matchWrap())

        root.addView(card, matchWrap())
        setContentView(scroll)
    }

    private fun openMainScreen() {
        val nextIntent = Intent(this, MainActivity::class.java).apply {
            incomingShareUri?.let { uri ->
                putExtra(EXTRA_SHARED_URI, uri)
                putExtra(EXTRA_SHARED_MIME, incomingShareMime)
                clipData = ClipData.newRawUri("shared_file", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(nextIntent)
        finish()
    }

    private fun canUseBiometrics(): Boolean {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bm = getSystemService(BiometricManager::class.java) ?: return false
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
            } else {
                @Suppress("DEPRECATION")
                bm.canAuthenticate()
            }
            return res == BiometricManager.BIOMETRIC_SUCCESS
        }
        return true
    }

    private fun startBiometricLogin(prefs: android.content.SharedPreferences) {
        if (!licenseStore.status().active) {
            startActivity(Intent(this, LicenseActivity::class.java))
            finish()
            return
        }
        if (!prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)) {
            Toast.makeText(this, "الدخول بالبصمة معطّل حالياً. يمكنك تفعيله من زر تغيير اسم المستخدم وكلمة المرور", Toast.LENGTH_LONG).show()
            return
        }
        if (!canUseBiometrics()) {
            Toast.makeText(this, "البصمة غير مفعّلة أو لا توجد بصمة مسجلة في إعدادات الهاتف", Toast.LENGTH_LONG).show()
            return
        }
        try {
            biometricCancellationSignal?.cancel()
            val cancelSignal = CancellationSignal()
            biometricCancellationSignal = cancelSignal

            val builder = BiometricPrompt.Builder(this)
                .setTitle("تسجيل الدخول بالبصمة")
                .setSubtitle("حماية الصور والمستندات")
                .setDescription("ضع إصبعك على مستشعر البصمة للدخول السريع")
                .setNegativeButton("إلغاء", mainExecutor, DialogInterface.OnClickListener { _, _ ->
                    cancelSignal.cancel()
                })

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setConfirmationRequired(false)
            }

            builder.build().authenticate(
                cancelSignal,
                mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        super.onAuthenticationSucceeded(result)
                        openMainScreen()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        super.onAuthenticationError(errorCode, errString)
                        if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED &&
                            !errString.isNullOrBlank()
                        ) {
                            Toast.makeText(this@LoginActivity, errString, Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun onAuthenticationFailed() {
                        super.onAuthenticationFailed()
                        Toast.makeText(this@LoginActivity, "لم يتم التعرف على البصمة، حاول مرة أخرى", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        } catch (e: Exception) {
            Toast.makeText(this, e.localizedMessage ?: "تعذر تشغيل مستشعر البصمة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildFingerprintButton(): LinearLayout {
        val normalBg = createFingerprintCardDrawable(
            topColor = "#1E3A8A",
            bottomColor = "#0F2557",
            ringColor = "#60A5FA"
        )
        val pressedBg = createFingerprintCardDrawable(
            topColor = "#172E6E",
            bottomColor = "#0B1B40",
            ringColor = "#93C5FD"
        )
        val stateBg = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
            addState(intArrayOf(), normalBg)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = stateBg
            elevation = dp(3).toFloat()
            setPadding(dp(8), dp(8), dp(8), dp(8))

            addView(ImageView(this@LoginActivity).apply {
                setImageResource(R.drawable.ic_fingerprint)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
        }
    }

    private fun createFingerprintCardDrawable(
        topColor: String,
        bottomColor: String,
        ringColor: String
    ): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topColor), Color.parseColor(bottomColor))
        ).apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(2), Color.parseColor(ringColor))
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_RESTORE_BACKUP && resultCode == RESULT_OK) {
            data?.data?.let { handleRestoreFile(it) }
        }
    }

    /** يعرض محتويات مجلد النسخ الاحتياطي الخاص بالتطبيق مباشرة بدلاً من فتح مستعرض عام. */
    private fun openBackupFolder() {
        if (!AppStorageManager.hasStoragePermission(this)) {
            Toast.makeText(this, "امنح إذن الوصول إلى التخزين لفتح مجلد النسخ الاحتياطي، ثم اضغط الزر مرة أخرى", Toast.LENGTH_LONG).show()
            AppStorageManager.requestStoragePermissionIfNeeded(this)
            return
        }

        val folder = AppStorageManager.getSubfolder(AppStorageManager.BACKUP_SUBFOLDER)
        val backupFiles = folder.listFiles()
            ?.filter { it.isFile && (it.extension.equals("krb", true) || it.extension.equals("json", true)) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        if (backupFiles.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("مجلد النسخ الاحتياطي")
                .setMessage("المجلد التالي لا يحتوي على ملفات نسخ احتياطية:\n${folder.absolutePath}")
                .setPositiveButton("استعراض موقع آخر") { _, _ -> openBackupDocumentPicker() }
                .setNegativeButton("إغلاق", null)
                .create().showStyled()
            return
        }

        val labels = backupFiles.map { file ->
            val date = java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(file.lastModified()))
            "${file.name}\n$date  •  ${android.text.format.Formatter.formatShortFileSize(this, file.length())}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("اختر نسخة احتياطية")
            .setItems(labels) { _, which -> loadBackupFile(backupFiles[which]) }
            .setNeutralButton("استعراض موقع آخر") { _, _ -> openBackupDocumentPicker() }
            .setNegativeButton("إغلاق", null)
            .create().showStyled()
    }

    private fun openBackupDocumentPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_RESTORE_BACKUP)
    }

    private fun loadBackupFile(file: File) {
        loadBackupBytes {
            FileInputStream(file).use { it.readBytes() }
        }
    }

    private fun handleRestoreFile(uri: Uri) {
        loadBackupBytes {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية")
        }
    }

    /** القراءة والتحقق وفك التشفير والاستعادة تتم خارج خيط الواجهة لتجنب تجمد زر الاستعادة. */
    private fun loadBackupBytes(read: () -> ByteArray) {
        val progress = AlertDialog.Builder(this)
            .setTitle("جاري تجهيز النسخة")
            .setMessage("يرجى الانتظار...")
            .setCancelable(false)
            .create()
        progress.showStyled()

        Thread {
            try {
                val bytes = read()
                val text = String(bytes, Charsets.UTF_8).trim()
                if (text.startsWith("{")) {
                    val count = AutoBackupManager.restoreFullBackupJson(this, text)
                    runOnUiThread {
                        if (!isFinishing) {
                            progress.dismiss()
                            Toast.makeText(this, "تمت استعادة النسخة بنجاح ($count مستلم) وتحديث بيانات الدخول", Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    runOnUiThread {
                        if (!isFinishing) {
                            progress.dismiss()
                            showRestorePasswordDialog(bytes)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing) {
                        progress.dismiss()
                        Toast.makeText(this, e.localizedMessage ?: "تعذر فتح ملف النسخة الاحتياطية", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    private fun showRestorePasswordDialog(bytes: ByteArray) {
        val passInput = EditText(this).apply {
            hint = "كلمة مرور النسخة الاحتياطية"
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
            addView(passInput, matchWrap())
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("فك تشفير النسخة الاحتياطية")
            .setView(box)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("استعادة", null)
            .create()

        dialog.setOnShowListener {
            val restoreButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            restoreButton.setOnClickListener {
                val password = passInput.text.toString()
                if (password.isBlank()) {
                    passInput.error = "أدخل كلمة المرور"
                    return@setOnClickListener
                }
                restoreButton.isEnabled = false
                restoreButton.text = "جارٍ الاستعادة..."
                val progress = AlertDialog.Builder(this)
                    .setTitle("جاري استعادة النسخة")
                    .setMessage("يتم التحقق من كلمة المرور واستعادة البيانات. يرجى عدم إغلاق التطبيق.")
                    .setCancelable(false)
                    .create()
                progress.showStyled()

                Thread {
                    try {
                        val passwordChars = password.toCharArray()
                        val plain = try {
                            RecipientBackupCrypto.decrypt(bytes, passwordChars)
                        } finally {
                            passwordChars.fill('\u0000')
                        }
                        val count = AutoBackupManager.restoreFullBackupJson(this, String(plain, Charsets.UTF_8))
                        AutoBackupManager.rememberPassword(this, password)
                        plain.fill(0)
                        runOnUiThread {
                            if (!isFinishing) {
                                progress.dismiss()
                                dialog.dismiss()
                                Toast.makeText(this, "تمت استعادة $count مستلماً بنجاح", Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            if (!isFinishing) {
                                progress.dismiss()
                                restoreButton.isEnabled = true
                                restoreButton.text = "استعادة"
                                Toast.makeText(this, e.localizedMessage ?: "تعذرت استعادة النسخة الاحتياطية", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }.start()
            }
        }
        dialog.showStyled()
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
            hint = "اسم المستخدم الجديد (اتركه فارغاً للإبقاء)"
            gravity = Gravity.CENTER
            setSingleLine(true)
        }
        val newPassEt = EditText(this).apply {
            hint = "كلمة المرور الجديدة (اتركها فارغة للإبقاء)"
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }

        val bioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.rgb(241, 245, 249))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(203, 213, 225))
            }
        }
        val bioLabel = TextView(this).apply {
            text = "تفعيل تسجيل الدخول بالبصمة"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 41, 66))
        }
        val bioSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
        }
        bioRow.addView(bioLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bioRow.addView(bioSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        layout.addView(oldPassEt, matchWrap())
        layout.addView(newUserEt, matchWrap())
        layout.addView(newPassEt, matchWrap())
        layout.addView(bioRow, matchWrap().apply { topMargin = dp(4) })

        AlertDialog.Builder(this)
            .setTitle("إعدادات الدخول والبصمة")
            .setView(layout)
            .setPositiveButton("حفظ") { _, _ ->
                val currentPass = prefs.getString("password", "1234")
                val newUser = newUserEt.text.toString().trim()
                val newPass = newPassEt.text.toString().trim()
                if (oldPassEt.text.toString().trim() != currentPass) {
                    Toast.makeText(this, "كلمة المرور الحالية غير صحيحة", Toast.LENGTH_SHORT).show()
                } else {
                    val editor = prefs.edit()
                    if (newUser.isNotEmpty()) editor.putString("username", newUser)
                    if (newPass.isNotEmpty()) editor.putString("password", newPass)
                    val bioEnabled = bioSwitch.isChecked
                    editor.putBoolean(KEY_BIOMETRIC_ENABLED, bioEnabled)
                    editor.apply()
                    updateFingerprintButtonState(bioEnabled)
                    Toast.makeText(this, "تم حفظ التغييرات بنجاح", Toast.LENGTH_SHORT).show()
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
        textSize = 16f
        minHeight = dp(52)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), fieldShape(Color.rgb(29, 78, 216)))
            addState(intArrayOf(), fieldShape(Color.rgb(100, 116, 139)))
        }
        val icon = getDrawable(iconRes)?.apply { setBounds(0, 0, dp(22), dp(22)) }
        val spacer = ColorDrawable(Color.TRANSPARENT).apply { setBounds(0, 0, dp(10), dp(22)) }
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setCompoundDrawablesRelative(icon, null, spacer, null)
    }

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
