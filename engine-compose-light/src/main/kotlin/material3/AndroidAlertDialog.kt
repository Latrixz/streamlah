@file:JvmName("AndroidAlertDialog_androidKt")

package androidx.compose.material3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

/** Its parts in their order, over the screen; Back takes it away as its onDismissRequest says. */
@Composable fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, shape: Shape = RectangleShape, containerColor: Color = Color.Unspecified, iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified, textContentColor: Color = Color.Unspecified, tonalElevation: Dp = 0.dp, properties: DialogProperties = DialogProperties()) =
    Say(Says.Over(onDismissRequest), modifier) {
        icon?.invoke()
        if (title != null) CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.headlineSmall, content = title)
        text?.invoke()
        Say(null, across = true) { dismissButton?.invoke(); confirmButton() }
    }
