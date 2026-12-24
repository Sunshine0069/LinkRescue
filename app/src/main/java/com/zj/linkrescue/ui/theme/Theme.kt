package com.zj.linkrescue.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val fieldColors = darkColorScheme(
    background = Night, surface = PanelBlue,
    surfaceContainer = PanelBlue, surfaceVariant = Color(0xFF1C2938),
    primary = Sky, onPrimary = Night, secondary = Mint, onSecondary = Night,
    primaryContainer = Color(0xFF103B50), onPrimaryContainer = Color(0xFFA5E3FF),
    secondaryContainer = Color(0xFF163C50), onSecondaryContainer = Color(0xFF83D9FF),
    surfaceContainerLow = Color(0xFF101A26), surfaceContainerHigh = Color(0xFF1D2C3D),
    surfaceContainerHighest = Color(0xFF223246), surfaceTint = Sky,
    outline = Color(0xFF70889F),
    onSurface = Color(0xFFF1F5F9), onBackground = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF9CAFC3), outlineVariant = Color(0xFF29394B),
    error = Color(0xFFFF8590)
)

// Shared status and alert colors keep their meaning when switching roles.
private val dispatchColors = fieldColors.copy(
    background = Color(0xFF100E1B), surface = Color(0xFF1D192E),
    surfaceContainer = Color(0xFF1D192E), surfaceVariant = Color(0xFF2C2641),
    primary = Color(0xFFC4ADFF), onPrimary = Color(0xFF23133F),
    primaryContainer = Color(0xFF42306D), onPrimaryContainer = Color(0xFFE9DCFF),
    secondaryContainer = Color(0xFF392B59), onSecondaryContainer = Color(0xFFDCCAFF),
    surfaceContainerLow = Color(0xFF191527), surfaceContainerHigh = Color(0xFF2B2540),
    surfaceContainerHighest = Color(0xFF352D4E), surfaceTint = Color(0xFFC4ADFF),
    outline = Color(0xFF9488AC), outlineVariant = Color(0xFF403654),
    onSurfaceVariant = Color(0xFFC0B8D2)
)

@Composable
fun LinkRescueTheme(dispatch: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dispatch) dispatchColors else fieldColors,
        typography = Typography,
        content = content
    )
}
