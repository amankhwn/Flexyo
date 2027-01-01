package com.musheer360.swiftslate.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val FlexyoDarkColors = darkColorScheme(
    background = Color(0xFF070708),
    surface = Color(0xFF121216),
    surfaceVariant = Color(0xFF1A1A20),
    surfaceContainerHigh = Color(0xFF22222A),
    onBackground = Color(0xFFF4F4F6),
    onSurface = Color(0xFFF4F4F6),
    onSurfaceVariant = Color(0xFF9B9BA8),
    outline = Color(0xFF2A2A34),
    primary = Color(0xFFEE1212),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF380B0B),
    onPrimaryContainer = Color(0xFFFFB4B4),
    error = Color(0xFFFF5252),
    tertiary = Color(0xFF30D158),
    tertiaryContainer = Color(0xFFFFD60A)
)

@Composable
fun SwiftSlateTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = FlexyoDarkColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
