package com.streamlah

import android.graphics.RenderEffect as Effect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

actual val glassBlurs get() = Build.VERSION.SDK_INT >= 31
actual val glassBends get() = Build.VERSION.SDK_INT >= 33
actual val glassScale = 1f / 3

actual fun glassEffect(blur: Float, vivid: Float, size: Size, corner: Float, pad: Float, bend: Float, by: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < 31) return null
    val colours = Effect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(vivid) }))
    val soft = Effect.createBlurEffect(maxOf(blur, .5f), maxOf(blur, .5f), colours, Shader.TileMode.CLAMP)
    if (Build.VERSION.SDK_INT < 33) return soft.asComposeRenderEffect()
    // A phone maker's own graphics that won't take the shader: the blur alone.
    val shader = runCatching { RuntimeShader(BENDS) }.getOrNull() ?: return soft.asComposeRenderEffect()
    shader.setFloatUniform("size", size.width, size.height); shader.setFloatUniform("pad", pad); shader.setFloatUniform("corner", corner)
    shader.setFloatUniform("bend", bend); shader.setFloatUniform("by", by)
    return Effect.createChainEffect(Effect.createRuntimeShaderEffect(shader, "page"), soft).asComposeRenderEffect()
}
