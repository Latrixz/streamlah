package com.streamlah

import kotlinx.serialization.json.*

/**
 * A page its site scrambles (Asura Scans cuts each into tiles and shuffles them): its extension says, for the picture as it
 * came, where each tile goes ([Untangle]), and the page is drawn again so before it is kept, read, translated or downloaded.
 */

/** One tile: ([sx], [sy], [sw], [sh]) of the picture as it came, drawn at ([dx], [dy]) of the page, [dw] by [dh]. */
data class Tile(val sx: Int, val sy: Int, val sw: Int, val sh: Int, val dx: Int, val dy: Int, val dw: Int, val dh: Int)

/** How a page is put back together: its size, and its tiles. */
data class Untangle(val width: Int, val height: Int, val tiles: List<Tile>)

/** As a Yorin extension's getImageTransform answers ({width, height, tiles: [{sx, sy, sw, sh, dx, dy, dw?, dh?}]}); null for none, or one that makes no sense. */
fun untangleOf(value: JsonElement?): Untangle? {
    val o = value as? JsonObject ?: return null
    fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull?.toInt()
    val w = o.n("width")?.takeIf { it in 1..32768 } ?: return null
    val h = o.n("height")?.takeIf { it in 1..65535 } ?: return null
    val tiles = (o["tiles"] as? JsonArray).orEmpty().map { x ->
        val t = x as? JsonObject ?: return null
        val sw = t.n("sw") ?: return null; val sh = t.n("sh") ?: return null
        Tile(t.n("sx") ?: return null, t.n("sy") ?: return null, sw, sh, t.n("dx") ?: return null, t.n("dy") ?: return null, t.n("dw") ?: sw, t.n("dh") ?: sh)
    }
    if (tiles.isEmpty() || tiles.size > 10_000 || tiles.any { it.sw <= 0 || it.sh <= 0 || it.dw <= 0 || it.dh <= 0 }) return null
    return Untangle(w, h, tiles)
}

/** The picture at [path] put back together as [u] says, as a JPEG; null where it can't be. */
internal expect suspend fun untangle(path: String, u: Untangle): ByteArray?
