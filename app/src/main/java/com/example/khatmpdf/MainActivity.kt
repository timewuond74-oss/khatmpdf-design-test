package com.example.khatmpdf

import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat

class MainActivity : ComponentActivity() {

    private var sharedUriState = mutableStateOf<Uri?>(null)
    private var sharedMimeState = mutableStateOf<String?>(null)

    private val pickFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }

            val mime = contentResolver.getType(uri) ?: ""
            openDocumentEditor(uri, mime)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFFF8FAFC)
                ) {
                    val sharedUri by sharedUriState
                    val sharedMime by sharedMimeState

                    MainHomeScreen(
                        onPickImage = {
                            pickFileLauncher.launch(arrayOf("image/*"))
                        },
                        onPickPdf = {
                            pickFileLauncher.launch(arrayOf("application/pdf"))
                        },
                        onOpenSettings = {
                            startActivity(Intent(this, SettingsActivity::class.java))
                        },
                        sharedUri = sharedUri,
                        sharedMime = sharedMime,
                        onDismissSharedDialog = {
                            sharedUriState.value = null
                            sharedMimeState.value = null
                        },
                        onOpenSharedInEditor = { uri, mime ->
                            sharedUriState.value = null
                            sharedMimeState.value = null
                            openDocumentEditor(uri, mime)
                        },
                        onConvertSharedImageToPdf = { uri ->
                            sharedUriState.value = null
                            sharedMimeState.value = null
                            val editorIntent = Intent(this, DocumentEditorActivity::class.java).apply {
                                data = uri
                                putExtra("EXTRA_MIME", "image/*")
                                putExtra("EXTRA_AUTO_ACTION", "EXPORT_PDF")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(editorIntent)
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val type = intent.type

        if (Intent.ACTION_SEND == action && type != null) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                sharedUriState.value = uri
                sharedMimeState.value = type
            }
        } else if (Intent.ACTION_VIEW == action && intent.data != null) {
            val uri = intent.data!!
            val mime = type ?: contentResolver.getType(uri) ?: ""
            openDocumentEditor(uri, mime)
        }
    }

    private fun openDocumentEditor(uri: Uri, mime: String) {
        if (!mime.startsWith("image/") && mime != "application/pdf") {
            Toast.makeText(this, "يرجى اختيار صورة أو ملف PDF", Toast.LENGTH_SHORT).show()
            return
        }
        val editorIntent = Intent(this, DocumentEditorActivity::class.java).apply {
            data = uri
            putExtra("EXTRA_MIME", mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(editorIntent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainHomeScreen(
    onPickImage: () -> Unit,
    onPickPdf: () -> Unit,
    onOpenSettings: () -> Unit,
    sharedUri: Uri?,
    sharedMime: String?,
    onDismissSharedDialog: () -> Unit,
    onOpenSharedInEditor: (Uri, String) -> Unit,
    onConvertSharedImageToPdf: (Uri) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "ختم وحماية المستندات",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "الإعدادات",
                            tint = Color(0xFF1E3A8A)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.White,
                    titleContentColor = Color(0xFF0F172A)
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF1E3A8A), Color(0xFF2563EB))
                        )
                    )
                    .padding(22.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        ThreeDMainHeaderTitle(
                            text = "حماية الصور والمستندات",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "أضف الختم المائي لحماية حقوقك، قص وتعديل التباين، وتحويل الصور إلى PDF عالي الدقة.",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            Text(
                text = "ابدأ باختيار نوع الملف",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = Color(0xFF334155)
            )

            ActionCard(
                title = "اختيار صورة من الجهاز",
                subtitle = "إضافة ختم مائي، قص، تدوير، وتصدير كصورة أو PDF",
                icon = Icons.Default.Image,
                iconBg = Color(0xFFDBEAFE),
                iconTint = Color(0xFF1D4ED8),
                onClick = onPickImage
            )

            ActionCard(
                title = "اختيار ملف PDF",
                subtitle = "معاينة الصفحات، إضافة الختم المائي، وإعادة الحفظ",
                icon = Icons.Default.PictureAsPdf,
                iconBg = Color(0xFFFEE2E2),
                iconTint = Color(0xFFDC2626),
                onClick = onPickPdf
            )

            ActionCard(
                title = "إعدادات الختم والحماية",
                subtitle = "تخصيص نص الختم، الشفافية، اللون، وقفل البصمة",
                icon = Icons.Default.Tune,
                iconBg = Color(0xFFE0E7FF),
                iconTint = Color(0xFF4338CA),
                onClick = onOpenSettings
            )
        }
    }

    if (sharedUri != null && sharedMime != null) {
        val isImage = sharedMime.startsWith("image/")
        val isPdf = sharedMime == "application/pdf"

        AlertDialog(
            onDismissRequest = onDismissSharedDialog,
            shape = RoundedCornerShape(24.dp),
            icon = {
                Icon(
                    imageVector = if (isImage) Icons.Default.Image else Icons.Default.PictureAsPdf,
                    contentDescription = null,
                    tint = Color(0xFF1D4ED8),
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "تم استقبال ملف مشترك",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isImage) "اختر الإجراء المطلوب على الصورة المشتركة:"
                        else if (isPdf) "اختر الإجراء المطلوب على ملف PDF المشترك:"
                        else "نوع الملف غير مدعوم.",
                        fontSize = 14.sp,
                        color = Color(0xFF475569)
                    )

                    if (isImage || isPdf) {
                        Button(
                            onClick = { onOpenSharedInEditor(sharedUri, sharedMime) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8))
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("فتح في المحرر وإضافة الختم")
                        }
                    }

                    if (isImage) {
                        OutlinedButton(
                            onClick = { onConvertSharedImageToPdf(sharedUri) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("تحويل وحفظ كـ PDF مباشرة")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismissSharedDialog) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
fun ThreeDMainHeaderTitle(
    text: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textSizePx = with(density) { 19.dp.toPx() }

    val customTypeface = remember {
        loadMainFontSafely(context, listOf("jaridaheavy.ttf", "jaridaheavy.otf"), Typeface.create("sans-serif", Typeface.BOLD))
    }

    Canvas(modifier = modifier) {
        val startX = size.width
        val baselineY = size.height * 0.75f

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.RIGHT
                textSize = textSizePx
                typeface = customTypeface
                color = Color(0x6693C5FD).toArgb()
                maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
            }
            nativeCanvas.drawText(text, startX, baselineY + 3f, glowPaint)

            val depthLayers = 6
            for (i in depthLayers downTo 1) {
                val ratio = i.toFloat() / depthLayers
                val layerColor = interpolateMainColor(
                    start = Color(0xFF0A1940),
                    end = Color(0xFF1E40AF),
                    fraction = 1f - ratio
                )
                val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.RIGHT
                    textSize = textSizePx
                    typeface = customTypeface
                    color = layerColor.toArgb()
                }
                nativeCanvas.drawText(
                    text,
                    startX - (i * 0.6f),
                    baselineY + (i * 1.0f),
                    depthPaint
                )
            }

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.RIGHT
                textSize = textSizePx
                typeface = customTypeface
                style = Paint.Style.STROKE
                strokeWidth = 2.2f
                color = Color(0xFF172554).toArgb()
            }
            nativeCanvas.drawText(text, startX, baselineY, strokePaint)

            val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.RIGHT
                textSize = textSizePx
                typeface = customTypeface
                shader = LinearGradient(
                    0f,
                    baselineY - textSizePx * 0.85f,
                    0f,
                    baselineY + 5f,
                    intArrayOf(
                        Color(0xFFFFFFFF).toArgb(),
                        Color(0xFFE0F2FE).toArgb(),
                        Color(0xFF93C5FD).toArgb(),
                        Color(0xFFFFFFFF).toArgb()
                    ),
                    floatArrayOf(0f, 0.38f, 0.75f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            nativeCanvas.drawText(text, startX, baselineY, facePaint)

            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.RIGHT
                textSize = textSizePx
                typeface = customTypeface
                color = Color.White.copy(alpha = 0.55f).toArgb()
            }
            nativeCanvas.drawText(text, startX + 0.4f, baselineY - 0.8f, highlightPaint)
        }
    }
}

private fun loadMainFontSafely(
    context: android.content.Context,
    assetNames: List<String>,
    fallback: Typeface
): Typeface {
    val resBaseName = assetNames.first().substringBeforeLast(".")
    val resId = context.resources.getIdentifier(resBaseName, "font", context.packageName)
    if (resId != 0) {
        try {
            val typedValue = TypedValue()
            context.resources.getValue(resId, typedValue, true)
            if (typedValue.string != null) {
                ResourcesCompat.getFont(context, resId)?.let { return it }
            }
        } catch (_: Exception) { }
    }
    for (name in assetNames) {
        try {
            return Typeface.createFromAsset(context.assets, name)
        } catch (_: Exception) { }
        try {
            return Typeface.createFromAsset(context.assets, "fonts/$name")
        } catch (_: Exception) { }
    }
    return fallback
}

private fun interpolateMainColor(start: Color, end: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * f,
        green = start.green + (end.green - start.green) * f,
        blue = start.blue + (end.blue - start.blue) * f,
        alpha = start.alpha + (end.alpha - start.alpha) * f
    )
}

@Composable
fun ActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .background(iconBg, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(28.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Color(0xFF0F172A)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = Color(0xFF64748B),
                    lineHeight = 18.sp
                )
            }

            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = null,
                tint = Color(0xFF94A3B8)
            )
        }
    }
}
