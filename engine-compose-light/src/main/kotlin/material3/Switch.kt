@file:JvmName("SwitchKt")
@file:Suppress("UNUSED_PARAMETER")

package androidx.compose.material3

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

class SwitchColors internal constructor()
private val Any = SwitchColors()
object SwitchDefaults { @Composable fun colors(c0: Color = Color.Unspecified, c1: Color = Color.Unspecified, c2: Color = Color.Unspecified, c3: Color = Color.Unspecified, c4: Color = Color.Unspecified, c5: Color = Color.Unspecified, c6: Color = Color.Unspecified, c7: Color = Color.Unspecified, c8: Color = Color.Unspecified, c9: Color = Color.Unspecified, c10: Color = Color.Unspecified, c11: Color = Color.Unspecified, c12: Color = Color.Unspecified, c13: Color = Color.Unspecified, c14: Color = Color.Unspecified, c15: Color = Color.Unspecified): SwitchColors = Any }
@Composable fun Switch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, thumbContent: (@Composable () -> Unit)? = null, enabled: Boolean = true,
    colors: SwitchColors = Any, interactionSource: MutableInteractionSource? = null) = Say(Says.Toggle(Says.Toggle.Kind.Switch, checked, enabled, onCheckedChange?.let { { it(!checked) } }), modifier)
