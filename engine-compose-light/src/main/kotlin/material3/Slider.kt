@file:JvmName("SliderKt")
@file:Suppress("UNUSED_PARAMETER")

package androidx.compose.material3

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

class SliderColors internal constructor()
private val Any = SliderColors()
object SliderDefaults { @Composable fun colors(c0: Color = Color.Unspecified, c1: Color = Color.Unspecified, c2: Color = Color.Unspecified, c3: Color = Color.Unspecified, c4: Color = Color.Unspecified, c5: Color = Color.Unspecified, c6: Color = Color.Unspecified, c7: Color = Color.Unspecified, c8: Color = Color.Unspecified, c9: Color = Color.Unspecified): SliderColors = Any }
@Composable fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, valueRange: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null, colors: SliderColors = Any, interactionSource: MutableInteractionSource? = null) = Say(Says.Range(value, valueRange, steps, enabled, onValueChange, onValueChangeFinished), modifier)
