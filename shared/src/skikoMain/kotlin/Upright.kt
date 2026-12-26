package com.streamlah

/**
 * A video filmed with the phone held upright (or on its other side) is stored lying down, with how far to turn it beside it. mpv turns it
 * as it draws on a graphics chip only: drawn by the processor, as a computer's pictures and every small one are, a quarter turn ended the
 * whole app ("Assertion failed … mp_image_crop") and half a turn stood on its head. So it is turned before it is drawn, each file as it is opened
 * ([MpvCore.goOn], once its tracks are known), and said to be upright then. Decoded into memory for that: a filter can't turn what stays on the chip.
 */
internal class Upright {
    private var turned = false
    fun of(m: MpvCore) {
        val n = m.get("track-list/count")?.toIntOrNull() ?: 0
        val by = (0 until n).firstNotNullOfOrNull { i -> if (m.get("track-list/$i/type") == "video" && m.get("track-list/$i/albumart") != "yes") m.get("track-list/$i/demux-rotation")?.toIntOrNull()?.mod(360)?.takeIf { it != 0 } else null } ?: 0
        val filter = uprightFilter(by)
        if (filter != null) { if (m.get("hwdec").let { it != null && it != "no" }) m.set("hwdec", "auto-copy"); m.set("vf", filter); turned = true }
        else if (turned) { m.set("vf", ""); turned = false }
    }
}
/** What turns a video [degrees] to the right, for mpv; null where there is nothing to turn. */
internal fun uprightFilter(degrees: Int): String? = when (degrees) { 90 -> "transpose=clock"; 180 -> "hflip,vflip"; 270 -> "transpose=cclock"; else -> null }?.let { "lavfi=[$it],format=rotate=0" }
