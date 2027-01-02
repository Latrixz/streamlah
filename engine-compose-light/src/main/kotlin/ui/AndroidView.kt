@file:JvmName("AndroidView_androidKt")

package androidx.compose.ui.viewinterop

import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says

val NoOpUpdate: (View) -> Unit = {}
/** A classic view inside a Compose screen: made once, and read in its place among the rest. */
@Composable fun <T : View> AndroidView(factory: (Context) -> T, modifier: Modifier = Modifier, update: (T) -> Unit = NoOpUpdate) {
    val context = LocalContext.current
    val view = remember { factory(context) }
    SideEffect { update(view) }
    Say(Says.Foreign(view), modifier)
}
