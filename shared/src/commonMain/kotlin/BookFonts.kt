package com.streamlah

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.streamlah.res.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.Font

// A novel's letters (Lims, on Discord): fonts made for long reading, and one of the person's own.

/** The person's own font for novels, as its file's bytes in Base64, apart from the subtitles' ([SUB_FONT_FILE]): one for all profiles, synced in pieces and backed up. */
const val BOOK_FONT_FILE = "bookfont.txt"
/** Its entry for sync: [subFontUrl] of the font there. */
const val BOOK_FONT_ENTRY = "SLF|novels"
/** The folder its file is written in, for Android to letter from. */
const val BOOK_FONT_DIR = "bookfonts"

/** What a novel is lettered in: this device's serif, Streamlah's plain one, fonts for reading (all under the OFL), and the person's own file. A font's name is the same in every language. */
enum class BookLetters(val key: String, val word: String, private val font: Boolean = false) {
    Serif("serif", "Serif"), Plain("plain", "Plain"), Literata("literata", "Literata", true), Lora("lora", "Lora", true), Atkinson("atkinson", "Atkinson Hyperlegible", true), Own("own", "Your own font");
    val label get() = if (font) word else tr(word)
}

/** The letters novels are in: kept with [Ambience], as Prefs has no room for a field of its own; none kept is the serif or plain of before ([Prefs.bookSerif]). */
val Prefs.bookLetters get() = BookLetters.entries.firstOrNull { it.key == ambience.letters } ?: if (bookSerif) BookLetters.Serif else BookLetters.Plain
/** [l] chosen. An app from before these fonts goes by the nearest it has. */
fun Prefs.withBookLetters(l: BookLetters) = copy(bookSerif = l != BookLetters.Plain && l != BookLetters.Atkinson, ambience = ambience.copy(letters = if (l == BookLetters.Serif || l == BookLetters.Plain) "" else l.key))

/** [l] as a font to draw with; the person's own is serif until it is read, and where it isn't on this device. */
@Composable
internal fun bookFamily(l: BookLetters): FontFamily? = when (l) {
    BookLetters.Serif -> FontFamily.Serif
    BookLetters.Plain -> LocalType.current.body.fontFamily
    BookLetters.Literata -> FontFamily(Font(Res.font.literata_400, FontWeight.Normal), Font(Res.font.literata_bold, FontWeight.Bold))
    // One file for every weight, as its makers have it.
    BookLetters.Lora -> FontFamily(Font(Res.font.lora, FontWeight.Normal), Font(Res.font.lora, FontWeight.Bold))
    BookLetters.Atkinson -> FontFamily(Font(Res.font.atkinson_400, FontWeight.Normal), Font(Res.font.atkinson_bold, FontWeight.Bold))
    BookLetters.Own -> {
        val store = LocalStore.current
        LaunchedEffect(store.bookFont.font, store.bookFont.here) { store.readyBookFamily() }
        store.bookFamily ?: FontFamily.Serif
    }
}

/** Asks for a font file and keeps it as the person's own font for novels, chosen now. */
private fun pickBookFont(store: Store) {
    val picking = store.platform.pickBytes(setOf(".ttf", ".otf", ".ttc")) { bytes ->
        store.scope.launch { store.notice = store.keepBookFont(bytes) ?: tr("Novels are now in {1}", store.bookFont.font?.second.orEmpty()) }
    }
    if (!picking) store.notice = tr("This device has nothing to choose a file with")
}

/** Novels' letters, each as it looks, and under them the person's own font file: in the reader's panel and in Settings. */
internal fun LazyListScope.bookLetters(store: Store, tile: (ImageVector, Color) -> @Composable () -> Unit) {
    item("letters", SettingRow) {
        LaunchedEffect(Unit) { store.bookFont.load() }
        val now = store.prefs.bookLetters
        PictureTiles(tr("Letters"), BookLetters.entries.filter { it != BookLetters.Own || store.bookFont.font != null || now == it }, now, { it.label }, lead = tile(Icons.book, Hue.violet), height = 40.dp, across = 3,
            picture = { x, _ -> LettersPicture(Ink.base, Ink.ivory, bookFamily(x)) }) { x -> store.setPrefs { it.withBookLetters(x) } }
    }
    item("book font", SettingRow) {
        val own = store.bookFont.font; val chosen = store.prefs.bookLetters == BookLetters.Own
        val missing = chosen && !store.bookFont.here
        Pick(tr("Font file"), chosen && !missing, value = own?.second?.takeIf { !missing } ?: tr("Choose…"), lead = tile(Icons.edit, Hue.violet),
            note = if (missing) tr("Not on this device yet. A font over {1} MB doesn't sync: choose it here too", SUB_FONT_MOST / 1_000_000) else if (own == null) tr("A TTF or OTF font file of yours") else null) { pickBookFont(store) }
    }
}

/** The most a novel's margins go to, each side (dp). */
const val BOOK_MARGIN_MOST = 120
/** A novel's margins as this window has room for them, at its sides and at its top and bottom: however wide they are set, words have a column left to be read in (a small phone, a split screen). */
@Composable
internal fun bookRoom(p: Prefs, wide: Boolean): Pair<Dp, Dp> {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        minOf(p.bookSidesOf(wide).dp, ((window.width.toDp() - 120.dp) / 2).coerceAtLeast(0.dp)) to minOf(p.bookEnds.dp, ((window.height.toDp() - 200.dp) / 2).coerceAtLeast(0.dp))
    }
}
