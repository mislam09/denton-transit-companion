package io.github.mislam09.dentontransit.ui.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFF14593F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E8DB),
    onPrimaryContainer = Color(0xFF0A2C1F),
    secondary = Color(0xFF4F5F55),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE6DF),
    onSecondaryContainer = Color(0xFF1B2A21),
    tertiaryContainer = Color(0xFFFBE3B2),
    onTertiaryContainer = Color(0xFF3F2D00),
    background = Color(0xFFF6F5F0),
    onBackground = Color(0xFF191C1A),
    surface = Color(0xFFF6F5F0),
    onSurface = Color(0xFF191C1A),
    surfaceVariant = Color(0xFFE6E6DF),
    onSurfaceVariant = Color(0xFF4A4F4A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFDFCF8),
    surfaceContainer = Color(0xFFEFEEE8),
    surfaceContainerHigh = Color(0xFFEAE9E2),
    surfaceContainerHighest = Color(0xFFE4E3DC),
    outline = Color(0xFF757A75),
    outlineVariant = Color(0xFFD5D5CD),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD6B2),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF1C4634),
    onPrimaryContainer = Color(0xFFC9ECD8),
    secondary = Color(0xFFB5CCBE),
    onSecondary = Color(0xFF21352A),
    secondaryContainer = Color(0xFF33443A),
    onSecondaryContainer = Color(0xFFD5E6DB),
    tertiaryContainer = Color(0xFF56430F),
    onTertiaryContainer = Color(0xFFFBE3B2),
    background = Color(0xFF111412),
    onBackground = Color(0xFFE2E3DE),
    surface = Color(0xFF111412),
    onSurface = Color(0xFFE2E3DE),
    surfaceVariant = Color(0xFF3F4540),
    onSurfaceVariant = Color(0xFFBFC6BF),
    surfaceContainerLowest = Color(0xFF1C201D),
    surfaceContainerLow = Color(0xFF191D1A),
    surfaceContainer = Color(0xFF1D211E),
    surfaceContainerHigh = Color(0xFF272C28),
    surfaceContainerHighest = Color(0xFF323733),
    outline = Color(0xFF8A918A),
    outlineVariant = Color(0xFF3B413C),
)

/** Digits of equal width, so that columns of times line up. */
private const val TABULAR_DIGITS = "tnum"

private val Default = Typography()
private val AppTypography = Default.copy(
    headlineSmall = Default.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = Default.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Default.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)

val TimeStyle = TextStyle(
    fontWeight = FontWeight.SemiBold,
    fontSize = 18.sp,
    lineHeight = 24.sp,
    fontFeatureSettings = TABULAR_DIGITS,
)

@Composable
fun DentonTransitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        shapes = Shapes(medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(14.dp)),
        content = content,
    )
}
