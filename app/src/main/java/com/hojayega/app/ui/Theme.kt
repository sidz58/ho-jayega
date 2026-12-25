package com.hojayega.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF17133D)
val Indigo = Color(0xFF3B2BDB)
val Marigold = Color(0xFFFFB81C)
val Mist = Color(0xFFF4F5FB)
val Lilac = Color(0xFFE4E3FA)
val Leaf = Color(0xFF0B7A4B)

private val colors = lightColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Lilac, onPrimaryContainer = Ink,
    secondary = Marigold, onSecondary = Ink,
    secondaryContainer = Lilac, onSecondaryContainer = Ink,
    background = Mist, onBackground = Ink,
    surface = Mist, onSurface = Ink, onSurfaceVariant = Color(0xFF5A5775),
    outline = Color(0xFF8D8AA8), outlineVariant = Color(0xFFD5D4E6),
)

// Generous line heights, because Devanagari marks sit above and below the letters.
private val type = Typography(
    displaySmall = TextStyle(fontSize = 40.sp, lineHeight = 54.sp, fontWeight = FontWeight.Black),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun HoJayegaTheme(content: @Composable () -> Unit) = MaterialTheme(colors, typography = type, content = content)
