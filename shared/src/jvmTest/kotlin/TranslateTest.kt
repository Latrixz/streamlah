package com.streamlah

import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull

class TranslateTest {
    @Test fun parsesGoogle() {
        assertEquals("ماذا جرى؟\nاهرب!", parseGoogle("""[[["ماذا جرى؟\n","무슨 일이야?\n",null,null,11],["اهرب!","도망쳐!",null,null,11]],null,"ko"]"""))
        assertNull(parseGoogle("<html>"))
    }

    @Test fun codes() {
        assertEquals("zh-TW", googleCode("zh-Hant")); assertEquals("tl", googleCode("fil")); assertEquals("ar", googleCode("ar"))
        assertEquals("auto", googleFrom(null)); assertEquals("auto", googleFrom("all")); assertEquals("ko", googleFrom("ko")); assertEquals("pt", googleFrom("pt-BR"))
    }

    /** Bengali is translated into, though the app isn't in it: chosen, it stays chosen; Google and an AI are told it by its code. */
    @Test fun bengali() {
        assertTrue("bn" in translateLanguages && "bn" !in appLanguages); assertEquals("বাংলা", translateLanguages["bn"])
        assertTrue(appLanguages.keys.all { it in translateLanguages })
        assertEquals("bn", translateTarget(Prefs(translateTo = "bn"))); assertEquals("bn", googleCode("bn")); assertEquals("Bengali (bn)", aiLanguage("bn"))
    }

    /**
     * Each text answered on its own (the Chrome extension's address) where it answers; else as lines of one, taken only where as many
     * come back and none empty that wasn't (one joined two and left one empty, the rest out of place). What has no letters isn't asked.
     */
    @Test fun asksApartThenTogether() = runBlocking<Unit> {
        val asked = mutableListOf<String>()
        var many = true; var joins = false
        val blank = mutableSetOf<String>()
        val p = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
                if ("clients5" in url) { asked += "apart:" + qs.joinToString("|"); return if (many) Answer(200, qs.joinToString(",", "[", "]") { "\"${if (blank.remove(it)) "" else it.uppercase()}\"" }.encodeToByteArray()) else Answer(429, ByteArray(0)) }
                val q = qs.single(); asked += "together:" + q
                val out = if (joins) q.uppercase().split('\n').let { l -> (listOf(l[0] + " " + l[1], "") + l.drop(2)).joinToString("\n") } else q.uppercase()
                return Answer(200, """[[["${out.replace("\n", "\\n")}","x"]],null,"en"]""".encodeToByteArray())
            }
        }
        assertEquals(listOf("HELLO", "...", "WORLD"), translateAll(p, listOf("hello", "...", "world"), "ar", "en"))
        assertEquals(listOf("apart:hello|world"), asked)
        // One that came back empty: asked again on its own, the others kept.
        blank += "world"; asked.clear()
        assertEquals(listOf("HELLO", "WORLD"), translateAll(p, listOf("hello", "world"), "ar"))
        assertEquals(listOf("apart:hello|world", "apart:world"), asked)
        many = false; asked.clear()
        assertEquals(listOf("A", "B"), translateAll(p, listOf("a", "b"), "ar"))
        assertEquals(listOf("apart:a|b", "together:a\nb"), asked)
        joins = true; asked.clear()
        assertNull(translateAll(p, listOf("a", "b", "c"), "ar"))
        assertEquals(3, asked.count { it.startsWith("together:") })
    }

    /**
     * A chapter in English from a source said to be Arabic (an Arabic site's, left untranslated there, its title in Arabic): Google,
     * told it was Arabic, gave every paragraph back as it was (Telegram, 2026-12-18). Told by Google now; one in Arabic still said so.
     */
    @Test fun chapterNotInItsSourcesLanguage() = runBlocking<Unit> {
        val english = listOf("الفصل الأول: البدء من جديد", "_Translator:Hellscythe", "In the dead of night. At Green Bamboo upper-class area, Jin Hai City.",
            "Shi Feng held a folder of documents as he sat silently on the leather sofa.")
        assertNull(fromAsWritten("ar", english)); assertEquals("ar", fromAsWritten("ar", listOf("الفصل الأول: البدء من جديد", "في جوف الليل")))
        assertEquals("en", fromAsWritten("en", english)); assertEquals("ko", fromAsWritten("ko", listOf("무슨 일이야?", "ok")))
        assertEquals("xx", fromAsWritten("xx", english)); assertNull(fromAsWritten(null, english))
        val urls = mutableListOf<String>()
        val p = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                urls += url
                val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
                return Answer(200, qs.joinToString(",", "[", "]") { kotlinx.serialization.json.JsonPrimitive(it.uppercase()).toString() }.encodeToByteArray())
            }
        }
        val got = translateChapter(p, "t|arabic-site-english-" + System.nanoTime(), english.map { Passage.Text(it) }, "ar", "ar")!!
        assertEquals(english.map { it.uppercase() }, got.map { (it as Passage.Text).text })
        assertTrue(urls.all { "sl=auto" in it }, "$urls")
    }

    /** What upper-cases what it is asked: a translator to see what was translated and what was left. */
    private fun shouting(asked: MutableList<String> = mutableListOf()) = object : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; asked += qs.joinToString("\n")
            return Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase()}\"" }.encodeToByteArray())
        }
    }

    /** A subtitle file's words translated, its times, numbers and form as they were; a cue's lines become one, its styling gone; a line said again asked once. */
    @Test fun subtitles() = runBlocking<Unit> {
        val asked = mutableListOf<String>()
        val srt = "1\r\n00:00:01,000 --> 00:00:02,500\r\n<i>Hello</i>\r\nthere\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nHello there\r\n\r\n3\r\n00:00:05,000 --> 00:00:06,000\r\n♪\r\n"
        assertEquals("1\n00:00:01,000 --> 00:00:02,500\nHELLO THERE\n\n2\n00:00:03,000 --> 00:00:04,000\nHELLO THERE\n\n3\n00:00:05,000 --> 00:00:06,000\n♪\n", translateSubtitles(shouting(asked), srt, "ar"))
        assertEquals(listOf("Hello there"), asked)
        val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000 align:start\nGood morning\n"
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:02.000 align:start\nGOOD MORNING\n", translateSubtitles(shouting(), vtt, "ar"))
        val ass = "[Script Info]\nTitle: x\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,{\\i1}Wait,\\Nfor me{\\i0}\nDialogue: 0,0:00:03.00,0:00:04.00,Sign,,0,0,0,,{\\p1}m 0 0 l 10 10{\\p0}\n"
        assertEquals("[Script Info]\nTitle: x\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,WAIT, FOR ME\nDialogue: 0,0:00:03.00,0:00:04.00,Sign,,0,0,0,,{\\p1}m 0 0 l 10 10{\\p0}\n", translateSubtitles(shouting(), ass, "ar"))
        assertNull(translateSubtitles(shouting(), "<tt xmlns=\"x\"></tt>", "ar"))
    }

    /** A translation kept: the same subtitles in the same language come back without asking, and the episode has it; another language doesn't. */
    @Test fun keepsTranslations() = runBlocking<Unit> {
        val dir = kotlin.io.path.createTempDirectory("kept").toFile()
        val p = DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope)
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
        assertNull(keptTranslation(p, srt, "ms"))
        keepTranslation(p, "ep-1", srt, "ms", "Bahasa Melayu", "srt", "1\n00:00:01,000 --> 00:00:02,000\nHalo\n")
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nHalo\n", keptTranslation(p, srt, "ms"))
        assertNull(keptTranslation(p, srt, "ja"))
        assertEquals(listOf("Bahasa Melayu"), keptFor(p, "ep-1").map { it.first.lang })
        assertEquals(emptyList(), keptFor(p, "ep-2"))
        dir.deleteRecursively()
    }

    @Test fun srtWritten() {
        assertEquals("01:02:03,045", srtTime(3_723_045))
        assertEquals("1\n00:00:01,000 --> 00:00:02,500\nA\n\n2\n00:00:05,000 --> 00:00:06,000\nB\n", srtOf(listOf(Cue(5000, 6000, "B"), Cue(1000, 2500, "A"))))
    }

    /** A player whose subtitle inside is read ahead: four lines over a minute; what it is given to show, kept. */
    private class Reads(val lines: List<Cue>) : Player {
        override var positionMs = 0L; override val durationMs = 60_000L; override val bufferedMs = 0L
        override val playing = true; override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 1080; override val showing = true
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override var subtitleTracks = listOf(Track("m1", "English", "en", true)); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) { subtitleTracks = subtitleTracks.map { it.copy(on = it.id == id) } }
        override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
        val asked = mutableListOf<LongRange>()
        /** Can't read ahead (a server that lets one connection play): the lines only as it plays. */
        var ahead = true
        override suspend fun readsInside() = true
        override suspend fun readAhead(fromMs: Long, toMs: Long): List<Cue>? { if (!ahead) return null; asked += fromMs until toMs; return lines.filter { it.fromMs in fromMs until toMs } }
        override suspend fun shownLine() = lines.firstOrNull { positionMs in it.fromMs until it.toMs }
    }

    /**
     * A subtitle inside the video translated as it plays: half a minute read first, then two at a time; each line translated once,
     * shown as a subtitle of its own that grows; read whole from the start, it is kept; another picked, it stops.
     */
    @Test fun translatesInside() = runBlocking<Unit> {
        val dir = kotlin.io.path.createTempDirectory("inside").toFile()
        val asked = mutableListOf<String>()
        val p = object : Platform by DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; asked += qs
                return Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase()}\"" }.encodeToByteArray())
            }
        }
        val player = Reads(listOf(Cue(5000, 7000, "Hello"), Cue(15000, 17500, "Walk\nwithout rhythm"), Cue(40000, 42000, "Hello"), Cue(50000, 52000, "Bye")))
        var shown = emptyList<Cue>()
        val job = launch { translateInside(p, player, "ep-9", "ms", "Bahasa Melayu") { shown = it } }
        kotlinx.coroutines.withTimeout(10_000) { while (keptFor(p, "ep-9").isEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(listOf(0L until 30_000L, 30_000L until 150_000L), player.asked)
        assertEquals(listOf("Hello", "Walk without rhythm", "Bye"), asked)
        assertEquals("1\n00:00:05,000 --> 00:00:07,000\nHELLO\n\n2\n00:00:15,000 --> 00:00:17,500\nWALK WITHOUT RHYTHM\n\n3\n00:00:40,000 --> 00:00:42,000\nHELLO\n\n4\n00:00:50,000 --> 00:00:52,000\nBYE\n", srtOf(shown))
        assertEquals(srtOf(shown), keptFor(p, "ep-9").single().second)
        // None picked: it stops by itself.
        player.selectSubtitle(null)
        kotlinx.coroutines.withTimeout(10_000) { job.join() }
        dir.deleteRecursively()
    }

    /** Where it can't be read ahead, each line is translated as the player comes to it, once. */
    @Test fun translatesInsideAsItPlays() = runBlocking<Unit> {
        val dir = kotlin.io.path.createTempDirectory("inside2").toFile()
        val asked = mutableListOf<String>()
        val p = object : Platform by DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; asked += qs
                return Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase()}\"" }.encodeToByteArray())
            }
        }
        val player = Reads(listOf(Cue(5000, 7000, "Hello"), Cue(15000, 17500, "Walk\nwithout rhythm")))
        player.ahead = false
        var shown = emptyList<Cue>()
        val job = launch { translateInside(p, player, "ep-8", "ms", "Bahasa Melayu") { shown = it } }
        player.positionMs = 5500
        kotlinx.coroutines.withTimeout(10_000) { while (shown.size < 1) kotlinx.coroutines.delay(20) }
        kotlinx.coroutines.delay(400)
        player.positionMs = 16000
        kotlinx.coroutines.withTimeout(10_000) { while (shown.size < 2) kotlinx.coroutines.delay(20) }
        assertEquals(listOf(Cue(5000, 7000, "HELLO"), Cue(15000, 17500, "WALK WITHOUT RHYTHM")), shown)
        assertEquals(listOf("Hello", "Walk without rhythm"), asked)
        player.selectSubtitle(null)
        kotlinx.coroutines.withTimeout(10_000) { job.join() }
        dir.deleteRecursively()
    }

    /**
     * Translated as it played, then left (the player closed): kept and on, so opened again its lines are on at once, not asked
     * again; another picked, it is off for next time, its lines still kept.
     */
    @Test fun keepsInside() = runBlocking<Unit> {
        val dir = kotlin.io.path.createTempDirectory("inside3").toFile()
        val asked = mutableListOf<String>()
        val p = object : Platform by DesktopPlatform(dir, dir, kotlinx.coroutines.GlobalScope) {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; asked += qs
                return Answer(200, qs.joinToString(",", "[", "]") { "\"${it.uppercase()}\"" }.encodeToByteArray())
            }
        }
        val lines = listOf(Cue(5000, 7000, "Hello"), Cue(15000, 17500, "Bye"))
        val first = Reads(lines).also { it.ahead = false; it.positionMs = 5500 }
        var shown = emptyList<Cue>()
        val job = launch { translateInside(p, first, "ep-7", "ms", "Bahasa Melayu") { shown = it } }
        kotlinx.coroutines.withTimeout(10_000) { while (shown.isEmpty()) kotlinx.coroutines.delay(20) }
        job.cancelAndJoin()
        assertEquals("ms", insideOn(p, "ep-7")?.to)
        assertEquals("English", insideOn(p, "ep-7")?.track)
        // Opened again: on at once, nothing asked.
        asked.clear(); shown = emptyList()
        val again = Reads(lines).also { it.ahead = false }
        val job2 = launch { translateInside(p, again, "ep-7", "ms", "Bahasa Melayu") { shown = it } }
        kotlinx.coroutines.withTimeout(10_000) { while (shown.isEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(listOf(Cue(5000, 7000, "HELLO")), shown)
        assertEquals(emptyList(), asked)
        again.selectSubtitle(null)
        kotlinx.coroutines.withTimeout(10_000) { job2.join() }
        assertNull(insideOn(p, "ep-7"))
        assertEquals(listOf(InsideLine(5000, 7000, "Hello", "HELLO")), insideLines(p, "ep-7", "English", "ms"))
        dir.deleteRecursively()
    }
}
