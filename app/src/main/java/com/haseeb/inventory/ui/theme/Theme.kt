package com.haseeb.inventory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

// Vyapar-style palette: strong blue header, red primary action, light grey page, white cards.
val Blue = Color(0xFF1E4FB8)
val BlueDark = Color(0xFF163C8C)
val BlueLight = Color(0xFFE6EDFB)
val Red = Color(0xFFE53935)
val Page = Color(0xFFF1F3F8)
val Ink = Color(0xFF1F2430)
val Muted = Color(0xFF6B7385)
val Green = Color(0xFF2E7D32)
val GreenLight = Color(0xFFE3F3E5)
val Yellow = Color(0xFFF9A825)
val YellowLight = Color(0xFFFFF6D9)
val Orange = Color(0xFFEF6C00)
val OrangeLight = Color(0xFFFFEBD9)
val LineGrey = Color(0xFFE3E6EE)

@Composable
fun InventoryTheme(fontScale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * fontScale)) {
        MaterialTheme(
            colorScheme = lightColorScheme(
                primary = Blue, onPrimary = Color.White, secondary = Red, onSecondary = Color.White,
                background = Page, surface = Color.White, onSurface = Ink, surfaceVariant = BlueLight,
                outline = LineGrey, error = Red,
            ),
            content = content,
        )
    }
}
