package fr.navgps.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette issue de l'image de lancement : bleu nuit, cyan lumineux, touches orangées. */
object NavColors {
    val Night = Color(0xFF060D1F)
    val NightDeep = Color(0xFF030814)
    val Navy = Color(0xFF0B1631)
    val Surface = Color(0xFF0F1E40)
    val SurfaceHigh = Color(0xFF16295A)
    val Glass = Color(0xCC0B1631)
    val GlassBorder = Color(0x3355C8FF)
    val Cyan = Color(0xFF22D3EE)
    val Electric = Color(0xFF2E9BFF)
    val Sky = Color(0xFF7DD3FC)
    val Orange = Color(0xFFFF9F43)
    val Amber = Color(0xFFFFB86B)
    val Text = Color(0xFFEAF2FF)
    val TextDim = Color(0xFF9DB0D6)
    val Danger = Color(0xFFFF5470)
    val Success = Color(0xFF34D399)

    val accentGradient = Brush.horizontalGradient(listOf(Electric, Cyan))
    val warmGradient = Brush.horizontalGradient(listOf(Orange, Color(0xFFFF7A59)))
    val glassGradient = Brush.verticalGradient(listOf(Color(0xE6132550), Color(0xE60A1430)))
    val dividerGradient = Brush.horizontalGradient(listOf(Color.Transparent, Electric, Orange, Color.Transparent))
}

private val scheme = darkColorScheme(
    primary = NavColors.Electric,
    onPrimary = Color.White,
    secondary = NavColors.Cyan,
    onSecondary = NavColors.Night,
    tertiary = NavColors.Orange,
    onTertiary = NavColors.Night,
    background = NavColors.Night,
    onBackground = NavColors.Text,
    surface = NavColors.Surface,
    onSurface = NavColors.Text,
    surfaceVariant = NavColors.SurfaceHigh,
    onSurfaceVariant = NavColors.TextDim,
    surfaceContainer = NavColors.Surface,
    surfaceContainerHigh = NavColors.SurfaceHigh,
    outline = NavColors.GlassBorder,
    error = NavColors.Danger,
)

private val type = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 28.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 1.2.sp),
)

private val shapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
)

@Composable
fun NavGpsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = type, shapes = shapes) {
        // Texte clair par défaut partout (sans cela, un texte posé hors d'une « Surface » sort en noir)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides NavColors.Text, content = content,
        )
    }
}
