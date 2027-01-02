package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val previewExecutor = Executors.newSingleThreadExecutor()

    private val previewRequest = AtomicInteger(0)
    private var inputUri: Uri? = null
    private var outputUri: Uri? = null
    private val selectedImageUris = mutableListOf<Uri>()
    private var protectedImageUri: Uri? = null
    private var selectedImageName = "image.jpg"
    private lateinit var imagePreviewImage: ImageView
    private lateinit var imagePreviewHint: TextView
    private val imagePreviewRequest = AtomicInteger(0)
    private lateinit var watermarkText: EditText
    private lateinit var previewImage: ImageView
    private lateinit var previewHint: TextView
    private lateinit var selectedNameLabel: TextView
    private lateinit var selectedImageNameLabel: TextView
    private lateinit var generateButton: Button
    private var selectedName = "document.pdf"
    private lateinit var imageProtectButton: Button
    private var imageScreenActive = false
    private var currentScreen = "home"
    private var activeProtectionRecipient: ForensicRecipientRegistry.Recipient? = null
    private lateinit var licenseStore: LicenseStore
    private var pendingRecipientBackup: ByteArray? = null
    private val forensicBitmapEngine = ForensicBitmapProductionEngine()
    private var pendingScreenshotScan = false
    private var activeScanToken: ForensicCancellationToken? = null
    private var processingDialog: ForensicProgressDialog? = null

    companion object {
        private const val PICK_PDF = 101
        private const val PICK_IMAGES = 102
        private const val SHARE_OR_SAVE = 103
        private const val SHARE_OR_SAVE_IMAGE = 104
        private const val EXPORT_RECIPIENT_BACKUP = 108
        private const val IMPORT_RECIPIENT_BACKUP = 109
        private const val PICK_SCAN_IMAGE = 110
        private const val PICK_SCAN_PDF = 111
        private const val PICK_SCAN_ANY = 112
        private const val STATE_SCREEN = "state_screen"
        private const val STATE_PENDING_BACKUP = "state_pending_backup"
        private const val STATE_INPUT_URI = "state_input_uri"
        private const val STATE_OUTPUT_URI = "state_output_uri"
        private const val STATE_PROTECTED_IMAGE_URI = "state_protected_image_uri"
        private const val STATE_SELECTED_IMAGE_URIS = "state_selected_image_uris"
        private const val STATE_SELECTED_NAME = "state_selected_name"
        private const val STATE_SELECTED_IMAGE_NAME = "state_selected_image_name"
        private const val STATE_RECIPIENT_TEXT = "state_recipient_text"
        private const val STATE_PENDING_SCREENSHOT_SCAN = "state_pending_screenshot_scan"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        licenseStore = LicenseStore(this)
        pendingRecipientBackup = savedInstanceState?.getByteArray(STATE_PENDING_BACKUP)
        if (licenseStore.status().active) {
            if (savedInstanceState == null) {
                showHome()
                handleIncomingSharedFile(intent)
            } else {
                restoreScreenState(savedInstanceState)
            }
        } else {
            redirectToLicenseScreen()
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 901)
        }
        AppStorageManager.requestStoragePermissionIfNeeded(this)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::licenseStore.isInitialized && licenseStore.status().active) {
            handleIncomingSharedFile(intent)
        }
    }

    private fun handleIncomingSharedFile(intent: Intent?) {
        if (intent == null) return
        @Suppress("DEPRECATION")
        val sharedUri = intent.getParcelableExtra<Uri>(LoginActivity.EXTRA_SHARED_URI)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return
        val passedMime = intent.getStringExtra(LoginActivity.EXTRA_SHARED_MIME)
        intent.removeExtra(LoginActivity.EXTRA_SHARED_URI)
        intent.removeExtra(LoginActivity.EXTRA_SHARED_MIME)

        val mime = (passedMime ?: contentResolver.getType(sharedUri)).orEmpty().lowercase()
        val displayName = queryDisplayName(sharedUri) ?: "ملف مشارك"
        val lowerName = displayName.lowercase()
        val isPdf = mime == "application/pdf" || lowerName.endsWith(".pdf")
        val isImage = mime.startsWith("image/") ||
            lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".png") || lowerName.endsWith(".webp")

        if (!isPdf && !isImage) {
            toast("يرجى مشاركة صورة أو ملف PDF صالح")
            return
        }

        showSharedRoutingDialog(sharedUri, displayName, isPdf)
    }

    private fun showSharedRoutingDialog(uri: Uri, displayName: String, isPdf: Boolean) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(10), dp(20), dp(8))
        }

        layout.addView(TextView(this).apply {
            text = "الملف: $displayName"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(27, 42, 72))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }, matchWrap())

        lateinit var dialog: AlertDialog

        if (isPdf) {
            layout.addView(primaryButton("حماية ملف").apply {
                setOnClickListener {
                    dialog.dismiss()
                    buildPdfScreen()
                    inputUri = uri
                    selectedName = displayName
                    selectedNameLabel.text = "اسم الملف: $selectedName"
                    previewHint.text = "جارٍ إنشاء المعاينة..."
                    refreshPreview()
                }
            }, matchWrap())
        } else {
            layout.addView(primaryButton("حماية صورة").apply {
                setOnClickListener {
                    dialog.dismiss()
                    buildImagesScreen()
                    selectedImageUris.clear()
                    selectedImageUris.add(uri)
                    selectedImageName = displayName
                    selectedImageNameLabel.text = "اسم الصورة: $selectedImageName"
                    refreshImagePreview()
                }
            }, matchWrap())
        }

        layout.addView(coloredSecondaryButton("فحص صورة/ملف محمي", "#0099CC", "#0077A3", "#005C80", Color.WHITE).apply {
            setOnClickListener {
                dialog.dismiss()
                if (isPdf) {
                    processForensicPdfScan(uri)
                } else {
                    processForensicImageScan(uri, screenshotMode = false, fallbackToScreenshot = true)
                }
            }
        }, matchWrap())

        if (!isPdf) {
            layout.addView(coloredSecondaryButton("اختيار صورة اللقطة المقصوصة", "#00BFFF", "#009ACD", "#007FA8", Color.WHITE).apply {
                setOnClickListener {
                    dialog.dismiss()
                    currentScreen = "cropped_comparison"
                    CroppedComparisonManager.showScreen(this@MainActivity, reset = true, initialShotUri = uri) {
                        showHome()
                    }
                }
            }, matchWrap())
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("اختر الإجراء المطلوب للملف")
            .setView(layout)
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.showStyled()
    }

    private fun isActivityAlive(): Boolean = !isFinishing && !isDestroyed

    private fun redirectToLicenseScreen() {
        startActivity(Intent(this, LicenseActivity::class.java))
        finish()
    }

    private fun restoreScreenState(state: Bundle) {
        pendingScreenshotScan = state.getBoolean(STATE_PENDING_SCREENSHOT_SCAN, false)
        inputUri = state.getParcelable(STATE_INPUT_URI)
        outputUri = state.getParcelable(STATE_OUTPUT_URI)
        protectedImageUri = state.getParcelable(STATE_PROTECTED_IMAGE_URI)
        selectedName = state.getString(STATE_SELECTED_NAME) ?: "document.pdf"
        selectedImageName = state.getString(STATE_SELECTED_IMAGE_NAME) ?: "image.jpg"
        selectedImageUris.clear()
        state.getParcelableArrayList<Uri>(STATE_SELECTED_IMAGE_URIS)?.let { selectedImageUris.addAll(it) }

        when (state.getString(STATE_SCREEN)) {
            "pdf" -> {
                buildPdfScreen()
                watermarkText.setText(state.getString(STATE_RECIPIENT_TEXT).orEmpty())
                selectedNameLabel.text = if (inputUri == null) "اسم الملف: لم يتم اختيار ملف" else "اسم الملف: $selectedName"
                if (inputUri != null) refreshPreview()
            }
            "images" -> {
                buildImagesScreen()
                watermarkText.setText(state.getString(STATE_RECIPIENT_TEXT).orEmpty())
                selectedImageNameLabel.text = if (selectedImageUris.isEmpty()) "اسم الصورة: لم يتم اختيار صورة" else "اسم الصورة: $selectedImageName"
                if (selectedImageUris.isNotEmpty()) refreshImagePreview()
            }
            "recipients" -> showRecipientRegistryScreen()
            "cropped_comparison" -> {
                currentScreen = "cropped_comparison"
                CroppedComparisonManager.showScreen(this, reset = false) { showHome() }
            }
            else -> showHome()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SCREEN, currentScreen)
        outState.putBoolean(STATE_PENDING_SCREENSHOT_SCAN, pendingScreenshotScan)
        outState.putParcelable(STATE_INPUT_URI, inputUri)
        outState.putParcelable(STATE_OUTPUT_URI, outputUri)
        outState.putParcelable(STATE_PROTECTED_IMAGE_URI, protectedImageUri)
        outState.putParcelableArrayList(STATE_SELECTED_IMAGE_URIS, ArrayList(selectedImageUris))
        outState.putString(STATE_SELECTED_NAME, selectedName)
        outState.putString(STATE_SELECTED_IMAGE_NAME, selectedImageName)
        if (::watermarkText.isInitialized) outState.putString(STATE_RECIPIENT_TEXT, watermarkText.text?.toString().orEmpty())
        pendingRecipientBackup?.takeIf { it.size <= 200_000 }?.let { outState.putByteArray(STATE_PENDING_BACKUP, it) }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (::licenseStore.isInitialized && !licenseStore.status().active) {
            redirectToLicenseScreen()
        }
        AppStorageManager.ensureAppDirectories(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AppStorageManager.STORAGE_PERM_CODE) {
            AppStorageManager.ensureAppDirectories(this)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            AutoBackupManager.performAutoBackupOnExit(this)
        }
    }

    private fun ensureLicense(): Boolean {
        if (licenseStore.status().active) return true
        redirectToLicenseScreen()
        return false
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildPdfScreen() {
        if (!ensureLicense()) return
        currentScreen = "pdf"
        imageScreenActive = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(245, 247, 251))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply { isFillViewport = true; isSmoothScrollingEnabled = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(42), dp(16), dp(22)) }
        scroll.addView(content)

        val pick = primaryButton("اختيار ملف PDF")
        content.addView(pick, matchWrap().apply { topMargin = dp(8) })
        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/pdf"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_PDF)
        }
        previewImage = ImageView(this).apply {
            setBackgroundColor(Color.WHITE); scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true; minimumHeight = dp(230)
        }
        content.addView(previewImage, LinearLayout.LayoutParams(-1, dp(288)).apply { bottomMargin = dp(4) })
        selectedNameLabel = valueLabel("اسم الملف: لم يتم اختيار ملف").apply { setTextColor(Color.rgb(27, 42, 72)); typeface = Typeface.DEFAULT_BOLD; maxLines = 2 }
        content.addView(selectedNameLabel)
        previewHint = valueLabel("").apply { maxLines = 2; gravity = Gravity.CENTER_VERTICAL }
        content.addView(previewHint, matchWrap())

        content.addView(sectionTitle("اسم المستلم").apply { setPadding(dp(2), dp(2), dp(2), dp(2)) })
        watermarkText = EditText(this).apply {
            textSize = 17f; setSingleLine(false); minLines = 1; maxLines = 2; hint = "اكتب اسم المستلم المسجل"; setPadding(dp(14), dp(10), dp(14), dp(10)); setBackgroundColor(Color.WHITE)
            centerText()
        }
        content.addView(watermarkText, matchWrap())
        generateButton = primaryButton("إنشاء ومشاركة PDF")
        content.addView(generateButton, matchWrap())
        generateButton.setOnClickListener { prepareOutput() }

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun showHome() {
        currentScreen = "home"
        imageScreenActive = false
        CroppedComparisonManager.clearUiReferences()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(241, 245, 251))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
            setBackgroundColor(Color.rgb(241, 245, 251))
        }
        scroll.addView(root, ViewGroup.LayoutParams(-1, -1))

        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.home_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(22).toFloat() }
            clipToOutline = true
            elevation = dp(3).toFloat()
        }, LinearLayout.LayoutParams(dp(205), dp(205)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(18)
        })

        root.addView(TextView(this).apply {
            text = "مركز الحماية والفحص"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(23, 43, 76))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }, matchWrap())

        root.addView(homeActionCard(
            "الحماية", "حماية الملفات والصور", R.drawable.ic_home_protect, Color.rgb(190, 132, 28)
        ) { showProtectionOptions() }, matchWrap())
        root.addView(homeActionCard(
            "الفحص والاستخراج", "فحص ملف محمي أو استخراج العلامة بالمقارنة", R.drawable.ic_home_scan, Color.rgb(0, 145, 195)
        ) { showInspectionOptions() }, matchWrap())
        root.addView(homeActionCard(
            "إدارة سجل المستلمين", "إضافة المستلمين وتعديل بياناتهم", R.drawable.ic_home_recipients, Color.rgb(38, 151, 103)
        ) { if (ensureLicense()) showRecipientRegistryScreen() }, matchWrap())
        root.addView(homeActionCard(
            "الماسح الضوئي", "مسح المستندات ضوئياً", R.drawable.ic_home_scanner, Color.rgb(91, 105, 190)
        ) { if (ensureLicense()) startActivity(Intent(this@MainActivity, ScannerActivity::class.java)) }, matchWrap())
        root.addView(homeActionCard(
            "حول التطبيق", "معلومات التطبيق ودليل الاستخدام", R.drawable.ic_home_about, Color.rgb(76, 91, 117)
        ) { AppHelpDialog.show(this@MainActivity) }, matchWrap())

        setContentView(scroll)
    }

    private fun homeActionCard(
        title: String,
        subtitle: String,
        iconRes: Int,
        accent: Int,
        action: () -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.WHITE, Color.rgb(246, 249, 253))).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(216, 225, 238))
            }
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val iconHolder = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(accent, adjustColor(accent, 0.72f))).apply {
                cornerRadius = dp(15).toFloat()
            }
        }
        iconHolder.addView(ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(31), dp(31)))
        card.addView(iconHolder, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(13) })

        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        labels.addView(TextView(this).apply {
            text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(27, 42, 72)); gravity = Gravity.START
        }, matchWrap())
        labels.addView(TextView(this).apply {
            text = subtitle; textSize = 11.5f; maxLines = 2
            setTextColor(Color.rgb(104, 117, 139)); gravity = Gravity.START
            setPadding(0, dp(3), 0, 0)
        }, matchWrap())
        card.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(TextView(this).apply {
            text = "‹"; textSize = 27f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(25), dp(44)))
        return card
    }

    private fun adjustColor(color: Int, factor: Float): Int = Color.rgb(
        (Color.red(color) * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor).toInt().coerceIn(0, 255)
    )

    private fun showProtectionOptions() {
        if (!ensureLicense()) return
        lateinit var dialog: AlertDialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        content.addView(homeActionCard("حماية الملفات", "اختيار ملف PDF وإنشاء نسخة محمية", R.drawable.ic_home_protect, Color.rgb(190, 132, 28)) {
            dialog.dismiss(); buildPdfScreen()
        }, matchWrap())
        content.addView(homeActionCard("حماية الصور", "اختيار صورة وزرع المعرف الجنائي", R.drawable.ic_home_photo, Color.rgb(0, 145, 195)) {
            dialog.dismiss(); buildImagesScreen()
        }, matchWrap())
        dialog = AlertDialog.Builder(this).setTitle("خيارات الحماية").setView(content)
            .setNegativeButton("إغلاق", null).create()
        dialog.showStyled()
    }

    private fun showInspectionOptions() {
        if (!ensureLicense()) return
        lateinit var dialog: AlertDialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        content.addView(homeActionCard("فحص ملف محمي", "التحقق من صورة أو ملف PDF واستخراج بيانات العلامة", R.drawable.ic_home_scan, Color.rgb(0, 145, 195)) {
            dialog.dismiss(); startUnifiedForensicScan()
        }, matchWrap())
        content.addView(homeActionCard("استخراج العلامة بالمقارنة", "مطابقة لقطة شاشة مقصوصة مع الصورة أو الملف الأصلي", R.drawable.ic_home_compare, Color.rgb(25, 165, 190)) {
            dialog.dismiss()
            currentScreen = "cropped_comparison"
            CroppedComparisonManager.showScreen(this@MainActivity) { showHome() }
        }, matchWrap())
        dialog = AlertDialog.Builder(this).setTitle("خيارات الفحص والاستخراج").setView(content)
            .setNegativeButton("إغلاق", null).create()
        dialog.showStyled()
    }

    private fun exportRecipientBackup() {
        val password = EditText(this).apply { hint = "كلمة مرور النسخة (8 أحرف على الأقل)"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        val confirmation = EditText(this).apply { hint = "تأكيد كلمة المرور"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)); addView(password, matchWrap()); addView(confirmation, matchWrap()) }
        val dialog = AlertDialog.Builder(this).setTitle("إنشاء نسخة احتياطية مشفرة").setMessage("ستُحفظ أسماء المستلمين ومعرفاتهم وأرقام هواتفهم داخل ملف مشفر. تُستخدم كلمة المرور نفسها للنسخ التلقائي.").setView(fields).setNegativeButton("إلغاء", null).setPositiveButton("متابعة", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.length < 8) { password.error = "استخدم 8 أحرف على الأقل"; return@setOnClickListener }
                if (pass != confirmation.text.toString()) { confirmation.error = "كلمتا المرور غير متطابقتين"; return@setOnClickListener }
                try {
                    val json = ForensicRecipientRegistry(this).exportBackupJson()
                    pendingRecipientBackup = RecipientBackupCrypto.encrypt(json.toByteArray(Charsets.UTF_8), pass.toCharArray())
                    dialog.dismiss()
                    AutoBackupManager.rememberPassword(this, pass)
                    AppStorageManager.requestStoragePermissionIfNeeded(this)
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, "recipient_registry_backup.krb") }
                    startActivityForResult(intent, EXPORT_RECIPIENT_BACKUP)
                } catch (error: Exception) { password.error = error.localizedMessage ?: "تعذر إنشاء النسخة" }
            }
        }
        dialog.showStyled()
    }

    private fun importRecipientBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        startActivityForResult(intent, IMPORT_RECIPIENT_BACKUP)
    }

    private fun promptRecipientBackupPassword(uri: Uri) {
        val password = EditText(this).apply { hint = "كلمة مرور النسخة الاحتياطية"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)); addView(password, matchWrap()) }
        val dialog = AlertDialog.Builder(this).setTitle("استعادة سجل المستلمين").setMessage("أدخل كلمة المرور لفك تشفير النسخة المختارة.").setView(body).setNegativeButton("إلغاء", null).setPositiveButton("استعادة", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.isBlank()) { password.error = "أدخل كلمة المرور"; return@setOnClickListener }
                dialog.dismiss()
                executor.execute {
                    try {
                        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية")
                        val plain = RecipientBackupCrypto.decrypt(bytes, pass.toCharArray())
                        val count = AutoBackupManager.restoreFullBackupJson(this, String(plain, Charsets.UTF_8))
                        AutoBackupManager.rememberPassword(this, pass)
                        postToUi { showRecipientRegistryScreen(); toast("تمت استعادة $count مستلماً مع الحفاظ على المعرفات") }
                    } catch (error: Exception) {
                        postToUi { AlertDialog.Builder(this).setTitle("تعذرت الاستعادة").setMessage(error.localizedMessage ?: "ملف النسخة غير صالح").setPositiveButton("حسناً", null).create().showStyled() }
                    }
                }
            }
        }
        dialog.showStyled()
    }

    private fun showRecipientRegistryScreen(editing: ForensicRecipientRegistry.Recipient? = null) {
        currentScreen = "recipients"; imageScreenActive = false
        val store = ForensicRecipientRegistry(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setBackgroundColor(Color.rgb(245, 247, 251)) }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(24)) }
        scroll.addView(content)
        val backupActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        backupActions.addView(coloredSecondaryButton("نسخ احتياطي مشفر", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply { setOnClickListener { exportRecipientBackup() } }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        backupActions.addView(coloredSecondaryButton("استعادة نسخة", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply { setOnClickListener { importRecipientBackup() } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        content.addView(backupActions, matchWrap())
        content.addView(TextView(this).apply {
            val enabled = AutoBackupManager.isEnabled(this@MainActivity)
            text = if (enabled) "النسخ التلقائي المشفر: مفعّل"
            else "النسخ التلقائي غير مفعّل: أنشئ نسخة مشفرة مرة واحدة لتفعيله"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(if (enabled) Color.rgb(20, 125, 80) else Color.rgb(196, 120, 0))
        }, matchWrap())
        content.addView(TextView(this).apply { text = "عدد المستلمين: ${store.count()}"; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(20, 90, 70)); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(10)) }, matchWrap())
        val nameInput = EditText(this).apply { hint = "اسم المستلم"; setSingleLine(true); setText(editing?.name.orEmpty()); textSize = 15f; setPadding(dp(10), dp(11), dp(10), dp(11)); background = roundedInputBackground(); centerText() }
        val phoneInput = EditText(this).apply { hint = "رقم الهاتف"; inputType = android.text.InputType.TYPE_CLASS_PHONE; setSingleLine(true); setText(editing?.phone.orEmpty()); textSize = 15f; setPadding(dp(10), dp(11), dp(10), dp(11)); background = roundedInputBackground(); centerText() }
        val fields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fields.addView(nameInput, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(6) }); fields.addView(phoneInput, LinearLayout.LayoutParams(0, dp(52), 1f))
        content.addView(fields, matchWrap())
        val formActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        formActions.addView(primaryButton("حفظ").apply {
            setOnClickListener {
                val name = nameInput.text.toString().trim().replace(Regex("\\s+"), " ")
                val phone = phoneInput.text.toString().trim().takeIf { it.isNotEmpty() }
                if (name.isBlank()) { nameInput.error = "أدخل اسم المستلم"; return@setOnClickListener }
                try {
                    val saved = if (editing == null) store.addRecipient(name) else store.renameRecipient(editing.id, name)
                    val withPhone = store.updateRecipientPhone(saved.id, phone)
                    showRecipientRegistryScreen()
                    toast(if (editing == null) "تم إنشاء المعرف: ${withPhone.id}" else "تم تعديل البيانات مع الاحتفاظ بالمعرف")
                } catch (error: Exception) { nameInput.error = error.localizedMessage ?: "تعذر حفظ بيانات المستلم" }
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        formActions.addView(coloredSecondaryButton("إلغاء", "#EF5350", "#C62828", "#A51F1F", Color.WHITE).apply { setOnClickListener { showRecipientRegistryScreen() } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        content.addView(formActions, matchWrap())
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listToggle = coloredSecondaryButton("إظهار قائمة المستلمين", "#00BFFF", "#009ACD", "#007FA8", Color.WHITE)
        content.addView(listToggle, matchWrap())
        list.visibility = View.GONE
        listToggle.setOnClickListener {
            val showing = list.visibility != View.VISIBLE
            list.visibility = if (showing) View.VISIBLE else View.GONE
            listToggle.text = if (showing) "إخفاء قائمة المستلمين" else "إظهار قائمة المستلمين"
        }
        val recipients = store.allRecipients()
        if (recipients.isEmpty()) {
            list.addView(valueLabel("لا يوجد مستلمون حتى الآن. أضف مستلماً لإنشاء معرفه الثابت."))
        } else recipients.forEach { recipient ->
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(5), dp(8), dp(5))
                background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.rgb(220, 228, 239)) }
                elevation = dp(2).toFloat()
            }
            card.addView(TextView(this@MainActivity).apply { text = recipient.name; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(27, 42, 72)) })
            card.addView(TextView(this@MainActivity).apply { text = "المعرف: ${recipient.id}"; textSize = 14f; typeface = Typeface.MONOSPACE; setTextColor(Color.rgb(20, 90, 70)); setPadding(0, dp(3), 0, dp(3)); setTextIsSelectable(true) })
            card.addView(TextView(this@MainActivity).apply { text = "الهاتف: ${recipient.phone?.takeIf { it.isNotBlank() } ?: "غير مسجل"}"; textSize = 12f; setTextColor(Color.rgb(70, 82, 102)); setPadding(0, 0, 0, dp(3)) })
            val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(secondaryButton("تعديل").apply { setOnClickListener { showRecipientRegistryScreen(recipient) } }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
            actions.addView(secondaryButton("حذف").apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("حذف المستلم").setMessage("سيُحذف ربط الاسم بالمعرف، ولن يُعاد استخدام هذا المعرف لاحقاً. هل تريد المتابعة؟").setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                        try { store.deleteRecipient(recipient.id); showRecipientRegistryScreen(); toast("تم حذف المستلم وحجز معرفه نهائياً") } catch (error: Exception) { toast(error.localizedMessage ?: "تعذر حذف المستلم") }
                    }.create().showStyled()
                }
            }, LinearLayout.LayoutParams(0, dp(40), 1f))
            card.addView(actions, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
            list.addView(card, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        content.addView(list, matchWrap())
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun buildImagesScreen() {
        if (!ensureLicense()) return
        currentScreen = "images"; imageScreenActive = true
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(245, 247, 251)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply { isFillViewport = true; isSmoothScrollingEnabled = false; isVerticalScrollBarEnabled = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(32), dp(16), dp(22)); descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS }
        scroll.addView(content, ViewGroup.LayoutParams(-1, -1))
        val pick = primaryButton("اختيار صورة")
        content.addView(pick, matchWrap().apply { topMargin = dp(8) })
        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
            startActivityForResult(intent, PICK_IMAGES)
        }
        imagePreviewImage = ImageView(this).apply { setBackgroundColor(Color.WHITE); scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true; minimumHeight = dp(220) }
        content.addView(imagePreviewImage, LinearLayout.LayoutParams(-1, dp(288)).apply { bottomMargin = dp(4) })
        selectedImageNameLabel = valueLabel("اسم الصورة: لم يتم اختيار صورة").apply { setTextColor(Color.rgb(27, 42, 72)); typeface = Typeface.DEFAULT_BOLD; maxLines = 2 }
        content.addView(selectedImageNameLabel)
        imagePreviewHint = valueLabel("")
        content.addView(imagePreviewHint, LinearLayout.LayoutParams(-1, dp(26)).apply { bottomMargin = 0 })

        content.addView(sectionTitle("اسم المستلم").apply { setPadding(dp(2), dp(2), dp(2), dp(2)) })
        watermarkText = EditText(this).apply { textSize = 17f; minLines = 1; maxLines = 2; hint = ""; setPadding(dp(14), dp(10), dp(14), dp(10)); setBackgroundColor(Color.WHITE); centerText() }
        content.addView(watermarkText, matchWrap())

        imageProtectButton = primaryButton("إنشاء ومشاركة الصورة")
        content.addView(imageProtectButton, matchWrap())
        imageProtectButton.setOnClickListener { prepareImagesOutput() }

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refreshImagePreview()
    }

    private fun refreshImagePreview() {
        if (!imageScreenActive || !::imagePreviewImage.isInitialized) return
        val source = selectedImageUris.firstOrNull() ?: run { imagePreviewImage.setImageDrawable(null); imagePreviewHint.text = ""; return }
        val requestId = imagePreviewRequest.incrementAndGet()
        imagePreviewHint.text = "جارٍ تحميل المعاينة الأصلية..."
        previewExecutor.execute {
            var bitmap: Bitmap? = null
            try {
                bitmap = decodeImageBitmap(source, 1200) ?: throw IllegalStateException("تعذر فك ترميز الصورة")
                val result = bitmap; bitmap = null
                runOnUiThread {
                    if (!isFinishing && imageScreenActive && requestId == imagePreviewRequest.get()) { imagePreviewImage.setImageBitmap(result); imagePreviewHint.text = "" }
                    else result?.recycle()
                }
            } catch (e: Exception) {
                runOnUiThread { if (requestId == imagePreviewRequest.get()) imagePreviewHint.text = "تعذرت معاينة الصورة: ${e.localizedMessage ?: "صيغة غير مدعومة"}" }
            } finally { bitmap?.recycle() }
        }
    }

    private fun refreshPreview() {
        val source = inputUri ?: return
        val requestId = previewRequest.incrementAndGet()
        previewHint.text = ""
        previewExecutor.execute {
            var renderer: PdfRenderer? = null; var pfd: ParcelFileDescriptor? = null; var bitmap: Bitmap? = null
            try {
                pfd = contentResolver.openFileDescriptor(source, "r") ?: throw IllegalStateException("تعذر فتح ملف PDF")
                renderer = PdfRenderer(pfd)
                if (renderer.pageCount == 0) throw IllegalStateException("ملف PDF لا يحتوي على صفحات")
                val page = renderer.openPage(0)
                val scale = min(1.5f, 1500f / max(page.width, page.height).toFloat())
                val width = max(1, (page.width * scale).toInt()); val height = max(1, (page.height * scale).toInt())
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                Canvas(bitmap!!).drawColor(Color.WHITE)
                page.render(bitmap!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                val result = bitmap
                runOnUiThread {
                    if (!isFinishing && requestId == previewRequest.get()) { previewImage.setImageBitmap(result); previewHint.text = "" }
                    else result?.recycle()
                }
                bitmap = null
            } catch (e: Exception) {
                runOnUiThread { if (requestId == previewRequest.get()) previewHint.text = "تعذرت المعاينة: ${e.localizedMessage ?: "ملف غير مدعوم"}" }
            } finally { bitmap?.recycle(); try { renderer?.close() } catch (_: Exception) {}; try { pfd?.close() } catch (_: Exception) {} }
        }
    }

    private fun sectionTitle(text: String) = TextView(this).apply { this.text = text; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(27, 42, 72)); setPadding(dp(2), dp(5), dp(2), dp(4)) }
    private fun valueLabel(text: String) = TextView(this).apply { this.text = text; textSize = 13f; setTextColor(Color.rgb(37, 99, 235)); setPadding(dp(3), dp(4), dp(3), dp(8)) }
    private fun primaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; isAllCaps = false; setTextColor(Color.WHITE)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(76, 142, 255), Color.rgb(25, 83, 205))).apply { cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.rgb(22, 73, 180)) }
        elevation = dp(5).toFloat(); minHeight = dp(50)
    }
    private fun secondaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; isAllCaps = false; setTextColor(Color.rgb(27, 42, 72))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(250, 252, 255), Color.rgb(211, 224, 243))).apply { cornerRadius = dp(15).toFloat(); setStroke(dp(1), Color.rgb(185, 201, 224)) }
        elevation = dp(3).toFloat(); minHeight = dp(48)
    }
    private fun coloredSecondaryButton(text: String, topColor: String, bottomColor: String, strokeColor: String, textColor: Int) = secondaryButton(text).apply {
        setTextColor(textColor)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor(topColor), Color.parseColor(bottomColor))).apply { cornerRadius = dp(15).toFloat(); setStroke(dp(1), Color.parseColor(strokeColor)) }
        elevation = dp(3).toFloat(); minHeight = dp(44)
    }
    private fun roundedInputBackground() = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.rgb(205, 216, 232)) }

    private fun beginProcessing(message: String, title: String = "جارٍ إنشاء النسخة المحمية", token: ForensicCancellationToken? = null) {
        activeScanToken = token
        val cancel: (() -> Unit)? = token?.let { active -> { active.cancel() } }
        processingDialog = ForensicProgressDialog(this, title, message, cancel).also { it.show() }
    }
    private fun updateProcessing(percent: Int, message: String) {
        runOnUiThread { processingDialog?.update(percent.coerceIn(0, 100), message) }
    }
    private fun endProcessing() {
        runOnUiThread { processingDialog?.dismiss(); processingDialog = null }
    }
    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (CroppedComparisonManager.handleActivityResult(this, requestCode, resultCode, data)) return
        if (resultCode != Activity.RESULT_OK || data == null) { if (requestCode == EXPORT_RECIPIENT_BACKUP) pendingRecipientBackup = null; return }
        when (requestCode) {
            EXPORT_RECIPIENT_BACKUP -> data.data?.let { uri ->
                val bytes = pendingRecipientBackup; pendingRecipientBackup = null
                if (bytes != null) {
                    try { contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: throw IllegalStateException("تعذر فتح ملف النسخة"); toast("تم حفظ النسخة الاحتياطية المشفرة") }
                    catch (error: Exception) { toast("تعذر حفظ النسخة: ${error.localizedMessage ?: "خطأ"}") }
                }
            }
            IMPORT_RECIPIENT_BACKUP -> data.data?.let { promptRecipientBackupPassword(it) }
            SHARE_OR_SAVE -> data.data?.let { saveSharedPdfTo(it) }
            SHARE_OR_SAVE_IMAGE -> data.data?.let { saveSharedImageTo(it) }
            PICK_SCAN_IMAGE -> data.data?.let { processForensicImageScan(it, pendingScreenshotScan) }
            PICK_SCAN_PDF -> data.data?.let { processForensicPdfScan(it) }
            PICK_SCAN_ANY -> data.data?.let { uri ->
                val mime = contentResolver.getType(uri).orEmpty().lowercase(); val name = queryDisplayName(uri).orEmpty().lowercase()
                if (mime == "application/pdf" || name.endsWith(".pdf")) processForensicPdfScan(uri)
                else if (mime.startsWith("image/") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp")) processForensicImageScan(uri, screenshotMode = false, fallbackToScreenshot = true)
                else toast("يرجى اختيار ملف PDF أو صورة صالحة")
            }
            PICK_IMAGES -> data.data?.let { uri ->
                if (currentScreen != "images" || !::selectedImageNameLabel.isInitialized) return@let
                selectedImageUris.clear(); selectedImageUris.add(uri)
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                selectedImageName = queryDisplayName(uri) ?: "image.jpg"; selectedImageNameLabel.text = "اسم الصورة: $selectedImageName"; refreshImagePreview()
            }
            PICK_PDF -> data.data?.let { uri ->
                if (currentScreen != "pdf" || !::selectedNameLabel.isInitialized) return@let
                inputUri = uri
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                selectedName = queryDisplayName(uri) ?: "document.pdf"; selectedNameLabel.text = "اسم الملف: $selectedName"; previewHint.text = "جارٍ إنشاء المعاينة..."; refreshPreview()
            }
        }
    }

    private fun startUnifiedForensicScan() {
        if (!ensureLicense()) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_SCAN_ANY)
    }

    private fun processForensicImageScan(uri: Uri, screenshotMode: Boolean, fallbackToScreenshot: Boolean = false) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val token = ForensicCancellationToken()
        beginProcessing(if (screenshotMode) "جارٍ مزامنة لقطة الشاشة والبحث عن المعرف..." else "جارٍ فحص الصورة المحمية...", "فحص البصمة الجنائية", token)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        executor.execute {
            var bitmap: Bitmap? = null
            try {
                bitmap = decodeImageBitmap(uri, imageProcessingMaxDimension()) ?: throw IllegalStateException("تعذر فك ترميز الصورة")
                var result = if (screenshotMode) forensicBitmapEngine.recoverScreenshot(bitmap!!, token, onProgress = { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) })
                else forensicBitmapEngine.inspectImage(bitmap!!, token) { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) }
                if (!screenshotMode && fallbackToScreenshot && result.status != ForensicScanStatus.MATCH) {
                    updateProcessing(45, "جارٍ تجربة المزامنة متعددة المقاييس للقطات الشاشة...")
                    result = forensicBitmapEngine.recoverScreenshot(bitmap!!, token, exhaustive = false, onProgress = { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) })
                }
                val total = android.os.SystemClock.elapsedRealtime() - startedAt
                val registry = ForensicRecipientRegistry(this)
                postToUi {
                    endProcessing()
                    ForensicResultDialog.show(this, result.copy(elapsedMillis = total)) { registry.findById(it)?.name }
                }
            } catch (error: OutOfMemoryError) {
                postToUi { endProcessing(); ForensicResultDialog.showFailure(this, "الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.", android.os.SystemClock.elapsedRealtime() - startedAt) }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    ForensicResultDialog.showFailure(
                        this,
                        if (error is ForensicOperationCancelledException) "أُلغيت العملية" else error.localizedMessage ?: "حدث خطأ غير معروف",
                        android.os.SystemClock.elapsedRealtime() - startedAt
                    )
                }
            }
            finally { bitmap?.recycle() }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } catch (_: Exception) { null } finally { cursor?.close() }
    }

    private fun validateRecipientBeforeProtection(): Boolean {
        val enteredName = watermarkText.text?.toString().orEmpty()
        activeProtectionRecipient = ForensicRecipientRegistry(this).findByName(enteredName)
        if (activeProtectionRecipient != null) return true
        AlertDialog.Builder(this).setTitle("اسم المستلم غير مسجل").setMessage("هذا الاسم غير موجود في سجل المستلمين. يرجى إضافته إلى السجل أولاً.").setPositiveButton("إدارة سجل المستلمين") { _, _ -> showRecipientRegistryScreen() }.setNegativeButton("حسناً", null).create().showStyled()
        watermarkText.error = "اسم غير مسجل"
        return false
    }

    private fun prepareImagesOutput() {
        if (!validateRecipientBeforeProtection() || !ensureLicense()) return
        if (selectedImageUris.isEmpty()) { toast("اختر صورة أولاً"); return }
        val recipient = activeProtectionRecipient ?: return; val sourceUri = selectedImageUris.first()
        beginProcessing("جارٍ زرع المعرف الجنائي في نسخة الصورة...", "حماية الصورة")
        executor.execute {
            var source: Bitmap? = null; var marked: Bitmap? = null
            try {
                source = decodeImageBitmap(sourceUri, imageProcessingMaxDimension()) ?: throw IllegalStateException("تعذر فك ترميز الصورة")
                marked = forensicBitmapEngine.embedImage(source!!, recipient.id, ForensicCancellationToken()) { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) }
                val mime = contentResolver.getType(sourceUri) ?: "image/jpeg"
                val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                val isPng = mime.equals("image/png", true); val isWebp = mime.equals("image/webp", true)
                val format = when { isPng -> Bitmap.CompressFormat.PNG; isWebp -> webpFormat; else -> Bitmap.CompressFormat.JPEG }
                val extension = when { isPng -> ".png"; isWebp -> ".webp"; else -> ".jpg" }
                val base = selectedImageName.substringBeforeLast('.', selectedImageName).ifBlank { "protected_image" }
                val outputDir = File(cacheDir, "forensic-protected").apply { mkdirs() }
                val originalName = selectedImageName.replace("/", "_")
                val originalExtension = "." + originalName.substringAfterLast('.', "").lowercase()
                val sameFormat = originalExtension == extension || (extension == ".jpg" && originalExtension == ".jpeg")
                val outputFile = File(outputDir, if (sameFormat) originalName else base + extension)
                FileOutputStream(outputFile).use { stream -> if (!marked!!.compress(format, 96, stream)) throw IllegalStateException("تعذر حفظ الصورة الناتجة") }
                val output = FileProvider.getUriForFile(this, "$packageName.fileprovider", outputFile)
                protectedImageUri = output
                postToUi { endProcessing(); toast("اكتمل الزرع التجريبي للمعرف ${recipient.id}"); shareImage(output) }
            } catch (error: OutOfMemoryError) { postToUi { showOutOfMemory("فشل زرع البصمة") } }
            catch (error: Exception) { postToUi { endProcessing(); AlertDialog.Builder(this).setTitle("فشل زرع البصمة").setMessage(error.localizedMessage ?: "تعذر إنشاء الصورة المحمية").setPositiveButton("حسناً", null).create().showStyled() } }
            finally { source?.recycle(); marked?.recycle() }
        }
    }

    private fun shareImage(uri: Uri) {
        val name = queryDisplayName(uri) ?: selectedImageName
        val mimeType = contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: selectedImageUris.firstOrNull()?.let { contentResolver.getType(it) }?.takeIf { it.startsWith("image/") } ?: "image/*"
        val shareIntent = Intent(Intent.ACTION_SEND).apply { type = mimeType; putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newUri(contentResolver, name, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE; putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri)); putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(name))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, mimeType); putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "الصور"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); clipData = ClipData.newUri(contentResolver, name, uri)
        }
        startActivity(Intent.createChooser(shareIntent, "مشاركة الصورة المحمية").apply { putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent)) })
    }

    private fun saveSharedImageTo(destination: Uri) {
        val source = protectedImageUri ?: run { toast("لا توجد صورة محمية جاهزة للحفظ"); return }
        executor.execute {
            try {
                val input = contentResolver.openInputStream(source) ?: throw IllegalStateException("تعذر فتح الصورة المحمية")
                val output = contentResolver.openOutputStream(destination, "w") ?: throw IllegalStateException("تعذر إنشاء ملف الصورة")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                runOnUiThread { toast("تم حفظ الصورة المحمية بنجاح") }
            } catch (e: Exception) { runOnUiThread { toast("تعذر حفظ الصورة: ${e.localizedMessage ?: "خطأ"}") } }
        }
    }

    private fun imageProcessingMaxDimension(): Int {
        val heapBytes = Runtime.getRuntime().maxMemory()
        val safePixelBudget = (heapBytes * 0.22 / 4.0).toLong().coerceAtLeast(1L)
        return kotlin.math.sqrt(safePixelBudget.toDouble()).toInt().coerceIn(3600, 4800)
    }

    private fun decodeImageBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; decoder.isMutableRequired = true
                val longest = max(info.size.width, info.size.height).coerceAtLeast(1)
                val factor = min(1f, maxDimension.toFloat() / longest.toFloat())
                if (factor < 1f) decoder.setTargetSize(max(1, (info.size.width * factor).toInt()), max(1, (info.size.height * factor).toInt()))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = contentResolver.openInputStream(uri) ?: throw IllegalStateException("تعذر فتح ملف الصورة")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("الملف المختار ليس صورة صالحة")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = true }
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: throw IllegalStateException("تعذر فك ترميز الصورة")
        val rotation = try { contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0 } catch (_: Exception) { 0 }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }

    private fun prepareOutput() {
        if (!validateRecipientBeforeProtection() || !ensureLicense()) return
        if (inputUri == null) { toast("اختر ملف PDF أولاً"); return }
        val recipient = activeProtectionRecipient ?: return; val sourceUri = inputUri ?: return
        beginProcessing("جارٍ تحويل صفحات PDF إلى صور عالية الدقة وزرع المعرف في كل صفحة...", "حماية ملف PDF")
        executor.execute {
            try {
                val descriptor = contentResolver.openFileDescriptor(sourceUri, "r") ?: throw IllegalStateException("تعذر فتح ملف PDF المختار")
                val base = selectedName.substringBeforeLast('.', selectedName).ifBlank { "document" }.replace("/", "_").replace("\\", "_")
                val outputDir = File(cacheDir, "forensic-protected-pdf").apply { mkdirs() }
                val originalName = selectedName.replace("/", "_")
                val outputFile = File(outputDir, if (originalName.endsWith(".pdf", true)) originalName else "$base.pdf")
                val pageCount = descriptor.use { pfd ->
                    ForensicPdfProductionEngine(forensicBitmapEngine).protectPdf(pfd, outputFile, recipient.id, ForensicCancellationToken()) { progress -> updateProcessing(progress.percent, progress.detail ?: progress.stage.name) }
                }
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outputFile)
                outputUri = uri
                postToUi { endProcessing(); toast("اكتملت معالجة $pageCount صفحة. الملف الناتج PDF مصوّر."); shareOutput() }
            } catch (error: OutOfMemoryError) { postToUi { showOutOfMemory("فشل حماية ملف PDF") } }
            catch (error: Exception) { postToUi { endProcessing(); AlertDialog.Builder(this).setTitle("فشل حماية ملف PDF").setMessage(error.localizedMessage ?: "تعذر إنشاء الملف المحمي").setPositiveButton("حسناً", null).create().showStyled() } }
        }
    }

    private fun processForensicPdfScan(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val token = ForensicCancellationToken()
        beginProcessing("جارٍ فحص جميع صفحات ملف PDF بحثاً عن معرف المستلم...", "فحص PDF المحمي", token)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        executor.execute {
            try {
                val descriptor = contentResolver.openFileDescriptor(uri, "r") ?: throw IllegalStateException("تعذر فتح ملف PDF")
                val summary = descriptor.use { pfd ->
                    ForensicPdfProductionEngine(forensicBitmapEngine).inspectPdf(pfd, token) { progress -> updateProcessing(progress.percent, progress.detail ?: progress.stage.name) }
                }
                val result = ForensicScanResult(
                    status = if (summary.recipientId != null) ForensicScanStatus.MATCH else ForensicScanStatus.NO_MATCH,
                    recipientId = summary.recipientId,
                    reason = summary.reason,
                    elapsedMillis = android.os.SystemClock.elapsedRealtime() - startedAt,
                    signalAgreement = summary.signalAgreement
                )
                val registry = ForensicRecipientRegistry(this)
                postToUi {
                    endProcessing()
                    ForensicResultDialog.show(this, result) { registry.findById(it)?.name }
                }
            } catch (error: OutOfMemoryError) {
                postToUi { endProcessing(); ForensicResultDialog.showFailure(this, "الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.", android.os.SystemClock.elapsedRealtime() - startedAt) }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    ForensicResultDialog.showFailure(
                        this,
                        if (error is ForensicOperationCancelledException) "أُلغيت العملية" else error.localizedMessage ?: "حدث خطأ غير معروف",
                        android.os.SystemClock.elapsedRealtime() - startedAt
                    )
                }
            }
        }
    }

    private fun shareOutput() {
        val uri = outputUri ?: run { toast("أنشئ النسخة أولاً"); return }
        val outputName = queryDisplayName(uri) ?: selectedName
        val sendIntent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); clipData = ClipData.newUri(contentResolver, outputName, uri) }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE; putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri)); putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(outputName))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "application/pdf"); putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "المستندات"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); clipData = ClipData.newUri(contentResolver, outputName, uri)
        }
        startActivity(Intent.createChooser(sendIntent, "مشاركة ملف PDF").apply { putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent)) })
    }

    private fun saveSharedPdfTo(destination: Uri) {
        val source = outputUri ?: run { toast("لا توجد نسخة جاهزة للحفظ"); return }
        executor.execute {
            try {
                val input = contentResolver.openInputStream(source) ?: throw IllegalStateException("تعذر فتح النسخة")
                val output = contentResolver.openOutputStream(destination, "w") ?: throw IllegalStateException("تعذر إنشاء الملف")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                runOnUiThread { toast("تم حفظ نسخة PDF بنجاح") }
            } catch (e: Exception) { runOnUiThread { toast("تعذر الحفظ: " + (e.localizedMessage ?: "خطأ")) } }
        }
    }

    private fun postToUi(block: () -> Unit) { runOnUiThread { if (isActivityAlive()) block() } }
    private fun showOutOfMemory(title: String) { endProcessing(); AlertDialog.Builder(this).setTitle(title).setMessage("الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.").setPositiveButton("حسناً", null).create().showStyled() }
    private fun toast(message: String) { if (isActivityAlive()) Toast.makeText(this, message, Toast.LENGTH_LONG).show() }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (currentScreen != "home") showHome() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        previewRequest.incrementAndGet(); imagePreviewRequest.incrementAndGet(); CroppedComparisonManager.clearUiReferences()
        activeScanToken?.cancel(); executor.shutdownNow(); previewExecutor.shutdownNow()
        processingDialog?.dismiss(); processingDialog = null
        super.onDestroy()
    }
}
