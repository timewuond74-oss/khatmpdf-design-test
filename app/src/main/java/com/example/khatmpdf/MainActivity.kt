package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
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
import android.widget.ProgressBar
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
    private var processingDialog: AlertDialog? = null
    private var processingBar: ProgressBar? = null
    private var processingLabel: TextView? = null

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
            if (savedInstanceState == null) showHome() else restoreScreenState(savedInstanceState)
        } else {
            showLicenseScreen()
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 901)
        }
    }
    
private fun isActivityAlive(): Boolean {
        return !isFinishing && !isDestroyed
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
        if (::licenseStore.isInitialized && currentScreen != "license" && !licenseStore.status().active) {
            showLicenseScreen()
        }
    }

    private fun ensureLicense(): Boolean {
        if (licenseStore.status().active) return true
        showLicenseScreen()
        return false
    }

    private fun showLicenseScreen() {
        currentScreen = "license"
        imageScreenActive = false
        val state = licenseStore.status()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        root.addView(TextView(this).apply {
            text = "تفعيل ترخيص ختم PDF"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 27, 53))
            gravity = Gravity.CENTER
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = state.message +
                (if (state.daysRemaining > 0) "\nالمدة المتبقية: ${state.daysRemaining} يوماً" else "") +
                (if (state.expiresAt > 0L) "\nتاريخ الانتهاء: " + android.text.format.DateFormat.format("yyyy-MM-dd", state.expiresAt) else "")
            textSize = 16f
            setTextColor(if (state.active) Color.rgb(20, 125, 80) else Color.rgb(170, 65, 45))
            setPadding(0, dp(18), 0, dp(14))
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = "معرّف هذا الجهاز (أرسله لمالك التطبيق لإصدار ترخيص مرتبط بهذا الهاتف):"
            textSize = 14f
            setTextColor(Color.rgb(55, 67, 88))
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = state.deviceId
            textSize = 13f
            setTextIsSelectable(true)
            setTextColor(Color.rgb(25, 45, 80))
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setBackgroundColor(Color.WHITE)
        }, matchWrap())
        root.addView(secondaryButton("نسخ معرّف الجهاز").apply {
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("KhatmPDF Device ID", state.deviceId))
                toast("تم نسخ معرّف الجهاز")
            }
        }, matchWrap())
        root.addView(sectionTitle("رمز التفعيل أو التجديد"))
        val tokenInput = EditText(this).apply {
            hint = "الصق رمز الترخيص هنا"
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.WHITE)
        }
        root.addView(tokenInput, matchWrap())
        root.addView(primaryButton("تفعيل الرمز").apply {
            setOnClickListener {
                val token = tokenInput.text.toString().trim()
                if (token.isBlank()) tokenInput.error = "أدخل رمز الترخيص"
                else if (licenseStore.activate(token)) {
                    toast("تم تفعيل الترخيص بنجاح")
                    showHome()
                } else toast("الرمز غير صالح أو مخصص لجهاز آخر أو انتهت صلاحيته")
            }
        }, matchWrap())
        if (state.active) root.addView(secondaryButton("متابعة إلى التطبيق").apply {
            setOnClickListener { showHome() }
        }, matchWrap())
        setContentView(root)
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
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(42), dp(16), dp(22))
        }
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
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = dp(230)
            contentDescription = "معاينة الصفحة الأولى"
        }
        content.addView(previewImage, LinearLayout.LayoutParams(-1, dp(288)).apply { bottomMargin = dp(4) })
        selectedNameLabel = valueLabel("اسم الملف: لم يتم اختيار ملف").apply {
            setTextColor(Color.rgb(27, 42, 72))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        }
        content.addView(selectedNameLabel)
        previewHint = valueLabel("").apply {
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
        }
        content.addView(previewHint, matchWrap())

        content.addView(sectionTitle("اسم المستلم").apply { setPadding(dp(2), dp(2), dp(2), dp(2)) })
        watermarkText = EditText(this).apply {
            textSize = 17f
            setSingleLine(false)
            minLines = 1
            maxLines = 2
            hint = "اكتب اسم المستلم المسجل"
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(Color.WHITE)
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
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(20), dp(24), dp(24))
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        scroll.addView(root, ViewGroup.LayoutParams(-1, -1))

        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.home_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "صورة Ameen Alkazme"
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(24).toFloat()
            }
            clipToOutline = true
            elevation = dp(4).toFloat()
        }, LinearLayout.LayoutParams(dp(230), dp(230)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(12)
        })

        root.addView(TextView(this).apply {
            text = "Ameen Alkazme"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 27, 53))
            gravity = Gravity.CENTER
        }, matchWrap())

        root.addView(TextView(this).apply {
            text = "حماية الصور والمستندات"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(55, 76, 112))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        }, matchWrap())

        val licenseStatus = licenseStore.status()
        root.addView(TextView(this).apply {
            text = if (licenseStatus.licensed) "الترخيص مفعل — متبقي ${licenseStatus.daysRemaining} يوماً" else "الفترة المجانية — متبقي ${licenseStatus.daysRemaining} يوماً"
            textSize = 14f
            setTextColor(Color.rgb(20, 125, 80))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(22))
        }, matchWrap())

        if (!licenseStatus.active) {
            root.addView(secondaryButton("إدارة الترخيص / إدخال رمز تجديد").apply {
                setOnClickListener { showLicenseScreen() }
            }, matchWrap())
        }

        root.addView(primaryButton("حماية ملفات PDF").apply { setOnClickListener { buildPdfScreen() } }, matchWrap())
        root.addView(primaryButton("حماية الصور").apply { setOnClickListener { buildImagesScreen() } }, matchWrap())
        root.addView(coloredSecondaryButton("استخراج العلامة بالمقارنة (لقطة مقصوصة)", "#00BFFF", "#009ACD", "#007FA8", Color.WHITE).apply {
            setOnClickListener {
                if (!ensureLicense()) return@setOnClickListener
                currentScreen = "cropped_comparison"
                CroppedComparisonManager.showScreen(this@MainActivity) { showHome() }
            }
        }, matchWrap())
        root.addView(coloredSecondaryButton("فحص ملف محمي (صورة أو PDF)", "#0099CC", "#0077A3", "#005C80", Color.WHITE).apply {
            setOnClickListener { startUnifiedForensicScan() }
        }, matchWrap())
        root.addView(secondaryButton("إدارة سجل المستلمين").apply {
            setOnClickListener { if (ensureLicense()) showRecipientRegistryScreen() }
        }, matchWrap())

        setContentView(scroll)
    }

    private fun exportRecipientBackup() {
        val password = EditText(this).apply {
            hint = "كلمة مرور النسخة (8 أحرف على الأقل)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirmation = EditText(this).apply {
            hint = "تأكيد كلمة المرور"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
            addView(password, matchWrap())
            addView(confirmation, matchWrap())
        }
        val dialog = AlertDialog.Builder(this).setTitle("إنشاء نسخة احتياطية مشفرة")
            .setMessage("ستُحفظ أسماء المستلمين ومعرفاتهم وأرقام هواتفهم داخل ملف مشفر.")
            .setView(fields).setNegativeButton("إلغاء", null).setPositiveButton("متابعة", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.length < 8) { password.error = "استخدم 8 أحرف على الأقل"; return@setOnClickListener }
                if (pass != confirmation.text.toString()) { confirmation.error = "كلمتا المرور غير متطابقتين"; return@setOnClickListener }
                try {
                    val json = ForensicRecipientRegistry(this).exportBackupJson()
                    pendingRecipientBackup = RecipientBackupCrypto.encrypt(json.toByteArray(Charsets.UTF_8), pass.toCharArray())
                    dialog.dismiss()
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "recipient_registry_backup.krb")
                    }
                    startActivityForResult(intent, EXPORT_RECIPIENT_BACKUP)
                } catch (error: Exception) {
                    password.error = error.localizedMessage ?: "تعذر إنشاء النسخة"
                }
            }
        }
        dialog.show()
    }

    private fun importRecipientBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, IMPORT_RECIPIENT_BACKUP)
    }

    private fun promptRecipientBackupPassword(uri: Uri) {
        val password = EditText(this).apply {
            hint = "كلمة مرور النسخة الاحتياطية"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
            addView(password, matchWrap())
        }
        val dialog = AlertDialog.Builder(this).setTitle("استعادة سجل المستلمين")
            .setMessage("أدخل كلمة المرور لفك تشفير النسخة المختارة.")
            .setView(body).setNegativeButton("إلغاء", null).setPositiveButton("استعادة", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pass = password.text.toString()
                if (pass.isBlank()) { password.error = "أدخل كلمة المرور"; return@setOnClickListener }
                dialog.dismiss()
                executor.execute {
                    try {
                        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية")
                        val plain = RecipientBackupCrypto.decrypt(bytes, pass.toCharArray())
                        val count = ForensicRecipientRegistry(this).restoreBackupJson(String(plain, Charsets.UTF_8))
                        postToUi {
                            showRecipientRegistryScreen()
                            toast("تمت استعادة $count مستلماً مع الحفاظ على المعرفات")
                        }
                    } catch (error: Exception) {
                        postToUi {
                            AlertDialog.Builder(this).setTitle("تعذرت الاستعادة")
                                .setMessage(error.localizedMessage ?: "ملف النسخة غير صالح")
                                .setPositiveButton("حسناً", null).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showRecipientRegistryScreen(editing: ForensicRecipientRegistry.Recipient? = null) {
        currentScreen = "recipients"
        imageScreenActive = false
        val store = ForensicRecipientRegistry(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
        }
        scroll.addView(content)
        val backupActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        backupActions.addView(coloredSecondaryButton("نسخ احتياطي مشفر", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply {
            setOnClickListener { exportRecipientBackup() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        backupActions.addView(coloredSecondaryButton("استعادة نسخة", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply {
            setOnClickListener { importRecipientBackup() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        content.addView(backupActions, matchWrap())
        content.addView(TextView(this).apply {
            text = "عدد المستلمين: ${store.count()}"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 90, 70))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(10))
        }, matchWrap())
        val nameInput = EditText(this).apply {
            hint = "اسم المستلم"; setSingleLine(true); setText(editing?.name.orEmpty())
            textSize = 15f; setPadding(dp(10), dp(11), dp(10), dp(11)); background = roundedInputBackground()
        }
        val phoneInput = EditText(this).apply {
            hint = "رقم الهاتف"; inputType = android.text.InputType.TYPE_CLASS_PHONE
            setSingleLine(true); setText(editing?.phone.orEmpty())
            textSize = 15f; setPadding(dp(10), dp(11), dp(10), dp(11)); background = roundedInputBackground()
        }
        val fields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fields.addView(nameInput, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(6) })
        fields.addView(phoneInput, LinearLayout.LayoutParams(0, dp(52), 1f))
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
                } catch (error: Exception) {
                    nameInput.error = error.localizedMessage ?: "تعذر حفظ بيانات المستلم"
                }
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        formActions.addView(coloredSecondaryButton("إلغاء", "#EF5350", "#C62828", "#A51F1F", Color.WHITE).apply {
            setOnClickListener { showRecipientRegistryScreen() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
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
                background = GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.rgb(220, 228, 239))
                }
                elevation = dp(2).toFloat()
            }
            card.addView(TextView(this@MainActivity).apply { text = recipient.name; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(27, 42, 72)) })
            card.addView(TextView(this@MainActivity).apply {
                text = "المعرف: ${recipient.id}"; textSize = 14f; typeface = Typeface.MONOSPACE
                setTextColor(Color.rgb(20, 90, 70)); setPadding(0, dp(3), 0, dp(3)); setTextIsSelectable(true)
            })
            card.addView(TextView(this@MainActivity).apply {
                text = "الهاتف: ${recipient.phone?.takeIf { it.isNotBlank() } ?: "غير مسجل"}"
                textSize = 12f; setTextColor(Color.rgb(70, 82, 102)); setPadding(0, 0, 0, dp(3))
            })
            val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(secondaryButton("تعديل").apply { setOnClickListener { showRecipientRegistryScreen(recipient) } }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
            actions.addView(secondaryButton("حذف").apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("حذف المستلم")
                        .setMessage("سيُحذف ربط الاسم بالمعرف، ولن يُعاد استخدام هذا المعرف لاحقاً. هل تريد المتابعة؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            try {
                                store.deleteRecipient(recipient.id)
                                showRecipientRegistryScreen()
                                toast("تم حذف المستلم وحجز معرفه نهائياً")
                            } catch (error: Exception) {
                                toast(error.localizedMessage ?: "تعذر حذف المستلم")
                            }
                        }.show()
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
        currentScreen = "images"
        imageScreenActive = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(245, 247, 251))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = false
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(32), dp(16), dp(22))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        scroll.addView(content, ViewGroup.LayoutParams(-1, -1))
        val pick = primaryButton("اختيار صورة")
        content.addView(pick, matchWrap().apply { topMargin = dp(8) })
        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_IMAGES)
        }
        imagePreviewImage = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = dp(220)
            contentDescription = "معاينة الصورة الأصلية"
        }
        content.addView(imagePreviewImage, LinearLayout.LayoutParams(-1, dp(288)).apply { bottomMargin = dp(4) })
        selectedImageNameLabel = valueLabel("اسم الصورة: لم يتم اختيار صورة").apply {
            setTextColor(Color.rgb(27, 42, 72))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        }
        content.addView(selectedImageNameLabel)
        imagePreviewHint = valueLabel("")
        content.addView(imagePreviewHint, LinearLayout.LayoutParams(-1, dp(26)).apply { bottomMargin = 0 })

        content.addView(sectionTitle("اسم المستلم").apply { setPadding(dp(2), dp(2), dp(2), dp(2)) })
        watermarkText = EditText(this).apply {
            textSize = 17f
            minLines = 1
            maxLines = 2
            hint = ""
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(Color.WHITE)
        }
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
        val source = selectedImageUris.firstOrNull()
        if (source == null) {
            imagePreviewImage.setImageDrawable(null)
            imagePreviewHint.text = ""
            return
        }
        val requestId = imagePreviewRequest.incrementAndGet()
        imagePreviewHint.text = "جارٍ تحميل المعاينة الأصلية..."
        previewExecutor.execute {
            var bitmap: Bitmap? = null
            try {
                bitmap = decodeImageBitmap(source, 1200)
                    ?: throw IllegalStateException("تعذر فك ترميز الصورة أو أن الصيغة غير مدعومة")
                val result = bitmap
                bitmap = null
                runOnUiThread {
                    if (!isFinishing && imageScreenActive && requestId == imagePreviewRequest.get()) {
                        imagePreviewImage.setImageBitmap(result)
                        imagePreviewHint.text = ""
                    } else result?.recycle()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (requestId == imagePreviewRequest.get()) {
                        imagePreviewHint.text = "تعذرت معاينة الصورة: ${e.localizedMessage ?: "صيغة غير مدعومة"}"
                    }
                }
            } finally { bitmap?.recycle() }
        }
    }

    private fun refreshPreview() {
        val source = inputUri ?: return
        val requestId = previewRequest.incrementAndGet()
        previewHint.text = ""
        previewExecutor.execute {
            var renderer: PdfRenderer? = null
            var pfd: ParcelFileDescriptor? = null
            var bitmap: Bitmap? = null
            try {
                pfd = contentResolver.openFileDescriptor(source, "r")
                    ?: throw IllegalStateException("تعذر فتح ملف PDF")
                renderer = PdfRenderer(pfd)
                if (renderer.pageCount == 0) throw IllegalStateException("ملف PDF لا يحتوي على صفحات")
                val page = renderer.openPage(0)
                val scale = min(1.5f, 1500f / max(page.width, page.height).toFloat())
                val width = max(1, (page.width * scale).toInt())
                val height = max(1, (page.height * scale).toInt())
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                Canvas(bitmap!!).drawColor(Color.WHITE)
                page.render(bitmap!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                val result = bitmap
                runOnUiThread {
                    if (!isFinishing && requestId == previewRequest.get()) {
                        previewImage.setImageBitmap(result)
                        previewHint.text = ""
                    } else result?.recycle()
                }
                bitmap = null
            } catch (e: Exception) {
                runOnUiThread {
                    if (requestId == previewRequest.get()) previewHint.text =
                        "تعذرت المعاينة: ${e.localizedMessage ?: "ملف غير مدعوم"}"
                }
            } finally {
                bitmap?.recycle()
                try { renderer?.close() } catch (_: Exception) {}
                try { pfd?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.rgb(27, 42, 72))
        setPadding(dp(2), dp(5), dp(2), dp(4))
    }

    private fun valueLabel(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(Color.rgb(37, 99, 235))
        setPadding(dp(3), dp(4), dp(3), dp(8))
    }

    private fun primaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; isAllCaps = false; setTextColor(Color.WHITE)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(76, 142, 255), Color.rgb(25, 83, 205))).apply {
            cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.rgb(22, 73, 180))
        }
        elevation = dp(5).toFloat(); minHeight = dp(50)
    }

    private fun secondaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; isAllCaps = false; setTextColor(Color.rgb(27, 42, 72))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(250, 252, 255), Color.rgb(211, 224, 243))).apply {
            cornerRadius = dp(15).toFloat(); setStroke(dp(1), Color.rgb(185, 201, 224))
        }
        elevation = dp(3).toFloat(); minHeight = dp(48)
    }

    private fun coloredSecondaryButton(
        text: String,
        topColor: String,
        bottomColor: String,
        strokeColor: String,
        textColor: Int
    ) = secondaryButton(text).apply {
        setTextColor(textColor)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topColor), Color.parseColor(bottomColor))
        ).apply {
            cornerRadius = dp(15).toFloat()
            setStroke(dp(1), Color.parseColor(strokeColor))
        }
        elevation = dp(3).toFloat()
        minHeight = dp(44)
    }

    private fun roundedInputBackground() = GradientDrawable().apply {
        setColor(Color.WHITE); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.rgb(205, 216, 232))
    }

    private fun beginProcessing(message: String, title: String = "جارٍ إنشاء النسخة المحمية", token: ForensicCancellationToken? = null) {
        val label = TextView(this).apply { text = message; textSize = 14f; setTextColor(Color.rgb(35, 48, 72)); setPadding(dp(4), dp(4), dp(4), dp(12)) }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0 }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            addView(label, matchWrap())
            addView(bar, matchWrap())
        }
        processingLabel = label; processingBar = bar
        val builder = AlertDialog.Builder(this).setTitle(title).setView(body).setCancelable(false)
        if (token != null) builder.setNegativeButton("إلغاء العملية") { _, _ -> token.cancel() }
        activeScanToken = token
        processingDialog = builder.create()
        processingDialog?.show()
    }

    private fun updateProcessing(percent: Int, message: String) {
        runOnUiThread { processingBar?.progress = percent.coerceIn(0, 100); val shown = percent.coerceIn(0, 100); processingLabel?.text = "$message\n$shown%" }
    }

    private fun endProcessing() {
        runOnUiThread { processingDialog?.dismiss(); processingDialog = null; processingBar = null; processingLabel = null }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(8)
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (CroppedComparisonManager.handleActivityResult(this, requestCode, resultCode, data)) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            if (requestCode == EXPORT_RECIPIENT_BACKUP) pendingRecipientBackup = null
            return
        }
        when (requestCode) {
            EXPORT_RECIPIENT_BACKUP -> data.data?.let { uri ->
                val bytes = pendingRecipientBackup
                pendingRecipientBackup = null
                if (bytes != null) {
                    try {
                        contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                            ?: throw IllegalStateException("تعذر فتح ملف النسخة للحفظ")
                        toast("تم حفظ النسخة الاحتياطية المشفرة")
                    } catch (error: Exception) {
                        toast("تعذر حفظ النسخة: ${error.localizedMessage ?: "خطأ غير معروف"}")
                    }
                }
            }
            IMPORT_RECIPIENT_BACKUP -> data.data?.let { promptRecipientBackupPassword(it) }
            SHARE_OR_SAVE -> data.data?.let { saveSharedPdfTo(it) }
            SHARE_OR_SAVE_IMAGE -> data.data?.let { saveSharedImageTo(it) }
            PICK_SCAN_IMAGE -> data.data?.let { processForensicImageScan(it, pendingScreenshotScan) }
            PICK_SCAN_PDF -> data.data?.let { processForensicPdfScan(it) }
            PICK_SCAN_ANY -> data.data?.let { uri ->
                val mime = contentResolver.getType(uri).orEmpty().lowercase()
                val name = queryDisplayName(uri).orEmpty().lowercase()
                if (mime == "application/pdf" || name.endsWith(".pdf")) {
                    processForensicPdfScan(uri)
                } else if (mime.startsWith("image/") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") || name.endsWith(".webp")) {
                    processForensicImageScan(uri, screenshotMode = false, fallbackToScreenshot = true)
                } else {
                    toast("يرجى اختيار ملف PDF أو صورة صالحة")
                }
            }
            PICK_IMAGES -> data.data?.let { uri ->
                if (currentScreen != "images" || !::selectedImageNameLabel.isInitialized) return@let
                selectedImageUris.clear()
                selectedImageUris.add(uri)
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                selectedImageName = queryDisplayName(uri) ?: "image.jpg"
                selectedImageNameLabel.text = "اسم الصورة: $selectedImageName"
                refreshImagePreview()
            }
            PICK_PDF -> data.data?.let { uri ->
                if (currentScreen != "pdf" || !::selectedNameLabel.isInitialized) return@let
                inputUri = uri
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                selectedName = queryDisplayName(uri) ?: "document.pdf"
                selectedNameLabel.text = "اسم الملف: $selectedName"
                previewHint.text = "جارٍ إنشاء المعاينة..."
                refreshPreview()
            }
        }
    }
    
    private fun startUnifiedForensicScan() {
        if (!ensureLicense()) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_SCAN_ANY)
    }

    private fun startForensicImageScan(screenshotMode: Boolean) {
        if (!ensureLicense()) return
        pendingScreenshotScan = screenshotMode
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, PICK_SCAN_IMAGE)
    }

    private fun processForensicImageScan(uri: Uri, screenshotMode: Boolean, fallbackToScreenshot: Boolean = false) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val token = ForensicCancellationToken()
        beginProcessing(if (screenshotMode) "جارٍ مزامنة لقطة الشاشة والبحث عن المعرف..." else "جارٍ فحص الصورة المحمية...", "فحص البصمة الجنائية", token)
        executor.execute {
            var bitmap: Bitmap? = null
            try {
                bitmap = decodeImageBitmap(uri, imageProcessingMaxDimension())
                    ?: throw IllegalStateException("تعذر فك ترميز الصورة")
                var result = if (screenshotMode) {
                    forensicBitmapEngine.recoverScreenshot(bitmap!!, token, onProgress = { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) })
                } else {
                    forensicBitmapEngine.inspectImage(bitmap!!, token) { p -> updateProcessing(p.percent, p.detail ?: p.stage.name) }
                }
                if (!screenshotMode && fallbackToScreenshot && result.status != ForensicScanStatus.MATCH) {
                    updateProcessing(45, "جارٍ تجربة المزامنة متعددة المقاييس للقطات الشاشة...")
                    result = forensicBitmapEngine.recoverScreenshot(bitmap!!, token, exhaustive = false, onProgress = { p ->
                        updateProcessing(p.percent, p.detail ?: p.stage.name)
                    })
                }
                val recipient = result.recipientId?.let { ForensicRecipientRegistry(this).findById(it) }
                postToUi {
                    endProcessing()
                    val title = when (result.status) {
                        ForensicScanStatus.MATCH -> "تم العثور على بصمة موثقة"
                        ForensicScanStatus.NO_MATCH -> "لم يتم العثور على تطابق"
                        ForensicScanStatus.INSUFFICIENT_EVIDENCE -> "الأدلة غير كافية"
                        ForensicScanStatus.CANCELLED -> "أُلغيت عملية الفحص"
                        ForensicScanStatus.ERROR -> "تعذر إكمال الفحص"
                    }
                    val identity = if (result.status == ForensicScanStatus.MATCH) {
                        "\nالمعرف: ${result.recipientId}\nالمستلم: ${recipient?.name ?: "المعرف غير موجود في سجل هذا الجهاز"}"
                    } else ""
                    val evidence = result.evidence?.diagnostic?.let { "\nالتفاصيل: $it" } ?: ""
                    AlertDialog.Builder(this).setTitle(title)
                        .setMessage((result.reason ?: "لا توجد تفاصيل إضافية") + identity + evidence + "\nالمدة: ${result.elapsedMillis} ms")
                        .setPositiveButton("حسناً", null).show()
                }
            } catch (error: OutOfMemoryError) {
                postToUi { showOutOfMemory("تعذر فحص الصورة") }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    AlertDialog.Builder(this).setTitle("تعذر فحص الصورة")
                        .setMessage(error.localizedMessage ?: "حدث خطأ غير معروف")
                        .setPositiveButton("حسناً", null).show()
                }
            } finally { bitmap?.recycle() }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            } else null
        } catch (_: Exception) {
            null
        } finally {
            cursor?.close()
        }
    }

    private fun validateRecipientBeforeProtection(): Boolean {
        val enteredName = watermarkText.text?.toString().orEmpty()
        activeProtectionRecipient = ForensicRecipientRegistry(this).findByName(enteredName)
        if (activeProtectionRecipient != null) return true

        AlertDialog.Builder(this)
            .setTitle("اسم المستلم غير مسجل")
            .setMessage("هذا الاسم غير موجود في سجل المستلمين. يرجى إضافته إلى السجل أولاً.")
            .setPositiveButton("إدارة سجل المستلمين") { _, _ -> showRecipientRegistryScreen() }
            .setNegativeButton("حسناً", null)
            .show()
        watermarkText.error = "اسم غير مسجل"
        return false
    }

    private fun prepareImagesOutput() {
        if (!validateRecipientBeforeProtection()) return
        if (!ensureLicense()) return
        if (selectedImageUris.isEmpty()) {
            toast("اختر صورة أولاً")
            return
        }
        val recipient = activeProtectionRecipient ?: return
        val sourceUri = selectedImageUris.first()
        beginProcessing("جارٍ زرع المعرف الجنائي في نسخة الصورة...", "حماية الصورة")
        executor.execute {
            var source: Bitmap? = null
            var marked: Bitmap? = null
            try {
                source = decodeImageBitmap(sourceUri, imageProcessingMaxDimension())
                    ?: throw IllegalStateException("تعذر فك ترميز الصورة المختارة")
                marked = forensicBitmapEngine.embedImage(source!!, recipient.id, ForensicCancellationToken()) { p ->
                    updateProcessing(p.percent, p.detail ?: p.stage.name)
                }
                val mime = contentResolver.getType(sourceUri) ?: "image/jpeg"
                val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                val isPng = mime.equals("image/png", true)
                val isWebp = mime.equals("image/webp", true)
                val format = when {
                    isPng -> Bitmap.CompressFormat.PNG
                    isWebp -> webpFormat
                    else -> Bitmap.CompressFormat.JPEG
                }
                val extension = when {
                    isPng -> ".png"
                    isWebp -> ".webp"
                    else -> ".jpg"
                }
                val base = selectedImageName.substringBeforeLast('.', selectedImageName).ifBlank { "protected_image" }
                val outputDir = File(cacheDir, "forensic-protected").apply { mkdirs() }
                // الاحتفاظ بالاسم الأصلي؛ يتغير الامتداد فقط إذا اختلفت صيغة الناتج (مثل HEIC إلى JPEG)
                val originalName = selectedImageName.replace("/", "_")
                val originalExtension = "." + originalName.substringAfterLast('.', "").lowercase()
                val sameFormat = originalExtension == extension || (extension == ".jpg" && originalExtension == ".jpeg")
                val outputFile = File(outputDir, if (sameFormat) originalName else base + extension)
                FileOutputStream(outputFile).use { stream ->
                    if (!marked!!.compress(format, 96, stream)) throw IllegalStateException("تعذر حفظ الصورة الناتجة")
                }
                val output = FileProvider.getUriForFile(this, "$packageName.fileprovider", outputFile)
                protectedImageUri = output
                postToUi {
                    endProcessing()
                    toast("اكتمل الزرع التجريبي للمعرف ${recipient.id}")
                    shareImage(output)
                }
            } catch (error: OutOfMemoryError) {
                postToUi { showOutOfMemory("فشل زرع البصمة") }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    AlertDialog.Builder(this).setTitle("فشل زرع البصمة")
                        .setMessage(error.localizedMessage ?: "تعذر إنشاء الصورة المحمية")
                        .setPositiveButton("حسناً", null).show()
                }
            } finally {
                source?.recycle()
                marked?.recycle()
            }
        }
    }

    private fun shareImage(uri: Uri) {
        val name = queryDisplayName(uri) ?: selectedImageName
        val mimeType = contentResolver.getType(uri)
            ?.takeIf { it.startsWith("image/") }
            ?: selectedImageUris.firstOrNull()?.let { contentResolver.getType(it) }?.takeIf { it.startsWith("image/") }
            ?: "image/*"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri))
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(name))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, mimeType)
            putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "الصور")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, name, uri)
        }
        startActivity(Intent.createChooser(shareIntent, "مشاركة الصورة المحمية").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent))
        })
    }

    private fun saveSharedImageTo(destination: Uri) {
        val source = protectedImageUri ?: run {
            toast("لا توجد صورة محمية جاهزة للحفظ")
            return
        }
        executor.execute {
            try {
                val input = contentResolver.openInputStream(source) ?: throw IllegalStateException("تعذر فتح الصورة المحمية")
                val output = contentResolver.openOutputStream(destination, "w") ?: throw IllegalStateException("تعذر إنشاء ملف الصورة")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                runOnUiThread { toast("تم حفظ الصورة المحمية بنجاح") }
            } catch (e: Exception) {
                runOnUiThread { toast("تعذر حفظ الصورة: ${e.localizedMessage ?: "خطأ غير معروف"}") }
            }
        }
    }

    private fun imageProcessingMaxDimension(): Int {
        val heapBytes = Runtime.getRuntime().maxMemory()
        val safePixelBudget = (heapBytes * 0.22 / 4.0).toLong().coerceAtLeast(1L)
        val memoryBoundDimension = kotlin.math.sqrt(safePixelBudget.toDouble()).toInt()
        return memoryBoundDimension.coerceIn(3600, 4800)
    }

    private fun decodeImageBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val longest = max(info.size.width, info.size.height).coerceAtLeast(1)
                val factor = min(1f, maxDimension.toFloat() / longest.toFloat())
                if (factor < 1f) {
                    decoder.setTargetSize(
                        max(1, (info.size.width * factor).toInt()),
                        max(1, (info.size.height * factor).toInt())
                    )
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("تعذر فتح ملف الصورة")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("الملف المختار ليس صورة صالحة")
        }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException("تعذر فك ترميز الصورة")

        val rotation = try {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (_: Exception) { 0 }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }

    private fun prepareOutput() {
        if (!validateRecipientBeforeProtection()) return
        if (!ensureLicense()) return
        if (inputUri == null) {
            toast("اختر ملف PDF أولاً")
            return
        }
        val recipient = activeProtectionRecipient ?: return
        val sourceUri = inputUri ?: return
        beginProcessing("جارٍ تحويل صفحات PDF إلى صور عالية الدقة وزرع المعرف في كل صفحة...", "حماية ملف PDF")
        executor.execute {
            try {
                val descriptor = contentResolver.openFileDescriptor(sourceUri, "r")
                    ?: throw IllegalStateException("تعذر فتح ملف PDF المختار")
                val base = selectedName.substringBeforeLast('.', selectedName).ifBlank { "document" }
                    .replace("/", "_").replace("\\", "_")
                val outputDir = File(cacheDir, "forensic-protected-pdf").apply { mkdirs() }
                val originalName = selectedName.replace("/", "_")
                val outputFile = File(outputDir, if (originalName.endsWith(".pdf", true)) originalName else "$base.pdf")
                val pageCount = descriptor.use { pfd ->
                    ForensicPdfProductionEngine(forensicBitmapEngine).protectPdf(
                        pfd, outputFile, recipient.id, ForensicCancellationToken()
                    ) { progress -> updateProcessing(progress.percent, progress.detail ?: progress.stage.name) }
                }
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outputFile)
                outputUri = uri
                postToUi {
                    endProcessing()
                    toast("اكتملت معالجة $pageCount صفحة. الملف الناتج PDF مصوّر.")
                    shareOutput()
                }
            } catch (error: OutOfMemoryError) {
                postToUi { showOutOfMemory("فشل حماية ملف PDF") }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    AlertDialog.Builder(this).setTitle("فشل حماية ملف PDF")
                        .setMessage(error.localizedMessage ?: "تعذر إنشاء الملف المحمي")
                        .setPositiveButton("حسناً", null).show()
                }
            }
        }
    }

    private fun processForensicPdfScan(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        beginProcessing("جارٍ فحص جميع صفحات ملف PDF بحثاً عن معرف المستلم...", "فحص PDF المحمي")
        executor.execute {
            try {
                val descriptor = contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("تعذر فتح ملف PDF")
                val summary = descriptor.use { pfd ->
                    ForensicPdfProductionEngine(forensicBitmapEngine).inspectPdf(pfd, ForensicCancellationToken()) { progress ->
                        updateProcessing(progress.percent, progress.detail ?: progress.stage.name)
                    }
                }
                val recipient = summary.recipientId?.let { ForensicRecipientRegistry(this).findById(it) }
                postToUi {
                    endProcessing()
                    val title = if (summary.recipientId != null) "تم العثور على بصمة في PDF" else "لم يتم العثور على تطابق"
                    val identity = summary.recipientId?.let { "\nالمعرف: $it\nالمستلم: ${recipient?.name ?: "المعرف غير موجود في سجل هذا الجهاز"}" } ?: ""
                    AlertDialog.Builder(this).setTitle(title)
                        .setMessage("الصفحات المفحوصة: ${summary.pagesScanned}\n" + summary.reason + identity + (summary.diagnostic?.let { "\nالتفاصيل: $it" } ?: ""))
                        .setPositiveButton("حسناً", null).show()
                }
            } catch (error: OutOfMemoryError) {
                postToUi { showOutOfMemory("تعذر فحص PDF") }
            } catch (error: Exception) {
                postToUi {
                    endProcessing()
                    AlertDialog.Builder(this).setTitle("تعذر فحص PDF")
                        .setMessage(error.localizedMessage ?: "حدث خطأ غير معروف")
                        .setPositiveButton("حسناً", null).show()
                }
            }
        }
    }

    private fun shareOutput() {
        val uri = outputUri ?: run {
            toast("أنشئ النسخة أولاً")
            return
        }
        val outputName = queryDisplayName(uri) ?: selectedName
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, outputName, uri)
        }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri))
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(outputName))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "application/pdf")
            putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "المستندات")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, outputName, uri)
        }
        startActivity(Intent.createChooser(sendIntent, "مشاركة ملف PDF").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent))
        })
    }

    private fun saveSharedPdfTo(destination: Uri) {
        val source = outputUri ?: run {
            toast("لا توجد نسخة جاهزة للحفظ")
            return
        }
        executor.execute {
            try {
                val input = contentResolver.openInputStream(source) ?: throw IllegalStateException("تعذر فتح النسخة")
                val output = contentResolver.openOutputStream(destination, "w") ?: throw IllegalStateException("تعذر إنشاء الملف")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                runOnUiThread { toast("تم حفظ نسخة PDF بنجاح") }
            } catch (e: Exception) {
                runOnUiThread { toast("تعذر الحفظ: " + (e.localizedMessage ?: "خطأ غير معروف")) }
            }
        }
    }

    private fun postToUi(block: () -> Unit) {
        runOnUiThread { if (isActivityAlive()) block() }
    }

    private fun showOutOfMemory(title: String) {
        endProcessing()
        AlertDialog.Builder(this).setTitle(title)
            .setMessage("الذاكرة غير كافية لمعالجة هذا الملف. جرّب ملفاً أصغر أو أغلق التطبيقات الأخرى.")
            .setPositiveButton("حسناً", null).show()
    }

    private fun toast(message: String) {
        if (isActivityAlive()) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onBackPressed() {
        if (currentScreen != "home" && !(currentScreen == "license" && !licenseStore.status().active)) {
            showHome()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        previewRequest.incrementAndGet()
        imagePreviewRequest.incrementAndGet()
        CroppedComparisonManager.clearUiReferences()
        activeScanToken?.cancel()
        executor.shutdownNow()
        previewExecutor.shutdownNow()
        processingDialog?.dismiss()
        processingDialog = null
        processingBar = null
        processingLabel = null
        super.onDestroy()
    }
}
