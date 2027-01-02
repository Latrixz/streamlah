@file:JvmName("MaterialThemeKt")

package androidx.compose.material3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

class Shapes
/** Material's own sizes and weights: how large words are says what is a heading. */
class Typography(
    val displayLarge: TextStyle = style(57), val displayMedium: TextStyle = style(45), val displaySmall: TextStyle = style(36),
    val headlineLarge: TextStyle = style(32), val headlineMedium: TextStyle = style(28), val headlineSmall: TextStyle = style(24),
    val titleLarge: TextStyle = style(22), val titleMedium: TextStyle = style(16, FontWeight.Medium), val titleSmall: TextStyle = style(14, FontWeight.Medium),
    val bodyLarge: TextStyle = style(16), val bodyMedium: TextStyle = style(14), val bodySmall: TextStyle = style(12),
    val labelLarge: TextStyle = style(14, FontWeight.Medium), val labelMedium: TextStyle = style(12, FontWeight.Medium), val labelSmall: TextStyle = style(11, FontWeight.Medium),
)
private fun style(size: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontSize = size.sp, fontWeight = weight)
private val LocalScheme = staticCompositionLocalOf { Plain }
private val LocalShapes = staticCompositionLocalOf { Shapes() }
private val LocalTypography = staticCompositionLocalOf { Typography() }

object MaterialTheme {
    val colorScheme: ColorScheme @Composable get() = LocalScheme.current
    val typography: Typography @Composable get() = LocalTypography.current
    val shapes: Shapes @Composable get() = LocalShapes.current
}
@Composable fun MaterialTheme(colorScheme: ColorScheme = MaterialTheme.colorScheme, shapes: Shapes = MaterialTheme.shapes, typography: Typography = MaterialTheme.typography, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalScheme provides colorScheme, LocalShapes provides shapes, LocalTypography provides typography, content = content)
