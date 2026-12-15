package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.launch

// Subtitles' letters beyond the three every device has: StreamLah's own fonts (those of Settings' Letters), and one of the person's own.

/** The person's own font for subtitles, as its file's bytes in Base64: one for all profiles, synced in pieces ([subFontUrl]) and backed up. */
const val SUB_FONT_FILE = "subfont.txt"
/** Its entry for sync: [subFontUrl] of the font there, "" for none. */
const val SUB_FONT_ENTRY = "SLF|subtitles"
/** The address of the font whose Base64 is [text], for its pieces: made from what it is, so another font is another address. */
fun subFontUrl(text: String) = "font:" + md5(text)
/** A font bigger than this (5 MB) stays on its device: its pieces would be too many for sync. */
const val SUB_FONT_MOST = 5_000_000
/** As its Base64 text, a third bigger. */
const val SUB_FONT_TEXT_MOST = (SUB_FONT_MOST + 2) / 3 * 4
/** The folder where the players' font files are written, a folder of its own for each font ([SubFont.dir]): mpv reads every file in the one it is given. */
const val SUB_FONT_DIR = "subfonts"

/** A font file the players are given: its family's name, the file for plain letters and for bold ones (the same where it has one), and the folder they are in. */
data class SubFont(val family: String, val regular: String, val bold: String, val dir: String)

/** StreamLah's own fonts a subtitle may have, by the files in composeResources/font: plain, then bold. */
fun bundledSubFont(l: Letters): Pair<String, String>? = when (l) {
    Letters.Rounded -> "rounded_400" to "rounded_bold"
    Letters.Condensed -> "condensed_bold" to "condensed_bold"
    Letters.Hand -> "hand_400" to "hand_400"
    Letters.Pixel -> "pixel_400" to "pixel_bold"
    else -> null
}

/** The app's own letters of the same look, as Settings' Letters has them: for subtitles drawn by the app and the preview. */
fun appLettersOf(l: Letters): AppLetters? = when (l) {
    Letters.Rounded -> AppLetters.Rounded; Letters.Condensed -> AppLetters.Condensed; Letters.Hand -> AppLetters.Hand; Letters.Pixel -> AppLetters.Pixel; else -> null
}

/** A font file's family, as a Compose font for the app's own drawing; null where it can't be read. [path] where the platform reads it from a file. */
expect fun subFontFamily(path: String, bytes: ByteArray): FontFamily?

/** Whether [bytes] are a font file a player takes: TrueType, OpenType or a collection of them. */
fun isFontFile(bytes: ByteArray): Boolean {
    if (bytes.size < 12) return false
    val tag = u32(bytes, 0)
    return tag == 0x00010000L || tag == 0x4F54544FL /* OTTO */ || tag == 0x74727565L /* true */ || tag == 0x74746366L /* ttcf */
}

/**
 * The family's name in a font file ("name" table, name 1), as players look a font up by: the Windows one in English where it has it,
 * then any Windows one, then the Mac's. Of a collection, its first font. Null where it isn't a font or has none.
 */
fun fontFamilyName(bytes: ByteArray): String? = runCatching {
    if (!isFontFile(bytes)) return null
    val font = if (u32(bytes, 0) == 0x74746366L) u32(bytes, 12).toInt() else 0
    val tables = u16(bytes, font + 4)
    var name = -1
    for (i in 0 until tables) { val at = font + 12 + i * 16; if (u32(bytes, at) == 0x6E616D65L /* name */) { name = u32(bytes, at + 8).toInt(); break } }
    if (name < 0) return null
    val count = u16(bytes, name + 2); val strings = name + u16(bytes, name + 4)
    data class Found(val rank: Int, val text: String)
    val found = ArrayList<Found>()
    for (i in 0 until count) {
        val r = name + 6 + i * 12
        val platform = u16(bytes, r); val lang = u16(bytes, r + 4); val id = u16(bytes, r + 6); val len = u16(bytes, r + 8); val off = u16(bytes, r + 10)
        if (id != 1) continue
        val from = strings + off; if (from + len > bytes.size) continue
        val text = when (platform) {
            3, 0 -> buildString { for (j in 0 until len / 2) append(u16(bytes, from + j * 2).toChar()) }
            1 -> buildString { for (j in 0 until len) append((bytes[from + j].toInt() and 0xFF).toChar()) }
            else -> continue
        }.trim().takeIf { it.isNotEmpty() } ?: continue
        found += Found(when { platform == 3 && lang == 0x409 -> 0; platform == 3 || platform == 0 -> 1; else -> 2 }, text)
    }
    found.minByOrNull { it.rank }?.text
}.getOrNull()

private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)
private fun u32(b: ByteArray, at: Int) = (u16(b, at).toLong() shl 16) or u16(b, at + 2).toLong()

/** Asks for a font file and keeps it as the person's own font for subtitles, chosen now. */
fun pickOwnFont(store: Store) {
    val picking = store.platform.pickBytes(setOf(".ttf", ".otf", ".ttc")) { bytes ->
        store.scope.launch { store.notice = store.keepOwnFont(bytes) ?: tr("Subtitles are now in {1}", store.ownFont?.second.orEmpty()) }
    }
    if (!picking) store.notice = tr("This device has nothing to choose a file with")
}

/** The fonts the Letters row steps through: the person's own only where there is one (else the row under it chooses it). */
fun subtitleLetters(store: Store, now: Letters) = Letters.entries.filter { it != Letters.Own || store.ownFont != null || now == Letters.Own }

/** The row under Letters: the person's own font file, its family's name where it is here; choosing one. */
@Composable
fun OwnFontRow(p: Prefs, store: Store, modifier: Modifier = Modifier) {
    LaunchedEffect(Unit) { store.loadOwnFont() }
    val own = store.ownFont
    val missing = p.font == Letters.Own && !store.ownFontHere
    Pick(tr("Font file"), p.font == Letters.Own && !missing, value = own?.second?.takeIf { !missing } ?: tr("Choose…"), modifier = modifier,
        note = if (missing) tr("Not on this device yet. A font over {1} MB doesn't sync: choose it here too", SUB_FONT_MOST / 1_000_000) else if (own == null) tr("A TTF or OTF font file of yours") else null) { pickOwnFont(store) }
}
