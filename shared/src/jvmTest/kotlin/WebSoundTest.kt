package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A website's audio file as a song ([WebSound]): named from its file or page and its tags, played from its link, else from a Music source that has it. */
class WebSoundTest {
    @Test fun named() {
        val a = WebSound.songOf("https://cdn.site.com/music/Lofi%20Kaki%20-%20Night%20Market.mp3?token=1", "https://site.com/p/9", "Free music · Site", "https://site.com/c.jpg")
        assertEquals("Night Market", a.title); assertEquals("Lofi Kaki", a.artist); assertEquals(WebSound.SOURCE, a.source)
        assertEquals("https://site.com/p/9", a.page); assertEquals("https://site.com/c.jpg", a.art); assertTrue(a.keepable)
        // Its id is its address: the same song on every device.
        assertEquals("web|https://cdn.site.com/music/Lofi%20Kaki%20-%20Night%20Market.mp3?token=1", a.key)
        // A file named by a code says nothing: the page's name then.
        val b = WebSound.songOf("https://cdn.site.com/f/a8f3c19e22.mp3", "https://site.com/p/9", "Rooftop Pasar", null)
        assertEquals("Rooftop Pasar", b.title); assertNull(b.artist)
        assertEquals("track one", WebSound.songOf("https://x.com/track_one.ogg", null, null, null).title)
    }

    @Test fun addresses() {
        assertTrue(isAudioAddress("https://a.com/songs/x.mp3")); assertTrue(isAudioAddress("https://a.com/x.FLAC?sig=2")); assertTrue(isAudioAddress("https://a.com/x.m4a#t"))
        assertFalse(isAudioAddress("https://a.com/x.mp4")); assertFalse(isAudioAddress("https://a.com/ads/jingle.mp3")); assertFalse(isAudioAddress("https://a.com/sounds/ui/click.mp3"))
        assertFalse(isAudioAddress("file:///x.mp3"))
    }

    /** ID3's text frames: version 3 with Latin and UTF-16 words, version 4 with UTF-8; a file without one is as it was. */
    @Test fun tags() {
        fun frame(id: String, enc: Int, text: ByteArray, v4: Boolean): ByteArray {
            val body = byteArrayOf(enc.toByte()) + text; val n = body.size
            val size = if (v4) byteArrayOf((n shr 21 and 0x7f).toByte(), (n shr 14 and 0x7f).toByte(), (n shr 7 and 0x7f).toByte(), (n and 0x7f).toByte()) else byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
            return id.encodeToByteArray() + size + byteArrayOf(0, 0) + body
        }
        fun tag(v: Int, frames: ByteArray): ByteArray { val n = frames.size; return "ID3".encodeToByteArray() + byteArrayOf(v.toByte(), 0, 0, (n shr 21 and 0x7f).toByte(), (n shr 14 and 0x7f).toByte(), (n shr 7 and 0x7f).toByte(), (n and 0x7f).toByte()) + frames + ByteArray(64) }
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "心里有你".toByteArray(Charsets.UTF_16LE)
        val v3 = tag(3, frame("TIT2", 1, utf16, false) + frame("TPE1", 0, "Dong Zhenni".encodeToByteArray(), false) + frame("APIC", 0, ByteArray(30), false) + frame("TALB", 0, "Soul".encodeToByteArray() + byteArrayOf(0), false))
        val s = Song("https://a/x.mp3", "x", WebSound.SOURCE)
        val t = WebSound.tagged(s, v3)
        assertEquals("心里有你", t.title); assertEquals("Dong Zhenni", t.artist); assertEquals("Soul", t.album); assertEquals(s.key, t.key)
        val v4 = tag(4, frame("TIT2", 3, "Café Nights".encodeToByteArray(), true) + frame("TPE1", 3, "Ana".encodeToByteArray(), true))
        assertEquals("Café Nights" to "Ana", WebSound.tagged(s, v4).let { it.title to it.artist })
        assertSame(s, WebSound.tagged(s, "not a tag at all".encodeToByteArray())); assertSame(s, WebSound.tagged(s, null))
    }

    @Test fun same() {
        assertTrue(WebSound.sameSong(Song("1", "Night Market (Official Audio)", "a", artist = "Lofi Kaki"), Song("2", "night market", "b", artist = "Lofi Kaki, Rain")))
        assertTrue(WebSound.sameSong(Song("1", "Night Market", "a"), Song("2", "Night Market", "b", artist = "Anyone")))
        assertFalse(WebSound.sameSong(Song("1", "Night Market", "a", artist = "Lofi Kaki"), Song("2", "Night Market", "b", artist = "Somebody Else")))
        assertFalse(WebSound.sameSong(Song("1", "Night Market", "a"), Song("2", "Day Market", "b")))
    }

    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("web", "").let { it.delete(); it.mkdirs(); it }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    /** Its link working, it plays from there (with its page as where it came from); gone, from a Music source with the same song; else it says to open its page. */
    @Test fun plays() = runBlocking { withContext(pool) {
        var code = 206; val asked = ArrayList<Map<String, String>>()
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            val files = HashMap<String, String>()
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { if (url.startsWith("https://cdn")) { asked += headers; return Answer(code, ByteArray(1)) }; return Answer(503, ByteArray(0)) }
        }
        val s = Store(p, scope)
        val song = WebSound.songOf("https://cdn.site.com/Lofi%20Kaki%20-%20Night%20Market.mp3", "https://site.com/p/9", null, null)
        val web = s.music.sources.of(WebSound.SOURCE)!!
        assertTrue(s.music.sources.all().none { it.id == WebSound.SOURCE })
        assertEquals(song.id, web.stream(song).url); assertEquals("https://site.com/p/9", asked.last()["Referer"]); assertEquals("bytes=0-0", asked.last()["Range"])
        code = 403
        assertEquals(tr("Its link has expired. Open its page to download it again"), assertFailsWith<MusicError> { web.stream(song) }.message)
        // A source that has it by its name and artist: played from there.
        s.music.sources.adding(object : MusicSource {
            override val id = "other"; override val name = "Other"
            override suspend fun home() = emptyList<MusicShelf>()
            override suspend fun search(query: String) = MusicFound(tracks = listOf(Song("9", "Day Market", "other", artist = "Lofi Kaki"), Song("7", "Night Market", "other", artist = "Lofi Kaki")))
            override suspend fun page(item: MusicItem) = throw MusicError("no")
            override suspend fun stream(t: Song) = MusicStream("https://other/${t.id}.m4a")
        })
        assertEquals("https://other/7.m4a", web.stream(song).url)
    } }
}
