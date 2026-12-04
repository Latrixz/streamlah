package androidx.compose.ui.platform

/** When Android lets go of a ComposeView's composition: here, once its window is gone (com.streamlah.compose.Mirror). */
interface ViewCompositionStrategy {
    object Default : ViewCompositionStrategy
    object DisposeOnDetachedFromWindow : ViewCompositionStrategy
    object DisposeOnDetachedFromWindowOrReleasedFromPool : ViewCompositionStrategy
    object DisposeOnViewTreeLifecycleDestroyed : ViewCompositionStrategy
}
