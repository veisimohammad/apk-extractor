package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.AccentColor
import com.example.data.ThemeMode

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun buildLightScheme(accent: AccentColor): ColorScheme {
    val (primary, primaryContainer, onPrimaryContainer) = when (accent) {
        AccentColor.INDIGO -> Triple(IndigoPrimary, IndigoContainerLight, Color(0xFF1E1B4B))
        AccentColor.EMERALD -> Triple(EmeraldPrimary, EmeraldContainerLight, Color(0xFF064E3B))
        AccentColor.VIOLET -> Triple(VioletPrimary, VioletContainerLight, Color(0xFF2E1065))
        AccentColor.ORANGE -> Triple(OrangePrimary, OrangeContainerLight, Color(0xFF7C2D12))
    }
    return lightColorScheme(
        primary = primary,
        onPrimary = Color.White,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = TealSecondary,
        onSecondary = Color.White,
        secondaryContainer = TealContainerLight,
        onSecondaryContainer = Color(0xFF0F3D38),
        tertiary = CoralAccent,
        onTertiary = Color.White,
        tertiaryContainer = CoralContainerLight,
        onTertiaryContainer = Color(0xFF7F1D1D),
        background = LightBackground,
        onBackground = LightOnBackground,
        surface = LightSurface,
        onSurface = LightOnSurface,
        surfaceVariant = LightSurfaceVariant,
        onSurfaceVariant = LightOnSurfaceVariant,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = LightSurfaceContainerLow,
        surfaceContainer = LightSurfaceContainer,
        surfaceContainerHigh = LightSurfaceContainerHigh,
        surfaceContainerHighest = Color(0xFFDDE2EC),
        outline = LightOutline,
        outlineVariant = LightOutlineVariant,
        error = Color(0xFFDC2626),
        onError = Color.White,
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D),
    )
}

private fun buildDarkScheme(accent: AccentColor): ColorScheme {
    val (primary, primaryContainer, onPrimaryContainer) = when (accent) {
        AccentColor.INDIGO -> Triple(IndigoPrimaryDark, IndigoContainerDark, Color(0xFFE0E7FF))
        AccentColor.EMERALD -> Triple(EmeraldPrimaryDark, EmeraldContainerDark, Color(0xFFD1FAE5))
        AccentColor.VIOLET -> Triple(VioletPrimaryDark, VioletContainerDark, Color(0xFFEDE9FE))
        AccentColor.ORANGE -> Triple(OrangePrimaryDark, OrangeContainerDark, Color(0xFFFFEDD5))
    }
    return darkColorScheme(
        primary = primary,
        onPrimary = Color(0xFF0F1117),
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = TealSecondaryDark,
        onSecondary = Color(0xFF042F2E),
        secondaryContainer = TealContainerDark,
        onSecondaryContainer = Color(0xFFCCFBF1),
        tertiary = CoralAccentDark,
        onTertiary = Color(0xFF450A0A),
        tertiaryContainer = CoralContainerDark,
        onTertiaryContainer = Color(0xFFFFE4E6),
        background = DarkBackground,
        onBackground = DarkOnBackground,
        surface = DarkSurface,
        onSurface = DarkOnSurface,
        surfaceVariant = DarkSurfaceVariant,
        onSurfaceVariant = DarkOnSurfaceVariant,
        surfaceContainerLowest = Color(0xFF0B0D12),
        surfaceContainerLow = DarkSurfaceContainerLow,
        surfaceContainer = DarkSurfaceContainer,
        surfaceContainerHigh = DarkSurfaceContainerHigh,
        surfaceContainerHighest = Color(0xFF2D3242),
        outline = DarkOutline,
        outlineVariant = DarkOutlineVariant,
        error = Color(0xFFFCA5A5),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF7F1D1D),
        onErrorContainer = Color(0xFFFEE2E2),
    )
}

@Composable
fun ApkManagerTheme(
    themeMode: ThemeMode,
    accentColor: AccentColor,
    useDynamicColor: Boolean,
    isPersian: Boolean,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (isDark) buildDarkScheme(accentColor) else buildLightScheme(accentColor)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = buildAppTypography(isPersian = isPersian),
        shapes = AppShapes,
        content = content,
    )
}
