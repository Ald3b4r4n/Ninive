package app.ninive.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Lápis-lazúli das portas da Mesopotâmia sobre cinzas frios; ocre só para o que já foi lido. */
@Immutable
class Palette(
    val dark: Boolean,
    val page: Color,
    val card: Color,
    val side: Color,
    val line: Color,
    val ink: Color,
    val soft: Color,
    val accent: Color,
    val accentSoft: Color,
    val progress: Color,
    /** Fundo do leitor, atrás das páginas. */
    val desk: Color,
)

private val Light = Palette(
    false, Color(0xFFF2F4F7), Color.White, Color(0xFFE8ECF2), Color(0xFFD8DEE8), Color(0xFF172238), Color(0xFF5A667C),
    Color(0xFF1F4E9E), Color(0xFFDCE6F7), Color(0xFFC2841A), Color(0xFFD5DAE2),
)
private val Dark = Palette(
    true, Color(0xFF0F1420), Color(0xFF181F2E), Color(0xFF131927), Color(0xFF2A3347), Color(0xFFE4E8F0), Color(0xFF98A3B8),
    Color(0xFF8DB0F0), Color(0xFF22345A), Color(0xFFDDA443), Color(0xFF0A0E17),
)

val LocalPalette = staticCompositionLocalOf { Light }
val pal: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current

private val base = Typography()
private val type = Typography(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun NiniveTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) Dark else Light
    val on = if (dark) Color(0xFF0E1A33) else Color.White
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.accent, onPrimary = on, primaryContainer = p.accentSoft, onPrimaryContainer = p.ink,
        secondary = p.accent, onSecondary = on, secondaryContainer = p.accentSoft, onSecondaryContainer = p.ink,
        tertiary = p.progress, onTertiary = on, tertiaryContainer = p.accentSoft, onTertiaryContainer = p.ink,
        background = p.page, onBackground = p.ink, surface = p.page, onSurface = p.ink, surfaceVariant = p.side, onSurfaceVariant = p.soft,
        surfaceTint = p.accent, surfaceContainerLowest = p.card, surfaceContainerLow = p.card, surfaceContainer = p.card, surfaceContainerHigh = p.card, surfaceContainerHighest = p.side,
        outline = if (dark) Color(0xFF4A566E) else Color(0xFFA9B3C4), outlineVariant = p.line,
        error = if (dark) Color(0xFFF2877F) else Color(0xFFB3261E),
    )
    CompositionLocalProvider(LocalPalette provides p) { MaterialTheme(colorScheme = scheme, typography = type, content = content) }
}
