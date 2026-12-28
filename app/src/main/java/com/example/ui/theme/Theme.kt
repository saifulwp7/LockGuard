package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LockGuardDarkScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color(0xFF042219),
    primaryContainer = EmeraldSoft,
    onPrimaryContainer = EmeraldBright,
    secondary = SignalAmber,
    onSecondary = Color(0xFF281A03),
    secondaryContainer = SignalAmberBg,
    onSecondaryContainer = SignalAmber,
    tertiary = SkyInfo,
    onTertiary = Color(0xFF041D2C),
    tertiaryContainer = SkyInfoBg,
    onTertiaryContainer = SkyInfo,
    error = AlertCrimson,
    onError = Color(0xFFFFFFFF),
    errorContainer = AlertCrimsonBg,
    onErrorContainer = AlertCrimson,
    background = ObsidianBg,
    onBackground = IceWhite,
    surface = SlateSurface,
    onSurface = IceWhite,
    surfaceVariant = SlateContainer,
    onSurfaceVariant = SteelText,
    outline = SlateOutline,
    outlineVariant = SlateOutlineVariant
)

private val LockGuardLightScheme = lightColorScheme(
    primary = EmeraldDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = AmberDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = Color(0xFF0284C7),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0F2FE),
    onTertiaryContainer = Color(0xFF0C4A6E),
    error = CrimsonDark,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = AlabasterBg,
    onBackground = DeepSlateText,
    surface = CrispWhite,
    onSurface = DeepSlateText,
    surfaceVariant = LightContainer,
    onSurfaceVariant = SlateMutedLight,
    outline = LightOutline,
    outlineVariant = Color(0xFFE2E8F0)
)

val LockGuardShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LockGuardTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) LockGuardDarkScheme else LockGuardLightScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = LockGuardTypography,
        shapes = LockGuardShapes,
        content = content
    )
}
