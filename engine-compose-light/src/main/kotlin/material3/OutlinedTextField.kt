@file:JvmName("OutlinedTextFieldKt")

package androidx.compose.material3

import android.text.InputType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.streamlah.compose.light.Say
import com.streamlah.compose.light.Says
import com.streamlah.compose.light.Says.Slot.Use

class TextFieldColors internal constructor()
private val Any = TextFieldColors()
private object Pressed : KeyboardActionScope { override fun defaultKeyboardAction(imeAction: ImeAction) {} }

@Composable fun OutlinedTextField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, readOnly: Boolean = false, textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null, suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null, isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default, singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, minLines: Int = 1, interactionSource: MutableInteractionSource? = null, shape: Shape = RectangleShape, colors: TextFieldColors = Any) {
    val text = InputType.TYPE_CLASS_TEXT
    val input = when {
        visualTransformation is PasswordVisualTransformation -> text or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyboardOptions.keyboardType == KeyboardType.Email -> text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        keyboardOptions.keyboardType == KeyboardType.Uri -> text or InputType.TYPE_TEXT_VARIATION_URI
        keyboardOptions.keyboardType == KeyboardType.Number || keyboardOptions.keyboardType == KeyboardType.Phone -> InputType.TYPE_CLASS_NUMBER
        !singleLine && minLines > 1 -> text or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        else -> text
    }
    val a = keyboardActions
    val done = when (keyboardOptions.imeAction) { ImeAction.Go -> a.onGo; ImeAction.Next -> a.onNext; ImeAction.Previous -> a.onPrevious; ImeAction.Search -> a.onSearch; ImeAction.Send -> a.onSend; else -> a.onDone }
    // Read only isn't shut: extensions hold a field so until a remote's OK is pressed on it, a key that never comes here (StreamPlay's).
    Say(Says.Field(value, input, enabled, onValueChange, done?.let { { Pressed.it() } }), modifier) {
        if (label != null) Say(Says.Slot(Use.Label), content = label)
        if (placeholder != null) Say(Says.Slot(Use.Hint), content = placeholder)
        if (trailingIcon != null) Say(Says.Slot(Use.Beside), content = trailingIcon)
        if (supportingText != null) Say(Says.Slot(Use.Under), content = supportingText)
    }
}
