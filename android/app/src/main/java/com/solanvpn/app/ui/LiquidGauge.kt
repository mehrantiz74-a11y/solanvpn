package com.solanvpn.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

@Composable
fun LiquidGauge(
    fill: Float,
    value: String,
    caption: String,
    deep: Color,
    bright: Color,
    modifier: Modifier = Modifier,
) {
    val wave by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val level = fill.coerceIn(0f, 1f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(132.dp)) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, radius - 3f)) }
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF1A2240), Color(0xFF0C1224)),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius - 2f,
                    center = center,
                )
                clipPath(circle) {
                    val surface = size.height * (1f - level)
                    val liquid = Path().apply {
                        moveTo(0f, size.height)
                        lineTo(0f, surface)
                        var x = 0f
                        while (x <= size.width) {
                            val y = surface + sin((x / size.width) * Math.PI * 2.0 + wave).toFloat() * 5.5f
                            lineTo(x, y)
                            x += 4f
                        }
                        lineTo(size.width, size.height)
                        close()
                    }
                    drawPath(
                        liquid,
                        brush = Brush.verticalGradient(listOf(bright, deep), startY = surface, endY = size.height),
                    )
                    drawPath(
                        liquid,
                        color = Color.White.copy(alpha = 0.18f),
                        style = Stroke(width = 2f),
                    )
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.42f), Color.Transparent),
                        center = Offset(center.x - radius * 0.32f, center.y - radius * 0.38f),
                        radius = radius * 0.55f,
                    ),
                    radius = radius * 0.42f,
                    center = Offset(center.x - radius * 0.28f, center.y - radius * 0.32f),
                )
                drawCircle(color = Color.White.copy(alpha = 0.55f), radius = radius - 2f, center = center, style = Stroke(width = 3.2f))
                drawCircle(color = bright.copy(alpha = 0.85f), radius = radius - 6f, center = center, style = Stroke(width = 1.4f))
            }
            Text(value, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Text(caption, color = Solan.muted, fontFamily = Vazir, fontSize = 12.sp)
    }
}
