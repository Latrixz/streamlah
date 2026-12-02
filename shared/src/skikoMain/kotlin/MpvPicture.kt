package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged

/** Only what draws reads the picture: nothing is composed for a new one. */
@Composable
fun MpvPicture(p: MpvVideo, modifier: Modifier) = androidx.compose.foundation.Canvas(modifier.background(Color.Black).onSizeChanged { p.size(it.width, it.height) }) {
    val f = p.frame ?: return@Canvas
    drawIntoCanvas { c -> c.nativeCanvas.drawImageRect(f, org.jetbrains.skia.Rect.makeWH(f.width.toFloat(), f.height.toFloat()), org.jetbrains.skia.Rect.makeWH(size.width, size.height), org.jetbrains.skia.SamplingMode.LINEAR, null, true) }
}
