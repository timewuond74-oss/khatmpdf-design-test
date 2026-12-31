package com.example.khatmpdf

import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.widget.Toast
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import com.example.khatmpdf.utils.AuthManager

class LoginActivity : FragmentActivity() {

    private lateinit var authManager: AuthManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        authManager = AuthManager(this)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LoginScreen(
                        onLoginSuccess = { proceedToMain() },
                        onBiometricClick = { showBiometricPrompt() },
                        isBiometricAvailable = authManager.isBiometricEnabled() && authManager.canUseBiometric(),
                        validateCredentials = { user, pass -> authManager.login(user, pass) }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (authManager.isBiometricEnabled() && authManager.canUseBiometric()) {
            showBiometricPrompt()
        }
    }

    private fun showBiometricPrompt() {
        val executor = ContextCompat.getMainExecutor(this)
        val biometricPrompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    proceedToMain()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("تسجيل الدخول بالبصمة")
            .setSubtitle("ضع إصبعك على مستشعر البصمة للدخول")
            .setNegativeButtonText("إلغاء")
            .build()

        biometricPrompt.authenticate(promptInfo)
    }

    private fun proceedToMain() {
        val nextIntent = Intent(this, MainActivity::class.java).apply {
            intent?.let { incoming ->
                action = incoming.action
                type = incoming.type
                data = incoming.data
                incoming.extras?.let { putExtras(it) }
                clipData = incoming.clipData
                addFlags(incoming.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(nextIntent)
        finish()
    }
}

@Composable
fun LoginScreen(
    onLoginSuccess: () -> Unit,
    onBiometricClick: () -> Unit,
    isBiometricAvailable: Boolean,
    validateCredentials: (String, String) -> Boolean
) {
    val context = LocalContext.current
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0F172A),
                        Color(0xFF1E3A8A),
                        Color(0xFF0F172A)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.96f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF1D4ED8), Color(0xFF3B82F6))
                            ),
                            RoundedCornerShape(22.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                ThreeDLoginSubtitle(
                    text = "حماية الصور والمستندات",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                )

                Spacer(modifier = Modifier.height(22.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("اسم المستخدم") },
                            leadingIcon = {
                                Icon(Icons.Default.Person, contentDescription = null)
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("كلمة المرور") },
                            leadingIcon = {
                                Icon(Icons.Default.Lock, contentDescription = null)
                            },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = null
                                    )
                                }
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (isBiometricAvailable) {
                        ThreeDBiometricIconButton(
                            onClick = onBiometricClick
                        )
                    }
                }

                Spacer(modifier = Modifier.height(26.dp))

                Button(
                    onClick = {
                        if (validateCredentials(username.trim(), password)) {
                            onLoginSuccess()
                        } else {
                            Toast.makeText(context, "اسم المستخدم أو كلمة المرور غير صحيحة", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8))
                ) {
                    Text(
                        text = "تسجيل الدخول",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun ThreeDLoginSubtitle(
    text: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textSizePx = with(density) { 21.dp.toPx() }

    val customTypeface = remember {
        loadLoginFontSafely(context, listOf("spbldjut0.ttf", "spbldjut0.otf"), Typeface.create("sans-serif", Typeface.BOLD))
    }

    Canvas(modifier = modifier) {
        val centerX = size.width / 2f
        val baselineY = size.height * 0.72f

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                color = Color(0x442563EB).toArgb()
                maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
            }
            nativeCanvas.drawText(text, centerX, baselineY + 4f, glowPaint)

            val depthLayers = 7
            for (i in depthLayers downTo 1) {
                val ratio = i.toFloat() / depthLayers
                val layerColor = interpolateLoginColor(
                    start = Color(0xFF0F172A),
                    end = Color(0xFF1D4ED8),
                    fraction = 1f - ratio
                )
                val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = textSizePx
                    typeface = customTypeface
                    color = layerColor.toArgb()
                }
                nativeCanvas.drawText(
                    text,
                    centerX + (i * 0.65f),
                    baselineY + (i * 1.05f),
                    depthPaint
                )
            }

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                style = Paint.Style.STROKE
                strokeWidth = 2.4f
                color = Color(0xFF1E3A8A).toArgb()
            }
            nativeCanvas.drawText(text, centerX, baselineY, strokePaint)

            val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                shader = LinearGradient(
                    0f,
                    baselineY - textSizePx * 0.85f,
                    0f,
                    baselineY + 6f,
                    intArrayOf(
                        Color(0xFF93C5FD).toArgb(),
                        Color(0xFF2563EB).toArgb(),
                        Color(0xFF1D4ED8).toArgb(),
                        Color(0xFF0F172A).toArgb()
                    ),
                    floatArrayOf(0f, 0.35f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            nativeCanvas.drawText(text, centerX, baselineY, facePaint)

            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                color = Color.White.copy(alpha = 0.55f).toArgb()
            }
            nativeCanvas.drawText(text, centerX - 0.5f, baselineY - 0.9f, highlightPaint)
        }
    }
}

private fun loadLoginFontSafely(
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

private fun interpolateLoginColor(start: Color, end: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * f,
        green = start.green + (end.green - start.green) * f,
        blue = start.blue + (end.blue - start.blue) * f,
        alpha = start.alpha + (end.alpha - start.alpha) * f
    )
}

@Composable
fun ThreeDBiometricIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .size(56.dp)
            .shadow(
                elevation = 8.dp,
                shape = shape,
                spotColor = Color(0xFF1D4ED8),
                ambientColor = Color(0xFF0F172A)
            )
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF3B82F6),
                        Color(0xFF1D4ED8),
                        Color(0xFF1E3A8A)
                    )
                )
            )
            .border(
                width = 1.5.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF93C5FD),
                        Color(0xFF60A5FA),
                        Color(0xFF3B82F6)
                    )
                ),
                shape = shape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Fingerprint,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(30.dp)
        )
    }
}
