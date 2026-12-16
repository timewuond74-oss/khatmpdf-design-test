package com.example.khatmpdf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.content.ContentValues
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.core.content.FileProvider
import android.text.Editable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject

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
    private lateinit var status: TextView
    private lateinit var watermarkText: EditText
    private lateinit var previewImage: ImageView
    private lateinit var previewHint: TextView
    private lateinit var selectedNameLabel: TextView
    private lateinit var selectedImageNameLabel: TextView
    private lateinit var generateButton: Button
    private var selectedName = "document.pdf"
    private lateinit var imageSelectionStatus: TextView
    private lateinit var imageProtectButton: Button
    private lateinit var dictionaryCodeStatus: TextView
    private var imageScreenActive = false
    private var currentScreen = "home"
    // Immutable recipient snapshot resolved at the moment the protection button is pressed.
    private var activeProtectionRecipient: ForensicRecipientRegistry.Recipient? = null
    private lateinit var licenseStore: LicenseStore
    private var pendingRecipientBackup: ByteArray? = null
    private var processingDialog: AlertDialog? = null
    private var processingBar: ProgressBar? = null
    private var processingLabel: TextView? = null

    companion object {
        private const val PICK_PDF = 101
        private const val PICK_IMAGES = 102
        private const val SHARE_OR_SAVE = 103
        private const val SHARE_OR_SAVE_IMAGE = 104
        private const val PICK_FORENSIC_FILE = 105
        private const val PICK_CROPPED_SCREENSHOT = 107
        private const val EXPORT_RECIPIENT_BACKUP = 108
        private const val IMPORT_RECIPIENT_BACKUP = 109
        private const val STATE_SCREEN = "state_screen"
        private const val STATE_INPUT_URI = "state_input_uri"
        private const val STATE_OUTPUT_URI = "state_output_uri"
        private const val STATE_PROTECTED_IMAGE_URI = "state_protected_image_uri"
        private const val STATE_SELECTED_IMAGE_URIS = "state_selected_image_uris"
        private const val STATE_SELECTED_NAME = "state_selected_name"
        private const val STATE_SELECTED_IMAGE_NAME = "state_selected_image_name"
        private const val STATE_RECIPIENT_TEXT = "state_recipient_text"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // السماح بلقطات الشاشة وتسجيل الشاشة؛ لا نفرض FLAG_SECURE.
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        licenseStore = LicenseStore(this)
        if (licenseStore.status().active) {
            if (savedInstanceState == null) showHome() else restoreScreenState(savedInstanceState)
        } else showLicenseScreen()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 901)
        }
    }

    private fun restoreScreenState(state: Bundle) {
        inputUri = state.getParcelable(STATE_INPUT_URI)
        outputUri = state.getParcelable(STATE_OUTPUT_URI)
        protectedImageUri = state.getParcelable(STATE_PROTECTED_IMAGE_URI)
        selectedName = state.getString(STATE_SELECTED_NAME) ?: "document.pdf"
        selectedImageName = state.getString(STATE_SELECTED_IMAGE_NAME) ?: "image"
        selectedImageUris.clear()
        state.getParcelableArrayList<Uri>(STATE_SELECTED_IMAGE_URIS)?.let { selectedImageUris.addAll(it) }

        when (state.getString(STATE_SCREEN)) {
            "pdf" -> {
                buildPdfScreen()
                watermarkText.setText(state.getString(STATE_RECIPIENT_TEXT).orEmpty())
                selectedNameLabel.text = if (inputUri == null) "اسم الملف: لم يتم اختيار ملف" else "اسم الملف: $selectedName"
                if (inputUri != null) {
                    status.text = "تم اختيار الملف: $selectedName"
                    refreshPreview()
                }
            }
            "images" -> {
                buildImagesScreen()
                watermarkText.setText(state.getString(STATE_RECIPIENT_TEXT).orEmpty())
                selectedImageNameLabel.text = if (selectedImageUris.isEmpty()) "اسم الصورة: لم يتم اختيار صورة" else "اسم الصورة: $selectedImageName"
                updateImageSelectionLabel(selectedImageUris.size)
                if (selectedImageUris.isNotEmpty()) refreshImagePreview()
            }
            "recipients" -> showRecipientRegistryScreen()
            else -> showHome()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SCREEN, currentScreen)
        outState.putParcelable(STATE_INPUT_URI, inputUri)
        outState.putParcelable(STATE_OUTPUT_URI, outputUri)
        outState.putParcelable(STATE_PROTECTED_IMAGE_URI, protectedImageUri)
        outState.putParcelableArrayList(STATE_SELECTED_IMAGE_URIS, ArrayList(selectedImageUris))
        outState.putString(STATE_SELECTED_NAME, selectedName)
        outState.putString(STATE_SELECTED_IMAGE_NAME, selectedImageName)
        if (::watermarkText.isInitialized) outState.putString(STATE_RECIPIENT_TEXT, watermarkText.text?.toString().orEmpty())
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
            text = state.message + (if (state.daysRemaining > 0) "\nالمدة المتبقية: ${state.daysRemaining} يوماً" else "") + (if (state.expiresAt > 0L) "\nتاريخ الانتهاء: " + android.text.format.DateFormat.format("yyyy-MM-dd", state.expiresAt) else "")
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
            setPadding(dp(16), dp(14), dp(16), dp(22))
        }
        scroll.addView(content)

        val pick = primaryButton("اختيار ملف PDF")
        content.addView(pick, matchWrap())
        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/pdf"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_PDF)
        }
        status = valueLabel("")
        content.addView(status)

        previewImage = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = dp(230)
            contentDescription = "معاينة الصفحة الأولى"
        }
        content.addView(previewImage, LinearLayout.LayoutParams(-1, dp(300)).apply {
            bottomMargin = dp(4)
        })
        selectedNameLabel = valueLabel("اسم الملف: لم يتم اختيار ملف").apply {
            setTextColor(Color.rgb(27, 42, 72))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        }
        content.addView(selectedNameLabel)
        previewHint = valueLabel("").apply {
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
        }
        content.addView(previewHint, LinearLayout.LayoutParams(-1, dp(48)))

        content.addView(sectionTitle("3. اسم المستلم"))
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
        watermarkText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        generateButton = primaryButton("إنشاء ومشاركة PDF")
        content.addView(generateButton, matchWrap())
        generateButton.setOnClickListener { prepareOutput() }

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }


    private fun showHome() {
        currentScreen = "home"
        imageScreenActive = false
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(12), dp(24), dp(24))
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        scroll.addView(root, ViewGroup.LayoutParams(-1, -1))
        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.home_brand)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "صورة Ameen Alkazme"
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(22).toFloat()
            }
            clipToOutline = true
            elevation = dp(4).toFloat()
        }, LinearLayout.LayoutParams(dp(220), dp(220)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(8)
        })
        root.addView(TextView(this).apply {
            text = "Ameen Alkazme"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(16, 27, 53))
            gravity = Gravity.CENTER
        }, matchWrap())
        root.addView(TextView(this).apply {
            text = "حماية الصور والمستندات"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(55, 76, 112))
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, dp(10))
        }, matchWrap())
        val licenseStatus = licenseStore.status()
        root.addView(TextView(this).apply {
            text = if (licenseStatus.licensed) "الترخيص مفعل — متبقي ${licenseStatus.daysRemaining} يوماً" else "الفترة المجانية — متبقي ${licenseStatus.daysRemaining} يوماً"
            textSize = 13f
            setTextColor(Color.rgb(20, 125, 80))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        }, matchWrap())
        if (!licenseStatus.active) {
            root.addView(secondaryButton("إدارة الترخيص / إدخال رمز تجديد").apply {
                setOnClickListener { showLicenseScreen() }
            }, matchWrap())
        }
        root.addView(TextView(this).apply {
        }, matchWrap())
        val pdf = primaryButton("حماية ملفات PDF")
        root.addView(pdf, matchWrap())
        pdf.setOnClickListener { buildPdfScreen() }
        val images = primaryButton("حماية الصور")
        root.addView(images, matchWrap())
        images.setOnClickListener { buildImagesScreen() }
        val inspect = coloredSecondaryButton("فحص ملف مسرّب وتحديد المستلم", "#00BFFF", "#009ACD", "#007FA8", Color.WHITE)
        root.addView(inspect, matchWrap())
        inspect.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_FORENSIC_FILE)
        }
        val croppedScreenshotExtract = coloredSecondaryButton("استخراج العلامة من لقطة شاشة مقصوصة", "#00BFFF", "#009ACD", "#007FA8", Color.WHITE)
        root.addView(croppedScreenshotExtract, matchWrap())
        croppedScreenshotExtract.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_CROPPED_SCREENSHOT)
        }
        val registry = coloredSecondaryButton("إدارة سجل المستلمين والمعرفات", "#90EE90", "#66C266", "#4F9D4F", Color.rgb(24, 55, 35))
        root.addView(registry, matchWrap())
        registry.setOnClickListener { showRecipientRegistryScreen() }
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
        val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)); addView(password, matchWrap()); addView(confirmation, matchWrap()) }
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
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "recipient_registry_backup.krb")
                    }
                    startActivityForResult(intent, EXPORT_RECIPIENT_BACKUP)
                } catch (error: Exception) { password.error = error.localizedMessage ?: "تعذر إنشاء النسخة" }
            }
        }
        dialog.show()
    }

    private fun importRecipientBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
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
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)); addView(password, matchWrap()) }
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
                        runOnUiThread { showRecipientRegistryScreen(); toast("تمت استعادة $count مستلماً مع الحفاظ على المعرفات") }
                    } catch (error: Exception) {
                        runOnUiThread {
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
        backupActions.addView(coloredSecondaryButton("نسخ احتياطي مشفر", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply { setOnClickListener { exportRecipientBackup() } }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        backupActions.addView(coloredSecondaryButton("استعادة نسخة", "#32CD32", "#228B22", "#176B17", Color.WHITE).apply { setOnClickListener { importRecipientBackup() } }, LinearLayout.LayoutParams(0, dp(48), 1f))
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
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.rgb(220, 228, 239)) }
                elevation = dp(2).toFloat()
            }
            card.addView(TextView(this@MainActivity).apply { text = recipient.name; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(27, 42, 72)) })
            card.addView(TextView(this@MainActivity).apply {
                text = "المعرف: ${recipient.id}"; textSize = 18f; typeface = Typeface.MONOSPACE
                setTextColor(Color.rgb(20, 90, 70)); setPadding(0, dp(5), 0, dp(5)); setTextIsSelectable(true)
            })
            card.addView(TextView(this@MainActivity).apply {
                text = "الهاتف: ${recipient.phone?.takeIf { it.isNotBlank() } ?: "غير مسجل"}"
                textSize = 14f; setTextColor(Color.rgb(70, 82, 102)); setPadding(0, 0, 0, dp(8))
            })
            val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(secondaryButton("تعديل").apply { setOnClickListener { showRecipientRegistryScreen(recipient) } }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) })
            actions.addView(secondaryButton("حذف").apply {
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("حذف المستلم")
                        .setMessage("سيُحذف ربط الاسم بالمعرف، ولن يُعاد استخدام هذا المعرف لاحقاً. هل تريد المتابعة؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            try { store.deleteRecipient(recipient.id); showRecipientRegistryScreen(); toast("تم حذف المستلم وحجز معرفه نهائياً") }
                            catch (error: Exception) { toast(error.localizedMessage ?: "تعذر حذف المستلم") }
                        }.show()
                }
            }, LinearLayout.LayoutParams(0, dp(46), 1f))
            card.addView(actions); list.addView(card, matchWrap())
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
        // Header labels removed as requested.

        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = false
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(22))
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        scroll.addView(content, ViewGroup.LayoutParams(-1, -1))
        val pick = primaryButton("اختيار صورة")
        content.addView(pick, matchWrap())
        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_IMAGES)
        }
        imageSelectionStatus = valueLabel("")
        content.addView(imageSelectionStatus)

        imagePreviewImage = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = dp(220)
            contentDescription = "معاينة الصورة الأصلية"
        }
        content.addView(imagePreviewImage, LinearLayout.LayoutParams(-1, dp(300)).apply {
            bottomMargin = dp(4)
        })
        selectedImageNameLabel = valueLabel("اسم الصورة: لم يتم اختيار صورة").apply {
            setTextColor(Color.rgb(27, 42, 72))
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
        }
        content.addView(selectedImageNameLabel)
        imagePreviewHint = valueLabel("")
        content.addView(imagePreviewHint)

        content.addView(sectionTitle("3. اسم المستلم"))
        watermarkText = EditText(this).apply {
            textSize = 17f
            minLines = 1
            maxLines = 2
            hint = ""
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(Color.WHITE)
        }
        content.addView(watermarkText, matchWrap())
        watermarkText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshImagePreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        imageProtectButton = primaryButton("إنشاء ومشاركة الصورة")
        content.addView(imageProtectButton, matchWrap())
        imageProtectButton.setOnClickListener { prepareImagesOutput(imageSelectionStatus, imageProtectButton) }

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
                // Preview stays visually unchanged; the forensic signal is applied only to exported output.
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
                val canvas = Canvas(bitmap!!)
                canvas.drawColor(Color.WHITE)
                page.render(bitmap!!, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                // Keep the preview pristine; watermarking is performed only for exported copies.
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
        setPadding(dp(2), dp(12), dp(2), dp(7))
    }

    private fun valueLabel(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(Color.rgb(37, 99, 235))
        setPadding(dp(3), dp(4), dp(3), dp(8))
    }

    private fun primaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 14f; isAllCaps = false; setTextColor(Color.WHITE)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(76, 142, 255), Color.rgb(25, 83, 205))).apply {
            cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.rgb(22, 73, 180))
        }
        elevation = dp(5).toFloat(); minHeight = dp(50)
    }

    private fun secondaryButton(text: String) = Button(this).apply {
        this.text = text; textSize = 13f; isAllCaps = false; setTextColor(Color.rgb(27, 42, 72))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(250, 252, 255), Color.rgb(211, 224, 243))).apply {
            cornerRadius = dp(15).toFloat(); setStroke(dp(1), Color.rgb(185, 201, 224))
        }
        elevation = dp(3).toFloat(); minHeight = dp(44)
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

    private fun beginProcessing(message: String, title: String = "جارٍ إنشاء النسخة المحمية") {
        val label = TextView(this).apply { text = message; textSize = 14f; setTextColor(Color.rgb(35, 48, 72)); setPadding(dp(4), dp(4), dp(4), dp(12)) }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = 0 }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(12)); addView(label, matchWrap()); addView(bar, matchWrap()) }
        processingLabel = label; processingBar = bar
        processingDialog = AlertDialog.Builder(this).setTitle(title).setView(body).setCancelable(false).create()
        processingDialog?.show()
    }

    private fun updateProcessing(percent: Int, message: String) {
        runOnUiThread { processingBar?.progress = percent.coerceIn(0, 100); processingLabel?.text = message }
    }

    private fun endProcessing() {
        runOnUiThread { processingDialog?.dismiss(); processingDialog = null; processingBar = null; processingLabel = null }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(8)
    }

    private fun simpleListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = onChange(progress)
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) {
            if (requestCode == EXPORT_RECIPIENT_BACKUP) pendingRecipientBackup = null
            return
        }
        if (requestCode == EXPORT_RECIPIENT_BACKUP && data.data != null) {
            val bytes = pendingRecipientBackup
            pendingRecipientBackup = null
            if (bytes != null) {
                try {
                    contentResolver.openOutputStream(data.data!!, "w")?.use { it.write(bytes) }
                        ?: throw IllegalStateException("تعذر فتح ملف النسخة للحفظ")
                    toast("تم حفظ النسخة الاحتياطية المشفرة")
                } catch (error: Exception) { toast("تعذر حفظ النسخة: ${error.localizedMessage ?: "خطأ غير معروف"}") }
            }
            return
        }
        if (requestCode == IMPORT_RECIPIENT_BACKUP && data.data != null) {
            promptRecipientBackupPassword(data.data!!)
            return
        }
        if (requestCode == SHARE_OR_SAVE && data.data != null) {
            saveSharedPdfTo(data.data!!)
            return
        }
        if (requestCode == SHARE_OR_SAVE_IMAGE && data.data != null) {
            saveSharedImageTo(data.data!!)
            return
        }
        if (requestCode == PICK_FORENSIC_FILE && data.data != null) {
            inspectForensicFile(data.data!!)
            return
        }
        if (requestCode == PICK_CROPPED_SCREENSHOT && data.data != null) {
            extractCroppedScreenshotForensicMark(data.data!!)
            return
        }
        if (requestCode == PICK_IMAGES && data.data != null) {
            val uri = data.data!!
            selectedImageUris.clear()
            selectedImageUris.add(uri)
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            selectedImageName = queryDisplayName(uri) ?: "image"
            selectedImageNameLabel.text = "اسم الصورة: $selectedImageName"
            updateImageSelectionLabel(1)
            refreshImagePreview()
            return
        }
        if (requestCode == PICK_PDF && data.data != null) {
            val uri = data.data!!
            inputUri = uri
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            selectedName = queryDisplayName(uri) ?: "document.pdf"
            selectedNameLabel.text = "اسم الملف: $selectedName"
            status.text = "تم اختيار الملف: $selectedName"
            previewHint.text = "جارٍ إنشاء المعاينة..."
            refreshPreview()
        }
    }

    private fun inspectForensicFile(uri: Uri, croppedScreenshot: Boolean = false) {
        val title = if (croppedScreenshot) "جارٍ تحليل لقطة الشاشة" else "جارٍ فحص الملف"
        statusMessage("جارٍ فحص الملف والبحث عن البصمة المكانية...")
        beginProcessing("تهيئة محرك الاستخراج...", title)
        executor.execute {
            var found: ForensicSpatialEngine.ScanResult? = null
            var pagesChecked = 0
            var failure: String? = null
            try {
                val mime = contentResolver.getType(uri).orEmpty()
                val isPdf = mime == "application/pdf" || queryDisplayName(uri)?.endsWith(".pdf", true) == true
                if (isPdf) {
                    updateProcessing(3, "فتح ملف PDF وقراءة عدد الصفحات...")
                    val pfd = contentResolver.openFileDescriptor(uri, "r")
                        ?: throw IllegalStateException("تعذر فتح ملف PDF")
                    val renderer = PdfRenderer(pfd)
                    try {
                        if (renderer.pageCount == 0) throw IllegalStateException("ملف PDF لا يحتوي على صفحات")
                        for (index in 0 until renderer.pageCount) {
                            val pageBase = 8 + (index * 88 / renderer.pageCount)
                            val pageEnd = 8 + ((index + 1) * 88 / renderer.pageCount)
                            val pageSpan = max(1, pageEnd - pageBase)
                            updateProcessing(pageBase, "تجهيز الصفحة ${index + 1} من ${renderer.pageCount}...")
                            val page = renderer.openPage(index)
                            try {
                                val bitmap = renderForensicPage(page, 2400)
                                try {
                                    pagesChecked++
                                    updateProcessing(pageBase, "تحليل البصمة في الصفحة ${index + 1}...")
                                    found = ForensicSpatialEngine.extract(bitmap) { percent ->
                                        updateProcessing(
                                            pageBase + (percent * pageSpan / 100),
                                            "تحليل الصفحة ${index + 1} من ${renderer.pageCount}: ${percent}%"
                                        )
                                    }
                                    if (found != null) break
                                } finally { bitmap.recycle() }
                            } finally { page.close() }
                        }
                    } finally { renderer.close(); pfd.close() }
                } else {
                    updateProcessing(8, if (croppedScreenshot) "قراءة لقطة الشاشة..." else "قراءة الصورة...")
                    val bitmap = decodeImageBitmap(uri, 2400)
                        ?: throw IllegalStateException("تعذر قراءة الصورة")
                    try {
                        pagesChecked = 1
                        updateProcessing(18, "تحليل مواضع العلامة المحتملة...")
                        found = ForensicSpatialEngine.extract(bitmap) { percent ->
                            updateProcessing(
                                18 + percent * 78 / 100,
                                "تقدم تحليل الصورة: ${percent}%"
                            )
                        }
                    } finally { bitmap.recycle() }
                }
            } catch (error: Exception) {
                failure = error.localizedMessage ?: error.javaClass.simpleName
            }
            val result = found
            val checked = pagesChecked
            val errorText = failure
            runOnUiThread {
                endProcessing()
                val message = when {
                    result != null -> {
                        val recipient = ForensicRecipientRegistry(this).findById(result.recipientId)
                        "تم العثور على بصمة مؤكدة.\nالمعرف: ${result.recipientId}\nالمستلم: ${recipient?.name ?: "غير موجود في السجل المحلي"}\nالهاتف: ${recipient?.phone?.takeIf { it.isNotBlank() } ?: "غير مسجل"}\nالثقة: ${(result.confidence * 100).toInt()}%\nالنسخ المصححة: ${result.correctedCopies}\nالصفحات/الصور المفحوصة: $checked"
                    }
                    errorText != null -> "تعذر إكمال الفحص: $errorText"
                    else -> "لم يتم العثور على تطابق موثوق.\nعدد الصفحات/الصور المفحوصة: $checked\nقد تكون مساحة القص أصغر من الحد المطلوب أو تعرضت الإشارة لتغيير شديد."
                }
                AlertDialog.Builder(this)
                    .setTitle(if (result != null) "تم التعرف على البصمة" else "نتيجة الفحص")
                    .setMessage(message)
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }
    }

    private fun extractCroppedScreenshotForensicMark(uri: Uri) =
        inspectForensicFile(uri, croppedScreenshot = true)

    private fun statusMessage(message: String) {
        if (::status.isInitialized && currentScreen == "pdf") status.text = message
        if (::imageSelectionStatus.isInitialized && imageScreenActive) imageSelectionStatus.text = message
    }

    private fun renderForensicPage(page: PdfRenderer.Page, maxDimension: Int): Bitmap {
        val scale = min(300f / 72f, maxDimension.toFloat() / max(page.width, page.height).toFloat())
        val width = max(1, (page.width * scale).toInt())
        val height = max(1, (page.height * scale).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }
    private fun updateImageSelectionLabel(count: Int) {
        if (::imageSelectionStatus.isInitialized && imageScreenActive) {
            imageSelectionStatus.text = if (count == 0) "" else "تم اختيار صورة واحدة: $selectedImageName"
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
        // Resolve both the registered name and its permanent ID exactly once per protection action.
        // The next protection action resolves again, so changing the name cannot reuse a prior ID.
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

    private fun prepareImagesOutput(imageStatus: TextView, button: Button) {
        if (!validateRecipientBeforeProtection()) return
        if (!ensureLicense()) return
        val sourceUri = selectedImageUris.firstOrNull() ?: run {
            toast("اختر صورة أولاً")
            return
        }
        val recipientId = activeProtectionRecipient?.id ?: run {
            toast("تعذر تثبيت معرف المستلم لهذه العملية")
            return
        }
        button.isEnabled = false
        imageStatus.text = "جارٍ تجهيز الصورة..."
        beginProcessing("بدء حماية الصورة")
        executor.execute {
            var original: Bitmap? = null
            var marked: Bitmap? = null
            try {
                updateProcessing(8, "قراءة الصورة وتجهيزها...")
                original = decodeImageBitmap(sourceUri, imageProcessingMaxDimension())
                    ?: throw IllegalStateException("تعذر فك ترميز الصورة")
                updateProcessing(35, "زرع المعرف الجنائي الثابت...")
                marked = ForensicSpatialEngine.embed(original, recipientId)
                val sourceMime = contentResolver.getType(sourceUri).orEmpty()
                val isPng = sourceMime == "image/png" || selectedImageName.endsWith(".png", true)
                val extension = if (isPng) ".png" else ".jpg"
                val outputFile = File(cacheDir, "protected_${System.currentTimeMillis()}$extension")
                updateProcessing(62, "حفظ النسخة المحمية...")
                FileOutputStream(outputFile).use { stream ->
                    val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (!marked!!.compress(format, 98, stream)) {
                        throw IllegalStateException("تعذر حفظ النسخة المحمية")
                    }
                }
                updateProcessing(90, "اكتمل حفظ الصورة المحمية...")
                val resultUri = FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", outputFile
                )
                updateProcessing(100, "اكتمل إنشاء الصورة المحمية")
                runOnUiThread {
                    endProcessing()
                    button.isEnabled = true
                    protectedImageUri = resultUri
                    imageStatus.text = "اكتملت حماية الصورة — جاهزة للمشاركة"
                    shareImage(resultUri)
                }
            } catch (error: Exception) {
                val message = error.localizedMessage ?: "خطأ غير معروف"
                runOnUiThread {
                    endProcessing()
                    button.isEnabled = true
                    imageStatus.text = "فشلت الحماية: $message"
                    AlertDialog.Builder(this)
                        .setTitle("تعذر حماية الصورة")
                        .setMessage(message)
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            } finally {
                original?.recycle()
                marked?.recycle()
            }
        }
    }
    private fun shareImage(uri: Uri) {
        // Keep the original filename in the share metadata and use the actual output MIME type.
        val name = selectedImageName
        val mimeType = contentResolver.getType(uri)
            ?.takeIf { it.startsWith("image/") }
            ?: selectedImageUris.firstOrNull()?.let { contentResolver.getType(it) }
                ?.takeIf { it.startsWith("image/") }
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

    private fun saveIntoKhatmFolder(
        sources: List<Uri>,
        fileNames: List<String>,
        mimeType: String,
        onComplete: (Int, Int) -> Unit
    ) {
        if (sources.isEmpty() || sources.size != fileNames.size) {
            toast("لا توجد ملفات جاهزة للحفظ")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val createIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
                putExtra(Intent.EXTRA_TITLE, fileNames.first())
            }
            startActivityForResult(createIntent, if (mimeType == "application/pdf") SHARE_OR_SAVE else SHARE_OR_SAVE_IMAGE)
            toast("اختر مجلد الحفظ في نافذة الهاتف")
            return
        }
        executor.execute {
            var saved = 0
            for (index in sources.indices) {
                var destination: Uri? = null
                try {
                    val outputName = nextAvailableDisplayName(fileNames[index], mimeType)
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, outputName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "أرشيف نظام الحماية/" + if (mimeType == "application/pdf") "المستندات/" else "الصور/")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    destination = contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                        ?: throw IllegalStateException("تعذر إنشاء الملف في مجلد التنزيلات")
                    val input = contentResolver.openInputStream(sources[index])
                        ?: throw IllegalStateException("تعذر قراءة الملف المصدر")
                    val output = contentResolver.openOutputStream(destination, "w")
                        ?: throw IllegalStateException("تعذر فتح الملف للحفظ")
                    input.use { src -> output.use { dst -> src.copyTo(dst) } }
                    val completed = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    contentResolver.update(destination, completed, null, null)
                    saved++
                } catch (_: Exception) {
                    if (destination != null) {
                        try { contentResolver.delete(destination, null, null) } catch (_: Exception) {}
                    }
                }
            }
            runOnUiThread { onComplete(saved, sources.size) }
        }
    }

    private fun nextAvailableDisplayName(requestedName: String, mimeType: String): String {
        val dot = requestedName.lastIndexOf('.')
        val base = if (dot > 0) requestedName.substring(0, dot) else requestedName
        val extension = if (dot > 0) requestedName.substring(dot) else ""
        val relativePath = "أرشيف نظام الحماية/" + if (mimeType == "application/pdf") "المستندات/" else "الصور/"
        var candidate = requestedName
        var index = 1
        while (true) {
            val cursor = contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(candidate, relativePath),
                null
            )
            val exists = cursor?.use { it.moveToFirst() } ?: false
            if (!exists) return candidate
            candidate = "$base ($index)$extension"
            index++
        }
    }

    private fun saveSharedImageTo(destination: Uri) {
        val source = protectedImageUri ?: run {
            toast("لا توجد صورة محمية جاهزة للحفظ")
            return
        }
        executor.execute {
            try {
                val input = contentResolver.openInputStream(source)
                    ?: throw IllegalStateException("تعذر فتح الصورة المحمية")
                val output = contentResolver.openOutputStream(destination, "w")
                    ?: throw IllegalStateException("تعذر إنشاء ملف الصورة")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                runOnUiThread {
                    imageSelectionStatus.text = "تم حفظ الصورة المحمية بنجاح"
                    toast("تم حفظ الصورة المحمية بنجاح")
                }
            } catch (e: Exception) {
                runOnUiThread { toast("تعذر حفظ الصورة: ${e.localizedMessage ?: "خطأ غير معروف"}") }
            }
        }
    }

    private fun imageProcessingMaxDimension(): Int {
        // Raise the working resolution on devices with sufficient heap, while keeping
        // a conservative pixel budget to reduce the risk of out-of-memory failures.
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
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: throw IllegalStateException("تعذر فتح ملف الصورة")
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
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IllegalStateException("تعذر فك ترميز الصورة")

        val rotation = try {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        } catch (_: Exception) { 0 }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }


    private fun shareImages(uris: ArrayList<Uri>) {
        if (uris.isEmpty()) { toast("لم يتم إنشاء صور"); return }
        val names = uris.indices.map { index ->
            if (index == 0) selectedImageName else queryDisplayName(uris[index]) ?: "image_${index + 1}"
        }
        val mimeTypes = uris.map { uri ->
            contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/*"
        }.distinct()
        val mimeType = if (mimeTypes.size == 1) mimeTypes.first() else "image/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris[0])
                clipData = ClipData.newUri(contentResolver, names[0], uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newUri(contentResolver, names[0], uris[0])
                for (i in 1 until uris.size) clipData?.addItem(ClipData.Item(uris[i]))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, uris)
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, ArrayList(names))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, names[0], uris[0])
            for (i in 1 until uris.size) clipData?.addItem(ClipData.Item(uris[i]))
        }
        startActivity(Intent.createChooser(intent, "مشاركة الصور المحمية").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent))
        })
    }


    private fun prepareOutput() {
        if (!validateRecipientBeforeProtection()) return
        if (!ensureLicense()) return
        val sourceUri = inputUri ?: run {
            toast("اختر ملف PDF أولاً")
            return
        }
        val recipientId = activeProtectionRecipient?.id ?: run {
            toast("تعذر تثبيت معرف المستلم لهذه العملية")
            return
        }
        generateButton.isEnabled = false
        status.text = "جارٍ تجهيز ملف PDF..."
        beginProcessing("بدء حماية ملف PDF")
        executor.execute {
            var sourcePfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            var sourceCopy: File? = null
            var outputFile: File? = null
            var pdfDocument: PDDocument? = null
            try {
                updateProcessing(4, "نسخ ملف PDF إلى مساحة العمل...")
                val sourceFile = File(cacheDir, "source_${System.currentTimeMillis()}.pdf")
                sourceCopy = sourceFile
                contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(sourceFile).use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("تعذر قراءة ملف PDF الأصلي")

                val sourceDescriptor = ParcelFileDescriptor.open(sourceFile, ParcelFileDescriptor.MODE_READ_ONLY)
                sourcePfd = sourceDescriptor
                val pdfRenderer = PdfRenderer(sourceDescriptor)
                renderer = pdfRenderer
                if (pdfRenderer.pageCount == 0) throw IllegalStateException("ملف PDF لا يحتوي على صفحات")

                PDFBoxResourceLoader.init(applicationContext)
                val document = PDDocument.load(sourceFile)
                pdfDocument = document
                if (document.numberOfPages != pdfRenderer.pageCount) {
                    throw IllegalStateException("تعذر مطابقة صفحات PDF بين محركي القراءة")
                }

                for (index in 0 until pdfRenderer.pageCount) {
                    updateProcessing(8 + ((index.toDouble() / pdfRenderer.pageCount) * 52).toInt(),
                        "زرع البصمة في الصفحة ${index + 1} من ${pdfRenderer.pageCount}...")
                    val pdfPage = document.getPage(index)
                    val rotation = ((pdfPage.rotation % 360) + 360) % 360
                    if (rotation != 0) {
                        throw IllegalStateException(
                            "الصفحة ${index + 1} مدوّرة بزاوية ${rotation}°. أوقفنا الحماية لتجنب وضع البصمة في موضع خاطئ."
                        )
                    }
                    val pageBox = pdfPage.cropBox
                    val renderPage = pdfRenderer.openPage(index)
                    var originalBitmap: Bitmap? = null
                    var markedBitmap: Bitmap? = null
                    var overlayBitmap: Bitmap? = null
                    try {
                        // 2000px bounds memory use while retaining enough spatial detail for the marker.
                        val original = renderForensicPage(renderPage, 2000)
                        originalBitmap = original
                        val marked = ForensicSpatialEngine.embed(original, recipientId)
                        markedBitmap = marked
                        val overlay = Bitmap.createBitmap(
                            marked.width, marked.height, Bitmap.Config.ARGB_8888
                        )
                        overlayBitmap = overlay
                        overlay.eraseColor(Color.TRANSPARENT)
                        // Compare one row at a time to keep temporary memory bounded.
                        val beforePixels = IntArray(marked.width)
                        val afterPixels = IntArray(marked.width)
                        val overlayPixels = IntArray(marked.width)
                        for (y in 0 until marked.height) {
                            if (y % 64 == 0) {
                                val pageStart = 8 + (index * 52 / pdfRenderer.pageCount)
                                val pageEnd = 8 + ((index + 1) * 52 / pdfRenderer.pageCount)
                                val rowProgress = y * (pageEnd - pageStart) / marked.height
                                updateProcessing(
                                    pageStart + rowProgress,
                                    "إعداد طبقة البصمة للصفحة ${index + 1} من ${pdfRenderer.pageCount}..."
                                )
                            }
                            original.getPixels(beforePixels, 0, marked.width, 0, y, marked.width, 1)
                            marked.getPixels(afterPixels, 0, marked.width, 0, y, marked.width, 1)
                            for (x in 0 until marked.width) {
                                val before = beforePixels[x]
                                val after = afterPixels[x]
                                overlayPixels[x] = if (before != after) after or (0xFF shl 24) else Color.TRANSPARENT
                            }
                            overlay.setPixels(overlayPixels, 0, marked.width, 0, y, marked.width, 1)
                        }
                        val pngBytes = ByteArrayOutputStream().use { stream ->
                            if (!overlay.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                                throw IllegalStateException("تعذر إنشاء طبقة البصمة للصفحة ${index + 1}")
                            }
                            stream.toByteArray()
                        }
                        val image = PDImageXObject.createFromByteArray(
                            document, pngBytes, "forensic-overlay-${index + 1}"
                        )
                        PDPageContentStream(
                            document, pdfPage, PDPageContentStream.AppendMode.APPEND, true, true
                        ).use { content ->
                            content.drawImage(image, pageBox.lowerLeftX, pageBox.lowerLeftY, pageBox.width, pageBox.height)
                        }
                    } finally {
                        overlayBitmap?.recycle()
                        markedBitmap?.recycle()
                        originalBitmap?.recycle()
                        renderPage.close()
                    }
                }

                updateProcessing(62, "حفظ ملف PDF المحمي...")
                val generatedFile = File(cacheDir, "protected_${System.currentTimeMillis()}.pdf")
                outputFile = generatedFile
                document.save(generatedFile)
                document.close()
                pdfDocument = null

                val resultUri = FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", generatedFile
                )
                updateProcessing(100, "اكتمل إنشاء ملف PDF المحمي")
                runOnUiThread {
                    endProcessing()
                    generateButton.isEnabled = true
                    outputUri = resultUri
                    status.text = "اكتملت حماية PDF وأصبح الملف جاهزاً للمشاركة"
                    shareOutput()
                }
            } catch (error: Exception) {
                try { pdfDocument?.close() } catch (_: Exception) {}
                outputFile?.delete()
                val message = error.localizedMessage ?: "خطأ غير معروف"
                runOnUiThread {
                    endProcessing()
                    generateButton.isEnabled = true
                    status.text = "فشلت حماية PDF: $message"
                    AlertDialog.Builder(this)
                        .setTitle("تعذر حماية ملف PDF")
                        .setMessage(message)
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            } finally {
                try { pdfDocument?.close() } catch (_: Exception) {}
                try { renderer?.close() } catch (_: Exception) {}
                try { sourcePfd?.close() } catch (_: Exception) {}
                sourceCopy?.delete()
            }
        }
    }
    private fun shareOutput() {
        val uri = outputUri
        if (uri == null) {
            toast("أنشئ النسخة أولاً")
            return
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, selectedName, uri)
        }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri))
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(selectedName))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "application/pdf")
            putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "المستندات")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, selectedName, uri)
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
                runOnUiThread {
                    status.text = "تم حفظ الملف باسم: " + selectedName
                    toast("تم حفظ نسخة PDF بنجاح")
                }
            } catch (e: Exception) {
                runOnUiThread { toast("تعذر الحفظ: " + (e.localizedMessage ?: "خطأ غير معروف")) }
            }
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onBackPressed() {
        if (currentScreen != "home") {
            showHome()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        previewRequest.incrementAndGet()
        imagePreviewRequest.incrementAndGet()
        executor.shutdown()
        previewExecutor.shutdownNow()
        processingDialog?.dismiss()
        processingDialog = null
        super.onDestroy()
    }
}
