package org.fscreen.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Accent = Color(0xFF7FD4C1)
private val DarkBackground = Color(0xFF101418)
private val DarkSurface = Color(0xFF1A2026)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF06201B),
    secondary = Accent,
    background = DarkBackground,
    surface = DarkSurface,
    onBackground = Color(0xFFE6EDF0),
    onSurface = Color(0xFFE6EDF0),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF116B5C),
    secondary = Color(0xFF116B5C),
)

@Composable
fun FScreenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
