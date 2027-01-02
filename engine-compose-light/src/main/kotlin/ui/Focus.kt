package androidx.compose.ui.focus

interface FocusState { val isFocused: Boolean; val hasFocus: Boolean; val isCaptured: Boolean }
@JvmInline value class FocusDirection internal constructor(private val value: Int) {
    companion object {
        val Next = FocusDirection(1); val Previous = FocusDirection(2); val Left = FocusDirection(3); val Right = FocusDirection(4)
        val Up = FocusDirection(5); val Down = FocusDirection(6); val Enter = FocusDirection(7); val Exit = FocusDirection(8)
    }
}
interface FocusManager { fun clearFocus(force: Boolean = false); fun moveFocus(focusDirection: FocusDirection): Boolean }
internal object NoFocus : FocusManager { override fun clearFocus(force: Boolean) {}; override fun moveFocus(focusDirection: FocusDirection) = false }
class FocusRequester { fun requestFocus(focusDirection: FocusDirection = FocusDirection.Enter): Boolean = false }
