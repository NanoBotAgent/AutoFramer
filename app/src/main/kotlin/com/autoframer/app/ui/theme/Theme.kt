package com.autoframer.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val CropYellow = Color(0xFFFFD60A)
val StudioBlack = Color(0xFF0B0D10)
val StudioPanel = Color(0xFF161A20)
val StudioText = Color(0xFFF2F4F8)

private val AutoFramerColors = darkColorScheme(
    primary = CropYellow,
    onPrimary = StudioBlack,
    secondary = Color(0xFF6FA8C9),
    background = StudioBlack,
    onBackground = StudioText,
    surface = StudioPanel,
    onSurface = StudioText,
)

@Composable
fun AutoFramerTheme(content: @Composable () -> Unit) {
    // Camera viewfinder surfaces are always dark chrome.
    MaterialTheme(colorScheme = AutoFramerColors, content = content)
}
