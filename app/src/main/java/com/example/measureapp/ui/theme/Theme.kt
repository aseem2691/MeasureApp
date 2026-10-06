package com.example.measureapp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val ColorScheme = darkColorScheme(
    primary = MeasureColors.Laser,
    onPrimary = MeasureColors.LaserInk,
    secondary = MeasureColors.Paper,
    onSecondary = MeasureColors.Ink950,
    background = MeasureColors.Ink950,
    onBackground = MeasureColors.Paper,
    surface = MeasureColors.Ink900,
    onSurface = MeasureColors.Paper,
    surfaceVariant = MeasureColors.Ink800,
    onSurfaceVariant = MeasureColors.Mist,
    surfaceContainer = MeasureColors.Ink900,
    surfaceContainerHigh = MeasureColors.Ink800,
    outline = MeasureColors.Line,
    outlineVariant = MeasureColors.Hairline,
    error = MeasureColors.Coral,
)

private val AppTypography = Typography(
    headlineMedium = MeasureType.LargeTitle,
    titleLarge = MeasureType.Headline,
    titleMedium = MeasureType.Title,
    bodyLarge = MeasureType.Body,
    bodyMedium = MeasureType.Body,
    labelLarge = MeasureType.Callout,
    labelMedium = MeasureType.Caption,
)

/** Dark-first: the app always uses the graphite palette. */
@Composable
fun MeasureTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ColorScheme, typography = AppTypography, content = content)
}

@Deprecated("Use MeasureTheme", ReplaceWith("MeasureTheme(content)"))
@Composable
fun MeasureAppTheme(content: @Composable () -> Unit) = MeasureTheme(content)
