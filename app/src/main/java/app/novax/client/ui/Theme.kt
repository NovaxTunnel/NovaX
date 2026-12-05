package app.novax.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

class NovaPalette(val name: String, val primary: Color, val secondary: Color, val bg: Color, val surface: Color)

val NOVA_PALETTES = listOf(
    NovaPalette("نوا", Color(0xFF7C5CFF), Color(0xFF22D3EE), Color(0xFF080B14), Color(0xFF111626)),
    NovaPalette("اقیانوس", Color(0xFF3B82F6), Color(0xFF14B8A6), Color(0xFF061018), Color(0xFF0E1B26)),
    NovaPalette("غروب", Color(0xFFFB923C), Color(0xFFF43F5E), Color(0xFF140A0A), Color(0xFF211214)),
    NovaPalette("جنگل", Color(0xFF22C55E), Color(0xFFA3E635), Color(0xFF07110C), Color(0xFF0F1D15)),
    NovaPalette("صورتی", Color(0xFFEC4899), Color(0xFFA855F7), Color(0xFF120815), Color(0xFF1D1024)),
    NovaPalette("آمولد", Color(0xFF8B5CF6), Color(0xFF06B6D4), Color(0xFF000000), Color(0xFF0B0B0F)),
)

/** Live theme state: every colour below is read at composition time, so changing it recolours the whole app. */
object ThemeState {
    var index by mutableIntStateOf(0)
    var glow by mutableStateOf(true)
    var paletteStyle by mutableIntStateOf(2)
    val palette: NovaPalette get() = NOVA_PALETTES[index.coerceIn(0, NOVA_PALETTES.lastIndex)]
}

val Bg: Color get() = ThemeState.palette.bg
val Surface2: Color get() = ThemeState.palette.surface
val Violet: Color get() = ThemeState.palette.primary
val Cyan: Color get() = if (ThemeState.paletteStyle == 1) ThemeState.palette.primary else ThemeState.palette.secondary
val Tertiary: Color get() = when (ThemeState.paletteStyle) {
    3 -> when (ThemeState.index) {
        0 -> Color(0xFF34D399); 1 -> Color(0xFFF59E0B); 2 -> Color(0xFF38BDF8)
        3 -> Color(0xFF60A5FA); 4 -> Color(0xFFF472B6); else -> Color(0xFFA3E635)
    }
    else -> Cyan
}
val Mint = Color(0xFF34D399)
val Amber = Color(0xFFFBBF24)
val Rose = Color(0xFFFB7185)
val TextHi = Color(0xFFF1F5FF)
val TextLo = Color(0xFF8B93AD)
val Accent: Brush get() = Brush.linearGradient(listOf(Violet, Cyan))
val DialogBg: Color get() = Surface2.copy(alpha = 1f)

@Composable
fun NovaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Violet, secondary = Cyan, tertiary = Tertiary, background = Bg, surface = Surface2,
            onSurface = TextHi, onBackground = TextHi, onPrimary = Color.White,
            surfaceVariant = Surface2, onSurfaceVariant = TextLo,
        ),
        typography = Typography(),
        content = content,
    )
}

@Composable
fun NovaBackground(content: @Composable BoxScope.() -> Unit) {
    val glow = ThemeState.glow
    val p = Violet
    val s = Cyan
    Box(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .drawBehind {
                if (glow) {
                    drawRect(Brush.radialGradient(
                        colors = listOf(p.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(size.width * 0.1f, size.height * 0.02f), radius = size.width * 1.0f))
                    drawRect(Brush.radialGradient(
                        colors = listOf(s.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width * 0.95f, size.height * 0.55f), radius = size.width * 0.9f))
                }
            },
        content = content,
    )
}
