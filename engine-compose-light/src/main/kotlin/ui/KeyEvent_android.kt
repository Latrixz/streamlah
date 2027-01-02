@file:JvmName("KeyEvent_androidKt")

package androidx.compose.ui.input.key

val KeyEvent.key: Key get() = Key(nativeKeyEvent.keyCode.toLong())
val KeyEvent.type: KeyEventType get() = when (nativeKeyEvent.action) { 0 -> KeyEventType.KeyDown; 1 -> KeyEventType.KeyUp; else -> KeyEventType.Unknown }
