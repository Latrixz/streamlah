package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/*
 * A novel's chapters kept as sound (Discord: "download audio as mp3 … make it into audiobooks"; board novel-save-audio): said by
 * an online voice, whose sound comes as MP3, one file a chapter, in Audiobooks. The book is a title of its own beside the novel
 * ([spokenOf]), heard in the audiobooks' player; where a chapter's file isn't (another device, one removed) the novel opens at it.
 */

private const val SPOKEN = "spoken:"
/** A novel said aloud and kept. */
val Title.spoken get() = source == DIRECT && url.startsWith(SPOKEN)
/** The audiobook [novel]'s chapters are kept in. */
fun spokenOf(novel: Title) = Title(novel.name, SPOKEN + novel.source + "|" + novel.url, DIRECT, novel.poster, type = "AudioBook")
/** The novel [book] is of. */
fun novelOf(book: Title): Title { val at = book.url.removePrefix(SPOKEN); return Title(book.name, at.substringAfter('|'), at.substringBefore('|'), book.poster, type = NovelParts.KIND) }

/** Who says a chapter kept as sound: the voice's id and name; [lang] what it is read in, [into] the language it is translated into first. */
@Serializable @Immutable data class SpokenBy(val voice: String, val name: String, val lang: String?, val into: String? = null)

/** How much sound a second of an online voice's MP3 is, in bytes (48 kbit). */
internal const val SPOKEN_RATE = 6000L
/** Chapters that can be saved at once, at the most: the voices' service is asked a little at a time. */
internal const val SPOKEN_MOST = 10

/** The online voice to say [lang] with: the person's where that is one, else the best there is. */
fun onlineVoiceFor(all: List<VoiceChoice>, chosen: String?, lang: String?, region: String?): VoiceChoice? =
    voicesFor(all.filter { it.quality == 3 }, lang, region).let { l -> l.firstOrNull { it.id == chosen } ?: l.firstOrNull() }

/**
 * A chapter's words in as few pieces as may be asked for at once ([most] bytes each, as the service takes about four thousand), cut
 * between sentences; a sentence longer than that between words. Paragraphs with nothing to say ("***") are left out: they give no sound.
 */
fun speechParts(all: List<Passage>, most: Int = 3000): List<String> {
    val out = ArrayList<String>(); val now = StringBuilder(); var size = 0
    fun flush() { if (now.isNotBlank()) out += now.toString().trim(); now.clear(); size = 0 }
    fun put(s: String) {
        val n = s.encodeToByteArray().size
        if (size + n > most) flush()
        if (n <= most) { now.append(s); size += n; return }
        // By words, and where there are none that short, by letters.
        var rest = s
        while (rest.isNotEmpty()) {
            var to = 0; var bytes = 0
            while (to < rest.length) {
                val wide = if (rest[to].isHighSurrogate() && to + 1 < rest.length) 2 else 1
                val b = rest.substring(to, to + wide).encodeToByteArray().size
                if (bytes + b > most) break
                bytes += b; to += wide
            }
            if (to < rest.length) rest.lastIndexOf(' ', to - 1).let { if (it > to / 2) to = it + 1 }
            now.append(rest.substring(0, to)); flush(); rest = rest.substring(to)
        }
    }
    for (p in all) {
        val text = (p as? Passage.Text)?.text?.map { if (it < ' ') ' ' else it }?.joinToString("")?.trim() ?: continue
        if (!sayable(text)) continue
        for (r in sentences(text)) put(text.substring(r.first, r.last + 1))
        if (size > 0) { now.append('\n'); size++ }
    }
    flush()
    return out.filter { sayable(it) }
}

/** Whether there is anything to say in [text]: a letter or a digit, the rare Chinese ones of two halves too (U+20000 to U+3FFFF, which begin with these), but not a sign or a smiley. */
private fun sayable(text: String) = text.any { it.isLetterOrDigit() || it in '\uD840'..'\uD8BF' }

/** About how long [text] takes to say, in ms: a letter of Chinese, Japanese or Korean is a syllable, of others a part of one. */
fun speechMs(text: String): Long = text.sumOf { (if (it.code in 0x2E80..0xD7FF) 210 else 66).toLong() }

/** What an MP3 says of itself, put before its sound (ID3v2.3): its name, its book, who says it and which of the book it is, so any player keeps them in order. */
fun spokenTags(name: String, book: String, by: String, number: Int): ByteArray {
    fun frame(id: String, text: String): ByteArray {
        val said = ByteArray(3 + text.length * 2).also { b -> b[0] = 1; b[1] = 0xFF.toByte(); b[2] = 0xFE.toByte(); text.forEachIndexed { i, c -> b[3 + i * 2] = c.code.toByte(); b[4 + i * 2] = (c.code shr 8).toByte() } }
        val n = said.size
        return id.encodeToByteArray() + byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte(), 0, 0) + said
    }
    val all = frame("TIT2", name) + frame("TALB", book) + frame("TPE1", by) + frame("TRCK", number.toString()) + frame("TCON", "Audiobook")
    val n = all.size
    return "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0, (n shr 21 and 0x7f).toByte(), (n shr 14 and 0x7f).toByte(), (n shr 7 and 0x7f).toByte(), (n and 0x7f).toByte()) + all
}

/** Save as audio, open over the reader [r]: [lang] what it is read in, [into] the language it is translated into, [text] the chapter's words, for how long it comes to. */
class SaveAudio(val r: Screen.Novel, val lang: String?, val into: String?, val text: String)

/** Save as audio pressed: its panel; asked first where online voices are off, as what is said is sent. */
fun askSaveAudio(store: Store, nav: Nav, a: SaveAudio) {
    if (store.prefs.onlineVoices) { nav.saveAudio = a; return }
    nav.sheet = Sheet(tr("Use online voices?"), tr("Saving as audio needs one. The text is sent to Microsoft, which turns it into speech. Once saved, it plays without a connection."),
        listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) }; nav.saveAudio = a }))
}

/** "2 h 20 min", or "14 minutes". */
private fun spokenLength(ms: Long): String { val m = ((ms + 30_000) / 60_000).toInt().coerceAtLeast(1); return if (m >= 60) tr("{1} h {2} min", m / 60, m % 60) else minutesWord(m) }

/** This chapter or the next few, who says them, and how long and large that comes to. */
@Composable
fun BoxScope.SaveAudioPanel(a: SaveAudio, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.saveAudio === a) { nav.saveAudio = null; nav.closedSheet++ } }
    val at = a.r.index; val rest = a.r.chapters.drop(at).take(SPOKEN_MOST)
    var many by remember { mutableStateOf(false) }
    val chosen = if (many) rest else rest.take(1)
    val lang = a.lang ?: store.platform.language.substringBefore('-').substringBefore('_')
    val voices by produceState<List<VoiceChoice>?>(null) { value = runCatching { store.voice?.voices() }.getOrNull().orEmpty() }
    val mine = voices?.let { voicesFor(it.filter { v -> v.quality == 3 }, lang, store.platform.language) }
    val voice = voices?.let { onlineVoiceFor(it, store.prefs.bookVoices[lang], lang, store.platform.language) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.saveAudio === a && nav.sheet == null) {
        val m = Modifier.padding(horizontal = 24.dp)
        MenuHead(tr("Save as audio"), a.r.title.name, null, m, posterArt(a.r.title))
        if (rest.size > 1) SwitchLine(listOf(tr("This chapter"), counted(rest.size, "chapter")), if (many) 1 else 0, m, ground = Ink.line) { many = it == 1 }
        val ms = speechMs(a.text) * chosen.size
        MenuCard(listOf(
            MenuRow(if (chosen.size > 1) tr("{1} to {2}", chosen.first().label, chosen.last().label) else chosen.firstOrNull()?.label.orEmpty(), Icons.book,
                note = tr("About {1}", spokenLength(ms)) + "  ·  " + sizeText(ms * SPOKEN_RATE / 1000)) {},
            MenuRow(tr("Voice"), Icons.mic, note = if (voices != null && voice == null) tr("There is no online voice for this language") else voice?.let(::voiceLabel), waiting = voices == null, opens = !mine.isNullOrEmpty()) {
                val l = mine.orEmpty()
                if (l.isNotEmpty()) nav.sheet = Sheet(tr("Voice") + "  ·  " + languageName(lang), null, l.map { v -> voiceLabel(v) to { store.setPrefs { it.copy(bookVoices = it.bookVoices + (lang to v.id)) } } }, l.indexOfFirst { it.id == voice?.id })
            }), m)
        Button(if (chosen.size > 1) tr("Save {1} chapters", chosen.size) else tr("Save this chapter"), Icons.download, Look.Primary, m.fillMaxWidth().focusRequester(first), enabled = voice != null) {
            if (voice != null) { store.downloads.addSpoken(a.r.title, chosen.mapIndexed { i, e -> at + i to e }, SpokenBy(voice.id, voice.name, lang, a.into)); close() }
        }
        Txt(tr("The text is sent to Microsoft to be spoken."), type.small, m, 2)
    }
}
