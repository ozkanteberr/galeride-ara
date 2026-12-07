package com.galeriara.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val light = lightColorScheme(
    primary = Color(0xFF245D4E), onPrimary = Color.White,
    primaryContainer = Color(0xFFE0EBE3), onPrimaryContainer = Color(0xFF193F34),
    background = Color(0xFFF8F7F3), onBackground = Color(0xFF202923),
    surface = Color(0xFFFFFEFA), onSurface = Color(0xFF202923),
    surfaceVariant = Color(0xFFEEEFE8), onSurfaceVariant = Color(0xFF657067),
    outline = Color(0xFFB9C2B9), outlineVariant = Color(0xFFE1E4DC),
)
private val dark = darkColorScheme(
    primary = Color(0xFFA6D6BC), onPrimary = Color(0xFF153D2D),
    primaryContainer = Color(0xFF294B3B), onPrimaryContainer = Color(0xFFD6ECDD),
    background = Color(0xFF111915), onBackground = Color(0xFFE6EAE2),
    surface = Color(0xFF1A241E), onSurface = Color(0xFFE6EAE2),
    surfaceVariant = Color(0xFF263129), onSurfaceVariant = Color(0xFFB1BCAF),
    outline = Color(0xFF758375), outlineVariant = Color(0xFF354238),
)
private val type = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 23.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun GaleriAraTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) dark else light, typography = type, content = content)
}
