package com.nazzilha.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import com.nazzilha.app.R

private val Ink = Color(0xFF101A2B)
private val Amber = Color(0xFFFFB020)

private val Light = lightColorScheme(
    primary = Ink, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE3AE), onPrimaryContainer = Color(0xFF4A3000),
    secondary = Color(0xFF8A5A00), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE3AE), onSecondaryContainer = Color(0xFF4A3000),
    background = Color(0xFFF5F7FA), onBackground = Ink,
    surface = Color(0xFFF5F7FA), onSurface = Ink,
    surfaceVariant = Color(0xFFE6EBF2), onSurfaceVariant = Color(0xFF4E5B70),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE6EBF2),
    inverseSurface = Ink, inverseOnSurface = Color.White, inversePrimary = Amber,
    outline = Color(0xFF7C8AA0), outlineVariant = Color(0xFFD5DCE6),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFFBE3E1), onErrorContainer = Color(0xFF5F1410),
)

private val Dark = darkColorScheme(
    primary = Amber, onPrimary = Color(0xFF2B1C00),
    primaryContainer = Color(0xFF4A3508), onPrimaryContainer = Color(0xFFFFDFA3),
    secondary = Amber, onSecondary = Color(0xFF2B1C00),
    secondaryContainer = Color(0xFF4A3508), onSecondaryContainer = Color(0xFFFFDFA3),
    background = Color(0xFF0C131F), onBackground = Color(0xFFE7ECF4),
    surface = Color(0xFF0C131F), onSurface = Color(0xFFE7ECF4),
    surfaceVariant = Color(0xFF243044), onSurfaceVariant = Color(0xFFA9B6CA),
    surfaceContainerLowest = Color(0xFF080D16), surfaceContainerLow = Color(0xFF162032), surfaceContainer = Color(0xFF162032),
    surfaceContainerHigh = Color(0xFF1B273B), surfaceContainerHighest = Color(0xFF243044),
    inverseSurface = Color(0xFFE7ECF4), inverseOnSurface = Ink, inversePrimary = Color(0xFF8A5A00),
    outline = Color(0xFF7888A0), outlineVariant = Color(0xFF2C3A50),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF4F1B18), onErrorContainer = Color(0xFFFFDAD6),
)

private val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal), Font(R.font.plex_medium, FontWeight.Medium), Font(R.font.plex_bold, FontWeight.Bold),
)

private val Type = Typography().run {
    fun TextStyle.plex(w: FontWeight? = null) = copy(fontFamily = Plex, fontWeight = w ?: fontWeight, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified)
    copy(
        headlineMedium = headlineMedium.plex(FontWeight.Bold), headlineSmall = headlineSmall.plex(FontWeight.Bold),
        titleLarge = titleLarge.plex(FontWeight.Bold), titleMedium = titleMedium.plex(FontWeight.Bold), titleSmall = titleSmall.plex(FontWeight.Medium),
        bodyLarge = bodyLarge.plex(), bodyMedium = bodyMedium.plex(), bodySmall = bodySmall.plex(),
        labelLarge = labelLarge.plex(FontWeight.Medium), labelMedium = labelMedium.plex(FontWeight.Medium), labelSmall = labelSmall.plex(FontWeight.Medium),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    // The layout follows the language actually shown, not the phone's language (Arabic is the fallback).
    val direction = if (booleanResource(R.bool.rtl)) LayoutDirection.Rtl else LayoutDirection.Ltr
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
    }
}
