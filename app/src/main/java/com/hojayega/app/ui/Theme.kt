package com.hojayega.app.ui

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
import com.hojayega.app.ThemeMode

// Every role is set, because Material's defaults for the missing ones are purple.
private val light = lightColorScheme(
    primary = Color(0xFF1F5FA8), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E5FA), onPrimaryContainer = Color(0xFF0B2C52),
    inversePrimary = Color(0xFF9CC6F7),
    secondary = Color(0xFF4A6785), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E5F6), onSecondaryContainer = Color(0xFF12304F),
    tertiary = Color(0xFF1D6F7F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEBF1), onTertiaryContainer = Color(0xFF06363F),
    background = Color(0xFFF4F8FD), onBackground = Color(0xFF122033),
    surface = Color(0xFFF4F8FD), onSurface = Color(0xFF122033),
    surfaceVariant = Color(0xFFDFE9F4), onSurfaceVariant = Color(0xFF4C5E73),
    surfaceTint = Color(0xFF1F5FA8),
    surfaceBright = Color(0xFFF4F8FD), surfaceDim = Color(0xFFD5DFEA),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEEF4FB),
    surfaceContainer = Color(0xFFE8F0F9), surfaceContainerHigh = Color(0xFFE2ECF7), surfaceContainerHighest = Color(0xFFDCE7F3),
    inverseSurface = Color(0xFF26364A), inverseOnSurface = Color(0xFFEBF2FA),
    outline = Color(0xFF72869C), outlineVariant = Color(0xFFCBD8E6),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF5C1512),
)

private val dark = darkColorScheme(
    primary = Color(0xFF9CC6F7), onPrimary = Color(0xFF06294D),
    primaryContainer = Color(0xFF1C4876), onPrimaryContainer = Color(0xFFD6E8FC),
    inversePrimary = Color(0xFF1F5FA8),
    secondary = Color(0xFFB3C8DE), onSecondary = Color(0xFF1C3148),
    secondaryContainer = Color(0xFF223A55), onSecondaryContainer = Color(0xFFD5E5F6),
    tertiary = Color(0xFF8BD0DE), onTertiary = Color(0xFF05363F),
    tertiaryContainer = Color(0xFF174E5A), onTertiaryContainer = Color(0xFFCDEBF1),
    background = Color(0xFF0B1421), onBackground = Color(0xFFE3ECF6),
    surface = Color(0xFF0B1421), onSurface = Color(0xFFE3ECF6),
    surfaceVariant = Color(0xFF26384E), onSurfaceVariant = Color(0xFFA9BACD),
    surfaceTint = Color(0xFF9CC6F7),
    surfaceBright = Color(0xFF2A3C52), surfaceDim = Color(0xFF0B1421),
    surfaceContainerLowest = Color(0xFF101C2C), surfaceContainerLow = Color(0xFF101C2C),
    surfaceContainer = Color(0xFF142235), surfaceContainerHigh = Color(0xFF1B2B41), surfaceContainerHighest = Color(0xFF23354D),
    inverseSurface = Color(0xFFE3ECF6), inverseOnSurface = Color(0xFF1B2B41),
    outline = Color(0xFF7D91A7), outlineVariant = Color(0xFF2E4157),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410), errorContainer = Color(0xFF4D2226), onErrorContainer = Color(0xFFF9DEDC),
)

// Generous line heights, because Devanagari marks sit above and below the letters.
private val type = Typography(
    displaySmall = TextStyle(fontSize = 36.sp, lineHeight = 50.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
)

private val shapes = Shapes(medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(24.dp))

@Composable
fun ThemeMode.isDark() = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun HoJayegaTheme(isDark: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(if (isDark) dark else light, shapes, type, content)
