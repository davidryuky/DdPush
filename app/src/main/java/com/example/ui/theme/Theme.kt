package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val CleanMinimalismColorScheme = lightColorScheme(
  primary = Color(0xFFD32F2F), // Luffy's Red / Red Line
  onPrimary = Color.White,
  primaryContainer = Color(0xFFFFE082), // Straw Hat Yellow / Pirate Gold
  onPrimaryContainer = Color(0xFF5D4037),
  secondary = Color(0xFF1A237E), // Deep Sea Navy Blue / Marine
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFE8EAF6),
  onSecondaryContainer = Color(0xFF1A237E),
  background = Color(0xFFFCFAF6), // Sea Breeze Light Cream / Warm Map
  onBackground = Color(0xFF263238),
  surface = Color(0xFFF5EFE4), // Soft Sand / Bone Color
  onSurface = Color(0xFF263238),
  surfaceVariant = Color(0xFFEDE7DD),
  onSurfaceVariant = Color(0xFF4E342E),
  outline = Color(0xFFD7CCC8)
)

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme = CleanMinimalismColorScheme
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as Activity).window
      window.statusBarColor = colorScheme.background.toArgb()
      WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
    }
  }

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
