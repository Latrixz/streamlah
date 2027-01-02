@file:JvmName("RadioButtonKt")
@file:Suppress("UNUSED_PARAMETER")

package androidx.compose.material3

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

class RadioButtonColors internal constructor()
private val Any = RadioButtonColors()
object RadioButtonDefaults { @Composable fun colors(c0: Color = Color.Unspecified, c1: Color = Color.Unspecified, c2: Color = Color.Unspecified, c3: Color = Color.Unspecified): RadioButtonColors = Any }
@Composable fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: RadioButtonColors = Any, interactionSource: MutableInteractionSource? = null) = Say(Says.Toggle(Says.Toggle.Kind.Radio, selected, enabled, onClick), modifier)
