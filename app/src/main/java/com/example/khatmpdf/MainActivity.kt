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
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.os.Environment
import android.content.ContentValues
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.os.Build
import android.graphics.PorterDuff
import androidx.exifinterface.media.ExifInterface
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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import androidx.core.content.FileProvider
import kotlin.math.max
import kotlin.math.min

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()

    private val fingerprintColors = listOf(
        "أحمر داكن" to "#8E0000", "أحمر" to "#D32F2F", "قرمزي" to "#C2185B", "وردي" to "#E91E63", "مرجاني" to "#FF6F61",
        "برتقالي داكن" to "#E65100", "برتقالي" to "#F57C00", "كهرماني" to "#FF8F00", "ذهبي" to "#D4A017", "أصفر داكن" to "#B59B00",
        "زيتوني" to "#727B18", "أخضر زيتوني" to "#556B2F", "أخضر داكن" to "#1B5E20", "أخضر" to "#2E7D32", "زمردي" to "#008F68",
        "نعناعي داكن" to "#00897B", "فيروزي" to "#0097A7", "سماوي داكن" to "#0085A1", "سماوي" to "#00ACC1", "تركوازي" to "#26A69A",
        "أزرق داكن" to "#0D47A1", "أزرق" to "#1565C0", "أزرق ملكي" to "#304FFE", "نيلي" to "#3949AB", "كحلي" to "#172554",
        "بنفسجي داكن" to "#4A148C", "بنفسجي" to "#6A1B9A", "أرجواني" to "#8E24AA", "موف" to "#AB47BC", "لافندر" to "#7E57C2",
        "بني داكن" to "#4E342E", "بني" to "#795548", "نحاسي" to "#A65E2E", "صدئي" to "#A84300", "رمادي فحمي" to "#37474F",
        "رمادي داكن" to "#546E7A", "رمادي" to "#757575", "رمادي فاتح" to "#9E9E9E", "فضي" to "#90A4AE", "أسود مزرق" to "#263238",
        "أحمر طوبي" to "#A94442", "وردي غباري" to "#AD6A75", "خوخي" to "#D9826B", "مشمشي" to "#E6A15C", "خردلي" to "#9A7B16",
        "أخضر غابي" to "#2F5D50", "أخضر بحري" to "#00695C", "أزرق فولاذي" to "#456990", "أزرق محيطي" to "#22577A", "أرجواني داكن" to "#5E2750"
    )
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
    private lateinit var alphaLabel: TextView
    private lateinit var alphaSeek: SeekBar
    private lateinit var generateButton: Button
    private var selectedName = "document.pdf"
    private var isGenerating = false
    private lateinit var imagePreviewContainer: LinearLayout
    private lateinit var imageSelectionStatus: TextView
    private lateinit var imageProtectButton: Button
    private lateinit var dictionaryCodeStatus: TextView
    private var imageScreenActive = false
    private var currentScreen = "home"
    private lateinit var licenseStore: LicenseStore
    private var pendingRecipientExport = false
    private var recipientCountLabel: TextView? = null

    companion object {
        private const val PICK_PDF = 101
        private const val PICK_IMAGES = 102
        private const val SHARE_OR_SAVE = 103
        private const val SHARE_OR_SAVE_IMAGE = 104
        private const val PICK_FORENSIC_FILE = 105
        private const val PICK_CROPPED_SCREENSHOT = 107
        private const val PICK_RECIPIENT_REGISTRY = 108
        private const val REQUEST_RECIPIENT_STORAGE = 109
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // السماح بلقطات الشاشة وتسجيل الشاشة؛ لا نفرض FLAG_SECURE.
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        licenseStore = LicenseStore(this)
        if (licenseStore.status().active) showHome() else showLicenseScreen()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 901)
        }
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
        status = valueLabel("لم يتم اختيار ملف بعد")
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
        previewHint = valueLabel("اختر ملف PDF لعرض المعاينة").apply {
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
        }
        content.addView(previewHint, LinearLayout.LayoutParams(-1, dp(48)))

        content.addView(sectionTitle("3. معرّف المستلم"))
        watermarkText = EditText(this).apply {
            textSize = 17f
            setSingleLine(false)
            minLines = 1
            maxLines = 2
            hint = "أدخل اسم المستلم أو معرّفه"
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(Color.WHITE)
        }
        content.addView(watermarkText, matchWrap())
        dictionaryCodeStatus = valueLabel("")
        content.addView(dictionaryCodeStatus)
        updateDictionaryCodeStatus()
        watermarkText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateDictionaryCodeStatus()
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
            text = "اختر نوع الملف الذي تريد حمايته"
            textSize = 16f
            setTextColor(Color.rgb(90, 103, 125))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(28))
        }, matchWrap())
        val pdf = primaryButton("حماية ملفات PDF")
        root.addView(pdf, matchWrap())
        pdf.setOnClickListener { buildPdfScreen() }
        val images = primaryButton("حماية الصور")
        root.addView(images, matchWrap())
        images.setOnClickListener { buildImagesScreen() }
        val inspect = secondaryButton("فحص ملف مسرّب وتحديد المستلم")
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
        val croppedScreenshotExtract = secondaryButton("استخراج العلامة من لقطة شاشة مقصوصة")
        root.addView(croppedScreenshotExtract, matchWrap())
        croppedScreenshotExtract.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, PICK_CROPPED_SCREENSHOT)
        }
        val dictionary = secondaryButton("إدارة قاموس البصمات اللونية")
        root.addView(dictionary, matchWrap())
        dictionary.setOnClickListener { showWatermarkSymbolDictionaryScreen() }
        setContentView(scroll)
    }

    private fun exportRecipientRegistry() {
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.P &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingRecipientExport = true
            requestPermissions(
                arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_RECIPIENT_STORAGE
            )
            return
        }
        try {
            val count = ForensicRecipientStore(this).exportArchive()
            recipientCountLabel?.text = "عدد المستلمين المسجلين حالياً: $count"
            toast("تم تحديث سجل المستلمين: $count سجلاً")
        } catch (error: Exception) {
            toast("تعذر حفظ السجل: ${error.localizedMessage ?: "تحقق من إذن التخزين ومساحة الهاتف"}")
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECIPIENT_STORAGE) {
            val shouldExport = pendingRecipientExport
            pendingRecipientExport = false
            if (shouldExport && grantResults.isNotEmpty() &&
                grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                exportRecipientRegistry()
            } else if (shouldExport) {
                toast("لم يُمنح إذن التخزين؛ لم يتم إنشاء النسخة الاحتياطية")
            }
        }
    }

    private fun watermarkSymbolDictionary(): LinkedHashMap<String, String> {
        val json = getSharedPreferences("fingerprint_dictionary", MODE_PRIVATE)
            .getString("entries", "{}") ?: "{}"
        val result = linkedMapOf<String, String>()
        try {
            val obj = JSONObject(json)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                result[key] = obj.optString(key)
            }
        } catch (_: Exception) {}
        return result
    }

    private fun saveWatermarkSymbolDictionary(entries: Map<String, String>) {
        val obj = JSONObject()
        entries.forEach { (label, code) -> obj.put(label, code) }
        getSharedPreferences("fingerprint_dictionary", MODE_PRIVATE)
            .edit().putString("entries", obj.toString()).apply()
    }

    private fun watermarkSymbolForText(watermark: String): String? {
        val normalized = watermark.trim().replace(Regex("\\s+"), " ")
        return watermarkSymbolDictionary()[normalized]
    }

    private fun colorForWatermark(watermark: String): Int? {
        val value = watermarkSymbolForText(watermark) ?: return null
        return try {
            if (!Regex("^#[0-9A-Fa-f]{6}$").matches(value)) null else Color.parseColor(value)
        } catch (_: Exception) { null }
    }

    private fun updateDictionaryCodeStatus() {
        if (!::dictionaryCodeStatus.isInitialized || !::watermarkText.isInitialized) return
        val label = watermarkText.text.toString().trim().replace(Regex("\\s+"), " ")
        dictionaryCodeStatus.text = if (label.isBlank()) {
            "أدخل اسم المستلم أو معرّفه"
        } else {
            "سيُنشأ معرّف جنائي فريد لهذا المستلم وتُدمج علامته داخل تفاصيل المحتوى دون تغيير مظهر الصفحة"
        }
        dictionaryCodeStatus.setTextColor(Color.rgb(20, 125, 80))
    }

    private fun showWatermarkSymbolDictionaryScreen() {
        currentScreen = "dictionary"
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

        val recipientStore = ForensicRecipientStore(this)
        recipientCountLabel = TextView(this).apply {
            text = "عدد المستلمين المسجلين حالياً: ${recipientStore.allTokens().size}"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(20, 90, 70))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }
        content.addView(recipientCountLabel, matchWrap())
        content.addView(primaryButton("تحديث النسخة الاحتياطية الآن").apply {
            setOnClickListener { exportRecipientRegistry() }
        }, matchWrap())
        content.addView(secondaryButton("استيراد سجل مستلمين محفوظ").apply {
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivityForResult(intent, PICK_RECIPIENT_REGISTRY)
            }
        }, matchWrap())

        content.addView(primaryButton("إضافة مستلم ولون").apply {
            setOnClickListener { showWatermarkSymbolMappingDialog(null, null) }
        }, matchWrap())
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(sectionTitle("المستلمون والألوان المحفوظة"))
        content.addView(listContainer, matchWrap())
        val entries = watermarkSymbolDictionary()
        if (entries.isEmpty()) {
            listContainer.addView(valueLabel("لا توجد مستلمون مسجلون بعد. أضف أول مستلم واختر لونه."))
        } else {
            entries.forEach { (label, code) ->
                val card = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    setBackgroundColor(Color.WHITE)
                }
                card.addView(TextView(this@MainActivity).apply {
                    text = "النص الأصلي: $label"
                    textSize = 15f
                    setTextColor(Color.rgb(27, 42, 72))
                })
                card.addView(TextView(this@MainActivity).apply {
                    text = "لون البصمة: $code"
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(try { Color.parseColor(code) } catch (_: Exception) { Color.rgb(170, 75, 45) })
                    setPadding(0, dp(6), 0, dp(8))
                })
                val actions = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(secondaryButton("تعديل").apply {
                    setOnClickListener { showWatermarkSymbolMappingDialog(label, code) }
                }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) })
                actions.addView(secondaryButton("حذف").apply {
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("حذف ربط المستلم")
                            .setMessage("هل تريد حذف هذا الربط من القاموس؟")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("حذف") { _, _ ->
                                val updated = watermarkSymbolDictionary()
                                updated.remove(label)
                                saveWatermarkSymbolDictionary(updated)
                                showWatermarkSymbolDictionaryScreen()
                            }.show()
                    }
                }, LinearLayout.LayoutParams(0, dp(46), 1f))
                card.addView(actions)
                listContainer.addView(card, matchWrap())
                listContainer.addView(View(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(1, dp(10))
                })
            }
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun showWatermarkSymbolMappingDialog(existingLabel: String?, existingCode: String?) {
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val labelInput = EditText(this@MainActivity).apply {
            hint = "اسم المستلم أو معرّفه"
            setText(existingLabel.orEmpty())
            minLines = 1
            maxLines = 2
            gravity = Gravity.TOP or Gravity.START
        }
        var selectedHex = existingCode?.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) }
            ?: fingerprintColors.first().second
        val selectedColorLabel = TextView(this@MainActivity).apply {
            text = "اللون المختار: $selectedHex"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(selectedHex))
            setPadding(0, dp(10), 0, dp(10))
        }
        fields.addView(labelInput, matchWrap())
        fields.addView(secondaryButton("اختيار لون من قائمة الـ 50 لوناً").apply {
            setOnClickListener {
                val items = fingerprintColors.map { "${it.first} • ${it.second}" }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("اختر لون البصمة")
                    .setItems(items) { _, which ->
                        selectedHex = fingerprintColors[which].second
                        selectedColorLabel.text = "اللون المختار: $selectedHex"
                        selectedColorLabel.setTextColor(Color.parseColor(selectedHex))
                    }
                    .show()
            }
        }, matchWrap())
        fields.addView(selectedColorLabel, matchWrap())
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existingLabel == null) "إضافة مستلم ولون" else "تعديل لون المستلم")
            .setView(fields)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val label = labelInput.text.toString().trim().replace(Regex("\\s+"), " ")
                if (label.isBlank()) {
                    labelInput.error = "أدخل اسم المستلم أو معرّفه"
                    return@setOnClickListener
                }
                val updated = watermarkSymbolDictionary()
                if (existingLabel != null) updated.remove(existingLabel)
                if (updated.containsKey(label)) {
                    labelInput.error = "هذا المستلم مسجل مسبقاً"
                    return@setOnClickListener
                }
                val duplicateColor = updated.entries.firstOrNull { it.value.equals(selectedHex, ignoreCase = true) }
                if (duplicateColor != null) {
                    toast("هذا اللون مرتبط بمستلم آخر: " + duplicateColor.key)
                    return@setOnClickListener
                }
                updated[label] = selectedHex
                saveWatermarkSymbolDictionary(updated)
                dialog.dismiss()
                showWatermarkSymbolDictionaryScreen()
                toast("تم حفظ لون البصمة في القاموس")
            }
        }
        dialog.show()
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
        imageSelectionStatus = valueLabel("لم يتم اختيار صورة بعد")
        content.addView(imageSelectionStatus)

        imagePreviewImage = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = dp(220)
            contentDescription = "معاينة الصورة بالبصمة اللونية"
        }
        content.addView(imagePreviewImage, LinearLayout.LayoutParams(-1, dp(300)).apply {
            bottomMargin = dp(4)
        })
        imagePreviewHint = valueLabel("اختر صورة لعرض المعاينة")
        content.addView(imagePreviewHint)

        content.addView(sectionTitle("3. معرّف المستلم"))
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
                updateDictionaryCodeStatus()
                refreshImagePreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        content.addView(valueLabel("تُدمج العلامة داخل تفاصيل الصورة ولا تضيف صبغة أو كتابة ظاهرة"))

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
            imagePreviewHint.text = "اختر صورة لعرض المعاينة"
            return
        }
        val requestId = imagePreviewRequest.incrementAndGet()
        val recipient = if (::watermarkText.isInitialized) watermarkText.text.toString().trim() else ""
        if (recipient.isBlank()) {
            imagePreviewHint.text = "أدخل اسم المستلم لمعاينة البصمة اللونية"
            return
        }
        imagePreviewHint.text = "جارٍ تحميل المعاينة الأصلية..."
        executor.execute {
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
                        imagePreviewHint.text = "معاينة الصورة بالبصمة اللونية"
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
        val recipient = watermarkText.text.toString().trim()
        if (recipient.isBlank()) {
            previewHint.text = "أدخل اسم المستلم لمعاينة البصمة اللونية"
            return
        }
        val requestId = previewRequest.incrementAndGet()
        previewHint.text = "معاينة أصلية دون تغيير؛ العلامة الجنائية لا تظهر للعين"
        executor.execute {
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
                        previewHint.text = "معاينة الصفحة الأولى بالبصمة اللونية"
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
        this.text = text
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(37, 99, 235))
        minHeight = dp(50)
    }

    private fun secondaryButton(text: String) = Button(this).apply {
        this.text = text
        textSize = 13f
        isAllCaps = false
        setTextColor(Color.rgb(27, 42, 72))
        setBackgroundColor(Color.rgb(224, 232, 245))
        minHeight = dp(44)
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
        if (resultCode != Activity.RESULT_OK || data == null) return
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
        if (requestCode == PICK_RECIPIENT_REGISTRY && data.data != null) {
            try {
                val result = ForensicRecipientStore(this).importArchive(data.data!!)
                recipientCountLabel?.text = "عدد المستلمين المسجلين حالياً: ${result.total}"
                AlertDialog.Builder(this)
                    .setTitle("تم استيراد سجل المستلمين")
                    .setMessage("معرفات أضيفت: ${result.added}\nسجلات موجودة مسبقاً: ${result.skipped}\nتعارضات لم يتم استبدالها: ${result.conflicts}\nإجمالي السجلات: ${result.total}")
                    .setPositiveButton("حسناً", null)
                    .show()
            } catch (error: Exception) {
                AlertDialog.Builder(this)
                    .setTitle("تعذر استيراد سجل المستلمين")
                    .setMessage(error.localizedMessage ?: "ملف السجل غير صالح")
                    .setPositiveButton("حسناً", null)
                    .show()
            }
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
            status.text = "تم اختيار الملف: $selectedName"
            previewHint.text = "جارٍ إنشاء المعاينة..."
            refreshPreview()
        }
    }

    private fun inspectForensicFile(uri: Uri) {
        val progressText = TextView(this).apply {
            text = "جارٍ تجهيز الفحص..."
            textSize = 15f
            setTextColor(Color.rgb(45, 58, 78))
            gravity = Gravity.CENTER
            minLines = 2
            maxLines = 2
            minHeight = dp(58)
            setPadding(dp(8), dp(8), dp(8), dp(12))
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
        }
        val progressLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(12))
            addView(progressText, matchWrap())
            addView(progressBar, LinearLayout.LayoutParams(-1, dp(8)))
        }
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("فحص العلامة الجنائية")
            .setView(progressLayout)
            .setCancelable(false)
            .create()
        progressDialog.show()

        executor.execute {
            var found: String? = null
            var extractedToken: Long? = null
            var confidence = 0.0
            var blocksUsed = 0
            var pagesChecked = 0
            var pagesTotal = 1
            var scanIncomplete = false
            var scanDiagnostic = ""
            val scanStartedAtNs = System.nanoTime()
            val recipientStore = ForensicRecipientStore(this)
            val knownTokens = recipientStore.allTokens()
            if (knownTokens.isEmpty()) {
                runOnUiThread {
                    progressDialog.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("لا توجد سجلات مستلمين")
                        .setMessage("أنشئ نسخة محمية لمستلم أولاً حتى يتمكن التطبيق من التعرف على علامتها لاحقاً.")
                        .setPositiveButton("حسناً", null)
                        .show()
                }
                return@execute
            }
            try {
                val name = (queryDisplayName(uri) ?: "").lowercase()
                val mime = contentResolver.getType(uri) ?: ""
                if (mime == "application/pdf" || name.endsWith(".pdf")) {
                    val pfd = contentResolver.openFileDescriptor(uri, "r")
                        ?: throw IllegalStateException("تعذر فتح ملف PDF")
                    val renderer = PdfRenderer(pfd)
                    try {
                        pagesTotal = renderer.pageCount.coerceAtLeast(1)
                        runOnUiThread {
                            progressBar.isIndeterminate = false
                            progressBar.max = 100
                            progressBar.progress = 0
                            progressText.text = "تم فتح المستند — عدد الصفحات: $pagesTotal"
                        }
                        for (index in 0 until renderer.pageCount) {
                            if (System.nanoTime() - scanStartedAtNs >= 15_000_000_000L) {
                                scanIncomplete = true
                                scanDiagnostic = "توقف فحص المستند عند بلوغ الحد الزمني الكلي الآمن (15 ثانية)"
                                runOnUiThread {
                                    progressText.text = scanDiagnostic
                                }
                                break
                            }
                            runOnUiThread {
                                progressText.text = "تهيئة فحص الصفحة ${index + 1} من $pagesTotal"
                            }
                            val page = renderer.openPage(index)
                            val scale = min(2.0f, 2200f / max(page.width, page.height).toFloat())
                            val bitmap = Bitmap.createBitmap(
                                max(1, (page.width * scale).toInt()),
                                max(1, (page.height * scale).toInt()),
                                Bitmap.Config.ARGB_8888
                            )
                            var pageProgress = 0
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val extraction = ForensicWatermark.extract(
                                    bitmap,
                                    knownTokens,
                                    marginPx = ((3.0 / 2.54) * 72.0 * scale).toInt(),
                                    preferredScale = scale.toDouble(),
                                    onProgress = { percent ->
                                        pageProgress = percent
                                        val overall = ((index * 100) + percent) / pagesTotal
                                        runOnUiThread {
                                            progressBar.progress = overall
                                            progressText.text =
                                                "الصفحة ${index + 1} من $pagesTotal — تحليل وحدات العلامة: $percent٪"
                                        }
                                    },
                                    onDiagnostic = { diagnostic ->
                                        scanDiagnostic = diagnostic
                                        runOnUiThread {
                                            progressText.text =
                                                "الصفحة ${index + 1} من $pagesTotal — $diagnostic"
                                        }
                                    }
                                )
                                pagesChecked++
                                if (extraction != null) {
                                    val recipient = recipientStore.recipientFor(extraction.token)
                                    if (recipient != null) {
                                        found = recipient
                                        extractedToken = extraction.token
                                        confidence = extraction.confidence
                                        blocksUsed = extraction.blocksUsed
                                    }
                                }
                                if (pageProgress < 100) {
                                    scanIncomplete = true
                                    break
                                }
                                val overall = ((index + 1) * 100 / pagesTotal)
                                runOnUiThread {
                                    progressBar.progress = overall
                                    progressText.text = "اكتمل فحص الصفحة ${index + 1} من $pagesTotal"
                                }
                                if (found != null) break
                            } finally {
                                bitmap.recycle()
                                page.close()
                            }
                        }
                    } finally {
                        renderer.close()
                        pfd.close()
                    }
                } else {
                    runOnUiThread {
                        progressBar.isIndeterminate = true
                        progressText.text = "جارٍ قراءة الصورة وتجهيز وحدات التحليل..."
                    }
                    val bitmap = decodeImageBitmap(uri, 2400)
                        ?: throw IllegalStateException("تعذر قراءة الصورة")
                    try {
                        runOnUiThread {
                            if (!isFinishing && progressDialog.isShowing) {
                                progressBar.isIndeterminate = false
                                progressBar.max = 100
                                progressBar.progress = 0
                            }
                        }
                        var imageProgress = 0
                        var extraction = ForensicWatermark.extract(
                            bitmap,
                            knownTokens,
                            marginPx = ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX,
                            preferredScale = 1.0,
                            onProgress = { percent ->
                                imageProgress = percent
                                runOnUiThread {
                                    progressBar.progress = percent
                                    progressText.text = "تحليل وحدات العلامة الجنائية: $percent٪"
                                }
                            },
                            onDiagnostic = { diagnostic ->
                                scanDiagnostic = diagnostic
                                runOnUiThread {
                                    progressText.text = diagnostic
                                }
                            }
                        )

                        // Preserve whether the original-file decoder itself timed out;
                        // a later completed screenshot fallback must not erase that warning.
                        val originalPathIncomplete = extraction == null && imageProgress < 100

                        // Unified image scan: preserve the validated original-file V1 path first.
                        // If it does not match, use the same V1-compatible screenshot engine
                        // that previously had a separate full-screenshot entry point.
                        // Skip the auxiliary channel here: it consumed time without helping
                        // full screenshots in the user's real-device tests.
                        if (extraction == null) {
                            runOnUiThread {
                                progressBar.progress = 0
                                progressText.text = "لم يظهر تطابق في المسار الأصلي — بدء محرك توافق لقطات الشاشة..."
                            }
                            extraction = ScreenshotForensicExtractor.extract(
                                bitmap = bitmap,
                                knownTokens = knownTokens,
                                preferredScale = 1.0,
                                maxDurationMs = 60_000L,
                                onProgress = { percent ->
                                    imageProgress = percent
                                    runOnUiThread {
                                        progressBar.progress = percent
                                        progressText.text = "محرك فحص الملف/لقطة الشاشة: $percent٪"
                                    }
                                },
                                onDiagnostic = { diagnostic ->
                                    scanDiagnostic = diagnostic
                                    runOnUiThread { progressText.text = diagnostic }
                                }
                            )?.let { screenshotResult ->
                                ForensicWatermark.Extraction(
                                    token = screenshotResult.token,
                                    confidence = screenshotResult.confidence,
                                    blocksUsed = screenshotResult.blocksUsed
                                )
                            }
                        }
                        pagesChecked = 1
                        if (extraction != null) {
                            found = recipientStore.recipientFor(extraction.token)
                            if (found != null) extractedToken = extraction.token
                            confidence = extraction.confidence
                            blocksUsed = extraction.blocksUsed
                        }
                        scanIncomplete = originalPathIncomplete || imageProgress < 100
                    } finally { bitmap.recycle() }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progressDialog.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("تعذر فحص الملف")
                        .setMessage(e.localizedMessage ?: "صيغة الملف غير مدعومة")
                        .setPositiveButton("حسناً", null)
                        .show()
                }
                return@execute
            }

            val result = found
            val resultToken = extractedToken
            val tokenDecimal = resultToken?.let { java.lang.Long.toUnsignedString(it) } ?: ""
            val tokenHex = resultToken?.let { "0x" + java.lang.Long.toUnsignedString(it, 16).uppercase().padStart(5, '0') } ?: ""
            val confidencePercent = (confidence * 100).toInt()
            runOnUiThread {
                progressDialog.dismiss()
                val message = when {
                    result != null -> {
                        "المستلم المرتبط بالنسخة: $result\n" +
                            "المعرّف المستخرج (عشري): $tokenDecimal\n" +
                            "المعرّف المستخرج (سداسي): $tokenHex\n" +
                            "درجة ثبات القراءة: $confidencePercent٪\n" +
                            "وحدات العلامة المقروءة: $blocksUsed من 64\n" +
                            "الصفحات المفحوصة: $pagesChecked من $pagesTotal\n" +
                            scanDiagnostic
                    }
                    scanIncomplete -> {
                        "توقف الفحص قبل إكمال جميع مراحل البحث ضمن الحد الزمني الآمن. " +
                            "لا يمكن اعتبار هذه النتيجة دليلاً على خلو الملف من العلامة.\n" +
                            "الصفحات التي بدأ فحصها: $pagesChecked من $pagesTotal\n" +
                            "سبب عدم اكتمال الفحص: $scanDiagnostic"
                    }
                    else -> {
                        "اكتمل الفحص دون العثور على علامة مطابقة لمستلم مسجل.\n" +
                            "الصفحات المفحوصة: $pagesChecked من $pagesTotal\n" +
                            scanDiagnostic
                    }
                }
                val title = when {
                    result != null -> "تم التعرف على المستلم"
                    scanIncomplete -> "لم يكتمل الفحص"
                    else -> "لم يتم التعرف على المستلم"
                }
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }
    }


    /**
     * Dedicated crop-only route. It has its own decoder and auxiliary-channel
     * search; it never falls back to the full-screenshot compatibility engine.
     */
    private fun extractCroppedScreenshotForensicMark(uri: Uri) {
        val progressText = TextView(this).apply {
            text = "جارٍ تجهيز لقطة الشاشة المقصوصة..."
            textSize = 15f
            setTextColor(Color.rgb(45, 58, 78))
            gravity = Gravity.CENTER
            minLines = 2
            maxLines = 2
            minHeight = dp(58)
            setPadding(dp(8), dp(8), dp(8), dp(12))
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(12))
            addView(progressText, matchWrap())
            addView(progressBar, LinearLayout.LayoutParams(-1, dp(8)))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("محرك استخراج اللقطات المقصوصة")
            .setView(layout)
            .setCancelable(false)
            .create()
        dialog.show()

        executor.execute {
            val store = ForensicRecipientStore(this)
            val tokens = store.allTokens()
            if (tokens.isEmpty()) {
                runOnUiThread {
                    dialog.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("لا توجد معرّفات علامات مسجلة")
                        .setMessage("يجب زرع علامة لمستلم مسجل أولاً.")
                        .setPositiveButton("حسناً", null).show()
                }
                return@execute
            }
            var percent = 0
            var diagnostic = "لم يبدأ محرك القص"
            try {
                runOnUiThread { progressText.text = "قراءة الصورة وتجهيز محرك V3 المستقل للقص..." }
                val bitmap = decodeImageBitmap(uri, 2400)
                    ?: throw IllegalStateException("تعذر قراءة صورة اللقطة المقصوصة")
                val result = try {
                    runOnUiThread {
                        progressBar.isIndeterminate = false
                        progressBar.progress = 0
                        progressText.text = "محرك القص المتوافق مع V1: 0٪"
                    }
                    CroppedScreenshotForensicExtractorV3.extract(
                        bitmap = bitmap,
                        knownTokens = tokens,
                        preferredScale = 0.5,
                        maxDurationMs = 90_000L,
                        onProgress = { value ->
                            percent = value
                            runOnUiThread {
                                if (!isFinishing && dialog.isShowing) {
                                    progressBar.progress = value
                                    progressText.text = "محرك القص الذكي V3: $value٪"
                                }
                            }
                        },
                        onDiagnostic = { value ->
                            diagnostic = value
                            runOnUiThread {
                                if (!isFinishing && dialog.isShowing) progressText.text = value
                            }
                        }
                    )
                } finally {
                    bitmap.recycle()
                }
                // Final fail-closed gate: do not display any recipient unless
                // the extractor output still satisfies all acceptance rules.
                val acceptedResult = result?.takeIf {
                    tokens.contains(it.token) &&
                        it.confidence >= 0.25 &&
                        it.margin >= 0.035 &&
                        it.supportedCells >= 48 &&
                        it.spatialGroups >= 4 &&
                        it.blocksUsed >= 96
                }
                if (result != null && acceptedResult == null) {
                    diagnostic += "\nتم رفض نتيجة غير موثوقة: لم تجتز شروط التحقق النهائية."
                }
                val recipient = acceptedResult?.let { store.recipientFor(it.token) }
                runOnUiThread {
                    dialog.dismiss()
                    val title: String
                    val message: String
                    when {
                        recipient != null && acceptedResult != null -> {
                            title = "تم استخراج علامة اللقطة المقصوصة"
                            message = "المستلم المرتبط بالعلامة: $recipient\n" +
                                "المعرّف المستخرج: 0x${java.lang.Long.toUnsignedString(acceptedResult.token, 16).uppercase()}\n" +
                                "ثبات القراءة: ${(acceptedResult.confidence * 100).toInt()}٪\n" +
                                "العناصر المدعومة: ${acceptedResult.supportedCells} من 64\n" +
                                "مجموعات المكان: ${acceptedResult.spatialGroups}\n" +
                                "هامش التمييز: ${"%.3f".format(java.util.Locale.US, acceptedResult.margin)}\n" +
                                "العينات: ${acceptedResult.blocksUsed}\n$diagnostic"
                        }
                        percent < 100 -> {
                            title = "لم يكتمل فحص اللقطة المقصوصة"
                            message = "انتهى وقت البحث قبل اكتمال جميع المراحل؛ لا يمكن اعتبار ذلك دليلاً على خلو الصورة من العلامة.\n$diagnostic"
                        }
                        else -> {
                            title = "لم يتم العثور على تطابق"
                            message = "اكتمل محرك القص دون العثور على معرّف مسجل.\n$diagnostic"
                        }
                    }
                    AlertDialog.Builder(this).setTitle(title).setMessage(message)
                        .setPositiveButton("حسناً", null).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dialog.dismiss()
                    AlertDialog.Builder(this).setTitle("تعذر فحص اللقطة المقصوصة")
                        .setMessage(e.localizedMessage ?: "حدث خطأ أثناء قراءة الصورة")
                        .setPositiveButton("حسناً", null).show()
                }
            }
        }
    }

    private fun updateImageSelectionLabel(count: Int) {
        if (::imageSelectionStatus.isInitialized && imageScreenActive) {
            imageSelectionStatus.text = if (count == 0) "لم يتم اختيار صورة بعد" else "تم اختيار صورة واحدة: $selectedImageName"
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


    private fun prepareImagesOutput(imageStatus: TextView, button: Button) {
        if (!ensureLicense()) return
        val source = selectedImageUris.firstOrNull()
        val recipient = watermarkText.text.toString().trim()
        if (source == null) { toast("اختر صورة أولاً"); return }
        if (recipient.isBlank()) { toast("أدخل اسم المستلم أو معرّفه"); return }
        if (isGenerating) return
        val forensicToken = ForensicRecipientStore(this).tokenFor(recipient)
        isGenerating = true
        button.isEnabled = false
        button.text = "جارٍ إنشاء الصورة المحمية..."
        imageStatus.text = "جارٍ تضمين العلامة الجنائية غير المرئية..."
        executor.execute {
            var target: File? = null
            try {
                val originalBase = selectedImageName.substringBeforeLast('.', selectedImageName)
                    .replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "image" }
                target = File(cacheDir, "${originalBase}_protected_${System.currentTimeMillis()}_${System.nanoTime()}.jpg")
                createWatermarkedImage(source, target, forensicToken)
                val uri = FileProvider.getUriForFile(this@MainActivity, packageName + ".fileprovider", target)
                runOnUiThread {
                    isGenerating = false
                    button.isEnabled = true
                    button.text = "إنشاء ومشاركة الصورة"
                    protectedImageUri = uri
                    imageStatus.text = "تم تضمين العلامة الجنائية غير المرئية في الصورة"
                    shareImage(uri)
                }
            } catch (e: Exception) {
                target?.delete()
                runOnUiThread {
                    isGenerating = false
                    button.isEnabled = true
                    button.text = "إنشاء ومشاركة الصورة"
                    imageStatus.text = "تعذرت معالجة الصورة"
                    toast("فشل إنشاء الصورة: ${e.localizedMessage ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun shareImage(uri: Uri) {
        val name = selectedImageName.substringBeforeLast('.', selectedImageName) + "_protected_${System.currentTimeMillis()}.jpg"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, "صورة محمية", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, arrayListOf(uri))
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, arrayListOf(name))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "image/jpeg")
            putExtra(SaveToPhoneActivity.EXTRA_SUBFOLDER, "الصور")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, "صورة محمية", uri)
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
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileNames[index])
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "أرشيف نظام الحماية/" + if (mimeType == "application/pdf") "المستندات" else "الصور")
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


    private fun createWatermarkedImage(source: Uri, target: File, token: Long) {
        val result = decodeImageBitmap(source, imageProcessingMaxDimension())
            ?: throw IllegalStateException("تعذر فك ترميز الصورة أو أن الصيغة غير مدعومة")
        try {
            ForensicWatermark.embed(result, token, ForensicWatermarkV3.DEFAULT_IMAGE_MARGIN_PX)
            FileOutputStream(target).use {
                if (!result.compress(Bitmap.CompressFormat.JPEG, 100, it)) {
                    throw IllegalStateException("تعذر حفظ الصورة المحمية")
                }
            }
        } finally { result.recycle() }
    }

    private fun shareImages(uris: ArrayList<Uri>) {
        if (uris.isEmpty()) { toast("لم يتم إنشاء صور"); return }
        val names = uris.indices.map { "KhatmPDF_image_${it + 1}.jpg" }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uris[0])
                clipData = ClipData.newUri(contentResolver, "صورة محمية", uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newUri(contentResolver, "صور محمية", uris[0])
                for (i in 1 until uris.size) clipData?.addItem(ClipData.Item(uris[i]))
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val saveIntent = Intent(this, SaveToPhoneActivity::class.java).apply {
            action = SaveToPhoneActivity.ACTION_SAVE
            putParcelableArrayListExtra(SaveToPhoneActivity.EXTRA_URIS, uris)
            putStringArrayListExtra(SaveToPhoneActivity.EXTRA_NAMES, ArrayList(names))
            putExtra(SaveToPhoneActivity.EXTRA_MIME, "image/jpeg")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, "صور محمية", uris[0])
            for (i in 1 until uris.size) clipData?.addItem(ClipData.Item(uris[i]))
        }
        startActivity(Intent.createChooser(intent, "مشاركة الصور المحمية").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(saveIntent))
        })
    }


    private fun prepareOutput() {
        if (!ensureLicense()) return
        val source = inputUri
        val recipient = watermarkText.text.toString().trim()
        if (source == null) { toast("اختر ملف PDF أولاً"); return }
        if (recipient.isBlank()) { toast("أدخل اسم المستلم أو معرّفه"); return }
        if (isGenerating) return
        val forensicToken = ForensicRecipientStore(this).tokenFor(recipient)
        isGenerating = true
        generateButton.isEnabled = false
        generateButton.text = "جارٍ تجهيز المشاركة..."
        status.text = "جارٍ تضمين العلامة الجنائية غير المرئية في الصفحات..."
        executor.execute {
            try {
                val safeOutputName = selectedName.substringAfterLast('/').ifBlank { "document.pdf" }
                val baseName = safeOutputName.substringBeforeLast('.', safeOutputName)
                val extension = safeOutputName.substringAfterLast('.', "pdf")
                val temp = File(cacheDir, "${baseName}_${System.currentTimeMillis()}_${System.nanoTime()}.$extension")
                createWatermarkedPdf(source, temp, forensicToken)
                runOnUiThread {
                    isGenerating = false
                    generateButton.isEnabled = true
                    generateButton.text = "إنشاء ومشاركة PDF"
                    outputUri = FileProvider.getUriForFile(this@MainActivity, packageName + ".fileprovider", temp)
                    status.text = "تم تضمين العلامة الجنائية غير المرئية في صفحات المستند"
                    shareOutput()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isGenerating = false
                    generateButton.isEnabled = true
                    generateButton.text = "إنشاء ومشاركة PDF"
                    status.text = "تعذرت معالجة الملف"
                    toast("حدث خطأ: ${e.localizedMessage ?: "ملف غير مدعوم"}")
                }
            }
        }
    }


    private fun createWatermarkedPdf(source: Uri, target: File, token: Long) {
        val pfd = contentResolver.openFileDescriptor(source, "r")
            ?: throw IllegalStateException("تعذر فتح ملف PDF")
        val renderer = PdfRenderer(pfd)
        val document = PdfDocument()
        try {
            for (index in 0 until renderer.pageCount) {
                val page = renderer.openPage(index)
                val scale = min(3.0f, 3600f / max(page.width, page.height).toFloat())
                val width = max(1, (page.width * scale).toInt())
                val height = max(1, (page.height * scale).toInt())
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    val bitmapCanvas = Canvas(bitmap)
                    bitmapCanvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val marginPx = ((3.0 / 2.54) * 72.0 * scale).toInt()
                    ForensicWatermarkV3.embedPdf(bitmap, token, marginPx)
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        max(1, (width / scale).toInt()),
                        max(1, (height / scale).toInt()),
                        index + 1
                    ).create()
                    val outputPage = document.startPage(pageInfo)
                    outputPage.canvas.drawBitmap(bitmap, null,
                        Rect(0, 0, pageInfo.pageWidth, pageInfo.pageHeight),
                        Paint(Paint.FILTER_BITMAP_FLAG))
                    document.finishPage(outputPage)
                } finally {
                    page.close()
                    bitmap.recycle()
                }
            }
            FileOutputStream(target).use { document.writeTo(it) }
        } finally {
            document.close()
            renderer.close()
            pfd.close()
        }
    }

    /**
     * يطبق طبقة لون شفافة على كامل مساحة الصفحة/الصورة بالطريقة نفسها
     * المستخدمة في أداة التضليل اليدوي، مع دمج اللون مباشرة في البكسلات.
     */
    private fun drawColorFingerprint(bitmap: Bitmap, color: Int, opacity: Int) {
        if (bitmap.width <= 0 || bitmap.height <= 0) return

        val alpha = (opacity.coerceIn(1, 100) * 255 / 100).coerceIn(1, 255)
        val overlayColor = Color.argb(
            alpha,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        Canvas(bitmap).drawColor(overlayColor, PorterDuff.Mode.SRC_OVER)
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
        super.onDestroy()
    }
}
