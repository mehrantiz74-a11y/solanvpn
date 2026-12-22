package com.solanvpn.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.solanvpn.app.R
import kotlin.random.Random

val Vazir = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
)

@Composable
fun SolanTheme(content: @Composable () -> Unit) {
    val palette = Solan.palette
    val typography = Typography(
        bodyLarge = TextStyle(fontFamily = Vazir, fontSize = 16.sp, color = palette.text),
        bodyMedium = TextStyle(fontFamily = Vazir, fontSize = 14.sp, color = palette.text),
        titleLarge = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = palette.text),
        labelLarge = TextStyle(fontFamily = Vazir, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = palette.text),
    )
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = palette.accent,
            background = palette.bg,
            surface = palette.card2,
            onPrimary = Color.White,
            onBackground = palette.text,
            onSurface = palette.text,
        ),
        typography = typography,
        content = content,
    )
}

@Composable
fun CosmicBackground(content: @Composable BoxScope.() -> Unit) {
    val stars = remember {
        val random = Random(7)
        List(70) { Triple(random.nextFloat(), random.nextFloat(), 0.6f + random.nextFloat() * 1.6f) }
    }
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Solan.palette.bgTop, Solan.bg2, Solan.palette.bgBottom))),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            stars.forEach { (x, y, r) ->
                drawCircle(Color.White.copy(alpha = 0.55f), radius = r, center = Offset(x * size.width, y * size.height))
            }
        }
        content()
    }
}

fun Modifier.glass(radius: Dp = 22.dp): Modifier = this
    .clip(RoundedCornerShape(radius))
    .background(Solan.card)
    .border(1.dp, Solan.stroke, RoundedCornerShape(radius))
