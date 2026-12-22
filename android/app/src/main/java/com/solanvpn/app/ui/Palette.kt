package com.solanvpn.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import java.util.Calendar

data class SolanPalette(
    val bg: Color,
    val bg2: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val card: Color,
    val card2: Color,
    val stroke: Color,
    val accent: Color,
    val accent2: Color,
    val green: Color,
    val text: Color,
    val muted: Color,
    val danger: Color,
    val buttonStart: Color,
    val buttonEnd: Color,
    val nav: Color,
)

object Solan {
    var palette by mutableStateOf(paletteFor("cosmic", 21))
        private set

    val bg get() = palette.bg
    val bg2 get() = palette.bg2
    val card get() = palette.card
    val card2 get() = palette.card2
    val stroke get() = palette.stroke
    val accent get() = palette.accent
    val accent2 get() = palette.accent2
    val green get() = palette.green
    val text get() = palette.text
    val muted get() = palette.muted
    val danger get() = palette.danger
    val button get() = Brush.horizontalGradient(listOf(palette.buttonStart, palette.buttonEnd))

    fun apply(theme: String, hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        palette = paletteFor(theme, hour)
    }
}

fun paletteFor(theme: String, hour: Int): SolanPalette {
    val id = if (theme == "clock") clockTheme(hour) else theme
    return when (id) {
        "sunset" -> SolanPalette(
            bg = Color(0xFF1A1020),
            bg2 = Color(0xFF2A1830),
            bgTop = Color(0xFF3A1848),
            bgBottom = Color(0xFF1A0E18),
            card = Color(0xE6281A30),
            card2 = Color(0xFF322038),
            stroke = Color(0x44FFD0B0),
            accent = Color(0xFFFFB15A),
            accent2 = Color(0xFFFF7A9A),
            green = Color(0xFF7DFFC2),
            text = Color(0xFFFFF7F2),
            muted = Color(0xFFE2C8BE),
            danger = Color(0xFFFF8AA0),
            buttonStart = Color(0xFFFF8A4C),
            buttonEnd = Color(0xFFE85A9A),
            nav = Color(0xF2241428),
        )
        "aurora" -> SolanPalette(
            bg = Color(0xFF061410),
            bg2 = Color(0xFF0C2420),
            bgTop = Color(0xFF0A2A24),
            bgBottom = Color(0xFF041210),
            card = Color(0xE6122A26),
            card2 = Color(0xFF16342E),
            stroke = Color(0x443DFFC8),
            accent = Color(0xFF3DDCB0),
            accent2 = Color(0xFF7CFFD4),
            green = Color(0xFF5CFFB0),
            text = Color(0xFFF3FFFB),
            muted = Color(0xFFB7D8CE),
            danger = Color(0xFFFF8AA0),
            buttonStart = Color(0xFF1FAF8A),
            buttonEnd = Color(0xFF3DDCFF),
            nav = Color(0xF20A1C18),
        )
        "ocean" -> SolanPalette(
            bg = Color(0xFF06101C),
            bg2 = Color(0xFF0C1C30),
            bgTop = Color(0xFF0A2440),
            bgBottom = Color(0xFF040C16),
            card = Color(0xE6122438),
            card2 = Color(0xFF17304A),
            stroke = Color(0x446EC8FF),
            accent = Color(0xFF4DB7FF),
            accent2 = Color(0xFF7AD4FF),
            green = Color(0xFF3DFFD0),
            text = Color(0xFFF4FBFF),
            muted = Color(0xFFB7CDE0),
            danger = Color(0xFFFF8AA0),
            buttonStart = Color(0xFF2F7DFF),
            buttonEnd = Color(0xFF3DDCFF),
            nav = Color(0xF20A1828),
        )
        "dawn" -> SolanPalette(
            bg = Color(0xFF1A1424),
            bg2 = Color(0xFF2A2034),
            bgTop = Color(0xFF3A2848),
            bgBottom = Color(0xFF16101C),
            card = Color(0xE6282234),
            card2 = Color(0xFF322A40),
            stroke = Color(0x44FFD6A8),
            accent = Color(0xFFFFC48A),
            accent2 = Color(0xFFFF9EC4),
            green = Color(0xFF8CFFD0),
            text = Color(0xFFFFF8F4),
            muted = Color(0xFFE0D0C8),
            danger = Color(0xFFFF8AA0),
            buttonStart = Color(0xFFFFB06A),
            buttonEnd = Color(0xFFD48CFF),
            nav = Color(0xF2221A2C),
        )
        "day" -> SolanPalette(
            bg = Color(0xFF102038),
            bg2 = Color(0xFF183050),
            bgTop = Color(0xFF1C4068),
            bgBottom = Color(0xFF0C1A2C),
            card = Color(0xE6182C48),
            card2 = Color(0xFF1E3858),
            stroke = Color(0x44B8E0FF),
            accent = Color(0xFF7EC8FF),
            accent2 = Color(0xFFB8E4FF),
            green = Color(0xFF6CFFC4),
            text = Color(0xFFF7FBFF),
            muted = Color(0xFFC5D6E8),
            danger = Color(0xFFFF8AA0),
            buttonStart = Color(0xFF4C9BFF),
            buttonEnd = Color(0xFF7C5CFF),
            nav = Color(0xF2142840),
        )
        else -> SolanPalette(
            bg = Color(0xFF080B18),
            bg2 = Color(0xFF10152B),
            bgTop = Color(0xFF070A16),
            bgBottom = Color(0xFF0A1020),
            card = Color(0xE6151A2E),
            card2 = Color(0xFF1A2036),
            stroke = Color(0x33FFFFFF),
            accent = Color(0xFF8F8CFF),
            accent2 = Color(0xFFB08CFF),
            green = Color(0xFF2EE6A6),
            text = Color(0xFFF7F8FF),
            muted = Color(0xFFB7BDD3),
            danger = Color(0xFFFF6B8A),
            buttonStart = Color(0xFF6E8BFF),
            buttonEnd = Color(0xFFB07CFF),
            nav = Color(0xF20C1020),
        )
    }
}

fun clockTheme(hour: Int): String = when (hour) {
    in 5..7 -> "dawn"
    in 8..16 -> "day"
    in 17..19 -> "sunset"
    else -> "cosmic"
}

fun themeLabel(id: String): String = when (id) {
    "sunset" -> "غروب کیهانی"
    "aurora" -> "شفق زمردی"
    "ocean" -> "اقیانوس عمیق"
    "clock" -> "زنده با ساعت"
    else -> "کهکشانی شب"
}
