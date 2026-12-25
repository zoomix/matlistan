package se.kvrgic.matlistan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

/** True while the watch is dimmed, when screens draw outlines only. */
val LocalAmbient = compositionLocalOf { false }

val Dimmed = Color(0xFF8B8B8B)
val Gold = Color(0xFFFFD45C)
val Unsynced = Color(0xFF77796F)

private val Basil = ColorScheme(
    primary = Color(0xFFA8E06A),
    onPrimary = Color(0xFF14260A),
    primaryContainer = Color(0xFF2B4417),
    onPrimaryContainer = Color(0xFFD6F5B4),
    surfaceContainerLow = Color(0xFF161814),
    surfaceContainer = Color(0xFF1D1F1A),
    surfaceContainerHigh = Color(0xFF2A2D25),
    onSurface = Color(0xFFF1F3E9),
    onSurfaceVariant = Color(0xFFA9AE9C),
    background = Color.Black,
    error = Color(0xFFFFB4A9),
    errorContainer = Color(0xFF7A1D16),
    onErrorContainer = Color(0xFFFFB4A9),
)

@Composable
fun MatlistanTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Basil, content = content)
}
