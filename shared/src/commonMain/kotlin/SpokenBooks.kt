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
fun spokenOf(novel: Title) = Title(novel.name, SPOKEN + novel.source + "|" + novel.url, DIRECT, novel.poster, novel.posterHeaders, type = "AudioBook")
/** The novel [book] is of. */
fun novelOf(book: Title): Title { val at = book.url.removePrefix(SPOKEN); return Title(book.name, at.substringAfter('|'), at.substringBefore('|'), book.poster, book.posterHeaders, type = NovelParts.KIND) }
/** Whose poster it shows, a sharper one found for it or the source's own kept ([Store.coverOf]): an audiobook made of a novel, its novel's. */
val Title.coverKey get() = if (spoken) url.removePrefix(SPOKEN) else key

/** Who says a chapter kept as sound: the voice's id and name; [lang] what it is read in, [into] the language it is translated into first. */
@Serializable @Immutable data class SpokenBy(val voice: String, val name: String, val lang: String?, val into: String? = null)

/** How much sound a second of an online voice's MP3 is, in bytes (48 kbit). */
internal const val SPOKEN_RATE = 6000L
/** What the ids of online voices begin with. */
internal const val ONLINE_VOICE = "edge:"
/** Whether the voice [id] is one of the service's, which what is said is sent to; else it is the device's own. */
internal fun onlineVoice(id: String) = id.startsWith(ONLINE_VOICE)
/** How many pieces of a chapter are asked for at once: eight went through without a refusal, four times as fast as one (2026-12-31); a few fewer, as the service is Edge's. */
internal fun spokenAtOnce(lowMemory: Boolean) = if (lowMemory) 3 else 6
/** Chapters that can be saved at once, at the most: the voices' service is asked a little at a time. */
internal const val SPOKEN_MOST = 10

/** The voices that can say [lang] into a file: the online ones there are, and the device's own where they can be kept ([own]). The best first. */
fun voicesKept(all: List<VoiceChoice>, own: Boolean, lang: String?, region: String?): List<VoiceChoice> = voicesFor(all.filter { own || it.quality == 3 }, lang, region)

/** The sound of a chapter, its [pieces] made one file, and how that ends: M4A of a device's own voice, MP3 of the others. */
fun spokenFile(pieces: List<ByteArray>, name: String, book: String, by: String, number: Int, cover: ByteArray? = null): Pair<ByteArray, String> {
    if (pieces.all(::isAdts)) return m4a(pieces, name, book, by, number, cover) to "m4a"
    val tags = spokenTags(name, book, by, number, cover)
    return ByteArray(tags.size + pieces.sumOf { it.size }).also { out -> tags.copyInto(out); var at = tags.size; for (s in pieces) { s.copyInto(out, at); at += s.size } } to "mp3"
}

/**
 * A chapter's words in as few pieces as may be asked for at once ([most] bytes each, about a minute of sound: the service takes four
 * times that, but a long one is minutes of waiting, lost whole where the connection drops), cut between sentences; a sentence longer than that between words. Paragraphs with nothing to say ("***") are left out: they give no sound.
 */
fun speechParts(all: List<Passage>, most: Int = 1000): List<String> {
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

/** What an MP3 says of itself, put before its sound (ID3v2.3): its name, its book, who says it and which of the book it is, so any player keeps them in order; and its [cover] (a JPEG or PNG). */
fun spokenTags(name: String, book: String, by: String, number: Int, cover: ByteArray? = null): ByteArray {
    fun framed(id: String, said: ByteArray): ByteArray {
        val n = said.size
        return id.encodeToByteArray() + byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte(), 0, 0) + said
    }
    fun frame(id: String, text: String): ByteArray {
        val said = ByteArray(3 + text.length * 2).also { b -> b[0] = 1; b[1] = 0xFF.toByte(); b[2] = 0xFE.toByte(); text.forEachIndexed { i, c -> b[3 + i * 2] = c.code.toByte(); b[4 + i * 2] = (c.code shr 8).toByte() } }
        return framed(id, said)
    }
    // Its front cover (3), with no words of its own.
    val picture = cover?.let { framed("APIC", byteArrayOf(0) + (if (isPng(it)) "image/png" else "image/jpeg").encodeToByteArray() + byteArrayOf(0, 3, 0) + it) } ?: ByteArray(0)
    val all = frame("TIT2", name) + frame("TALB", book) + frame("TPE1", by) + frame("TRCK", number.toString()) + frame("TCON", "Audiobook") + picture
    val n = all.size
    return "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0, (n shr 21 and 0x7f).toByte(), (n shr 14 and 0x7f).toByte(), (n shr 7 and 0x7f).toByte(), (n and 0x7f).toByte()) + all
}

private fun isPng(b: ByteArray) = b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()
private fun isJpeg(b: ByteArray) = b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
/** The most a cover put in each chapter's file is, in bytes: larger ones are made smaller. */
private const val COVER_MOST = 300_000
private var lastCover: Pair<String, ByteArray>? = null
/**
 * [novel]'s cover to put in its chapters' files, as every player reads one: a JPEG or a PNG, and not large. The one it shows with
 * ([Store.coverOf]), else its source's own; null where neither can be had, and the chapter is saved without. [scratch]: a file to make it in.
 */
internal suspend fun spokenCover(store: Store, novel: Title, scratch: String): ByteArray? {
    for (url in listOfNotNull(store.coverOf(novel), store.standInOf(novel), novel.poster).distinct()) {
        // The same for each chapter of a book: asked for once.
        lastCover?.takeIf { it.first == url }?.let { return it.second }
        val b = kotlinx.coroutines.withTimeoutOrNull(10_000) { OwnPictures.any(url, if (url == novel.poster) novel.posterHeaders else null) } ?: continue
        val plain = b.takeIf { isJpeg(it) || isPng(it) }
        if (plain != null && plain.size <= COVER_MOST) return plain.also { lastCover = url to it }
        val small = try { store.platform.writeBytes(scratch, b); store.platform.pageJpeg(scratch, 0, Int.MAX_VALUE, 800) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { store.platform.delete(scratch) } }
        (small ?: plain?.takeIf { it.size <= COVER_MOST * 5 })?.let { lastCover = url to it; return it }
    }
    return null
}

/** Save as audio, open over the reader [r]: [lang] what it is read in, [into] the language it is translated into, [text] the chapter's words, for how long it comes to. */
class SaveAudio(val r: Screen.Novel, val lang: String?, val into: String?, val text: String)

/** Save as audio pressed: its panel; where only online voices can be kept and they are off, asked first, as what is said is sent. */
fun askSaveAudio(store: Store, nav: Nav, a: SaveAudio) {
    if (store.prefs.onlineVoices || (store.voice?.recordsAtOnce ?: 0) > 0) { nav.saveAudio = a; return }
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
    val speaker = store.voice; val own = (speaker?.recordsAtOnce ?: 0) > 0; val online = store.prefs.onlineVoices
    val voices by produceState<List<VoiceChoice>?>(null, online) { value = runCatching { store.voice?.voices() }.getOrNull().orEmpty() }
    val mine = voices?.let { voicesKept(it, own, lang, store.platform.language) }
    // The one novels are read aloud in, where it can be kept.
    val usual by produceState<String?>(null, voices) { if (own) value = runCatching { speaker?.usual(lang) }.getOrNull() }
    val voice = mine?.let { l -> l.firstOrNull { it.id == store.prefs.bookVoices[lang] } ?: l.firstOrNull { it.quality > 0 } ?: l.firstOrNull { it.id == usual } ?: l.firstOrNull() }
    val sent = voice != null && onlineVoice(voice.id)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.take() }
    Panel(::close, slide, nav.saveAudio === a && nav.sheet == null) {
        val m = Modifier.padding(horizontal = 24.dp)
        MenuHead(tr("Save as audio"), a.r.title.name, null, m, posterArt(a.r.title))
        if (rest.size > 1) SwitchLine(listOf(tr("This chapter"), counted(rest.size, "chapter")), if (many) 1 else 0, m, ground = Ink.line) { many = it == 1 }
        val ms = speechMs(a.text) * chosen.size
        MenuCard(listOf(
            MenuRow(if (chosen.size > 1) tr("{1} to {2}", chosen.first().label, chosen.last().label) else chosen.firstOrNull()?.label.orEmpty(), Icons.book,
                note = tr("About {1}", spokenLength(ms)) + "  ·  " + sizeText(ms * (if (sent || speaker == null) SPOKEN_RATE else speaker.ownRate) / 1000)) {},
            MenuRow(tr("Voice"), Icons.mic, note = if (voices != null && voice == null) tr("There is no voice for this language here") else voice?.let(::voiceLabel), waiting = voices == null, opens = voices != null) {
                val l = mine.orEmpty()
                nav.sheet = Sheet(tr("Voice") + "  ·  " + languageName(lang), null, l.map { v -> voiceLabel(v) to { store.setPrefs { it.copy(bookVoices = it.bookVoices + (lang to v.id)) } } } + listOfNotNull(
                    if (speaker?.canGoOnline != true || online) null else tr("Use online voices") to {
                        nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                            listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) } }))
                    },
                    if (own) tr("Get more voices") to { if (!speaker!!.more()) store.notice = tr("Add voices in this device's settings, under text to speech") } else null,
                ), l.indexOfFirst { it.id == voice?.id })
            }), m)
        Button(if (chosen.size > 1) tr("Save {1} chapters", chosen.size) else tr("Save this chapter"), Icons.download, Look.Primary, m.fillMaxWidth().focusRequester(first), enabled = voice != null) {
            if (voice != null) { store.downloads.addSpoken(a.r.title, chosen.mapIndexed { i, e -> at + i to e }, SpokenBy(voice.id, voice.name, lang, a.into)); close() }
        }
        if (sent) Txt(tr("The text is sent to Microsoft to be spoken."), type.small, m, 2)
        else if (voice != null) Txt(if (speaker?.recordsAsleep == false) tr("Made on this device, nothing is sent. Keep Streamlah open until it is done.") else tr("Made on this device, nothing is sent."), type.small, m, 3)
    }
}
