package dev.akash.cs3engine.android.ui

import android.view.WindowManager.LayoutParams

/** How an extension's window is kept out of sight while its views stay live: SkyStream's sheet shows them. */
internal object Hiding {
    fun hide(params: LayoutParams) {
        params.alpha = 0f
        params.dimAmount = 0f
        // StreamLah: not ALT_FOCUSABLE_IM either, which a dialog with nothing to type in has: with NOT_FOCUSABLE it says the
        // keyboard belongs to this window, and Android took it from the box being typed in.
        params.flags = (params.flags or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE) and
            (LayoutParams.FLAG_DIM_BEHIND or LayoutParams.FLAG_ALT_FOCUSABLE_IM).inv()
        params.windowAnimations = 0
    }

    fun isHidden(params: LayoutParams): Boolean =
        params.alpha == 0f &&
            params.flags and LayoutParams.FLAG_NOT_TOUCHABLE != 0 &&
            params.flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0
}
