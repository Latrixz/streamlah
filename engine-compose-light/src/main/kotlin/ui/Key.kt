package androidx.compose.ui.input.key

/** Keys by Android's numbers. */
@JvmInline value class Key(val keyCode: Long) {
    companion object {
        val Back = Key(4); val DirectionUp = Key(19); val DirectionDown = Key(20); val DirectionLeft = Key(21); val DirectionRight = Key(22); val DirectionCenter = Key(23)
        val Tab = Key(61); val Spacebar = Key(62); val Enter = Key(66); val Escape = Key(111); val NumPadEnter = Key(160)
    }
}
@JvmInline value class KeyEventType internal constructor(val value: Int) { companion object { val Unknown = KeyEventType(0); val KeyUp = KeyEventType(1); val KeyDown = KeyEventType(2) } }
@JvmInline value class KeyEvent(val nativeKeyEvent: android.view.KeyEvent)
