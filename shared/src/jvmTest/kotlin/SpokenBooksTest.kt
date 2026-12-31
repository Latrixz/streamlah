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
        @Volatile var line = true; @Volatile var refuses = false; @Volatile var stopAt = Int.MAX_VALUE
        val asked = java.util.Collections.synchronizedList(ArrayList<String>()); val now = java.util.concurrent.atomic.AtomicInteger(); @Volatile var most = 0
        override val canGoOnline get() = true
        override var online = false
        override fun stop() {}
        override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {}
        override suspend fun voices() = listOf(VoiceChoice("s", "Samantha", "en-US", true, 2), VoiceChoice("edge:ava", "Ava", "en-US", true, 3), VoiceChoice("edge:guy", "Guy", "en-US", false, 3), VoiceChoice("edge:mei", "Mei", "zh-CN", true, 3))
        override suspend fun record(text: String, voice: String): ByteArray {
            most = maxOf(most, now.incrementAndGet())
            try {
                delay(20)
                if (!line) throw java.io.IOException("speech.example: nodename nor servname provided")
                if (refuses) throw java.io.IOException("HTTP 429")
                if (asked.size >= stopAt) awaitCancellation()
                asked += text; return "[$voice|$text]".encodeToByteArray()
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
    @Test fun onlineVoicesOnly() = runBlocking {
        val v = says.voices()
        assertEquals("edge:ava", onlineVoiceFor(v, "s", "en", "en-US")?.id); assertEquals("edge:guy", onlineVoiceFor(v, "edge:guy", "en", "en-US")?.id); assertNull(onlineVoiceFor(v, null, "ta", "en-US"))
    }
    @Test fun savedAndHeard() = runBlocking(pool) {
        val s = store(); s.setPrefs { it.copy(downloadsAtOnce = 3) }
        s.downloads.addSpoken(novel, chapters.withIndex().map { it.index to it.value }, ava)
        until({ s.all() }) { s.downloads.all.count { it.state == Saved2.Done } == 3 }
        // One chapter after another, though three downloads may run at once.
        assertEquals(1, says.most)
        val book = spokenOf(novel); val d = s.downloads.of(book, "/c/2")!!
        assertEquals("Chapter 2", d.label); assertTrue("/Audiobooks/Martial Peak" in d.path!! && d.path!!.endsWith("Chapter 2.mp3"), d.path)
        val bytes = File(d.path!!).readBytes(); assertEquals(bytes.size.toLong(), d.bytes); assertEquals("ID3", bytes.decodeToString(0, 3))
        // Its tags read back; its words all there, in order.
        val tags = TagReader.read(object : ReadAt { override val size = bytes.size.toLong(); override fun read(at: Long, into: ByteArray, n: Int): Int { val k = minOf(n.toLong(), size - at).toInt(); if (k <= 0) return 0; bytes.copyInto(into, 0, at.toInt(), at.toInt() + k); return k } })
        assertEquals("Chapter 2", tags.title); assertEquals("Martial Peak", tags.album)
        val said = bytes.decodeToString(); assertTrue((1..60).map { said.indexOf("Paragraph $it.") }.let { l -> l.all { it > 0 } && l == l.sorted() })
        assertEquals(emptyList(), dir.walk().filter { it.name.endsWith(".part") }.toList())
        assertTrue(says.asked.size <= 3 * 4, "asked ${says.asked.size} times")
        // The novel's own chapter isn't taken for downloaded.
        assertNull(s.downloads.of(novel, "/c/2"))
        assertTrue(s.books.isBook(book)); assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), s.downloads.spokenParts(book).map { it.name })
        val play = assertIs<Screen.Play>(s.downloads.play(d)); assertEquals(1, play.index); assertNull(s.books.readInstead(play))
        // Asked for again: there already.
        s.downloads.addSpoken(novel, listOf(0 to chapters[0]), ava); assertEquals(3, s.downloads.all.size); assertTrue(s.downloads.all.all { it.state == Saved2.Done })
        // Its file gone (or on another device): the novel, at that chapter.
        s.downloads.remove(listOf(d.id)); val r = assertNotNull(s.books.readInstead(play)); assertEquals(novel.key, r.title.key); assertEquals("/c/2", r.chapters[r.index].data)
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
            val p = speechParts(listOf(Passage.Text(t.replace('\n', ' ')))).first(); val from = System.currentTimeMillis()
            val got = OnlineVoices.say(p, voice, 1f, "audio-24khz-48kbitrate-mono-mp3", 150_000)
            println("SPEAK $voice ${p.encodeToByteArray().size} bytes, ${p.length} letters: ${got.sound.size / SPOKEN_RATE} s of sound in ${System.currentTimeMillis() - from} ms; guessed ${speechMs(p) / 1000} s; last word at ${got.words.lastOrNull()}")
            File("/tmp/spoken-${voice.takeLast(9)}.mp3").writeBytes(spokenTags("Chapter 1", "Martial Peak", "Ava", 1) + got.sound)
        }
    }
}
