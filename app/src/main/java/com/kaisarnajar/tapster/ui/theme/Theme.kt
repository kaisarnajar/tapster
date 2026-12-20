package com.kaisarnajar.tapster.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Navy = Color(0xFF1F3A5F)
private val Sky = Color(0xFF7FB3E6)

private val LightColors = lightColorScheme(
    primary = Navy,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6F7),
    onPrimaryContainer = Color(0xFF0B1E33),
    secondary = Color(0xFF4F6A85),
    tertiary = Color(0xFF8A5A00),
    error = Color(0xFFB3261E)
)

private val DarkColors = darkColorScheme(
    primary = Sky,
    onPrimary = Color(0xFF0B1E33),
    primaryContainer = Color(0xFF2C4C73),
    onPrimaryContainer = Color(0xFFD6E6F7),
    secondary = Color(0xFFB4C8DD),
    tertiary = Color(0xFFF0BF6A),
    error = Color(0xFFF2B8B5)
)

@Composable
fun TapsterTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
