package androidx.compose.foundation.shape

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

class RoundedCornerShape internal constructor() : Shape { override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rectangle(size.toRect()) }
val CircleShape = RoundedCornerShape()
fun RoundedCornerShape(size: Dp): RoundedCornerShape = CircleShape
fun RoundedCornerShape(percent: Int): RoundedCornerShape = CircleShape
