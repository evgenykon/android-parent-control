package io.github.evgenykon.parentcontrol.child.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = lightColorScheme(
    primary = Color(0xFF1F6FEB),
    onPrimary = Color.White,
    secondary = Color(0xFF2DA44E),
    error = Color(0xFFD1242F),
    surface = Color(0xFFFFFFFF),
    background = Color(0xFFF6F8FA),
)

@Composable
fun ParentControlTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
