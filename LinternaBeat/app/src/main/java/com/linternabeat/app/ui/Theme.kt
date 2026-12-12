package com.linternabeat.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Neon = Color(0xFF00E5FF)
val Magenta = Color(0xFFFF2D95)

private val scheme = darkColorScheme(
    primary = Neon,
    onPrimary = Color.Black,
    secondary = Magenta,
    onSecondary = Color.Black,
    background = Color(0xFF07070A),
    surface = Color(0xFF07070A),
    surfaceVariant = Color(0xFF17171E),
    surfaceContainer = Color(0xFF111117),
    surfaceContainerHigh = Color(0xFF1A1A22),
)

@Composable
fun LinternaTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme, content = content)
