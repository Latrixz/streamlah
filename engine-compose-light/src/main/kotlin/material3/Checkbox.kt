@file:JvmName("CheckboxKt")
@file:Suppress("UNUSED_PARAMETER")

package androidx.compose.material3

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

class CheckboxColors internal constructor()
private val Any = CheckboxColors()
object CheckboxDefaults { @Composable fun colors(c0: Color = Color.Unspecified, c1: Color = Color.Unspecified, c2: Color = Color.Unspecified, c3: Color = Color.Unspecified, c4: Color = Color.Unspecified, c5: Color = Color.Unspecified): CheckboxColors = Any }
@Composable fun Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: CheckboxColors = Any, interactionSource: MutableInteractionSource? = null) = Say(Says.Toggle(Says.Toggle.Kind.Box, checked, enabled, onCheckedChange?.let { { it(!checked) } }), modifier)
