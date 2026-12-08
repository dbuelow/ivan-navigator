package app.ivan.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.ivan.module.R

/**
 * "Ivan Night": dark petrol surfaces, one bright ice accent, thin light lines instead of shadows.
 * The menu, the menu bar, dialogs and the cards on the map all use it – calm on the map, readable at night.
 */
object IvanColors {
    /** Menu, panel and menu bar background. */
    val Night = Color(0xFF09161D)
    /** Tiles and cards. */
    val Tile = Color(0xFF10232C)
    /** Raised elements on tiles (buttons, fields). */
    val Raised = Color(0xFF163039)
    /** Thin outline of tiles (white at 7 %). */
    val Line = Color(0x12FFFFFF)
    val Text = Color(0xFFEEF5F7)
    val Muted = Color(0xFF8FA7B0)
    val Danger = Color(0xFFFF7A6B)
    val Warn = Color(0xFFFFB547)
    /** "follow paused" highlight on the menu bar. */
    val Attention = Color(0xFFFFD54F)
    val Petrol = Color(0xFF255B69)

    /** Cards on the map: [Night] slightly see-through. */
    val MapCard = Color(0xEB09161D)
    val MapCardLine = Color(0x1FFFFFFF)

    // Surface classes (track coloring, surface tile)
    val Paved = Color(0xFFA9B7BE)
    val Gravel = Color(0xFFE7B65C)
    val Unpaved = Color(0xFFB97F4B)
    val Trail = Color(0xFF79D98A)
}

/** The one bright accent – chosen in Map style. */
enum class IvanAccent(val label: String, val colors: AccentColors) {
    ICE("Ice blue", AccentColors(Color(0xFF8EE6F5), Color(0xFF052730), Color(0xFF1F5666), Color(0xFF0F2C38))),
    LIME("Trail lime", AccentColors(Color(0xFFC9F26A), Color(0xFF1C2A00), Color(0xFF24453A), Color(0xFF10251F))),
}

/**
 * Colors of an accent: [accent] itself, [onAccent] for text and icons on it, [soft] (tinted background of
 * switched-on tiles and icon squares) and the gradient of the followed-track card ([heroTop] → [heroBottom]).
 */
class AccentColors(val accent: Color, val onAccent: Color, val heroTop: Color, val heroBottom: Color) {
    val soft: Color = accent.copy(alpha = 0.14f)
}

private val LocalIvanAccent = staticCompositionLocalOf { IvanAccent.ICE }

/** Colors of the current accent (set by [IvanDarkTheme]). */
val accentColors: AccentColors
    @Composable @ReadOnlyComposable get() = LocalIvanAccent.current.colors

private val darkScheme = darkColorScheme(
    primary = IvanAccent.ICE.colors.accent, onPrimary = IvanAccent.ICE.colors.onAccent,
    primaryContainer = Color(0xFF1A4A58), onPrimaryContainer = Color.White,
    inversePrimary = IvanColors.Petrol,
    secondary = Color(0xFFA9CBD6), onSecondary = IvanAccent.ICE.colors.onAccent,
    secondaryContainer = IvanColors.Raised, onSecondaryContainer = IvanColors.Text,
    tertiary = Color(0xFFA8C8B9), onTertiary = Color(0xFF13201B),
    tertiaryContainer = Color(0xFF3F5A51), onTertiaryContainer = Color.White,
    background = IvanColors.Night, onBackground = IvanColors.Text,
    surface = IvanColors.Night, onSurface = IvanColors.Text,
    surfaceVariant = IvanColors.Raised, onSurfaceVariant = IvanColors.Muted,
    surfaceContainerLowest = Color(0xFF060F14),
    surfaceContainerLow = Color(0xFF0C1C24),
    surfaceContainer = Color(0xFF0E2029),
    surfaceContainerHigh = IvanColors.Tile,
    surfaceContainerHighest = IvanColors.Raised,
    surfaceBright = Color(0xFF1D3A45),
    outline = Color(0xFF55707A), outlineVariant = Color(0xFF1B3039),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
)

/** High contrast (option "High contrast", bright sunlight): secondary texts and lines much brighter. */
private val darkHighContrast = darkScheme.copy(
    onSurfaceVariant = Color(0xFFE3EDF0),
    outline = Color(0xFF9DB7C1), outlineVariant = Color(0xFF55798A),
)

/** Inter (SIL Open Font License, module-api/licenses), one variable font file for all weights. */
private fun inter(display: Boolean) = FontFamily(
    listOf(400, 500, 600, 700, 800).map { w ->
        Font(
            R.font.inter, FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("opsz", if (display) 32f else 14f)),
        )
    },
)

/** Body text. */
val InterText = inter(display = false)
/** Large titles and numbers: Inter's display cut, tighter. */
val InterDisplay = inter(display = true)

private val typography = Typography().let { t ->
    fun TextStyle.text() = copy(fontFamily = InterText)
    fun TextStyle.display(weight: FontWeight, spacing: Float = -0.5f) =
        copy(fontFamily = InterDisplay, fontWeight = weight, letterSpacing = spacing.sp)
    Typography(
        displayLarge = t.displayLarge.display(FontWeight.ExtraBold, -1.5f),
        displayMedium = t.displayMedium.display(FontWeight.ExtraBold, -1.5f),
        displaySmall = t.displaySmall.display(FontWeight.ExtraBold, -1f),
        headlineLarge = t.headlineLarge.display(FontWeight.Bold),
        headlineMedium = t.headlineMedium.display(FontWeight.ExtraBold),
        headlineSmall = t.headlineSmall.display(FontWeight.Bold, -0.3f),
        titleLarge = t.titleLarge.display(FontWeight.Bold, -0.3f),
        titleMedium = t.titleMedium.text().copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = t.titleSmall.text().copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.text().copy(letterSpacing = 0.sp),
        bodyMedium = t.bodyMedium.text().copy(letterSpacing = 0.sp),
        bodySmall = t.bodySmall.text().copy(letterSpacing = 0.sp),
        labelLarge = t.labelLarge.text().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = t.labelMedium.text().copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.text().copy(fontWeight = FontWeight.SemiBold),
    )
}

/**
 * The whole app: dark "Ivan Night" with [accent] (null: the accent of the theme around it), [highContrast] brightens
 * secondary texts and lines.
 */
@Composable
fun IvanDarkTheme(highContrast: Boolean = false, accent: IvanAccent? = null, content: @Composable () -> Unit) {
    val a = accent ?: LocalIvanAccent.current
    val base = if (highContrast) darkHighContrast else darkScheme
    val scheme = base.copy(primary = a.colors.accent, onPrimary = a.colors.onAccent, onSecondary = a.colors.onAccent)
    CompositionLocalProvider(LocalIvanAccent provides a) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
