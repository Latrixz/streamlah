package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

class DownloadsTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val gates = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val begun = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var fail: Throwable? = null
    @Volatile private var metered2 = false
    @Volatile private var shared = false
    /** Places that are offered besides [dir]. */
    @Volatile private var more: List<KeepPlace> = emptyList()
    /** The clock, where a test sets it; and what the saver tells as it goes, one step a gap of [clock] apart. */
    @Volatile private var clock = 0L
    @Volatile private var steps: List<Pair<Long, Long>> = emptyList()
    @Volatile private var links = """[{"name":"A","url":"http://a/v.mp4","quality":1080,"type":"VIDEO"},{"name":"B","url":"http://b/v.m3u8","quality":720,"type":"M3U8"}]"""
    @Volatile private var subtitles = "[]"
    private val names = java.util.Collections.synchronizedList(ArrayList<String>())
    private val dir = File.createTempFile("down", "").let { it.delete(); it.mkdirs(); it }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override val metered get() = metered2
            override fun now() = if (clock > 0) clock else real.now()
            override fun places() = listOf(KeepPlace(dir.path, "Here", shared)) + more
            override fun homePlace() = places().firstOrNull()
            override suspend fun engine(request: String) = when {
                "loadLinks" in request -> """{"id":1,"result":{"links":$links,"subtitles":$subtitles}}"""
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
                else -> """{"id":1,"result":{}}"""
            }
            // No translator here: one asked for turns it away.
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = if ("translate" in url) Answer(429, ByteArray(0)) else real.send(url, headers, body, method)
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean { File(path).writeText("1\n00:00:01,000 --> 00:00:02,000\n${text.url}\n"); return true }
            override suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
                begun += "${stream.name} ${dir.takeLast(4)}"; names += name; fail?.let { throw it }
                if (steps.isEmpty()) told(5, 10, .5f) else for ((ms, b) in steps) { clock = ms; told(b, 1_000_000_000, b / 1e9f); delay(30) }; gates.getOrPut(dir) { CompletableDeferred() }.await()
                // A Matroska one is the small video with subtitles inside it.
                if (stream.url.endsWith(".mkv")) return File(dir).also { it.mkdirs() }.resolve("video.mkv").also { it.writeBytes(javaClass.getResourceAsStream(if (stream.url.endsWith("lines.mkv")) "/lines.mkv" else "/subs.mkv")!!.readBytes()) }.path
                val f = File(dir).also { it.mkdirs() }.resolve(if (dir.endsWith("/audio")) "$name.m4a" else "video.mp4"); f.writeText(stream.url); return f.path
            }
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    private suspend fun until(why: String, ms: Long = 5000, f: () -> Boolean) { withTimeoutOrNull(ms) { while (!f()) delay(10) } ?: fail(why) }
    private val t = Title("A show", "t", "P/S")
    private fun e(n: Int) = Episode("Ep", 1, n, "d$n", null, null, null)
    private suspend fun ready(): Store { val s = store(); s.start().join(); if (s.saved.installed.isEmpty()) s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); return s }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun queue() = on {
        val s = ready(); val src = s.sources[0].id; val mine = t.copy(source = src); val d = s.downloads
        d.add(mine, listOf(e(1), e(2), e(3)), false, null, 720)
        until("two at once") { begun.size == 2 }; assertEquals(Saved2.Waiting, d.all[2].state); assertTrue(begun.all { it.startsWith("B") }, "$begun")
        // Asked for twice, it is there once.
        d.add(mine, listOf(e(1)), false, null, 720); assertEquals(3, d.all.size)
        d.pause(d.all[0].id); until("the third takes its place") { d.all[2].state == Saved2.Running }
        gates.getValue(d.all[1].dir).complete(Unit); until("done") { d.all[1].state == Saved2.Done }
        assertEquals("Downloaded", d.local(mine, "d2")!!.links[0].name); assertNull(d.local(mine, "d1")); assertTrue(s.streams(mine, "d2").links[0].url.startsWith("file://"))
        // As it is after a restart: the paused one stays so, the running one waits its turn.
        d.pauseAll(); delay(200)
        val again = ready().downloads; assertEquals(listOf(Saved2.Paused, Saved2.Done, Saved2.Paused), again.all.map { it.state })
        val file = d.all[1].path!!; d.remove(listOf(d.all[1].id)); until("gone") { !File(file).exists() }; assertEquals(2, d.all.size)
        // A paused one asked for again (the Browser's Download chosen again): begun again at the size chosen now, once.
        val paused = d.all.first { it.state == Saved2.Paused }
        d.add(mine, listOf(Episode(paused.name, paused.season, paused.number, paused.data, null, null, null)), false, null, 480)
        assertEquals(2, d.all.size); assertEquals(480, d.all.first { it.data == paused.data }.size); assertNotEquals("Already there", s.notice)
    }
    /** One whose coming in a page in front says itself (the Browser's card) isn't said at the foot of the screen too; another is, as before. */
    @Test fun doneSaidOnce() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.shownElsewhere = setOf("d1")
        d.add(mine, listOf(e(1), e(2)), false, null, 720)
        until("both begun") { begun.size == 2 }
        gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }; delay(100)
        assertNull(s.notice?.takeIf { "is downloaded" in it }, "said by the page's card alone")
        gates.getValue(d.all[1].dir).complete(Unit); until("done too") { d.all[1].state == Saved2.Done }
        until("said") { s.notice == tr("{1} is downloaded", "A show  S1:E2") || s.notice?.contains("is downloaded") == true }
    }
    /** A YouTube video's sound alone, kept as a song (the Browser's Download, as Music): its source is found by its id, never listed in Music, keeps the AAC file, and is shown in the YouTube folder. */
    @Test fun youTubeSound() = on {
        val s = ready()
        assertTrue(s.music.sources.of(YouTubeSound.SOURCE) is YouTubeSound)
        assertTrue(s.music.sources.all().none { it.id == YouTubeSound.SOURCE })
        val v = "https://rr1---sn-x.googlevideo.com/videoplayback?expire=1"
        assertEquals("$v&itag=140&mime=audio%2Fmp4", YouTubeSound.soundOf(listOf("$v&itag=251&mime=audio%2Fwebm", "$v&itag=1400", "$v&itag=140&mime=audio%2Fmp4")))
        assertEquals("$v&itag=139&mime=audio%2Fmp4", YouTubeSound.soundOf(listOf("$v&itag=251&mime=audio%2Fwebm", "$v&itag=139&mime=audio%2Fmp4")))
        assertNull(YouTubeSound.soundOf(emptyList()))
        // Among Downloads, in Music's one YouTube folder whatever its channel; another source's song in its album's.
        assertEquals(YOUTUBE_FOLDER, musicFolder(Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, artist = "Luis Fonsi")).url)
        assertEquals("YouTube", musicFolder(Song("x", "Other", YouTubeSound.SOURCE, artist = "Someone")).name)
        assertEquals("music:a1", musicFolder(Song("t1", "Track", "audius", album = "Album", albumId = "a1")).url)
        assertEquals(MUSIC, musicFolder(Song("x", "Other", YouTubeSound.SOURCE)).type)
        // Its song and artist, as its video's name says them (the owner's), else its channel's.
        assertEquals("心里永远有个你" to "Dong Zhenni", YouTubeSound.named("Dong Zhenni - 心里永远有个你 | R&B x Soul Pop | 无论岁月如何变迁我的心里，永远有个你。", "Dong Zhenni and Yi Fan"))
        assertEquals("愛遍體鱗傷" to "藍沐 Blue Mu", YouTubeSound.named("愛遍體鱗傷｜Love Left Me Bruised 💔｜藍沐 Blue Mu｜一聽就愛上的中文歌曲", "藍沐 Blue Mu"))
        assertEquals("其實我沒有比較勇敢" to "林知夏 Livia Lin", YouTubeSound.named("「你過得不差，我也挺好，這才是最殘忍的。」聽完這首歌，你敢不敢去搜他的名字？《其實我沒有比較勇敢》林知夏 Livia Lin", "林知夏 Livia Lin"))
        assertEquals("後來你娶的人" to "洋瀾一", YouTubeSound.named("洋瀾一 - 後來你娶的人 | 🎵動態歌詞🎵", "EWwayMusicVEVO"))
        assertEquals("Despacito ft. Daddy Yankee" to "Luis Fonsi", YouTubeSound.named("Luis Fonsi - Despacito ft. Daddy Yankee (Official Video)", "LuisFonsiVEVO"))
        assertEquals("Shape of You" to "Ed Sheeran", YouTubeSound.named("Shape of You", "Ed Sheeran - Topic"))
        // Named so already: the same again.
        assertEquals("心里永远有个你" to "Dong Zhenni", YouTubeSound.named("心里永远有个你", "Dong Zhenni"))
    }
    /** A sound kept from YouTube was only its download: deleted, it leaves Played lately; another source's song stays (it still plays from there). */
    @Test fun youTubeSoundDeletedLeavesPlayedLately() = on {
        val s = ready()
        val yt = Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, artist = "Luis Fonsi", keepable = true); val other = Song("t1", "Track", "audius", keepable = true)
        s.downloads.addSongs(listOf(yt, other))
        s.changeMusic { it.copy(recent = listOf(yt, other)) }
        s.downloads.remove(s.downloads.all.map { it.id })
        assertEquals(listOf("t1"), s.saved.music.recent.map { it.id })
    }
    /** A picture without its sound (Bilibili's: the sound in a file of its own) is kept with it, and plays with it. */
    @Test fun soundOfItsOwn() = on {
        links = """[{"name":"A","url":"http://a/v.m4s","quality":720,"type":"VIDEO","audio":[{"url":"http://a/hi.m4s"},{"url":"http://a/lo.m4s"}]}]"""
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0)
        until("the picture begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit)
        until("its sound begun") { begun.size == 2 }; gates.getValue(d.all[0].dir + "/audio").complete(Unit)
        until("done") { d.all[0].state == Saved2.Done }
        val sound = File(d.all[0].dir, "audio/A show S01E01 Ep audio.m4a")
        assertEquals(listOf(sound.path), d.all[0].audio); assertEquals("http://a/hi.m4s", sound.readText())
        val here = d.local(mine, "d1")!!.links.single()
        assertTrue(here.url.endsWith("video.mp4")); assertEquals(listOf("file://${sound.path}"), here.audio.map { it.url })
        // Its sound gone, it doesn't play mute from here.
        sound.delete(); assertNull(d.local(mine, "d1"))
    }
    @Test fun others() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        fail = SaveError("copy protected"); d.add(mine, listOf(e(1)), false, null, 0); until("failed") { d.all[0].state == Saved2.Failed }
        assertEquals(listOf("A", "B"), begun.map { it.take(1) }); assertEquals("copy protected", d.all[0].why)
        fail = null; begun.clear(); metered2 = true; d.resume(d.all[0].id); delay(150); assertTrue(begun.isEmpty()); assertEquals("Waiting for Wi-Fi", d.all[0].why)
    }
    /** Kept by a version before as a list of pieces: made one file as the app starts, its stream's subtitles found beside it, those it had kept. */
    @Test fun joinsOld() = on {
        val kept = File(dir, "old").apply { mkdirs() }
        File(kept, "index.m3u8").writeText("#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",LANGUAGE=\"en\",URI=\"r0.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,SUBTITLES=\"s\"\nv.m3u8\n")
        File(kept, "v.m3u8").writeText("#EXTM3U\n#EXTINF:4,\nvs0\n#EXT-X-ENDLIST\n"); File(kept, "vs0").writeBytes(ByteArray(188) { if (it == 0) 0x47 else 1 })
        File(kept, "r0.m3u8").writeText("#EXTM3U\n#EXTINF:4,\nr0s0\n#EXT-X-ENDLIST\n"); File(kept, "r0s0").writeText("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n")
        val own = File(kept, "A show S01E01 Ep.0.fr.srt").apply { writeText("1") }
        val old = Download("x", t, "Ep", 1, 1, "d1", null, null, state = Saved2.Done, dir = kept.path, path = File(kept, "index.m3u8").path, texts = listOf(SavedText("fr", own.path, "srt")))
        files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(old))
        val d = ready().downloads
        until("made one file") { d.all[0].path?.endsWith(".ts") == true }
        assertEquals("A show S01E01 Ep.ts", File(d.all[0].path!!).name); assertTrue(File(d.all[0].path!!).isFile)
        assertEquals(listOf("en" to "A show S01E01 Ep.en.vtt", "fr" to own.name), d.all[0].texts.map { it.lang to File(it.path).name })
        assertEquals(listOf("A show S01E01 Ep.0.fr.srt", "A show S01E01 Ep.en.vtt", "A show S01E01 Ep.ts"), kept.list()!!.sorted())
    }
    /** A phone wiped and its apps' data put back (a user's, on Discord): the list said 5 titles, 44.6 GB, and none of their files were there. Those whose files are gone go from it; not those on a drive taken out, nor those not done. */
    @Test fun filesGone() = on {
        val here = File(dir, "here").apply { mkdirs() }; val video = File(here, "v.mp4").apply { writeText("x") }
        val pages = File(dir, "chapter").apply { mkdirs() }; val page = File(pages, "1.jpg").apply { writeText("x") }
        val unplugged = File(dir, "drive-not-there/StreamLah"); more = listOf(KeepPlace(unplugged.path, "Drive"))
        fun done(id: String, at: File, path: String? = File(at, "v.mp4").path, pages: List<String> = emptyList(), state: Saved2 = Saved2.Done) =
            Download(id, t, "Ep", 1, id.length, "d$id", state = state, dir = at.path, path = path, pages = pages)
        val list = listOf(
            done("kept", here), done("gone", File(dir, "wiped")), done("drive", File(unplugged, "A show")),
            done("pages", pages, null, listOf(page.path)), done("pagesGone", File(dir, "ch2"), null, listOf(File(dir, "ch2/1.jpg").path)),
            done("paused", File(dir, "half"), null, state = Saved2.Paused), done("elsewhere", File("/nowhere/at/all")))
        files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), list)
        val d = ready().downloads; d.pauseAll()
        assertEquals(listOf("kept", "drive", "pages", "paused", "elsewhere"), d.all.map { it.id })
        assertTrue(video.isFile); until("kept so") { "\"gone\"" !in files["downloads.json"].orEmpty() }
        // The drive back, its file not there: gone too.
        File(unplugged.parentFile.path).mkdirs()
        assertEquals(setOf("drive"), d.lost(d.all))
    }
    // In a place others see, as people would name them; a film of the same name not over the show's.
    @Test fun folders() = on {
        shared = true
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1), e(2)), false, null, 720)
        assertEquals(listOf("$dir/A show/S01E01 Ep", "$dir/A show/S01E02 Ep"), d.all.map { it.dir })
        d.add(Title("A show", "f", mine.source), listOf(Episode("A show", null, null, "f", null, null, null)), true, null, 720)
        assertEquals("$dir/A show (2)", d.all[2].dir)
        // Inside a private space: a folder of its own, marked, never the one outside (whose list it can't see to tell them apart).
        d.enter("sp1", emptyList()); d.add(mine, listOf(e(1)), false, null, 720)
        val inside = d.all.single().dir; assertTrue(Regex(Regex.escape("$dir/A show [") + "[0-9a-f]{4}" + Regex.escape("]/S01E01 Ep")).matches(inside), inside)
        // Its title's folder is left out by gallery apps.
        until("marked for galleries") { File(inside).parentFile.resolve(".nomedia").exists() }
        d.leave(); assertEquals(3, d.all.size)
        until("begun") { names.size >= 2 }; assertTrue("A show S01E01 Ep" in names, "$names")
        // The title's folder goes with its last episode, and not before.
        d.remove(listOf(d.all[0].id)); until("one gone") { !File("$dir/A show/S01E01 Ep").exists() }; assertTrue(File("$dir/A show").isDirectory)
        d.remove(listOf(d.all[0].id)); until("the title's folder gone") { !File("$dir/A show").exists() }
    }

    /** Where others see them, a show's episodes end in one folder of its own, named so they come in order; each its own files when taken away. */
    @Test fun showInOneFolder() = on {
        shared = true; subtitles = """[{"lang":"English","url":"http://a/en.srt"}]"""
        links = """[{"name":"A","url":"http://a/v.mp4","quality":720,"type":"VIDEO","audio":[{"url":"http://a/hi.m4s"}]}]"""
        val s = ready(); s.setPrefs { it.copy(matchNames = false) }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(Episode("Episode 9", 1, 9, "d9", null, null, null), e(10)), false, null, 0, langs = listOf("English"), translate = false)
        for (x in d.all) { until("begun") { gates.containsKey(x.dir) }; gates.getValue(x.dir).complete(Unit); until("its sound") { gates.containsKey(x.dir + "/audio") }; gates.getValue(x.dir + "/audio").complete(Unit) }
        until("done") { d.all.all { it.state == Saved2.Done } }
        val show = File(dir, "A show")
        // "Episode 9" says nothing more than E09.
        assertEquals(listOf("A show S01E09 audio.m4a", "A show S01E09.0.English.srt", "A show S01E09.mp4", "A show S01E10 Ep audio.m4a", "A show S01E10 Ep.0.English.srt", "A show S01E10 Ep.mp4"), show.list()!!.sorted())
        assertTrue(d.all.all { it.loose && !File(it.dir).exists() })
        val nine = d.all[0]
        assertEquals("$show/A show S01E09.mp4", nine.path); assertEquals(listOf("$show/A show S01E09 audio.m4a"), nine.audio); assertEquals(listOf("$show/A show S01E09.0.English.srt"), nine.texts.map { it.path })
        assertTrue(d.local(mine, "d9")!!.links[0].url.endsWith("/A show/A show S01E09.mp4"))
        // A subtitle found later goes beside it.
        assertTrue(d.addText(nine, Subtitle("Arabic", "http://a/ar.srt"), "S")); assertEquals("$show/A show S01E09.0.Arabic.srt", d.all[0].texts.last().path)
        // Taken away: its files alone, the folder with the last.
        d.remove(listOf(nine.id)); until("its files gone") { show.list()!!.none { "S01E09" in it } }; assertEquals(3, show.list()!!.size)
        d.remove(listOf(d.all[0].id)); until("the folder gone") { !show.exists() }
    }
    /** One downloaded in a folder of its own before: moved into its show's when the app opens. */
    @Test fun keptBeforeMovedUp() = on {
        shared = true
        val ep = File(dir, "A show/S01E02 Ep").also { it.mkdirs() }; ep.resolve("source name.mkv").writeText("v"); ep.resolve("source name.0.English.srt").writeText("s")
        val old = Download("x", t, "Ep", 1, 2, "d2", dir = ep.path, state = Saved2.Done, path = "$ep/source name.mkv", texts = listOf(SavedText("English", "$ep/source name.0.English.srt", "srt")))
        files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(old))
        val d = ready().downloads
        until("moved") { d.all.single().loose }
        assertEquals(listOf("A show S01E02 Ep.0.English.srt", "A show S01E02 Ep.mkv"), File(dir, "A show").list()!!.sorted())
        assertEquals("$dir/A show/A show S01E02 Ep.mkv", d.all.single().path)
    }

    /** How fast one comes, and how long it has to go, from what the saver tells: smoothed, and only while it runs. */
    @Test fun pace() = on {
        val s = ready(); val src = s.sources[0].id; val d = s.downloads
        clock = 1_000; steps = listOf(1_000L to 0L, 2_000L to 10_000_000L, 3_000L to 20_000_000L, 4_000L to 30_000_000L)
        d.add(t.copy(source = src), listOf(e(1)), false, null, 720)
        until("told") { d.all.firstOrNull()?.bytes == 30_000_000L }; delay(100)
        val one = d.all[0]
        assertEquals(10_000_000L, d.rate(one)); assertEquals(97_000L, d.left(one))
        assertEquals("10 MB/s  ·  2 min left", paceText(d, one))
        d.pause(one.id); until("paused") { d.all[0].state == Saved2.Paused }
        assertEquals(0L, d.rate(d.all[0])); assertEquals(-1L, d.left(d.all[0])); assertNull(paceText(d, d.all[0]))
        assertEquals("1 h 5 min left", leftText(3_900_000)); assertEquals("1 min left", leftText(1_000)); assertNull(leftText(-1))
        assertEquals("8.4 MB/s", paceOf(8_420_000)); assertEquals("640 KB/s", paceOf(640_000))
    }

    /** An episode that was downloaded, watched to its end: the next ones download too where the person wants it so, at the size it was asked at; not those already there. */
    @Test fun keptAhead() = on {
        val s = ready(); val src = s.sources[0].id; val mine = t.copy(source = src); val d = s.downloads
        d.add(mine, listOf(e(1), e(3)), false, null, 720); until("asked") { d.all.size == 2 }
        d.watched(mine, "d1", listOf(e(2), e(3), e(4)))
        assertEquals(2, d.all.size, "none, where it isn't wanted")
        s.setPrefs { it.copy(downloadsAhead = 2) }
        d.watched(mine, "d1", listOf(e(2), e(3), e(4)))
        assertEquals(listOf("d1", "d3", "d2"), d.all.map { it.data }); assertEquals(720, d.all.last().size)
        // One that wasn't downloaded brings none.
        d.watched(mine, "d9", listOf(e(10))); assertNull(d.of(mine, "d10"))
    }

    /** One that stopped, tried again with another stream than those that stopped it; and one held for Wi-Fi let go over mobile data for now. */
    @Test fun anotherStreamAndMobile() = on {
        val s = ready(); val src = s.sources[0].id; val mine = t.copy(source = src); val d = s.downloads
        fail = SaveError("no"); d.add(mine, listOf(e(1)), false, null, 720)
        until("stopped") { d.all[0].state == Saved2.Failed }
        val stoppedBy = d.all[0].from!!; begun.clear(); fail = null
        d.another(d.all[0].id)
        until("again") { begun.isNotEmpty() }
        assertTrue(begun.none { it.startsWith(stoppedBy) }, "$begun"); assertEquals(listOf(stoppedBy), d.all[0].skip)
        // Held for Wi-Fi, then let go.
        metered2 = true; begun.clear(); d.add(mine, listOf(e(2)), false, null, 720)
        until("held") { d.of(mine, "d2")?.why == "Waiting for Wi-Fi" }; assertTrue(begun.isEmpty())
        d.useMobile(); until("let go") { begun.isNotEmpty() }; assertTrue(d.overMobile)
    }

    /** One subtitle in each language chosen, from the source; one more kept later, one taken away; none chosen, none kept. */
    @Test fun subtitlesChosen() = on {
        subtitles = """[{"lang":"English","url":"http://a/en.srt"},{"lang":"eng","url":"http://a/en2.srt"},{"lang":"Indonesia","url":"http://a/id.vtt"},{"lang":"Arabic","url":"http://a/ar.srt"},{"lang":"Khmer","url":"http://a/km.srt"}]"""
        val s = ready(); s.setPrefs { it.copy(matchNames = false) }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0, langs = listOf("English", "Indonesian", "Malay"), translate = false)
        until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        var x = d.all[0]
        assertEquals(listOf("English", "Indonesian"), x.texts.map { it.lang }); assertEquals(listOf("http://a/en.srt", "http://a/id.vtt"), x.texts.map { it.url })
        assertEquals(listOf("S", "S"), x.texts.map { it.from }); assertTrue(x.texts.all { File(it.path).exists() }); assertTrue(x.texts[1].path.endsWith(".Indonesian.vtt"), x.texts[1].path)
        assertEquals("English", d.translatedFrom(x)?.lang)
        assertTrue(d.addText(x, Subtitle("Arabic", "http://a/ar.srt"), "S")); x = d.all[0]
        assertEquals(listOf("English", "Indonesian", "Arabic"), x.texts.map { it.lang })
        val en = x.texts[0]; d.dropText(x, en); x = d.all[0]
        assertFalse(File(en.path).exists()); assertEquals(listOf("Indonesian", "Arabic"), x.texts.map { it.lang })
        assertEquals(2, d.local(mine, "d1")!!.subtitles.size)
        // None chosen: none kept.
        d.add(mine, listOf(e(2)), false, null, 0, langs = emptyList())
        until("begun again") { begun.size == 2 }; gates.getValue(d.all[1].dir).complete(Unit); until("done again") { d.all[1].state == Saved2.Done }
        assertEquals(emptyList(), d.all[1].texts)
    }

    /** Subtitles inside the video file (English, Chinese, Malay) come with it: none of those is kept apart again; one that isn't inside is. */
    @Test fun subtitlesInside() = on {
        links = """[{"name":"A","url":"http://a/v.mkv","quality":1080,"type":"VIDEO"}]"""
        subtitles = """[{"lang":"English","url":"http://a/en.srt"},{"lang":"Arabic","url":"http://a/ar.srt"}]"""
        val s = ready(); s.setPrefs { it.copy(matchNames = false) }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0, langs = listOf("English", "Malay", "Arabic"), translate = false)
        until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        assertEquals(listOf("English", "Chinese", "Malay"), d.all[0].inside); assertEquals(listOf("Arabic"), d.all[0].texts.map { it.lang })
    }

    /**
     * Tamil chosen, which the source hasn't, to be translated: its English is kept too, to translate from (the one chosen for it where
     * it has that); not found online nor translated (no translator here), Tamil is said to be missing.
     */
    @Test fun keptToTranslateFrom() = on {
        subtitles = """[{"lang":"English","url":"http://a/en.srt"},{"lang":"Arabic","url":"http://a/ar.srt"},{"lang":"Malay","url":"http://a/ms.srt"}]"""
        val s = ready(); s.setPrefs { it.copy(matchNames = false, translator = "ai") }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0, langs = listOf("Tamil"), translate = true, translateFrom = null)
        until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        assertEquals(listOf("English"), d.all[0].texts.map { it.lang })
        until("missing", 30_000) { d.all[0].missing == listOf("Tamil") }
        assertEquals("English", d.translatedFrom(d.all[0])?.lang)
        // Malay chosen to translate from: that is kept instead.
        d.add(mine, listOf(e(2)), false, null, 0, langs = listOf("Tamil"), translate = true, translateFrom = "Malay")
        until("begun again") { begun.size == 2 }; gates.getValue(d.all[1].dir).complete(Unit); until("done again") { d.all[1].state == Saved2.Done }
        assertEquals(listOf("Malay"), d.all[1].texts.map { it.lang })
        // Not translating: nothing more kept.
        d.add(mine, listOf(e(3)), false, null, 0, langs = listOf("Tamil"), translate = false)
        until("begun a third") { begun.size == 3 }; gates.getValue(d.all[2].dir).complete(Unit); until("done a third") { d.all[2].state == Saved2.Done }
        assertEquals(emptyList(), d.all[2].texts)
        assertEquals("English", translateBase(listOf("Malay", "English"), null)); assertEquals("Malay", translateBase(listOf("Malay", "English"), "Malay")); assertEquals("Arabic", translateBase(listOf("Malay", "Arabic"), "Thai")); assertNull(translateBase(emptyList(), null))
    }

    /** English inside the video file and nothing apart: Tamil to be translated, its English is copied out of the file to translate from. */
    @Test fun copiedOutToTranslate() = on {
        links = """[{"name":"A","url":"http://a/lines.mkv","quality":1080,"type":"VIDEO"}]"""
        subtitles = "[]"
        val s = ready(); s.setPrefs { it.copy(matchNames = false, translator = "ai") }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0, langs = listOf("Tamil"), translate = true)
        until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        assertEquals(listOf("English", "Korean"), d.all[0].inside)
        until("copied out") { d.all[0].texts.any { it.inside } }
        val en = d.all[0].texts.single(); assertEquals("English", en.lang); assertEquals("srt", en.kind)
        assertTrue(File(en.path).readText().startsWith("1\n00:00:00,500 --> 00:00:01,500\nHello there"), File(en.path).readText())
        until("missing", 30_000) { d.all[0].missing == listOf("Tamil") }
    }

    @Test fun languagesSaid() {
        val said = mapOf("eng" to "English", "English 2" to "English", "en-US" to "English", "Indonesia" to "Indonesian", "pt-BR" to "Portuguese", "Bahasa Melayu" to "Malay", "Malayalam" to "Malayalam",
            "Malayalam (CC)" to "Malayalam", "zh-Hant" to "Chinese", "Chinese (Traditional)" to "Chinese", "Español" to "Spanish", "Tagalog" to "Filipino", "fil" to "Filipino", "Default" to null, "Subtitle" to null, "Khmer" to null, "" to null)
        for ((k, v) in said) assertEquals(v, spokenIn(k), k)
        assertEquals(listOf("English"), downloadLangs(Prefs())); assertEquals(listOf("Malay", "English"), downloadLangs(Prefs(subtitleLang = "Malay"))); assertEquals(emptyList(), downloadLangs(Prefs(downloadSubs = emptyList())))
        assertEquals("ms", translateCode("Malay")); assertEquals("fil", translateCode("Filipino")); assertEquals("pt", translateCode("Portuguese")); assertEquals("zh", translateCode("Chinese")); assertNull(translateCode("Dutch"))
        assertTrue(hardSubbed("Re:ANIME Hardsub (319 MB)")); assertTrue(hardSubbed("HARD-SUB 1080p")); assertFalse(hardSubbed("Re:ANIME - Sub & Dub (1.0 GB)")); assertFalse(hardSubbed(null))
        assertEquals("1\nhé", subtitleTextOf(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), '1'.code.toByte(), '\n'.code.toByte(), 'h'.code.toByte(), 0xE9.toByte())))
        assertEquals("/tmp/a b.srt", localPath("file:///tmp/a%20b.srt")); assertEquals("/tmp/x.srt", localPath("file:/tmp/x.srt"))
    }
}
