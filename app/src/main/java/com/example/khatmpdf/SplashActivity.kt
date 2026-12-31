package com.example.khatmpdf

import android.content.Context
import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.delay

class SplashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            Surface(modifier = Modifier.fillMaxSize()) {
                SplashScreenContent(
                    onFinish = {
                        val nextIntent = Intent(this, LoginActivity::class.java).apply {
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
                )
            }
        }
    }
}

@Composable
fun SplashScreenContent(onFinish: () -> Unit) {
    var startAnim by remember { mutableStateOf(false) }

    val imageScale by animateFloatAsState(
        targetValue = if (startAnim) 1f else 0.85f,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "imageScale"
    )
    val imageAlpha by animateFloatAsState(
        targetValue = if (startAnim) 1f else 0f,
        animationSpec = tween(durationMillis = 700),
        label = "imageAlpha"
    )
    val textAlpha by animateFloatAsState(
        targetValue = if (startAnim) 1f else 0f,
        animationSpec = tween(durationMillis = 900, delayMillis = 250),
        label = "textAlpha"
    )

    LaunchedEffect(Unit) {
        startAnim = true
        delay(3000L)
        onFinish()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF060B19),
                        Color(0xFF0E1A36),
                        Color(0xFF070D1D)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .scale(imageScale)
                    .alpha(imageAlpha)
                    .size(210.dp)
                    .shadow(
                        elevation = 24.dp,
                        shape = RoundedCornerShape(32.dp),
                        spotColor = Color(0xFFD97706),
                        ambientColor = Color(0xFF1E3A8A)
                    )
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFFDE68A),
                                Color(0xFFD97706),
                                Color(0xFF92400E)
                            )
                        ),
                        shape = RoundedCornerShape(32.dp)
                    )
                    .padding(3.dp)
                    .clip(RoundedCornerShape(29.dp))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(29.dp)
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.splash_brand),
                    contentDescription = "Ameen Alkazme",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            ThreeDText(
                text = "Ameen Alkazme",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .alpha(textAlpha)
            )

            Spacer(modifier = Modifier.height(6.dp))

            ThreeDArabicSubtitleSplash(
                text = "حماية الصور والمستندات",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .alpha(textAlpha)
            )
        }
    }
}

@Composable
fun ThreeDText(
    text: String,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val textSizePx = with(density) { 34.dp.toPx() }

    Canvas(modifier = modifier) {
        val centerX = size.width / 2f
        val baselineY = size.height * 0.72f

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas

            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                color = Color(0x66F59E0B).toArgb()
                maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL)
            }
            nativeCanvas.drawText(text, centerX, baselineY + 6f, glowPaint)

            val depthLayers = 10
            for (i in depthLayers downTo 1) {
                val ratio = i.toFloat() / depthLayers
                val layerColor = interpolateColor(
                    start = Color(0xFF451A03),
                    end = Color(0xFFB45309),
                    fraction = 1f - ratio
                )
                val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = textSizePx
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    color = layerColor.toArgb()
                }
                nativeCanvas.drawText(
                    text,
                    centerX + (i * 0.9f),
                    baselineY + (i * 1.35f),
                    depthPaint
                )
            }

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
                color = Color(0xFF78350F).toArgb()
            }
            nativeCanvas.drawText(text, centerX, baselineY, strokePaint)

            val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                shader = LinearGradient(
                    0f,
                    baselineY - textSizePx * 0.85f,
                    0f,
                    baselineY + 8f,
                    intArrayOf(
                        Color(0xFFFFFBEB).toArgb(),
                        Color(0xFFFDE68A).toArgb(),
                        Color(0xFFF59E0B).toArgb(),
                        Color(0xFFB45309).toArgb(),
                        Color(0xFFFEF3C7).toArgb()
                    ),
                    floatArrayOf(0f, 0.28f, 0.58f, 0.82f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            nativeCanvas.drawText(text, centerX, baselineY, facePaint)

            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                color = Color.White.copy(alpha = 0.55f).toArgb()
            }
            nativeCanvas.drawText(text, centerX - 0.6f, baselineY - 1.2f, highlightPaint)
        }
    }
}

@Composable
fun ThreeDArabicSubtitleSplash(
    text: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textSizePx = with(density) { 21.dp.toPx() }

    val customTypeface = remember {
        loadFontSafely(
            context,
            listOf("arialbd.ttf", "arialbd.otf"),
            Typeface.create("sans-serif", Typeface.BOLD)
        )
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
                color = Color(0x55F59E0B).toArgb()
                maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)
            }
            nativeCanvas.drawText(text, centerX, baselineY + 4f, glowPaint)

            val depthLayers = 7
            for (i in depthLayers downTo 1) {
                val ratio = i.toFloat() / depthLayers
                val layerColor = interpolateColor(
                    start = Color(0xFF291202),
                    end = Color(0xFF92400E),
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
                    centerX + (i * 0.7f),
                    baselineY + (i * 1.1f),
                    depthPaint
                )
            }

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                style = Paint.Style.STROKE
                strokeWidth = 2.6f
                color = Color(0xFF451A03).toArgb()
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
                        Color(0xFFFFFFFF).toArgb(),
                        Color(0xFFFDE68A).toArgb(),
                        Color(0xFFF59E0B).toArgb(),
                        Color(0xFFFEF3C7).toArgb()
                    ),
                    floatArrayOf(0f, 0.35f, 0.75f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            nativeCanvas.drawText(text, centerX, baselineY, facePaint)

            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = textSizePx
                typeface = customTypeface
                color = Color.White.copy(alpha = 0.45f).toArgb()
            }
            nativeCanvas.drawText(text, centerX - 0.5f, baselineY - 0.9f, highlightPaint)
        }
    }
}

private fun loadFontSafely(
    context: Context,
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
        } catch (_: Exception) {
        }
    }
    for (name in assetNames) {
        try {
            return Typeface.createFromAsset(context.assets, name)
        } catch (_: Exception) {
        }
        try {
            return Typeface.createFromAsset(context.assets, "fonts/$name")
        } catch (_: Exception) {
        }
    }
    return fallback
}

private fun interpolateColor(start: Color, end: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * f,
        green = start.green + (end.green - start.green) * f,
        blue = start.blue + (end.blue - start.blue) * f,
        alpha = start.alpha + (end.alpha - start.alpha) * f
    )
}
