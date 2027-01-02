package androidx.compose.ui.platform

interface SoftwareKeyboardController { fun show(); fun hide() }
/** When Android lets go of a ComposeView's composition: here, once its window is gone (Page). */
interface ViewCompositionStrategy {
    object Default : ViewCompositionStrategy
    object DisposeOnDetachedFromWindow : ViewCompositionStrategy
    object DisposeOnDetachedFromWindowOrReleasedFromPool : ViewCompositionStrategy
    object DisposeOnViewTreeLifecycleDestroyed : ViewCompositionStrategy
}
