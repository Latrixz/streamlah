@file:JvmName("AnimatedVisibilityKt")

package androidx.compose.animation

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.streamlah.compose.light.Say

class EnterTransition internal constructor() { companion object { val None = EnterTransition() } }
class ExitTransition internal constructor() { companion object { val None = ExitTransition() } }
interface AnimatedVisibilityScope
private object Scope : AnimatedVisibilityScope

/** There or not, at once. */
@Composable fun AnimatedVisibility(visible: Boolean, modifier: Modifier = Modifier, enter: EnterTransition = EnterTransition.None, exit: ExitTransition = ExitTransition.None, label: String = "", content: @Composable AnimatedVisibilityScope.() -> Unit) { if (visible) Say(null, modifier) { Scope.content() } }
@Composable fun RowScope.AnimatedVisibility(visible: Boolean, modifier: Modifier = Modifier, enter: EnterTransition = EnterTransition.None, exit: ExitTransition = ExitTransition.None, label: String = "", content: @Composable AnimatedVisibilityScope.() -> Unit) { if (visible) Say(null, modifier) { Scope.content() } }
@Composable fun ColumnScope.AnimatedVisibility(visible: Boolean, modifier: Modifier = Modifier, enter: EnterTransition = EnterTransition.None, exit: ExitTransition = ExitTransition.None, label: String = "", content: @Composable AnimatedVisibilityScope.() -> Unit) { if (visible) Say(null, modifier) { Scope.content() } }
