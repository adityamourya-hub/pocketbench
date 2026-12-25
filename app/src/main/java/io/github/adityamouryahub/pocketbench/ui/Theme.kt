package io.github.adityamouryahub.pocketbench.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The same blue and neutrals as the HTML report, so the two read as one tool.
private val Light =
    lightColorScheme(
        primary = Color(0xFF1B64BE), onPrimary = Color.White,
        primaryContainer = Color(0xFFCCE3FD), onPrimaryContainer = Color(0xFF0E3D7E),
        secondaryContainer = Color(0xFFDCE8F6), onSecondaryContainer = Color(0xFF0E3D7E),
        background = Color(0xFFF6F6F4), onBackground = Color(0xFF191919),
        surface = Color(0xFFF6F6F4), onSurface = Color(0xFF191919),
        surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color.White,
        surfaceContainerHighest = Color(0xFFE9E9E5), onSurfaceVariant = Color(0xFF5C5C5C), outlineVariant = Color(0xFFDEDED9),
        error = Color(0xFFB3261E),
    )

private val Dark =
    darkColorScheme(
        primary = Color(0xFF6AABF1), onPrimary = Color(0xFF06264F),
        primaryContainer = Color(0xFF0F4A96), onPrimaryContainer = Color(0xFFCCE3FD),
        secondaryContainer = Color(0xFF26364A), onSecondaryContainer = Color(0xFFCCE3FD),
        background = Color(0xFF111111), onBackground = Color(0xFFEFEFEF),
        surface = Color(0xFF111111), onSurface = Color(0xFFEFEFEF),
        surfaceContainer = Color(0xFF1C1C1C), surfaceContainerHigh = Color(0xFF242424), surfaceContainerLow = Color(0xFF1C1C1C),
        surfaceContainerHighest = Color(0xFF333333), onSurfaceVariant = Color(0xFFABABAB), outlineVariant = Color(0xFF3A3A3A),
        error = Color(0xFFF2B8B5),
    )

@Composable
fun PocketBenchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
