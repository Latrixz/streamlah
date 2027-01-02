@file:JvmName("ButtonKt")

package androidx.compose.material3

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.NoPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.RowScopeInstance
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

class ButtonColors internal constructor()
class ButtonElevation internal constructor()
private val Any = ButtonColors()
object ButtonDefaults {
    @Composable fun buttonColors(containerColor: Color = Color.Unspecified, contentColor: Color = Color.Unspecified, disabledContainerColor: Color = Color.Unspecified, disabledContentColor: Color = Color.Unspecified): ButtonColors = Any
    @Composable fun outlinedButtonColors(containerColor: Color = Color.Unspecified, contentColor: Color = Color.Unspecified, disabledContainerColor: Color = Color.Unspecified, disabledContentColor: Color = Color.Unspecified): ButtonColors = Any
    @Composable fun textButtonColors(containerColor: Color = Color.Unspecified, contentColor: Color = Color.Unspecified, disabledContainerColor: Color = Color.Unspecified, disabledContentColor: Color = Color.Unspecified): ButtonColors = Any
}
@Composable fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, colors: ButtonColors = Any, elevation: ButtonElevation? = null, border: BorderStroke? = null,
    contentPadding: PaddingValues = NoPadding, interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) = Say(Says.Press(enabled, onClick), modifier, across = true) { RowScopeInstance.content() }
@Composable fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, colors: ButtonColors = Any, elevation: ButtonElevation? = null, border: BorderStroke? = null,
    contentPadding: PaddingValues = NoPadding, interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) = Say(Says.Press(enabled, onClick), modifier, across = true) { RowScopeInstance.content() }
@Composable fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, colors: ButtonColors = Any, elevation: ButtonElevation? = null, border: BorderStroke? = null,
    contentPadding: PaddingValues = NoPadding, interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) = Say(Says.Press(enabled, onClick), modifier, across = true) { RowScopeInstance.content() }
