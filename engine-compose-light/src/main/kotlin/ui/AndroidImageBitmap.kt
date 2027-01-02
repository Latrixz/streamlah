@file:JvmName("AndroidImageBitmap_androidKt")

package androidx.compose.ui.graphics

import android.graphics.Bitmap
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces

/** An extension's picture: its size is known, and its pixels aren't asked for, as pictures in a screen aren't shown. */
private class Picture(val of: Bitmap) : ImageBitmap {
    override val width get() = of.width
    override val height get() = of.height
    override val colorSpace: ColorSpace get() = ColorSpaces.Srgb
    override val hasAlpha get() = true
    override val config get() = ImageBitmapConfig.Argb8888
    override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) {}
    override fun prepareToDraw() {}
}
fun Bitmap.asImageBitmap(): ImageBitmap = Picture(this)
