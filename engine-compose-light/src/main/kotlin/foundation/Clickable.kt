@file:JvmName("ClickableKt")

package androidx.compose.foundation

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.streamlah.compose.light.Clicks

fun Modifier.clickable(enabled: Boolean = true, onClickLabel: String? = null, role: Role? = null, interactionSource: MutableInteractionSource? = null, onClick: () -> Unit): Modifier =
    then(Clicks(enabled, onClickLabel, onClick))
