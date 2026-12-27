package com.hojayega.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hojayega.app.R
import com.hojayega.app.ThemeMode

/** The brand: a sunrise, from coral through pink to violet. */
val Sunrise = listOf(Color(0xFFFF8A3D), Color(0xFFF23D7F), Color(0xFF7B3FF2))
val SunriseBrush = Brush.linearGradient(Sunrise)
/** The sky before it, behind a call from Future You. */
val Night = listOf(Color(0xFF2A1757), Color(0xFF160C33), Color(0xFF0A0614))

// Every role is set, because Material's defaults for the missing ones are purple.
private val light = lightColorScheme(
    primary = Color(0xFFCC3A0A), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCD), onPrimaryContainer = Color(0xFF3A0B00),
    inversePrimary = Color(0xFFFF9466),
    secondary = Color(0xFFB0246A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFD9E6), onSecondaryContainer = Color(0xFF3E0022),
    tertiary = Color(0xFF00796B), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB2F1E5), onTertiaryContainer = Color(0xFF00201B),
    background = Color(0xFFFFF9F6), onBackground = Color(0xFF1F1530),
    surface = Color(0xFFFFF9F6), onSurface = Color(0xFF1F1530),
    surfaceVariant = Color(0xFFF3E5E8), onSurfaceVariant = Color(0xFF665665),
    surfaceTint = Color(0xFFCC3A0A),
    surfaceBright = Color(0xFFFFF9F6), surfaceDim = Color(0xFFE8D9DC),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFEF2ED),
    surfaceContainer = Color(0xFFFBEDE9), surfaceContainerHigh = Color(0xFFF7E6E4), surfaceContainerHighest = Color(0xFFF1DFE0),
    inverseSurface = Color(0xFF342A44), inverseOnSurface = Color(0xFFFBEEF8),
    outline = Color(0xFF8C7A88), outlineVariant = Color(0xFFE4D2D6),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF5C1512),
)

private val dark = darkColorScheme(
    primary = Color(0xFFFF9466), onPrimary = Color(0xFF4A1300),
    primaryContainer = Color(0xFF7A2A0A), onPrimaryContainer = Color(0xFFFFDBCD),
    inversePrimary = Color(0xFFCC3A0A),
    secondary = Color(0xFFFF8FC0), onSecondary = Color(0xFF55002F),
    secondaryContainer = Color(0xFF4E2150), onSecondaryContainer = Color(0xFFFFD9E6),
    tertiary = Color(0xFF5FE0C4), onTertiary = Color(0xFF00382F),
    tertiaryContainer = Color(0xFF005045), onTertiaryContainer = Color(0xFFB2F1E5),
    background = Color(0xFF110C1E), onBackground = Color(0xFFF2ECF9),
    surface = Color(0xFF110C1E), onSurface = Color(0xFFF2ECF9),
    surfaceVariant = Color(0xFF332A4A), onSurfaceVariant = Color(0xFFBDB2D1),
    surfaceTint = Color(0xFFFF9466),
    surfaceBright = Color(0xFF382E52), surfaceDim = Color(0xFF110C1E),
    surfaceContainerLowest = Color(0xFF150F25), surfaceContainerLow = Color(0xFF181229),
    surfaceContainer = Color(0xFF1E1732), surfaceContainerHigh = Color(0xFF281F3F), surfaceContainerHighest = Color(0xFF32284C),
    inverseSurface = Color(0xFFF2ECF9), inverseOnSurface = Color(0xFF281F3F),
    outline = Color(0xFF8F84A6), outlineVariant = Color(0xFF3B3155),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410), errorContainer = Color(0xFF4D2226), onErrorContainer = Color(0xFFF9DEDC),
)

/** Anek, by Ek Type: one variable font for Latin and Devanagari. Other scripts fall back to the phone's own fonts. */
@OptIn(ExperimentalTextApi::class)
private fun anek(weight: Int, width: Float = 100f) = Font(
    R.font.anek, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
)

private val body = FontFamily(anek(400), anek(500), anek(600), anek(700))
/** A little wider and heavier, for headlines. */
val Display = FontFamily(anek(600, 112f), anek(700, 112f), anek(800, 112f))

// Generous line heights, because Devanagari marks sit above and below the letters.
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, family: FontFamily = body) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val type = Typography(
    displayLarge = style(52, 66, FontWeight.ExtraBold, Display),
    displayMedium = style(44, 56, FontWeight.ExtraBold, Display),
    displaySmall = style(38, 50, FontWeight.ExtraBold, Display),
    headlineLarge = style(32, 42, FontWeight.Bold, Display),
    headlineMedium = style(28, 38, FontWeight.Bold, Display),
    headlineSmall = style(24, 34, FontWeight.Bold, Display),
    titleLarge = style(22, 30, FontWeight.Bold, Display),
    titleMedium = style(18, 26, FontWeight.SemiBold),
    titleSmall = style(16, 22, FontWeight.SemiBold),
    bodyLarge = style(18, 26),
    bodyMedium = style(16, 22),
    bodySmall = style(14, 20),
    labelLarge = style(16, 22, FontWeight.SemiBold),
    labelMedium = style(14, 18, FontWeight.Medium),
    labelSmall = style(12, 16, FontWeight.Medium),
)

private val shapes = Shapes(medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(26.dp))

@Composable
fun ThemeMode.isDark() = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun HoJayegaTheme(isDark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(if (isDark) dark else light, shapes, type, content)
