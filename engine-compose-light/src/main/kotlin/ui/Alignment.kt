package androidx.compose.ui

/** Where things stand in their place: taken, and not shown. */
interface Alignment {
    interface Horizontal
    interface Vertical
    companion object {
        private object Both : Alignment
        private object Along : Horizontal
        private object Down : Vertical
        val TopStart: Alignment = Both; val TopCenter: Alignment = Both; val TopEnd: Alignment = Both
        val CenterStart: Alignment = Both; val Center: Alignment = Both; val CenterEnd: Alignment = Both
        val BottomStart: Alignment = Both; val BottomCenter: Alignment = Both; val BottomEnd: Alignment = Both
        val Top: Vertical = Down; val CenterVertically: Vertical = Down; val Bottom: Vertical = Down
        val Start: Horizontal = Along; val CenterHorizontally: Horizontal = Along; val End: Horizontal = Along
    }
}
