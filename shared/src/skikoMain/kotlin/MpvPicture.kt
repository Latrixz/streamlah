package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged

/**
 * Only what draws reads the picture: nothing is composed for a new one. [fill]: the picture covers the whole of it,
 * made in the video's own shape and trimmed at the edges where the two differ (the small window over the others,
 * while it is made larger or smaller), never with black above and below.
 */
@Composable
fun MpvPicture(p: MpvVideo, modifier: Modifier, fill: Boolean = false) {
    var room by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val ratio = p.ratio
    androidx.compose.runtime.LaunchedEffect(room, ratio, fill) {
        val (w, h) = room.width to room.height
        if (w <= 0 || h <= 0) return@LaunchedEffect
        // While the small window is being made larger or smaller, the picture is stretched as it is, and made anew at
        // the new size once the window rests: making one for every step held the window back behind the mouse.
        if (fill) kotlinx.coroutines.delay(150)
        if (!fill || ratio <= 0f) p.size(w, h)
        else if (w.toFloat() / h > ratio) p.size(w, (w / ratio).toInt()) else p.size((h * ratio).toInt(), h)
    }
    // A look that moves by itself (grain, a tape's wobble) is drawn anew with the screen, the picture held or not.
    val effects = p.looks.effects
    var clock by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (effects.look.moves) androidx.compose.runtime.LaunchedEffect(Unit) { val from = androidx.compose.runtime.withFrameMillis { it }; while (true) androidx.compose.runtime.withFrameMillis { clock = (it - from) / 1000f } }
    val shading = androidx.compose.runtime.remember(effects.look, effects.none) { if (effects.none) null else runCatching { org.jetbrains.skia.RuntimeEffect.makeForShader(EffectShader.skia(effects.look)) }.getOrNull() }
    val glow = LocalGlow.current && !fill
    androidx.compose.foundation.Canvas((if (glow) modifier else modifier.background(Color.Black)).onSizeChanged { room = it }) {
        val f = p.frame ?: return@Canvas
        // A glow beneath ([LitVideo]): the picture as ever, and its black bars laid over the glow as light is, so that black is nothing and the subtitles in them stay.
        val whole = org.jetbrains.skia.Rect.makeWH(f.width.toFloat(), f.height.toFloat()); val at = if (glow) fitted(size.width, size.height, p.ratio) else androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 1f)
        val l = kotlin.math.floor(at.left * size.width); val t = kotlin.math.floor(at.top * size.height); val r = kotlin.math.ceil(at.right * size.width); val b = kotlin.math.ceil(at.bottom * size.height)
        if (glow) { val light = org.jetbrains.skia.Paint().apply { blendMode = org.jetbrains.skia.BlendMode.SCREEN }
            clipRect { clipRect(l, t, r, b, androidx.compose.ui.graphics.ClipOp.Difference) { drawIntoCanvas { c -> c.nativeCanvas.drawImageRect(f, whole, org.jetbrains.skia.Rect.makeWH(size.width, size.height), org.jetbrains.skia.SamplingMode.LINEAR, light, true) } } }; light.close() }
        val iw = f.width.toFloat(); val ih = f.height.toFloat()
        val to = if (!fill) org.jetbrains.skia.Rect.makeWH(size.width, size.height) else {
            val k = maxOf(size.width / iw, size.height / ih); val dw = iw * k; val dh = ih * k
            org.jetbrains.skia.Rect.makeXYWH((size.width - dw) / 2, (size.height - dh) / 2, dw, dh)
        }
        // Drawn with Anime4K by mpv, the look is in the picture already.
        if (shading == null || effects.none || p.frameShaded) { clipRect(l, t, r, b) { drawIntoCanvas { c -> c.nativeCanvas.drawImageRect(f, org.jetbrains.skia.Rect.makeWH(iw, ih), to, org.jetbrains.skia.SamplingMode.LINEAR, null, true) } }; return@Canvas }
        // Through the look and its dials: the picture read in its own pixels, laid where it goes.
        val time = if (effects.look.moves) clock else 0f
        val (bri, con, sat, gam, dep) = effects.dials.toList()
        val image = f.makeShader(org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.LINEAR, null)
        val build = org.jetbrains.skia.RuntimeShaderBuilder(shading)
        build.child("image", image)
        build.uniform("px", 1f / iw, 1f / ih); build.uniform("t", time); build.uniform("bri", bri); build.uniform("con", con); build.uniform("sat", sat); build.uniform("gam", gam); build.uniform("dep", dep); build.uniform("str", effects.strength / 100f); build.uniform("cut", p.compared?.box ?: -1f)
        val shader = build.makeShader(org.jetbrains.skia.Matrix33.makeTranslate(to.left, to.top).makeConcat(org.jetbrains.skia.Matrix33.makeScale(to.width / iw, to.height / ih)))
        val paint = org.jetbrains.skia.Paint().apply { this.shader = shader }
        try { clipRect(l, t, r, b) { drawIntoCanvas { c -> c.nativeCanvas.drawRect(to, paint) } } } finally { paint.close(); shader.close(); build.close(); image.close() }
    }
}
