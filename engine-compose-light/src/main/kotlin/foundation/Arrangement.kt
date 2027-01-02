package androidx.compose.foundation.layout

import androidx.compose.ui.unit.Dp

object Arrangement {
    interface Horizontal
    interface Vertical
    interface HorizontalOrVertical : Horizontal, Vertical
    private object Any : HorizontalOrVertical
    val Start: Horizontal = Any; val End: Horizontal = Any; val Top: Vertical = Any; val Bottom: Vertical = Any
    val Center: HorizontalOrVertical = Any; val SpaceEvenly: HorizontalOrVertical = Any; val SpaceBetween: HorizontalOrVertical = Any; val SpaceAround: HorizontalOrVertical = Any
    fun spacedBy(space: Dp): HorizontalOrVertical = Any
}
