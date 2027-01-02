package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** A novel's chapters kept as sound: cut in pieces, said, made one MP3 each, heard as an audiobook. SPEAK=1: with the real voices. */
class SpokenBooksTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File(System.getProperty("java.io.tmpdir"), "spoken-" + System.nanoTime()).apply { mkdirs() }
    /** Says each piece as its own letters, one at a time; [line] cut, it doesn't answer. */
    private class Says : Voice {
        @Volatile var line = true; @Volatile var refuses = false; @Volatile var fastOver = Int.MAX_VALUE; @Volatile var drops = 0; @Volatile var tooFast = 0; @Volatile var stopAt = Int.MAX_VALUE
        val asked = java.util.Collections.synchronizedList(ArrayList<String>()); val now = java.util.concurrent.atomic.AtomicInteger(); @Volatile var most = 0
        override val canGoOnline get() = true
        @Volatile var own = 0; @Volatile var sound: ((String) -> ByteArray)? = null
        override val recordsAtOnce get() = own
        override var online = false
        override fun stop() {}
        override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {}
        override suspend fun voices() = listOf(VoiceChoice("s", "Samantha", "en-US", true, 2), VoiceChoice("edge:ava", "Ava", "en-US", true, 3), VoiceChoice("edge:guy", "Guy", "en-US", false, 3), VoiceChoice("edge:mei", "Mei", "zh-CN", true, 3))
        override suspend fun record(text: String, voice: String): ByteArray {
            most = maxOf(most, now.incrementAndGet())
            try {
                delay(20)
                if (!line && onlineVoice(voice)) throw java.io.IOException("speech.example: nodename nor servname provided")
                if (refuses) throw java.io.IOException("HTTP 403")
                if (now.get() > fastOver) { tooFast++; throw java.io.IOException("HTTP 429") }
                if (drops > 0) { drops--; throw java.io.IOException("timeout") }
                if (asked.size >= stopAt) awaitCancellation()
                asked += text; sound?.let { return it(text) }; return "[$voice|$text]".encodeToByteArray()
            } finally { now.decrementAndGet() }
        }
    }
    private val says = Says()
    private val long = (1..60).joinToString("") { "<p>Paragraph $it. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home.</p>" }
    private inner class Fake(real: Platform) : Platform by real {
        override val voice: Voice = says
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override fun places() = listOf(KeepPlace(dir.path, "Here"))
        override fun homePlace() = places().first()
        override suspend fun download(url: String, name: String) = "/tmp/none/p.js"
        override suspend fun readBytes(path: String) = if (path.startsWith(dir.path)) File(path).takeIf { it.isFile }?.readBytes() else "exports.default = {}".encodeToByteArray()
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long, ask: ScriptAsk?): String = buildJsonObject { put("value", when {
            "\"about\"" in call -> buildJsonObject { put("id", "lnr") }
            "\"chapter\"" in call -> JsonPrimitive("<h3>The Road Home</h3>$long<p>***</p>")
            else -> JsonArray(emptyList())
        }) }.toString()
    }
    @AfterTest fun end() { scope.cancel(); pool.close(); dir.deleteRecursively() }
    private val novel = Title("Martial Peak", "/n/peak|x", "lnr/Novel Bin", "https://p.example/a.png", type = NovelParts.KIND)
    private val chapters = (1..3).map { Episode("Chapter $it", null, it, "/c/$it", null, null, null) }
    private val ava = SpokenBy("edge:ava", "Ava", "en")
    private suspend fun store() = Store(Fake(DesktopPlatform(dir, dir, scope)), scope).also { s ->
        s.start().join(); s.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
        s.setPrefs { it.copy(onlineVoices = true) }; s.downloads.triesAgain = 50
    }
    private suspend fun until(why: () -> String, f: () -> Boolean) { withTimeoutOrNull(10_000) { while (!f()) delay(20) } ?: fail(why()) }
    private fun Store.all() = downloads.all.joinToString { "${it.name} ${it.state} ${it.why}" }

    @Test fun pieces() {
        val all = listOf(Passage.Text("One. Two!"), Passage.Text("***"), Passage.Text("“三。四。”"), Passage.Text("x".repeat(70)), Passage.Text("word ".repeat(30).trim()))
        val got = speechParts(all, 40)
        assertTrue(got.all { it.encodeToByteArray().size <= 40 && it.any(Char::isLetterOrDigit) }, got.toString())
        fun letters(s: String) = s.filter { it.isLetterOrDigit() }
        assertEquals(letters("One.Two!三。四。" + "x".repeat(70) + "word".repeat(30)), letters(got.joinToString("")))
        assertTrue(got.takeLast(2).all { p -> p.trim().split(' ').all { it == "word" } }, got.toString())
        // A letter of two halves is never cut in two.
        assertEquals("𠮷".repeat(30), speechParts(listOf(Passage.Text("𠮷".repeat(30))), 10).joinToString(""))
        assertEquals(emptyList(), speechParts(listOf(Passage.Text("* * *"), Passage.Text("😀"), Passage.Picture("p"))))
    }
    @Test fun titles() {
        val b = spokenOf(novel)
        assertTrue(b.spoken && !b.read); assertEquals(novel.key, novelOf(b).key); assertTrue(novelOf(b).read); assertNotEquals(novel.key, b.key)
    }
    /** Heard partway, it is with its novel in Keep reading, or in Audiobooks where that is shown: never among the films (Great_love_immortal, Discord). */
    @Test fun keptWithItsNovel() = runBlocking(pool) {
        val was = Books.here
        try {
            val s = store(); val own = novel.copy(url = "a".repeat(64), source = OWN_BOOKS)
            for (n in listOf(novel, own)) {
                Books.here = { false }
                val book = spokenOf(n); s.watched(book, chapters[1], 60_000, 200_000); s.watched(n, chapters[1], 40, 100)
                fun kept(m: Media) = s.watchingIn(m, true).map { it.first.title.key }
                // Both: where it is read to, and where it is heard to.
                assertTrue(kept(Media.Novels).containsAll(listOf(book.key, n.key)), kept(Media.Novels).toString()); assertFalse(book.key in kept(Media.Films))
                assertEquals(listOf("Chapter 2", "2 min left"), watchedLine(s.progress(book)!!, .3f))
                Books.here = { true }
                assertTrue(book.key in kept(Media.Audiobooks)); assertFalse(book.key in kept(Media.Novels)); assertFalse(book.key in kept(Media.Films))
                // Audiobooks put away: with its novel again, not nowhere.
                s.setPrefs { it.copy(hiddenMedia = setOf(Media.Audiobooks)) }; assertTrue(book.key in kept(Media.Novels)); s.setPrefs { it.copy(hiddenMedia = emptySet()) }
                // One Home for everything: there with the rest.
                s.setPrefs { it.copy(categories = false) }; assertTrue(book.key in kept(Media.Films)); s.setPrefs { it.copy(categories = true) }
            }
        } finally { Books.here = was }
    }
    @Test fun voicesThatCanBeKept() = runBlocking {
        val v = says.voices()
        assertEquals(listOf("edge:ava", "edge:guy"), voicesKept(v, false, "en", "en-US").map { it.id }); assertEquals(listOf("edge:ava", "edge:guy", "s"), voicesKept(v, true, "en", "en-US").map { it.id }); assertEquals(emptyList(), voicesKept(v, true, "ta", "en-US"))
    }
    /** AAC packets of [n] bytes each, as a device's voice gives a piece; the first says [mark]. */
    private fun aac(mark: String, many: Int) = (0 until many).fold(ByteArray(0)) { all, i -> val p = ByteArray(120) { (i + it).toByte() }; if (i == 0) mark.encodeToByteArray().copyInto(p); all + adtsHead(22050, 1, p.size) + p }
    /** The device's own voice: online voices off and no connection, nothing sent; an M4A, in order, with its tags. */
    @Test fun ownVoice() = runBlocking(pool) {
        val s = store(); s.setPrefs { it.copy(onlineVoices = false) }; says.own = 2; says.line = false; says.sound = { t -> aac("<" + t.take(60) + ">", 30) }
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), SpokenBy("s", "Samantha", "en"))
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Done }
        assertEquals(2, says.most); val path = s.downloads.all.single().path!!; assertTrue(path.endsWith("Chapter 1.m4a"), path)
        val b = File(path).readBytes(); val said = String(b, Charsets.ISO_8859_1); val at = Regex("<Paragraph (\\d+)").findAll(said).map { it.groupValues[1].toInt() }.toList()
        assertTrue(at.size > 5 && at == at.sorted(), "$at")
        val tags = TagReader.read(object : ReadAt { override val size = b.size.toLong(); override fun read(at: Long, into: ByteArray, n: Int): Int { val k = minOf(n.toLong(), size - at).toInt(); if (k <= 0) return 0; b.copyInto(into, 0, at.toInt(), at.toInt() + k); return k } })
        assertEquals("Chapter 1", tags.title); assertEquals("Martial Peak", tags.album); assertEquals("Samantha", tags.artist); assertTrue(tags.ms > 10_000)
        assertEquals(emptyList(), dir.walk().filter { it.name.endsWith(".part") }.toList()); assertTrue(s.books.isBook(spokenOf(novel)))
    }
    /** The cover is in an M4A too, a JPEG or a PNG, where a player looks for it; and a rate that changes partway is refused, not garbled. */
    @Test fun m4aCover() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(500) { it.toByte() }
        val b = m4a(listOf(aac("a", 50), aac("b", 50)), "Chapter 1", "Book", "Samantha", 7, png)
        val tags = TagReader.read(object : ReadAt { override val size = b.size.toLong(); override fun read(at: Long, into: ByteArray, n: Int): Int { val k = minOf(n.toLong(), size - at).toInt(); if (k <= 0) return 0; b.copyInto(into, 0, at.toInt(), at.toInt() + k); return k } })
        assertEquals(png.size, tags.artSize); assertContentEquals(png, b.copyOfRange(tags.artAt.toInt(), tags.artAt.toInt() + tags.artSize)); assertEquals(100 * 1024 * 1000L / 22050, tags.ms, "ms")
        assertFails { m4a(listOf(aac("a", 5), adtsHead(24000, 1, 100) + ByteArray(100)), "n", "b", "s", 1) }
    }
    /** A voice taken away: said so, and never an online one in its place. */
    @Test fun ownVoiceGone() = runBlocking(pool) {
        val s = store(); says.own = 1
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), SpokenBy("gone", "Old", "en"))
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Failed }
        assertEquals("This voice isn't on this device any more", s.downloads.all.single().why); assertEquals(0, says.asked.size)
    }
    /** An engine that stops once is asked again; one that gives nothing is a failure, not waited for. */
    @Test fun ownVoiceStops() = runBlocking(pool) {
        val s = store(); says.own = 1; says.drops = 1; says.sound = { aac("x", 3) }; val by = SpokenBy("s", "Samantha", "en")
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), by); until({ s.all() }) { s.downloads.all.single().state == Saved2.Done }
        says.sound = { ByteArray(0) }; s.downloads.addSpoken(novel, listOf(1 to chapters[1]), by); until({ s.all() }) { s.downloads.all.any { it.state == Saved2.Failed } }
        assertEquals("This device's voice couldn't say this chapter", s.downloads.all.first { it.state == Saved2.Failed }.why)
    }
    /** A WAV, as Windows' speech writes one, made an MP3 whose pieces join: no frame in it says how long the whole is. */
    @Test fun wavToMp3() {
        val n = 22050 * 5; val b = java.nio.ByteBuffer.allocate(46 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(38 + n * 2).put("WAVEfmt ".toByteArray()).putInt(18).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).putShort(0).put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort((kotlin.math.sin(i * .1) * 9000).toInt().toShort())
        val w = assertNotNull(wavIn(b.array())); assertEquals(n * 2, w.size); assertEquals(46, w.at); val mp3 = mp3Of(b.array(), w)
        assertFalse(isAdts(mp3)); assertEquals(5.0, mp3.size / SPOKEN_RATE.toDouble(), .3); val said = String(mp3, Charsets.ISO_8859_1); assertFalse("Info" in said || "Xing" in said)
        File("/tmp/ov").takeIf { it.isDirectory }?.let { File(it, "lame.mp3").writeBytes(spokenFile(listOf(mp3, mp3), "Chapter 1", "Book", "David", 1).first) }
        assertNull(wavIn(ByteArray(10))); assertNull(wavIn(b.array().copyOf().also { it[34] = 8 }))
    }
    /** A Mac's own voice, really: `OWN=1`. Four pieces at once, one M4A, for a player to be tried on. */
    @Test fun realOwn() = runBlocking {
        if (System.getenv("OWN") == null) return@runBlocking
        val v = desktopVoice()!!; val id = voicesFor(v.voices(), "en", "en-US").first()
        val parts = speechParts(listOf(Passage.Text((1..60).joinToString(" ") { "Paragraph $it. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home." })))
        val from = System.currentTimeMillis(); val gate = kotlinx.coroutines.sync.Semaphore(v.recordsAtOnce)
        val got = coroutineScope { parts.map { p -> async { gate.acquire(); try { v.record(p, id.id) } finally { gate.release() } } }.awaitAll() }
        val took = System.currentTimeMillis() - from; val (b, ends) = spokenFile(got, "Chapter 1", "Martial Peak", id.name, 1); assertEquals("m4a", ends)
        File("/tmp/ov/mac.m4a").writeBytes(b); println("OWN ${id.name}: ${parts.size} pieces, ${b.size} bytes in $took ms")
    }
    @Test fun savedAndHeard() = runBlocking(pool) {
        val s = store(); s.setPrefs { it.copy(downloadsAtOnce = 3) }
        s.downloads.addSpoken(novel, chapters.withIndex().map { it.index to it.value }, ava)
        until({ s.all() }) { s.downloads.all.count { it.state == Saved2.Done } == 3 }
        // Several pieces of a chapter at once, but one chapter after another, though three downloads may run at once.
        assertEquals(6, says.most)
        val book = spokenOf(novel); val d = s.downloads.of(book, "/c/2")!!
        assertEquals("Chapter 2", d.label); assertTrue("/Audiobooks/Martial Peak" in d.path!! && d.path!!.endsWith("Chapter 2.mp3"), d.path)
        val bytes = File(d.path!!).readBytes(); assertEquals(bytes.size.toLong(), d.bytes); assertEquals("ID3", bytes.decodeToString(0, 3))
        // Its tags read back; its words all there, in order.
        val tags = TagReader.read(object : ReadAt { override val size = bytes.size.toLong(); override fun read(at: Long, into: ByteArray, n: Int): Int { val k = minOf(n.toLong(), size - at).toInt(); if (k <= 0) return 0; bytes.copyInto(into, 0, at.toInt(), at.toInt() + k); return k } })
        assertEquals("Chapter 2", tags.title); assertEquals("Martial Peak", tags.album)
        val said = bytes.decodeToString(); assertTrue((1..60).map { said.indexOf("Paragraph $it.") }.let { l -> l.all { it > 0 } && l == l.sorted() })
        assertEquals(emptyList(), dir.walk().filter { it.name.endsWith(".part") }.toList())
        assertTrue(says.asked.size <= 3 * 10, "asked ${says.asked.size} times")
        // The novel's own chapter isn't taken for downloaded.
        assertNull(s.downloads.of(novel, "/c/2"))
        assertTrue(s.books.isBook(book)); assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), s.downloads.spokenParts(book).map { it.name })
        val play = assertIs<Screen.Play>(s.downloads.play(d)); assertEquals(1, play.index); assertNull(s.books.readInstead(play))
        // Asked for again: there already.
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava); assertEquals(3, s.downloads.all.size); assertTrue(s.downloads.all.all { it.state == Saved2.Done })
        // Its file gone (or on another device): the novel, at that chapter.
        s.downloads.remove(listOf(d.id)); val r = assertNotNull(s.books.readInstead(play)); assertEquals(novel.key, r.title.key); assertEquals("/c/2", r.chapters[r.index].data)
    }
    /** The novel's cover is the book's: with what its site asks for, the sharper one found for the novel, and in each chapter's file. */
    @Test fun coverOfItsNovel() = runBlocking(pool) {
        val s = store(); val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(30, 45, 1), "png", it) }.toByteArray()
        val site = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); var asked = 0
        site.createContext("/") { x -> asked++; val ok = x.requestHeaders.getFirst("Referer") == "https://n.example/"; x.sendResponseHeaders(if (ok) 200 else 403, if (ok) png.size.toLong() else -1); if (ok) x.responseBody.write(png); x.close() }
        site.start()
        try {
            val n = novel.copy(poster = "http://127.0.0.1:${site.address.port}/c.png", posterHeaders = mapOf("Referer" to "https://n.example/")); val book = spokenOf(n)
            assertEquals(n.poster, book.poster); assertEquals(n.posterHeaders, book.posterHeaders); assertEquals(n.posterHeaders, novelOf(book).posterHeaders); assertEquals(n.key, book.coverKey)
            // Saved before the novel had a cover: it takes it with the next chapter.
            s.downloads.addSpoken(novel.copy(poster = null), listOf(0 to chapters[0]), ava); until({ s.all() }) { s.downloads.all.count { it.state == Saved2.Done } == 1 }
            s.downloads.addSpoken(n, listOf(1 to chapters[1], 2 to chapters[2]), ava); until({ s.all() }) { s.downloads.all.count { it.state == Saved2.Done } == 3 }
            assertTrue(s.downloads.all.all { it.title.poster == n.poster && it.title.posterHeaders == n.posterHeaders })
            val bytes = File(s.downloads.of(book, "/c/2")!!.path!!).readBytes()
            val tags = TagReader.read(object : ReadAt { override val size = bytes.size.toLong(); override fun read(at: Long, into: ByteArray, n: Int): Int { val k = minOf(n.toLong(), size - at).toInt(); if (k <= 0) return 0; bytes.copyInto(into, 0, at.toInt(), at.toInt() + k); return k } })
            assertEquals("Chapter 2", tags.title); assertTrue(png.contentEquals(bytes.copyOfRange(tags.artAt.toInt(), tags.artAt.toInt() + tags.artSize)))
            assertEquals(1, asked); assertFalse(File(s.downloads.of(book, "/c/2")!!.dir, "cover.part").exists())
        } finally { site.stop(0) }
    }
    /** Chapters saved while the book plays take their places among those queued; what plays plays on. */
    @Test fun joinsWhatPlays() {
        fun song(i: Int) = Song("$i", "Chapter $i", Books.SOURCE)
        val q = MusicQueue(); q.set(listOf(song(2), song(4)), 0, false)
        q.put(1, song(3)); q.put(0, song(1)); q.put(4, song(5))
        assertEquals(listOf("1", "2", "3", "4", "5"), q.songs.map { it.id }); assertEquals("2", q.now?.id); assertEquals(2, q.nextIndex(false))
    }
    /** Paused partway: what was said is kept, and only the rest asked for. */
    @Test fun goesOnFromThere() = runBlocking(pool) {
        val s = store(); says.stopAt = 1
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava)
        until({ s.all() }) { (s.downloads.all.single().part) > 0f }
        val id = s.downloads.all.single().id; s.downloads.pause(id); assertEquals(Saved2.Paused, s.downloads.all.single().state)
        says.stopAt = Int.MAX_VALUE; delay(100); s.downloads.resume(id)
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Done }
        assertEquals(says.asked.distinct(), says.asked.toList())
    }
    @Test fun connectionGone() = runBlocking(pool) {
        val s = store(); says.line = false
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava)
        until({ s.all() }) { s.downloads.all.single().why == "Waiting for a connection" }
        assertEquals(Saved2.Running, s.downloads.all.single().state); assertTrue("Waiting for a connection" in said(s.downloads.all.single()))
        says.line = true
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Done }; assertNull(s.downloads.all.single().why)
    }
    /** The service says it is asked too fast: fewer at once, and it is still all there. */
    @Test fun askedTooFast() = runBlocking(pool) {
        val s = store(); says.fastOver = 4
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava)
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Done }
        assertTrue(says.tooFast > 0); val said = File(s.downloads.all.single().path!!).readBytes().decodeToString()
        assertTrue((1..60).map { said.indexOf("Paragraph $it.") }.let { l -> l.all { it > 0 } && l == l.sorted() })
    }
    /** A piece cut short or late, on a good connection, is asked for again and not called a connection gone. */
    @Test fun droppedOnce() = runBlocking(pool) {
        val s = store(); says.drops = 2; val whys = HashSet<String?>()
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava)
        until({ s.all() }) { whys += s.downloads.all.single().why; s.downloads.all.single().state == Saved2.Done }
        assertEquals(setOf<String?>(null), whys); assertEquals(0, says.drops)
    }
    /** Online voices turned off: nothing more is sent. */
    @Test fun turnedOff() = runBlocking(pool) {
        val s = store(); s.setPrefs { it.copy(onlineVoices = false) }
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava)
        until({ s.all() }) { s.downloads.all.single().state == Saved2.Failed }
        assertEquals("Online voices are off", s.downloads.all.single().why); assertEquals(0, says.asked.size)
    }
    /** The real voices: a piece as long as they come, in English and Chinese, an MP3 at the rate the sizes are told by. */
    @Test fun real() = runBlocking {
        if (System.getenv("SPEAK") == null) return@runBlocking
        val text = (1..60).joinToString("\n") { "Paragraph $it. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home." }
        for ((voice, t) in listOf("edge:en-US-AvaNeural" to text, "edge:zh-CN-XiaoxiaoNeural" to "风从山上吹下来，老城的灯笼摇晃着，林风走在回家的长路上。".repeat(60))) {
            val all = speechParts(listOf(Passage.Text(t.replace('\n', ' ')))); val p = all.first(); val from = System.currentTimeMillis()
            val got = OnlineVoices.say(p, voice, 1f, "audio-24khz-48kbitrate-mono-mp3", 90_000)
            println("SPEAK $voice ${p.encodeToByteArray().size} bytes, ${p.length} letters: ${got.sound.size / SPOKEN_RATE} s of sound in ${System.currentTimeMillis() - from} ms; guessed ${speechMs(p) / 1000} s; last word at ${got.words.lastOrNull()}")
            val gate = kotlinx.coroutines.sync.Semaphore(spokenAtOnce(false)); val began = System.currentTimeMillis()
            val sound = coroutineScope { all.map { x -> async(Dispatchers.IO) { gate.acquire(); try { OnlineVoices.say(x, voice, 1f, "audio-24khz-48kbitrate-mono-mp3", 90_000).sound.size } finally { gate.release() } } }.awaitAll().sum() }
            println("SPEAK $voice whole: ${all.size} pieces, ${sound / SPOKEN_RATE} s of sound in ${System.currentTimeMillis() - began} ms")
            File("/tmp/spoken-${voice.takeLast(9)}.mp3").writeBytes(spokenTags("Chapter 1", "Martial Peak", "Ava", 1) + got.sound)
        }
    }
}
