package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import kotlin.test.*

/**
 * GitHub issue 61: a Pixel 10 with many playlists closed as its channels were kept, one text of 170 MB on its way to live.json.
 * They, and the guide, are written and read a line at a time.
 */
class LineFilesTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dir: File = Files.createTempDirectory("lines").toFile()
    @AfterTest fun away() { scope.cancel(); dir.deleteRecursively() }
    private fun list(name: String, n: Int) = "#EXTM3U\n" + (1..n).joinToString("") { "#EXTINF:-1 tvg-id=\"$name$it\" group-title=\"[a], \",$name 新 $it\nhttps://tv.example/$name/$it.m3u8\n" }
    private fun channels(n: Int) = parseM3u(list("A", n), "https://tv.example/a.m3u", "A")

    @Test fun channelsAreALineEach() {
        val all = channels(500); assertEquals(500, all.size)
        val lines = channelLines(all).toList()
        assertEquals(502, lines.size); assertTrue(lines.all { '\n' !in it && it.length < 2_000 })
        assertEquals(all, channelsIn(lines.asSequence()))
        // An app from before reads it as the list it was; what that one kept, all in one line, is read here.
        val asOne = kotlinx.serialization.json.Json.decodeFromString<List<Channel>>(lines.joinToString("\n")); assertEquals(all, asOne)
        assertEquals(all, channelsIn(sequenceOf(kotlinx.serialization.json.Json.encodeToString(all))))
        assertEquals(emptyList(), channelsIn(sequenceOf("[", "]"))); assertEquals(emptyList(), channelsIn(emptySequence()))
        // A device short of memory: more than it holds are none, and it reads no further.
        var read = 0
        assertEquals(emptyList(), channelsIn(lines.asSequence().onEach { read++ }, 10)); assertEquals(12, read)
        assertEquals(500, channelsIn(lines.asSequence(), 500).size)
    }

    @Test fun aFileThatFailsLeavesTheOldOne() = runBlocking {
        val p: Platform = DesktopPlatform(dir, File("/tmp/none"), scope)
        assertNull(p.readLines("x.json") { it.toList() })
        p.writeLines("x.json", sequenceOf("a", "新", "c"))
        assertEquals(listOf("a", "新", "c"), p.readLines("x.json") { it.toList() })
        assertFailsWith<IllegalStateException> { p.writeLines("x.json", sequence { yield("z"); error("stopped") }) }
        assertEquals(listOf("a", "新", "c"), p.readLines("x.json") { it.toList() }); assertFalse(File(dir, "x.json.tmp").exists())
        p.writeLines("x.json", emptySequence()); assertEquals(emptyList(), p.readLines("x.json") { it.toList() })
    }

    /** Channels and their guide through a device's own files: there again at the next start, before anything is fetched. One whose disk is full goes on. */
    @Test fun channelsAndGuideAreThereAtTheNextStart() {
        val t = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(java.time.ZoneOffset.UTC)
        val now = java.time.Instant.now()
        val xml = "<tv>" + (1..250).joinToString("") { "<channel id=\"A$it\"><display-name>A $it</display-name></channel>" } +
            (1..250).joinToString("") { "<programme start=\"${t.format(now.minusSeconds(600))} +0000\" stop=\"${t.format(now.plusSeconds(3600))} +0000\" channel=\"A$it\"><title>News $it</title></programme>" } + "</tv>"
        var there = true; var guided = true; var full = false
        val real = DesktopPlatform(dir, File("/tmp/none"), scope)
        class P : Platform by real, LineFiles {
            override suspend fun <T> readLines(name: String, take: (Sequence<String>) -> T) = real.readLines(name, take)
            override suspend fun writeLines(name: String, lines: Sequence<String>) { if (full) throw java.io.IOException("No space left on device"); real.writeLines(name, lines) }
            override suspend fun fetch(url: String): String = if (there && url.endsWith("a.m3u")) list("A", 250).replace("#EXTM3U", "#EXTM3U url-tvg=\"https://tv.example/g.xml\"") else throw Exception("HTTP 404")
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = Answer(404, ByteArray(0))
            override suspend fun download(url: String, name: String): String { if (!there || !guided) throw Exception("HTTP 404"); return File(dir, name).apply { writeText(xml) }.path }
        }
        fun Store.settled(done: () -> Boolean) = runBlocking { repeat(500) { if (done() && !live.loading && !live.guide.loading) return@runBlocking; delay(20) }; fail("not settled: ${live.channels.size} ${live.failed} ${live.guide.said}") }
        val a = Store(P(), scope).also { runBlocking { it.start().join() } }
        a.setPlaylists { listOf(Playlist("https://tv.example/a.m3u", "A")) }
        a.live.start(); a.settled { a.live.guide.any && File(dir, "guide.json").exists() }
        val key = a.live.channels[200].title.key
        assertEquals("News 201", a.live.guide.now(key, System.currentTimeMillis())?.name)
        assertTrue(File(dir, "guide.json").readLines().size > 5)
        // The next start, with nothing answering: the channels.
        there = false
        val none = Store(P(), scope).also { runBlocking { it.start().join() } }
        val kept = File(dir, "guide.json").readText()
        none.live.start(); none.settled { none.live.failed.isNotEmpty() }
        assertEquals(250, none.live.channels.size)
        // With the playlist there and its guide not: the guide as kept, not asked for again.
        there = true; guided = false; File(dir, "guide.json").writeText(kept)
        val b = Store(P(), scope).also { runBlocking { it.start().join() } }
        b.live.start(); b.settled { b.live.guide.any }
        assertEquals("News 201", b.live.guide.now(key, System.currentTimeMillis())?.name)
        // The disk full: the channels are there all the same, and asking goes on.
        full = true
        b.live.reload(); b.settled { b.live.failed.isEmpty() }
        assertEquals(250, b.live.channels.size); assertFalse(b.live.loading)
    }
}
