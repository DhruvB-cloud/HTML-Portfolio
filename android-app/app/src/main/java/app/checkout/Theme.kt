package app.checkout

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF14121A)
val Card = Color(0xFF1F1C27)
val Line = Color(0xFF2F2B3A)
val Dim = Color(0xFFA29CB3)
val Gold = Color(0xFFF5C26B)
val Green = Color(0xFF7EE0A8)
val Red = Color(0xFFFF8A8A)
val MeBubble = Color(0xFF3A3150)

@Composable
fun CheckoutTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Gold, onPrimary = Color(0xFF1A1408), secondary = Green,
        background = Bg, surface = Card, surfaceVariant = Card, onBackground = Color(0xFFF2EFF7), onSurface = Color(0xFFF2EFF7),
        outline = Line, error = Red,
    ),
    content = content,
)
