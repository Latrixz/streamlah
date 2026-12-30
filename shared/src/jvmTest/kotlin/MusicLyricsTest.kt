package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A song's words: found and kept on this device, chosen or pasted by the person, and looked for at LRCLIB. */
class MusicLyricsTest {
    private val song = Song("1", "After the Rain", "audius", "Tom Arden", ms = 245_000)
    private var asked = ArrayList<String>(); private var online = true; private var answers: (String) -> Answer = { Answer(404, ByteArray(0)) }
    private val kept = HashMap<String, String>()
    private inner class P(real: Platform) : Platform by real {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += url; if (!online) throw Exception("no internet"); return answers(url) }
        override suspend fun read(name: String) = kept[name]
        override suspend fun write(name: String, text: String) { kept[name] = text }
        override fun dataPath(name: String) = "/d/$name"
        override fun fileThere(path: String) = path.removePrefix("/d/") in kept
        override suspend fun delete(path: String) { kept.remove(path.removePrefix("/d/")) }
    }
    private val platform by lazy { P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined))) }
    private fun json(text: String) = Answer(200, text.encodeToByteArray())

    /** Found once and shown with no internet the next time; that nothing answered isn't taken for no words. */
    @Test fun keptHere() = runBlocking<Unit> {
        online = false; val a = MusicLyrics(platform, { true }) { null }
        assertNull(a.of(song)); assertFalse(a.asked(song))
        online = true; answers = { json("""{"syncedLyrics":"[00:01.00]Hello\n[00:05.00]again"}""") }
        assertEquals(listOf(1000L to "Hello", 5000L to "again"), a.of(song)!!.lines); assertEquals("lrclib", a.from(song)); assertTrue(a.asked(song))
        online = false; asked.clear(); val b = MusicLyrics(platform, { true }) { null }
        assertEquals("Hello", b.of(song)!!.lines.first().second); assertEquals("lrclib", b.from(song)); assertTrue(asked.isEmpty())
        // Clear cache takes them; a private space neither reads nor writes any.
        b.clear(); assertTrue(kept.values.none { "Hello" in it })
        online = true; val space = MusicLyrics(platform, { false }) { null }; assertNotNull(space.of(song)); assertTrue(kept.values.none { "Hello" in it })
        // None there: asked once.
        answers = { Answer(404, ByteArray(0)) }; val none = MusicLyrics(platform, { true }) { null }; asked.clear(); assertNull(none.of(song)); val n = asked.size; assertNull(none.of(song)); assertEquals(n, asked.size)
    }
    /** The person's own come before any found; moved in time only, those found stay. */
    @Test fun own() = runBlocking<Unit> {
        var mine: SongWords? = SongWords(song.key, "[00:02.00]Mine"); answers = { json("""{"plainLyrics":"Theirs"}""") }
        val l = MusicLyrics(platform, { true }, { mine }) { null }
        assertEquals("Mine", l.of(song)!!.lines.single().second); assertNull(l.from(song)); assertTrue(asked.isEmpty())
        mine = SongWords(song.key, shift = 500); assertEquals("Theirs", l.of(song)!!.lines.single().second)
        assertEquals("0.5", Regex("[0-9.]+").find(shiftSaid(500))!!.value); assertEquals("12", Regex("[0-9.]+").find(shiftSaid(-12_000))!!.value)
    }
    /** A search: those that follow the song first, each once, what has no words left out. */
    @Test fun found() = runBlocking<Unit> {
        answers = { json("""[{"trackName":"After the Rain","artistName":"Tom Arden","albumName":"Dusk","duration":245.4,"plainLyrics":"One"},{"trackName":"Silent","instrumental":true,"plainLyrics":null,"syncedLyrics":null},
            {"trackName":"After the Rain (Live)","artistName":"Tom Arden","duration":281,"syncedLyrics":"[00:01.00]Two","plainLyrics":"Two"},{"trackName":"Again","artistName":"Tom Arden","duration":245,"plainLyrics":"One"}]""") }
        val got = MusicLyrics(platform) { null }.find("after the rain & more")
        assertEquals(listOf("After the Rain (Live)", "After the Rain"), got.map { it.title }); assertTrue(got[0].timed); assertFalse(got[1].timed); assertEquals(245_400, got[1].ms)
        assertTrue("q=after%20the%20rain%20%26%20more" in asked.single(), asked.single())
        answers = { Answer(500, ByteArray(0)) }; assertFailsWith<MusicError> { MusicLyrics(platform) { null }.find("x") }
    }

    /** A file of words: a Chinese one from before UTF-8 too; what isn't words is refused, and copies made for the app go. */
    @Test fun fromAFile() = runBlocking<Unit> {
        val dir = java.nio.file.Files.createTempDirectory("sl-words").toFile(); val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), this)
        try {
            fun file(name: String, b: ByteArray) = PickedFile(name, File(dir, name).apply { writeBytes(b) }.path, true)
            val a = wordsIn(real, listOf(file("晴天.lrc", "[ti:晴天]\n[00:29.20]故事的小黄花\n[00:32.50]从出生那年就飘着".toByteArray(charset("GB18030")))))!!
            assertEquals("晴天.lrc", a.name); assertTrue(a.words.timed); assertEquals(29_200L to "故事的小黄花", a.words.lines[0]); assertFalse(File(dir, "晴天.lrc").exists())
            assertFalse(wordsIn(real, listOf(file("a.txt", "One\n\nTwo".toByteArray())))!!.words.timed)
            assertNull(wordsIn(real, listOf(file("b.lrc", ByteArray(500))))); assertNull(wordsIn(real, listOf(file("c.txt", ByteArray(0))))); assertNull(wordsIn(real, emptyList()))
        } finally { dir.deleteRecursively() }
    }
}
