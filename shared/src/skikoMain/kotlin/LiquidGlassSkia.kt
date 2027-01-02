package com.streamlah

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asSkiaColorFilter
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

actual val glassBlurs = true
actual val glassBends = true
// Whole: Skia blurs in smaller steps by itself, and its filters are drawn at the scale they are shown at whatever is asked.
actual val glassScale = 1f
private val bends by lazy { RuntimeEffect.makeForShader(BENDS) }

actual fun glassEffect(blur: Float, vivid: Float, size: Size, corner: Float, pad: Float, bend: Float, by: Float): RenderEffect? {
    val colours = ImageFilter.makeColorFilter(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(vivid) }).asSkiaColorFilter(), null, null)
    // Skia's sigma for a radius, as Compose's own BlurEffect has it.
    val soft = ImageFilter.makeBlur(blur * .57735f + .5f, blur * .57735f + .5f, FilterTileMode.CLAMP, colours, null)
    val shader = RuntimeShaderBuilder(bends).apply { uniform("size", size.width, size.height); uniform("pad", pad); uniform("corner", corner); uniform("bend", bend); uniform("by", by) }
    return ImageFilter.makeRuntimeShader(shader, "page", soft).asComposeRenderEffect()
}
