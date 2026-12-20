package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.data.ThemeMode

private val DarkColors = darkColorScheme(
    primary = SkyBlue,
    onPrimary = NavyBg,
    primaryContainer = CardDarkElevated,
    onPrimaryContainer = SkyBlueSoft,
    secondary = TealBright,
    onSecondary = NavyBg,
    secondaryContainer = DeepTeal,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = Emerald,
    onTertiary = NavyBg,
    error = Crimson,
    onError = TextPrimaryDark,
    errorContainer = CrimsonDim,
    background = NavyBg,
    onBackground = TextPrimaryDark,
    surface = NavySurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = CardDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = BorderDark
)

private val LightColors = lightColorScheme(
    primary = ActionBlue,
    onPrimary = LightSurface,
    primaryContainer = SkyBlueSoft,
    onPrimaryContainer = TextPrimaryLight,
    secondary = DeepTeal,
    onSecondary = LightSurface,
    secondaryContainer = ColorTokens.lightTealBg,
    onSecondaryContainer = TextPrimaryLight,
    tertiary = Emerald,
    onTertiary = LightSurface,
    error = Crimson,
    onError = LightSurface,
    background = LightBg,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightCard,
    onSurfaceVariant = TextSecondaryLight,
    outline = LightBorder
)

private object ColorTokens {
    val lightTealBg = androidx.compose.ui.graphics.Color(0xFFCCFBF1)
}

private val AutoPilotShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun AutoPilotTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTO -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        typography = AutoPilotTypography,
        shapes = AutoPilotShapes,
        content = content
    )
}
