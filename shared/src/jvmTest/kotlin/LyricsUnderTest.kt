package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.*

/** Under a song's lines: how they sound in Latin letters and what they mean; and its words matched to its singing. */
class LyricsUnderTest {
    private val asked = java.util.Collections.synchronizedList(ArrayList<Pair<String, List<String>>>()); private var online = true
    /** What Google is taken to know: a text to what it answers; nothing for one it doesn't. */
    private val letters = HashMap<String, String>(); private val said = HashMap<String, String>()
    private val kept = HashMap<String, String>()
    private inner class P(real: Platform) : Platform by real {
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if (!online) throw Exception("no internet")
            val sl = url.substringAfter("&sl=").substringBefore('&'); val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }
            fun q(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()
            if ("dt=rm" in url) {
                val l = qs.single().split("\n|\n"); asked += "letters $sl" to l
                // One it doesn't know, and it says nothing at all.
                return Answer(200, (if (l.any { it !in letters }) "[null,null,\"$sl\"]" else "[[[null,null,null,${q(l.joinToString("\n|\n") { letters.getValue(it) })}]],null,\"$sl\"]").toByteArray())
            }
            asked += "meaning $sl" to qs
            return Answer(200, qs.joinToString(",", "[", "]") { q(said[it] ?: it) }.toByteArray())
        }
        override suspend fun read(name: String) = kept[name]
        override suspend fun write(name: String, text: String) { kept[name] = text }
        override fun dataPath(name: String) = "/d/$name"
        override fun fileThere(path: String) = path.removePrefix("/d/") in kept
        override suspend fun delete(path: String) { kept.remove(path.removePrefix("/d/")) }
    }
    private val platform by lazy { P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), CoroutineScope(Dispatchers.Unconfined))) }

    /** A song in three languages: each asked by itself, a chorus once, Punjabi spelled here, and nothing for what is in Latin letters already. */
    @Test fun lettersOfMixed() = runBlocking<Unit> {
        letters += mapOf("मेरा घर नदी के पास है" to "mera ghar nadi ke paas hai", "आज बारिश है" to "aaj barish hai", "비가 내려 tonight" to "biga naelyeo tonight")
        val song = listOf("मेरा घर नदी के पास है", "We walk home slowly", "ਰਾਤ ਲੰਮੀ ਹੈ ਯਾਰਾ", "", "आज बारिश है", "비가 내려 tonight", "मेरा घर नदी के पास है", "♪")
        assertEquals(listOf("Mera ghar nadi ke paas hai", "", "Raat lammi hai yaara", "", "Aaj barish hai", "Biga naeryeo tonight", "Mera ghar nadi ke paas hai", ""), LyricsUnder(platform).latin(song))
        assertEquals(listOf("letters hi" to listOf("मेरा घर नदी के पास है", "आज बारिश है"), "letters ko" to listOf("비가 내려 tonight")), asked.toList())
        // All in Latin letters, or in Thai, which Google spells so nobody can sing it: nothing asked.
        asked.clear(); assertEquals(listOf("", ""), LyricsUnder(platform).latin(listOf("We walk home", "ฝนตกอยู่ข้างนอก"))); assertTrue(asked.isEmpty())
    }
    /** One line it has nothing for leaves the others theirs, and is spelled here. */
    @Test fun oneUnknown() = runBlocking<Unit> {
        val song = (1..8).map { "गाना नंबर $it है" }; song.forEach { letters[it] = "gaana ${song.indexOf(it)}" }; letters.remove(song[5])
        val got = LyricsUnder(platform).latin(song)!!
        assertEquals("Gaana 0", got[0]); assertEquals("Gaana 7", got[7]); assertEquals("Gaana nambar 6 hai", got[5]); assertTrue(asked.size <= 8, "${asked.size}")
        // None known: a few questions, not one a line.
        asked.clear(); letters.clear(); LyricsUnder(platform).latin((1..60).map { "गाना नंबर $it है" }); assertTrue(asked.size <= 14, "${asked.size}")
    }
    /** Kept on this device and asked once; not in a private space, nor what came only in part; Clear cache takes it. */
    @Test fun keptHere() = runBlocking<Unit> {
        letters["आज बारिश है"] = "aaj barish hai"; val song = listOf("आज बारिश है")
        online = false; assertNull(LyricsUnder(platform) { true }.latin(song)); assertTrue(kept.isEmpty()); online = true
        val a = LyricsUnder(platform) { true }; a.latin(song); a.latin(song); assertEquals(1, asked.size)
        online = false; val b = LyricsUnder(platform) { true }; assertEquals("Aaj barish hai", b.latin(song)!!.single()); b.clear(); assertTrue(kept.values.none { "barish" in it })
        online = true; LyricsUnder(platform) { false }.latin(song); assertTrue(kept.values.none { "barish" in it })
    }
    /** What lines mean: those in the language already have nothing, but for one of another language in Latin letters between them. */
    @Test fun meanings() = runBlocking<Unit> {
        val english = listOf("the harbour holds its breath", "and I am walking home again", "you and me in the rain", "all of my love for you")
        said += mapOf("आज बारिश है" to "It is raining today", "mera ghar nadi kinare" to "my house by the river")
        val song = english + listOf("आज बारिश है", "mera ghar nadi kinare", "आज बारिश है")
        assertEquals(List(4) { "" } + listOf("It is raining today", "my house by the river", "It is raining today"), LyricsUnder(platform).meaning(song, "en"))
        assertEquals(listOf("meaning auto" to listOf("mera ghar nadi kinare"), "meaning hi" to listOf("आज बारिश है")), asked.sortedBy { it.first })
        asked.clear(); assertEquals(List(4) { "" }, LyricsUnder(platform).meaning(english, "en")); assertTrue(asked.isEmpty())
        online = false; assertNull(LyricsUnder(platform).meaning(song, "en"))
    }
    /** Punjabi and Hindi as people write them in Latin letters. */
    @Test fun spelledHere() {
        for ((line, want) in listOf("ਅੱਜ ਮੌਸਮ ਚੰਗਾ ਹੈ" to "Ajj mausam changa hai", "ਮੈਂ ਘਰ ਜਾਂਦਾ ਹਾਂ" to "Main ghar jaanda haan", "ਚੰਨ ਨਾਲ ਤੁਰਦਾ ਹੈ" to "Chann naal turda hai", "ਅੱਖਾਂ ਵਿੱਚ ਪਾਣੀ" to "Akkhaan vich paani",
            "ਤੇਰੇ ਬਿਨਾਂ ਦਿਲ ਨਹੀਂ ਲੱਗਦਾ" to "Tere binaan dil nahin lagda", "ਪਿੰਡ ਦੀਆਂ ਗਲੀਆਂ" to "Pind diyaan galiyaan", "ਕਹਿ ਦੇ ਸ਼ਹਿਰ ਨੂੰ" to "Keh de shehr nun", "ਰਾਤ baby 2 ਵਜੇ" to "Raat baby 2 vaje",
            "आज मौसम अच्छा है" to "Aaj mausam achha hai", "धड़कन" to "Dhadkan", "मित्र" to "Mitra", "ज़िंदगी" to "Zindagi"))
            assertEquals(want, indicLetters(line), line)
    }
    @Test fun tidied() {
        assertEquals("Oneureun sarang feeling", tidyLetters("오늘은 사랑 feeling", "oneul-eun  salang feeling", "ko")); assertEquals("Kyō wa baby yoru", tidyLetters("今日は baby 夜", "Kyō Wa Baby Yoru", "ja"))
        assertEquals("Watashi wa DJ desu, ne", tidyLetters("私は DJ です、ね", "Watashi Wa DJ Desu , Ne", "ja")); assertEquals(listOf("a", "b"), parseLetters("""[[[null,null,null,"a\n|\n"],[null,null,null,"b"]],null,"hi"]""")); assertEquals(listOf(""), parseLetters("""[null,null,"hi"]"""))
    }

    /** A song of 3 minutes: an even hum all through, and a voice over it from each of [at] on. */
    private fun sung(at: List<Pair<Long, Long>>, ms: Int = 180_000): Heard {
        val h = Heard(); val e = Ear(h); val rate = 16_000; val r = java.util.Random(3); var n = 0
        while (n < ms * 16) { val pcm = ShortArray(rate / 10) { k -> val t = (n + k) / rate.toDouble(); val now = (t * 1000).toLong()
            val voice = at.any { (a, b) -> now in a until b }
            ((sin(2 * PI * 440 * t) * .05 + r.nextGaussian() * .01 + if (voice) sin(2 * PI * 900 * t) * .3 * (1 + sin(2 * PI * 5 * t)) / 2 else 0.0) * 20_000).toInt().toShort() }
            e.hear16(pcm, pcm.size, 1, rate, n * 1_000_000L / rate); n += pcm.size }
        return h
    }
    /** The lines go where the singing is, all together; another song's, or words that come as evenly as a clock, are left. */
    @Test fun matched() {
        val r = java.util.Random(11); var t = 9_000L; val at = ArrayList<Pair<Long, Long>>(); while (t < 165_000) { val long = 1_200L + r.nextInt(2_300); at += t to t + long; t += long + 500 + r.nextInt(5_000) }
        val heard = sung(at)
        for (off in listOf(0L, 1_500, -2_500, 6_000)) { val got = SungTimer.time(heard, Lyrics(at.map { (a, _) -> a - off to "la la" })); assertNotNull(got, "$off"); assertTrue(kotlin.math.abs(got - off) <= 400, "$off: $got") }
        val other = ArrayList<Pair<Long?, String>>(); val q = java.util.Random(99); t = 4_000; while (t < 170_000) { other += t to "la"; t += 1_500 + q.nextInt(6_000) }
        assertNull(SungTimer.time(heard, Lyrics(other)))
        assertNull(SungTimer.time(heard, Lyrics(at.take(8).map { it.first to "la" })), "Too few lines"); assertNull(SungTimer.time(sung(emptyList()), Lyrics(at.map { it.first to "la" })), "No singing")
    }
    /** The lines end before the next, a blank one says where the one before it ends. */
    @Test fun ends() = assertEquals(listOf(Said(1_000, 4_700), Said(9_000, 9_600), Said(9_500, 13_500)), SungTimer.saidOf(Lyrics(listOf(1_000L to "a", 5_000L to "", 9_000L to "b", 9_500L to "c"))))

    /** A whole song heard quietly through mpv while nothing plays, its file gone after. MPV_SOUND as [MusicSoundTest]'s. */
    @Test fun heardThroughMpv() { System.setProperty("streamlah.native", System.getenv("MPV_SOUND") ?: return); runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("sl-hear").toFile()
        try {
            val wav = File(dir, "a song.wav"); val rate = 44_100; val n = rate * 100; val b = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
            for (i in 0 until n) b.putShort(if (i / rate in 40..59) (sin(2 * PI * 900 * i / rate) * 16_000).toInt().toShort() else 0); wav.writeBytes(b.array())
            val cache = File(dir, "c"); val m = MpvAudio({ JvmMpv.make() }, "test", null, host = JvmHost(okhttp3.OkHttpClient(), cache)); assertTrue(m.hears)
            for (url in listOf(wav.path, "file://" + wav.path)) { val h = Heard(); val from = System.currentTimeMillis(); assertTrue(m.hear(MusicStream(url), Ear(h)), url); println("100 s heard in ${System.currentTimeMillis() - from} ms")
                assertTrue(h.heardTo in 99_000..101_000, "${h.heardTo}"); assertTrue(h.level(5_000) > h.level(2_000) + 20, "${h.level(5_000)} ${h.level(2_000)}"); assertTrue(h.level(7_000) < h.level(5_000) - 20) }
            assertTrue(cache.listFiles().isNullOrEmpty())
            val h = Heard(); assertFalse(m.hear(MusicStream(File(dir, "none.mp3").path), Ear(h)))
        } finally { dir.deleteRecursively() }
    } }

    /** Google itself: LIVE=1 prints a made-up song of several scripts as it would be shown. */
    @Test fun live() { if (System.getenv("LIVE") == null) return; runBlocking {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), this)
        val song = listOf("नदी किनारे एक दिया", "हवा धीरे गाती है", "ਰਾਤ ਲੰਮੀ ਹੈ ਯਾਰਾ", "We walk home slowly", "夜の駅で 君を待つ", "비가 내리는 거리를 걸어", "雨停了 我们回家", "القمر فوق البيت", "мы идём домой", "மழை பெய்கிறது", "ಮಳೆ ಬರುತ್ತಿದೆ", "ฝนตกอยู่")
        val u = LyricsUnder(real); val a = u.latin(song)!!; val b = u.meaning(song, "en")!!; song.forEachIndexed { i, l -> println("LIVE $l | ${a[i]} | ${b[i]}") }
    } }
    /** Real songs: SONGS=<file of address, tab, an .lrc's path, tab, name a line> says what each is matched to, as it is and with its lines moved. With MPV_SOUND. */
    @Test fun realSongs() { val list = System.getenv("SONGS") ?: return; System.setProperty("streamlah.native", System.getenv("MPV_SOUND")); runBlocking(Dispatchers.Default) {
        val cache = java.nio.file.Files.createTempDirectory("sl-real").toFile(); val m = MpvAudio({ JvmMpv.make() }, "StreamLah/$APP_VERSION", null, host = JvmHost(okhttp3.OkHttpClient(), cache))
        val two = kotlinx.coroutines.sync.Semaphore(3)
        File(list).readLines().filter { it.isNotBlank() }.map { l -> async { val (url, lrc, name) = l.split('\t'); two.acquire(); try {
            val h = Heard(); val ok = withTimeoutOrNull(60_000) { m.hear(MusicStream(url), Ear(h)) }; val w = parseLyrics(File(lrc).readText())!!
            fun raw(x: Lyrics) = Timer.time(h, SungTimer.saidOf(x), 0, h.heardTo, most = SungTimer.MOST, least = 0.0, speeds = listOf(1.0), nearMs = h.heardTo / 2)
            fun moved(by: Long) = Lyrics(w.lines.map { (at, t) -> (at!! - by) to t })
            println("SONG $name\t$ok\t${h.heardTo / 1000}\t${w.lines.size}\t" + listOf(0L, 3_000, -5_000).joinToString("\t") { by -> raw(moved(by)).let { t -> "${t?.delayMs?.minus(by)}:${"%.1f".format(t?.sure ?: 0.0)}:${SungTimer.time(h, moved(by)) != null}" } })
        } finally { two.release() } } }.awaitAll(); cache.deleteRecursively()
    } }
}
