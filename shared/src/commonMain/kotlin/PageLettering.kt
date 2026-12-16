package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import kotlin.math.max
import kotlin.math.min

/** What the pages being read say in another language, by each page's file: drawn over them ([lettered]). */
internal val LocalLettered = staticCompositionLocalOf<Map<String, Lettered>> { emptyMap() }

/**
 * A page's translation ([l]) drawn over it, where the picture is drawn as [scale] draws it in this room (centred): each
 * balloon's words covered in the colour around them, what they say in their place, centred, as large as fits, its longest
 * word whole on a line. Drawn as the page is shown rather than into a new picture of it: as sharp as the screen at any
 * size, and another language needs no picture made.
 */
@Composable
internal fun Modifier.lettered(l: Lettered?, scale: ContentScale): Modifier {
    if (l == null || l.blocks.isEmpty() || l.iw <= 0 || l.ih <= 0) return this
    val measurer = rememberTextMeasurer(0)
    return drawWithCache {
        val w = size.width; val h = size.height
        val sx: Float; val sy: Float
        when (scale) {
            ContentScale.FillBounds -> { sx = w / l.iw; sy = h / l.ih }
            ContentScale.Fit -> { val k = min(w / l.iw, h / l.ih); sx = k; sy = k }
            else -> { val k = w / l.iw; sx = k; sy = k }
        }
        val dx = (w - l.iw * sx) / 2f; val dy = (h - l.ih * sy) / 2f
        class Box(val at: Offset, val size: Size, val corner: Float, val ground: Color, val text: TextLayoutResult, val textAt: Offset)
        val boxes = l.blocks.mapIndexedNotNull { i, b ->
            val said = l.said.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            // Its room, in the picture's pixels: the words' own, a little more; tall and narrow (written down the page), wider.
            // A line's height; written down the page, its columns' width (its characters' size), not the column's height.
            val down = b.h > b.w * 2
            val line = (if (down) b.w else b.h).toFloat() / b.lines.coerceAtLeast(1)
            val pad = line * .25f
            var left = b.x - pad; var top = b.y - pad; var right = b.x + b.w + pad; var bottom = b.y + b.h + pad
            if (bottom - top > (right - left) * 2f) { val more = (min((bottom - top) * .5f, (right - left) * 3f) - (right - left)) / 2f; left -= more; right += more }
            left = max(0f, left); top = max(0f, top); right = min(l.iw.toFloat(), right); bottom = min(l.ih.toFloat(), bottom)
            var at = Offset(dx + left * sx, dy + top * sy); var room = Size((right - left) * sx, (bottom - top) * sy)
            if (room.width < 2f || room.height < 2f) return@mapIndexedNotNull null
            val g = b.ground
            val light = ((g shr 16) and 0xFF) * .3f + ((g shr 8) and 0xFF) * .59f + (g and 0xFF) * .11f > 140
            val ink = if (light) Color.Black else Color.White
            var across = max(1, room.width.toInt())
            fun style(px: Float) = TextStyle(color = ink, fontSize = px.toSp(), lineHeight = (px * 1.15f).toSp(), fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, textDirection = TextDirection.Content)
            val longest = said.split(' ', '\n').maxByOrNull { it.length }.orEmpty()
            fun fits(px: Float): TextLayoutResult? {
                val t = measurer.measure(said, style(px), constraints = Constraints.fixedWidth(across))
                if (t.size.height > room.height) return null
                if (longest.isNotEmpty() && measurer.measure(longest, style(px), maxLines = 1, softWrap = false).size.width > across) return null
                return t
            }
            // The largest size it fits at, from a little under the original's line down to the smallest the page had: halved in turn.
            val least = max(1f, 10f * sy); var most = max(least, line * .85f * sy)
            var best = fits(most)
            if (best == null) {
                var lo = least; var hi = most
                repeat(7) { val mid = (lo + hi) / 2f; val t = fits(mid); if (t != null) { best = t; lo = mid } else hi = mid }
                best = best ?: fits(least)
            }
            // Its longest word wider than the room even at the smallest size (a narrow column written down): the room widened to
            // hold it, rather than the words run past their ground.
            if (best == null) {
                val wide = measurer.measure(longest, style(least), maxLines = 1, softWrap = false).size.width + (pad * sy).toInt()
                val grow = (min(wide.toFloat(), l.iw * sx) - room.width).coerceAtLeast(0f)
                val x = (at.x - grow / 2f).coerceIn(dx, max(dx, dx + l.iw * sx - room.width - grow))
                at = Offset(x, at.y); room = Size(room.width + grow, room.height); across = max(1, room.width.toInt())
                best = fits(least) ?: measurer.measure(said, style(least), constraints = Constraints.fixedWidth(across))
            }
            val t = best!!
            Box(at, room, pad * sy, Color(g), t, Offset(at.x, at.y + (room.height - t.size.height) / 2f))
        }
        onDrawWithContent {
            drawContent()
            for (b in boxes) {
                drawRoundRect(b.ground, b.at, b.size, CornerRadius(b.corner, b.corner))
                drawText(b.text, topLeft = b.textAt)
            }
        }
    }
}
