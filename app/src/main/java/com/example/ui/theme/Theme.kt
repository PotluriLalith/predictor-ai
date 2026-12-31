package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class JeeExtendedColors(
    val physics: Color,
    val chemistry: Color,
    val mathematics: Color,
    val confVeryHigh: Color,
    val confHigh: Color,
    val confMedium: Color,
    val confLow: Color,
    val confInsufficient: Color,
    val borderSubtle: Color,
    val positiveContainer: Color,
    val warningContainer: Color,
)

private val LightExtendedColors = JeeExtendedColors(
    physics = PhysicsLight,
    chemistry = ChemistryLight,
    mathematics = MathLight,
    confVeryHigh = ConfVeryHighLight,
    confHigh = ConfHighLight,
    confMedium = ConfMediumLight,
    confLow = ConfLowLight,
    confInsufficient = ConfInsufficientLight,
    borderSubtle = LightOutlineVariant,
    positiveContainer = Color(0xFFD1FAE5),
    warningContainer = Color(0xFFFEF3C7),
)

private val DarkExtendedColors = JeeExtendedColors(
    physics = PhysicsDark,
    chemistry = ChemistryDark,
    mathematics = MathDark,
    confVeryHigh = ConfVeryHighDark,
    confHigh = ConfHighDark,
    confMedium = ConfMediumDark,
    confLow = ConfLowDark,
    confInsufficient = ConfInsufficientDark,
    borderSubtle = DarkOutlineVariant,
    positiveContainer = Color(0xFF064E3B),
    warningContainer = Color(0xFF78350F),
)

val LocalJeeColors = staticCompositionLocalOf { LightExtendedColors }

private val LightColorScheme = lightColorScheme(
    primary = IndigoPrimary,
    onPrimary = IndigoOnPrimary,
    primaryContainer = IndigoPrimaryContainer,
    onPrimaryContainer = IndigoOnPrimaryContainer,
    secondary = TealSecondary,
    onSecondary = TealOnSecondary,
    secondaryContainer = TealSecondaryContainer,
    onSecondaryContainer = TealOnSecondaryContainer,
    tertiary = AmberTertiary,
    onTertiary = AmberOnTertiary,
    tertiaryContainer = AmberTertiaryContainer,
    onTertiaryContainer = AmberOnTertiaryContainer,
    error = ErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
)

private val DarkColorScheme = darkColorScheme(
    primary = IndigoPrimaryDark,
    onPrimary = IndigoOnPrimaryDark,
    primaryContainer = IndigoPrimaryContainerDark,
    onPrimaryContainer = IndigoOnPrimaryContainerDark,
    secondary = TealSecondaryDark,
    onSecondary = TealOnSecondaryDark,
    secondaryContainer = TealSecondaryContainerDark,
    onSecondaryContainer = TealOnSecondaryContainerDark,
    tertiary = AmberTertiaryDark,
    onTertiary = AmberOnTertiaryDark,
    tertiaryContainer = AmberTertiaryContainerDark,
    onTertiaryContainer = AmberOnTertiaryContainerDark,
    error = ErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceVariant,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun JeePredictorTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalJeeColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

fun JeeExtendedColors.colorForSubject(subject: String): Color = when (subject.lowercase()) {
    "physics" -> physics
    "chemistry" -> chemistry
    "mathematics", "maths" -> mathematics
    else -> physics
}

fun JeeExtendedColors.colorForConfidence(label: String): Color = when (label.lowercase()) {
    "very high" -> confVeryHigh
    "high" -> confHigh
    "medium" -> confMedium
    "low" -> confLow
    else -> confInsufficient
}
