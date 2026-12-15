package io.github.hakuukah.kunkunshi.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = lightColorScheme(
    primary = Color(0xFF8B2E2E),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF3C6E71),
    background = Color(0xFFF7F0E6),
    surface = Color(0xFFFFFBF5),
    surfaceVariant = Color(0xFFEDE3D6),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
