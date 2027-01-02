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
    /** The app's own folder, where it has one that an update moves (an iPhone's): "/home1", then "/home2". */
    @Volatile private var home = ""
    /** Places on two drives: a folder can't be renamed across, it is copied. */
    @Volatile private var noRename = false
    /** The clock, where a test sets it; and what the saver tells as it goes, one step a gap of [clock] apart. */
    @Volatile private var clock = 0L
    @Volatile private var steps: List<Pair<Long, Long>> = emptyList()
    @Volatile private var links = """[{"name":"A","url":"http://a/v.mp4","quality":1080,"type":"VIDEO"},{"name":"B","url":"http://b/v.m3u8","quality":720,"type":"M3U8"}]"""
    @Volatile private var subtitles = "[]"
    /** How many files the device asks a place for at once, and those it was given. */
    private var saveAsks = 0; private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val names = java.util.Collections.synchronizedList(ArrayList<String>())
    private val dir = File.createTempFile("down", "").let { it.delete(); it.mkdirs(); it }
    /** The saves whose link grows too old on the way. */
    @Volatile private var lapses = 0
    /** Servers that are down: the line to them drops, whatever is there of it. */
    @Volatile private var down = emptySet<String>()
    /** What the system was told goes, null where nothing. */
    private val told = java.util.Collections.synchronizedList(ArrayList<String?>())
    /** The saves, from the first, whose server never answers. */
    @Volatile private var mute = 0
    /** Android's leave to see videos: not given yet, given when asked, and how often it was asked for. */
    @Volatile private var asks = false; @Volatile private var leave = false; @Volatile private var askedToFind = 0
    /** The files here are another app's, as Android sees it: not deleted, unless the person lets it when asked. */
    @Volatile private var notOurs = false; @Volatile private var lets = false; private val askedToDelete = java.util.Collections.synchronizedList(ArrayList<String>())
    private fun store(scope: CoroutineScope = this.scope): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override val metered get() = metered2
            override fun busy(what: String?, part: Float) { told += what }
            override suspend fun pace(stream: Stream, most: Int, bytes: Long): Pace? = if (stream.name in down) throw java.io.IOException("timeout") else Pace(1, 1, 0)
            override fun now() = if (clock > 0) clock else real.now()
            override fun places() = listOf(KeepPlace(dir.path + home, "Here", shared)) + more
            override fun pathNow(path: String) = if (home.isEmpty()) path else path.replace(Regex(Regex.escape(dir.path) + "/home\\d"), dir.path + home)
            override fun homePlace() = places().firstOrNull()
            override suspend fun engine(request: String) = when {
                "loadLinks" in request -> """{"id":1,"result":{"links":$links,"subtitles":$subtitles}}"""
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
                else -> """{"id":1,"result":{}}"""
            }
            // No translator here: one asked for turns it away.
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = if ("translate" in url) Answer(429, ByteArray(0)) else real.send(url, headers, body, method)
            override suspend fun download(url: String, name: String) = "p"
            override val asksToFind get() = asks
            override suspend fun mayFind(): Boolean { askedToFind++; if (leave) { asks = false; dir.walkTopDown().forEach { it.setReadable(true) } }; return leave }
            override fun saveFiles(files: List<Pair<String, ByteArray>>, onFailed: () -> Unit, place: FilePlace?, onSaved: () -> Unit): Boolean { if (files.size > saveAsks) return false; asked += files.map { it.first }; onSaved(); return true }
            override suspend fun delete(path: String) { if (!notOurs) real.delete(path) }
            override suspend fun deleteTree(dir: String) { if (!notOurs) real.deleteTree(dir) }
            override suspend fun askToDelete(paths: List<String>) { askedToDelete += paths.map { File(it).name }; if (lets) paths.forEach { File(it).delete() } }
            override suspend fun moveFile(from: String, to: String) = if (noRename) false else real.moveFile(from, to)
            // YouTube's own name of a video (oEmbed).
            override suspend fun fetch(url: String) = if ("youtube.com/oembed" in url) (if ("kJQP7kiw5Fk" in url) """{"title":"Luis Fonsi - Despacito ft. Daddy Yankee (Official Video)","author_name":"LuisFonsiVEVO"}""" else """{"title":"YouTube"}""") else real.fetch(url)
            override suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean { File(path).writeText("1\n00:00:01,000 --> 00:00:02,000\n${text.url}\n"); return true }
            override suspend fun save(stream: Stream, dir: String, name: String, most: Int, parts: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
                begun += "${stream.name} ${dir.takeLast(4)}"; names += name; fail?.let { throw it }
                if (mute-- > 0) awaitCancellation()
                if (stream.name.startsWith("X")) throw SaveError("refused", stale = true, code = 403)
                if (stream.name in down) throw java.io.IOException("timeout")
                if (lapses > 0) { lapses--; told(4, 10, .4f - lapses * .1f); delay(100); throw SaveError("too old", stale = true) }
                if (steps.isEmpty()) told(5, 10, .5f) else for ((ms, b) in steps) { clock = ms; told(b, 1_000_000_000, b / 1e9f); delay(30) }; gates.getOrPut(dir) { CompletableDeferred() }.await()
                // A Matroska one is the small video with subtitles inside it.
                if (stream.url.endsWith(".mkv")) return File(dir).also { it.mkdirs() }.resolve("video.mkv").also { it.writeBytes(javaClass.getResourceAsStream(if (stream.url.endsWith("lines.mkv")) "/lines.mkv" else "/subs.mkv")!!.readBytes()) }.path
                val f = File(dir).also { it.mkdirs() }.resolve(if ("/audio" in dir) "$name.m4a" else "video.mp4"); f.writeText(stream.url); return f.path
            }
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    private suspend fun until(why: String, ms: Long = 5000, f: () -> Boolean) { withTimeoutOrNull(ms) { while (!f()) delay(10) } ?: fail(why) }
    private val t = Title("A show", "t", "P/S")
    private fun e(n: Int) = Episode("Ep", 1, n, "d$n", null, null, null)
    private suspend fun ready(scope: CoroutineScope = this.scope): Store { val s = store(scope); s.start().join(); if (s.saved.installed.isEmpty()) s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); return s }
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
    /** Subtitles without their video: one file where the person chooses, several in a folder of their own; nothing is downloaded, and nothing left behind. */
    @Test fun subtitlesAlone() = on {
        subtitles = """[{"lang":"Arabic","url":"http://a/ar.srt"},{"lang":"English","url":"http://a/en.srt"}]"""
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads; saveAsks = 1
        d.saveTexts(mine, listOf(e(1)), false, listOf("Arabic"), false, null)!!.join()
        assertEquals(listOf("A show S01E01 Ep.ar.srt"), asked.toList()); assertEquals("Subtitles saved", s.notice)
        // One it hasn't is said.
        d.saveTexts(mine, listOf(e(1)), false, listOf("Arabic", "Tamil"), false, null)!!.join()
        assertEquals("Subtitles saved. Not found: Tamil", s.notice)
        d.saveTexts(mine, listOf(e(1), e(2)), false, listOf("English", "Arabic"), false, null)!!.join()
        assertEquals("Subtitles saved in Here/Subtitles", s.notice)
        assertEquals(setOf("A show S01E01 Ep.en.srt", "A show S01E01 Ep.ar.srt", "A show S01E02 Ep.en.srt", "A show S01E02 Ep.ar.srt"), File(dir, "Subtitles/A show").list()!!.toSet())
        assertTrue("http://a/ar.srt" in File(dir, "Subtitles/A show/A show S01E02 Ep.ar.srt").readText())
        d.saveTexts(mine, listOf(e(1)), false, listOf("Tamil"), false, null)!!.join(); assertEquals("No subtitles were found in those languages", s.notice)
        d.saveTexts(mine, listOf(e(1)), false, listOf("Tamil"), false, null, listOf("Tamil"))!!.join(); assertEquals("These subtitles are inside the video, and come only with it", s.notice)
        assertTrue(d.all.isEmpty()); assertTrue(begun.isEmpty()); assertFalse(d.savingTexts); assertTrue(dir.list()!!.none { it.startsWith("subtitles-") })
    }
    /** A file of the person's own kept with a downloaded episode, by its bytes; one that isn't subtitles is turned away and leaves nothing. */
    @Test fun ownSubtitles() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 720); until("begun") { begun.size == 1 }
        gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        val words = "1\n00:00:01,000 --> 00:00:02,000\n".encodeToByteArray() + byteArrayOf(0xE3.toByte(), 0xD1.toByte()); val own = File(dir, "own.srt").also { it.writeBytes(words) }
        val had = d.all[0].texts
        assertTrue(d.addOwnText(d.all[0], Subtitle("own", own.toURI().toString(), kind = "srt"), "Arabic"))
        val kept = d.all[0].texts.last(); assertEquals("Arabic", kept.lang); assertContentEquals(words, File(kept.path).readBytes())
        val page = File(dir, "page.srt").also { it.writeText("<html>gone</html>") }
        assertFalse(d.addOwnText(d.all[0], Subtitle("page", page.toURI().toString(), kind = "srt"), "Malay")); assertEquals(had.size + 1, d.all[0].texts.size)
        assertEquals("Sword.ar", chosenSubtitleName("Sword.ar.srt")); assertEquals("a".repeat(37) + ".ar", chosenSubtitleName("a".repeat(60) + ".ar.srt"))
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
    /** A website's song kept from the Browser: in Downloaded and the Browser playlist; its link gone, it says to open its page; nothing said of the playlist's other songs. */
    @Test fun webSong() = on {
        val s = ready(); val d = s.downloads
        val song = WebSound.songOf("https://cdn.site.com/Lofi%20Kaki%20-%20Night%20Market.mp3", "https://site.com/p/9", null, null)
        d.addSongs(listOf(song)); s.music.keptFromBrowser(song)
        assertEquals(listOf(song.key), s.saved.music.lists.single { it.id == BROWSER_LIST }.songs.map { it.key })
        assertEquals(tr("Browser"), s.saved.music.lists.single { it.id == BROWSER_LIST }.name)
        until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit)
        until("done") { d.all[0].state == Saved2.Done }
        assertEquals(listOf(song.key), downloadedSongs(s).map { it.key }); assertEquals("Music", d.all[0].dir.substringAfter(dir.path + "/").substringBefore('/'))
        // Again, from an address that gives nothing any more.
        val gone = WebSound.songOf("https://cdn.site.com/Other%20-%20Gone.mp3", "https://site.com/p/10", null, null)
        fail = Exception("HTTP 403"); d.addSongs(listOf(gone))
        until("failed") { d.song(gone)?.state == Saved2.Failed }
        assertEquals(tr("Its link has expired. Open its page to download it again"), d.song(gone)!!.why)
    }
    /**
     * Songs kept from the Browser on another device, as they came by sync, download here by themselves (nothing said), as do a list's kept
     * downloaded; one deleted here isn't fetched again here, until it is asked for (Download all); turned off, only the lists kept downloaded come.
     */
    @Test fun fromOtherDevices() = on {
        val s = ready(); val d = s.downloads
        val web = WebSound.songOf("https://cdn.site.com/A%20-%20One.mp3", "https://site.com/1", null, null)
        val tube = Song("kJQP7kiw5Fk", "Despacito", YouTubeSound.SOURCE, keepable = true)
        val other = Song("t1", "Track", "audius", keepable = true); val liked = Song("t2", "Liked one", "audius", keepable = true)
        s.notice = null
        s.changeMusic { it.copy(lists = listOf(OwnPlaylist(BROWSER_LIST, "Browser", listOf(web)), OwnPlaylist(YOUTUBE_LIST, "YouTube", listOf(tube)), OwnPlaylist("pl1", "Mine", listOf(other))), liked = listOf(liked)) }
        assertEquals(setOf(web.key, tube.key), s.music.wanted().map { it.key }.toSet())
        until("fetched by themselves", 10_000) { d.song(web) != null && d.song(tube) != null }
        assertNull(d.song(other)); assertNull(d.song(liked)); assertNull(s.notice, "nothing said")
        // Deleted here: not fetched again here, though still wanted.
        d.remove(listOfNotNull(d.song(web)?.id)); delay(200)
        s.music.fetchWanted(); delay(5500); assertNull(d.song(web))
        assertEquals(listOf(web.key), s.music.missing().map { it.key })
        // Asked for again: it comes, and stays wanted here.
        s.music.downloadAll(listOf(web)); until("asked for again") { d.song(web) != null }
        // Liked songs kept downloaded: what is liked later comes too, with the Browser's turned off.
        s.music.choose { it.copy(fromOthers = false) }; s.music.keepDownloaded(LIKED, true)
        assertEquals(listOf(liked.key), s.music.wanted().map { it.key })
        until("the kept list's song", 10_000) { d.song(liked) != null }
        s.music.like(Song("t3", "New like", "audius", keepable = true))
        until("liked later, fetched", 10_000) { d.all.any { it.song?.id == "t3" } }
        assertNull(d.song(other))
    }
    /** Songs kept from YouTube as its page's bare "YouTube" are named as YouTube names the video, in the lists and Downloads; fetched quietly, said as such. */
    @Test fun youTubeNamed() = on {
        val s = ready(); val d = s.downloads
        val bare = Song("kJQP7kiw5Fk", "YouTube", YouTubeSound.SOURCE, keepable = true); val none = Song("aaaaaaaaaaa", "YouTube", YouTubeSound.SOURCE, keepable = true)
        s.changeMusic { it.copy(lists = listOf(OwnPlaylist(YOUTUBE_LIST, "YouTube", listOf(bare, none)))) }
        until("named", 10_000) { s.saved.music.lists.first().songs[0].title == "Despacito ft. Daddy Yankee" }
        assertEquals("Luis Fonsi", s.saved.music.lists.first().songs[0].artist)
        // YouTube saying nothing more of it: left as it was.
        assertEquals("YouTube", s.saved.music.lists.first().songs[1].title)
        until("its download named too", 10_000) { d.song(bare)?.name == "Despacito ft. Daddy Yankee" }
        assertTrue(d.song(bare)!!.quiet, "fetched by itself")
        assertTrue(YouTubeSound.generic(" youtube ")); assertFalse(YouTubeSound.generic("Despacito"))
    }
    /**
     * A song gone from every list (its playlist deleted, as here or as it came from another device) takes its download with it; one still in
     * another list stays, as does one downloaded on its own (an album's), never in a list. And it isn't held back from coming again.
     */
    @Test fun leftEveryList() = on {
        val s = ready(); val d = s.downloads
        val web = WebSound.songOf("https://cdn.site.com/A%20-%20One.mp3", "https://site.com/1", null, null)
        val both = Song("t1", "In two", "audius", keepable = true); val loose = Song("t9", "An album's", "audius", keepable = true)
        val road = s.music.newList("Road", listOf(web, both)); s.music.newList("Gym", listOf(both))
        d.addSongs(listOf(web, both, loose)); assertEquals(3, d.all.size)
        // Looked at once: what is in the lists now.
        s.music.fetchWanted(); delay(5000); assertEquals(3, d.all.size)
        // Moved: out of its playlist and into another a moment later, it keeps its file.
        GRACE = 3000
        s.music.removeFrom(road, 0); delay(4500); s.music.addTo(s.saved.music.lists.first { it.name == "Gym" }.id, listOf(web))
        delay(4000); assertNotNull(d.song(web))
        s.music.removeFrom(s.saved.music.lists.first { it.name == "Gym" }.id, 1); s.music.deleteList(road)
        until("the song in no list left", 15_000) { d.song(web) == null }
        GRACE = 60_000
        delay(300); assertNotNull(d.song(both)); assertNotNull(d.song(loose))
        assertTrue(files["music-declined.txt"].orEmpty().isEmpty())
    }
    /** Its sound in files of their own, one a language: those chosen are kept, each saying what it is in; every one, where all are wanted; one refused is left out, unless it is the first. */
    @Test fun soundsChosen() = on {
        links = """[{"name":"A","url":"http://a/v.m4s","quality":720,"type":"VIDEO","audio":[{"lang":"Japanese","url":"http://a/ja.m4s"},{"lang":"English","url":"http://a/en.m4s"},{"lang":"en","url":"http://a/en-low.m4s"},{"lang":"Hindi","url":"http://a/hi.m4s"}]}]"""
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        suspend fun got(n: Int, sounds: List<String>?, files: Int): List<Pair<String, String>> {
            d.add(mine, listOf(e(n)), false, null, 0, sounds = sounds); val x = { d.of(mine, "d$n")!! }
            until("the picture begun") { gates.containsKey(x().dir) }; val at = x().dir; gates.getValue(at).complete(Unit)
            for (i in 1..files) { val f = "$at/audio" + if (i > 1) "/$i" else ""; until("sound $i begun") { gates.containsKey(f) }; gates.getValue(f).complete(Unit) }
            until("done") { x().state == Saved2.Done }
            return d.local(mine, "d$n")!!.links.single().audio.map { it.lang to File(it.url.removePrefix("file://")).readText().substringAfterLast('/') }
        }
        assertEquals(listOf("Hindi" to "hi.m4s", "English" to "en.m4s"), got(1, listOf("Hindi", "English", "Tamil"), 2))
        assertTrue(File(dir, "Shows/A show/A show S01E01 Ep audio 2.m4a").exists())
        assertEquals(listOf("Japanese" to "ja.m4s", "English" to "en.m4s", "Hindi" to "hi.m4s"), got(2, listOf(ALL_SOUNDS), 3))
        // None of them there, or none chosen: the first. Not said: as last chosen, else as the person listens.
        assertEquals(listOf("Japanese" to "ja.m4s"), got(3, listOf("Tamil"), 1)); assertEquals(listOf("Japanese" to "ja.m4s"), got(4, emptyList(), 1))
        s.setPrefs { it.copy(audio = "English") }; assertEquals(listOf("English" to "en.m4s"), got(5, null, 1))
        assertEquals(listOf("English", "Hindi"), downloadSounds(Prefs(audio = "English 2", audioToo = "Hindi"))); assertEquals(emptyList(), downloadSounds(Prefs(audio = "Vega movies 5.1")))
        assertEquals(listOf(ALL_SOUNDS), downloadSounds(Prefs(audio = "English", turning = Turning(downloadSounds = listOf(ALL_SOUNDS)))))
        assertTrue(wantsSound(listOf("Portuguese"), "pt-BR")); assertFalse(wantsSound(listOf("English"), "")); assertTrue(wantsSound(listOf(ALL_SOUNDS), ""))
    }
    /** A picture without its sound (Bilibili's: the sound in a file of its own) is kept with it, and plays with it. */
    @Test fun soundOfItsOwn() = on {
        links = """[{"name":"A","url":"http://a/v.m4s","quality":720,"type":"VIDEO","audio":[{"url":"http://a/hi.m4s"},{"url":"http://a/lo.m4s"}]}]"""
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0)
        until("the picture begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit)
        until("its sound begun") { begun.size == 2 }; gates.getValue(d.all[0].dir + "/audio").complete(Unit)
        until("done") { d.all[0].state == Saved2.Done }
        // Gone up into the show's folder with the picture, in the app's own folder too.
        val sound = File(dir, "Shows/A show/A show S01E01 Ep audio.m4a")
        assertEquals(listOf(sound.path), d.all[0].audio); assertEquals("http://a/hi.m4s", sound.readText())
        val here = d.local(mine, "d1")!!.links.single()
        assertTrue(here.url.endsWith("/Shows/A show/A show S01E01 Ep.mp4"), here.url); assertEquals(listOf("file://${sound.path}"), here.audio.map { it.url })
        // Its sound gone, it doesn't play mute from here.
        sound.delete(); assertNull(d.local(mine, "d1"))
    }
    /** YUMENOVA (Discord): a file that is there but may not be read. The leave is asked for; refused, that is said and its source plays it, not the other sources unsaid. */
    /** A file Android won't delete for the app (YUMENOVA, Discord: gone from the list, still in the folder): the person is asked, once for all; refused, that is said; never asked over what plays. */
    @Test fun fileThatStays() = on {
        val s = ready(); val d = s.downloads; val mine = t.copy(source = s.sources[0].id)
        suspend fun keep(n: Int): File { begun.clear(); d.add(mine, listOf(e(n)), false, null, 0); until("begun") { begun.size == 1 }; gates.getValue(d.of(mine, "d$n")!!.dir).complete(Unit); until("done") { d.of(mine, "d$n")!!.state == Saved2.Done }; return File(d.of(mine, "d$n")!!.path!!) }
        val files = (1..5).map { keep(it) }; s.notice = null
        // Its own: gone, nothing asked.
        d.remove(listOf(d.of(mine, "d1")!!.id)); until("gone") { !files[0].exists() }; delay(100); assertTrue(askedToDelete.isEmpty()); assertNull(s.notice)
        notOurs = true; lets = true
        d.remove(listOf("d2", "d3").map { d.of(mine, it)!!.id }); until("let") { !files[1].exists() && !files[2].exists() }; delay(100)
        assertEquals(2, askedToDelete.size); assertNull(s.notice)
        lets = false; askedToDelete.clear(); d.remove(listOf(d.of(mine, "d4")!!.id)); until("said") { s.notice != null }
        assertEquals(1, askedToDelete.size); assertTrue("still in the folder" in s.notice!!); assertTrue(files[3].exists())
        askedToDelete.clear(); s.notice = null; d.remove(listOf(d.of(mine, "d5")!!.id), ask = false); until("said") { s.notice != null }; assertTrue(askedToDelete.isEmpty())
    }
    @Test fun fileThatWontOpen() = on {
        val s = ready(); val d = s.downloads; val mine = t.copy(source = s.sources[0].id)
        d.add(mine, listOf(e(1)), false, null, 0); until("begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        val file = File(d.of(mine, "d1")!!.path!!)
        assertEquals("Downloaded", s.streams(mine, "d1").links.single().name); assertEquals(0, askedToFind)
        assertTrue(file.setReadable(false)); s.notice = null; asks = true
        assertTrue(s.streams(mine, "d1").links.none { it.url.startsWith("file:") }); assertEquals(1, askedToFind); assertTrue("can't be opened" in s.notice.orEmpty())
        // Given: it plays, with nothing said.
        s.notice = null; leave = true
        assertEquals("Downloaded", s.streams(mine, "d1").links.single().name); assertNull(s.notice)
        // It opens, but the player failed on it: its source's once, then the file is tried again.
        val url = d.local(mine, "d1")!!.links[0].url
        assertFalse(d.passOver(mine, "d1", "http://a/v.mp4")); assertFalse(d.passOver(mine, "d2", url)); assertNull(s.notice)
        assertTrue(d.passOver(mine, "d1", url)); assertTrue("can't be opened" in s.notice.orEmpty())
        assertTrue(s.streams(mine, "d1").links.none { it.url.startsWith("file:") }); assertEquals("Downloaded", s.streams(mine, "d1").links.single().name)
    }
    @Test fun others() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        fail = SaveError("copy protected"); d.add(mine, listOf(e(1)), false, null, 0); until("failed") { d.all[0].state == Saved2.Failed }
        assertEquals(listOf("A", "B"), begun.map { it.take(1) }); assertEquals("copy protected", d.all[0].why)
        fail = null; begun.clear(); metered2 = true; d.resume(d.all[0].id); delay(150); assertTrue(begun.isEmpty()); assertEquals("Waiting for Wi-Fi", d.all[0].why)
    }
    /** A link too old in the middle: a new one of the same server, what came kept. */
    @Test fun linkLapses() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        lapses = 1; d.add(mine, listOf(e(1)), false, null, 0); until("again", 9000) { begun.size == 2 }
        assertEquals(listOf("A", "A"), begun.map { it.take(1) }); gates.values.forEach { it.complete(Unit) }; until("done") { d.all[0].state == Saved2.Done }
    }
    /** Stopped midway and its server gone since: resumed, it goes on with another, from nothing, rather than failing until it is deleted. */
    @Test fun resumedWithItsServerGone() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0); until("midway") { d.all[0].part == .5f }; d.pause(d.all[0].id); delay(100)
        assertEquals("A", d.all[0].from); begun.clear(); down = setOf("A"); steps = listOf(0L to 1_000_000L)
        d.resume(d.all[0].id); until("the other", 15000) { begun.any { it.startsWith("B") } }
        assertEquals(listOf("A", "A", "B"), begun.map { it.take(1) }); until("from nothing") { d.all[0].part in .0001f..0.01f }
        gates.values.forEach { it.complete(Unit) }; until("done") { d.all[0].state == Saved2.Done }; assertEquals("B", d.all[0].from)
    }
    /** No server answers (the line is down): what is there stays, to go on with. */
    @Test fun keptWhileNoneAnswers() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0); until("midway") { d.all[0].part == .5f }; d.pause(d.all[0].id); delay(100)
        val kept = File(d.all[0].dir).also { it.mkdirs() }.resolve("video.part").also { it.writeText("half") }
        begun.clear(); down = setOf("A", "B"); d.resume(d.all[0].id); until("failed", 30000) { d.all[0].state == Saved2.Failed }
        assertTrue(begun.all { it.startsWith("A") }, "$begun"); assertTrue(kept.exists()); assertEquals(.5f, d.all[0].part); assertEquals("A", d.all[0].from)
        // The line back: on from there, with the same.
        down = emptySet(); begun.clear(); d.resume(d.all[0].id); until("on") { begun.size == 1 }; assertEquals("A", begun[0].take(1)); assertTrue(kept.exists())
    }
    /** From one to the next the system hears of no end: Android's service would stop, and may not begin again out of sight. */
    @Test fun busyToTheLast() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        s.setPrefs { it.copy(downloadsAtOnce = 1) }; told.clear()
        d.add(mine, (1..3).map { e(it) }, false, null, 0)
        for (n in 1..3) { until("$n begun") { begun.size == n }; if (n < 3) gates.getOrPut(d.all.first { it.data == "d$n" }.dir) { CompletableDeferred() }.complete(Unit) }
        assertTrue(told.isNotEmpty() && null !in told, "$told")
        gates.getOrPut(d.all.first { it.data == "d3" }.dir) { CompletableDeferred() }.complete(Unit); until("over") { told.last() == null }
        // Held for Wi-Fi, nothing goes: the service isn't kept for it.
        metered2 = true; d.add(mine, listOf(e(4)), false, null, 0); until("held") { d.all.any { it.why == "Waiting for Wi-Fi" } }; until("let go") { told.last() == null }
    }
    /** Servers that refuse their links at once aren't counted among those tried: the ninth has it. */
    @Test fun refusedArentCounted() = on {
        links = (1..8).joinToString(",", "[", ",") { "{\"name\":\"X$it\",\"url\":\"http://x$it/v.mp4\",\"quality\":1080,\"type\":\"VIDEO\"}" } + "{\"name\":\"B\",\"url\":\"http://b/v.mp4\",\"quality\":480,\"type\":\"VIDEO\"}]"
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0); until("the last") { begun.size == 9 }
        assertEquals("B", begun.last().take(1)); gates.values.forEach { it.complete(Unit) }; until("done") { d.all[0].state == Saved2.Done }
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
    // In a place others see, as people would name them, in the folder of their kind (issue 39); a film of the same name not over the show's.
    @Test fun folders() = on {
        shared = true
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1), e(2)), false, null, 720)
        assertEquals(listOf("$dir/Shows/A show/S01E01 Ep", "$dir/Shows/A show/S01E02 Ep"), d.all.map { it.dir })
        d.add(Title("A show", "f", mine.source), listOf(Episode("A show", null, null, "f", null, null, null)), true, null, 720)
        assertEquals("$dir/Movies/A show", d.all[2].dir)
        d.add(Title("A show", "s", mine.source, type = "TvSeries"), listOf(e(1)), false, null, 720)
        assertEquals("$dir/Shows/A show (2)/S01E01 Ep", d.all[3].dir)
        d.add(Title("One Piece", "o", mine.source, type = "Anime"), listOf(e(5)), false, null, 720)
        assertEquals("$dir/Anime/One Piece/S01E05 Ep", d.all[4].dir)
        // A short drama: in Shorts, by its kind (a website's of short dramas says Shorts) or by its source (ReelShort, DramaBox).
        assertEquals("Shorts", kindFolder(Title("Mr. CEO", "r", "P/S", type = SHORTS_KIND), false)); assertEquals("Shorts", kindFolder(Title("Mr. CEO", "r", "P/S", type = "TvSeries"), false, shorts = true))
        assertEquals("Anime", kindFolder(Title("One Piece", "o", "P/S", type = "Anime"), false, shorts = true))
        d.add(Title("A manga", "m", mine.source, type = MangaParts.KIND), listOf(Episode("Chapter 3", null, 3, "c3", null, null, null)), false, null, 0)
        assertEquals("$dir/Manga/A manga/Chapter 3", d.all[5].dir)
        d.remove(d.all.drop(3).map { it.id }); until("those taken away") { !File("$dir/Anime").exists() && !File("$dir/Manga").exists() && !File("$dir/Shows/A show (2)").exists() }
        // Inside a private space: a folder of its own, marked, never the one outside (whose list it can't see to tell them apart).
        d.enter("sp1", emptyList()); d.add(mine, listOf(e(1)), false, null, 720)
        val inside = d.all.single().dir; assertTrue(Regex(Regex.escape("$dir/Shows/A show [") + "[0-9a-f]{4}" + Regex.escape("]/S01E01 Ep")).matches(inside), inside)
        // Its title's folder is left out by gallery apps.
        until("marked for galleries") { File(inside).parentFile.resolve(".nomedia").exists() }
        d.leave(); assertEquals(3, d.all.size)
        until("begun") { names.size >= 2 }; assertTrue("A show S01E01 Ep" in names, "$names")
        // The title's folder goes with its last episode, and not before.
        // Its title's folder, not its kind's (the device's are in that too).
        assertFalse(File("$dir/Shows/.nomedia").exists())
        d.remove(listOf(d.all[0].id)); until("one gone") { !File("$dir/Shows/A show/S01E01 Ep").exists() }; assertTrue(File("$dir/Shows/A show").isDirectory)
        d.remove(listOf(d.all[0].id)); until("the title's folder gone") { !File("$dir/Shows/A show").exists() }; assertTrue(File("$dir/Shows").isDirectory)
    }

    /** Where others see them, a show's episodes end in one folder of its own, named so they come in order; each its own files when taken away. */
    @Test fun showInOneFolder() = on {
        shared = true; subtitles = """[{"lang":"English","url":"http://a/en.srt"}]"""
        links = """[{"name":"A","url":"http://a/v.mp4","quality":720,"type":"VIDEO","audio":[{"url":"http://a/hi.m4s"}]}]"""
        val s = ready(); s.setPrefs { it.copy(matchNames = false) }; val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(Episode("Episode 9", 1, 9, "d9", null, null, null), e(10)), false, null, 0, langs = listOf("English"), translate = false)
        for (x in d.all) { until("begun") { gates.containsKey(x.dir) }; gates.getValue(x.dir).complete(Unit); until("its sound") { gates.containsKey(x.dir + "/audio") }; gates.getValue(x.dir + "/audio").complete(Unit) }
        until("done") { d.all.all { it.state == Saved2.Done } }
        val show = File(dir, "Shows/A show")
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
    /**
     * Another place chosen, and those kept before moved there too: each title's folder whole, the list pointing at the new places (what plays them
     * finds them there), those on their way paused and going on after; renamed on the same drive, copied (and the old taken away) across.
     */
    @Test fun movedToAnother() = on {
        val far = File(dir.path + "-far").also { it.mkdirs() }
        try {
            more = listOf(KeepPlace(far.path, "Far"))
            val show = File(dir, "Shows/A show").also { it.mkdirs() }; show.resolve("A show S01E02 Ep.mkv").writeText("video"); show.resolve("A show S01E02 Ep.0.English.srt").writeText("s")
            val song = File(dir, "Music/Artist/Song").also { it.mkdirs() }; song.resolve("Artist - Song.mp3").writeText("sound")
            val ep = Download("x", t, "Ep", 1, 2, "d2", dir = "$show/S01E02 Ep", state = Saved2.Done, path = "$show/A show S01E02 Ep.mkv", texts = listOf(SavedText("English", "$show/A show S01E02 Ep.0.English.srt", "srt")), loose = true, bytes = 5)
            val s1 = Song("s1", "Song", "audius", artist = "Artist", keepable = true)
            val tune = Download("y", musicFolder(s1), "Song", null, null, s1.key, dir = song.path, state = Saved2.Done, path = "$song/Artist - Song.mp3", song = s1, bytes = 5)
            val half = File(dir, "Movies/A film").also { it.mkdirs() }; half.resolve("part").writeText("half")
            val film = Download("z", Title("A film", "f", "P/S"), null, null, null, "f1", dir = half.path, state = Saved2.Paused, film = true, bytes = 4)
            files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(ep, tune, film))
            val s = ready(); val d = s.downloads
            assertEquals(3, d.elsewhere(far.path).size); assertEquals(0, d.elsewhere(dir.path).size)
            // On the same drive: renamed.
            d.moveTo(KeepPlace(far.path, "Far")); until("moved", 10_000) { d.moving == null && s.notice == tr("Downloads moved") }
            assertEquals("video", File(far, "Shows/A show/A show S01E02 Ep.mkv").readText()); assertFalse(show.exists()); assertFalse(File(dir, "Shows").exists())
            val now = d.all.first { it.id == "x" }
            assertEquals("$far/Shows/A show/A show S01E02 Ep.mkv", now.path); assertEquals("$far/Shows/A show/A show S01E02 Ep.0.English.srt", now.texts.single().path)
            assertTrue(d.local(t, "d2")!!.links[0].url.endsWith("$far/Shows/A show/A show S01E02 Ep.mkv"))
            assertEquals("$far/Music/Artist/Song/Artist - Song.mp3", d.songFile(s1))
            assertEquals(Saved2.Paused, d.all.first { it.id == "z" }.state, "paused before, paused after"); assertEquals("half", File(far, "Movies/A film/part").readText())
            assertEquals(0, d.elsewhere(far.path).size)
            // Across drives: copied whole, then the old taken away.
            noRename = true; s.notice = null
            d.moveTo(KeepPlace(dir.path, "Here")); until("copied back", 10_000) { d.moving == null && s.notice == tr("Downloads moved") }
            assertEquals("video", File(dir, "Shows/A show/A show S01E02 Ep.mkv").readText()); assertFalse(File(far, "Shows/A show").exists())
            assertEquals("$dir/Music/Artist/Song/Artist - Song.mp3", d.songFile(s1)); assertEquals("$dir/Movies/A film", d.all.first { it.id == "z" }.dir)
            // A title's folder there already: the one moved goes beside it.
            File(far, "Shows/A show").mkdirs(); noRename = false; s.notice = null
            d.moveTo(KeepPlace(far.path, "Far")); until("beside it", 10_000) { d.moving == null && s.notice != null }
            assertEquals("$far/Shows/A show (2)/A show S01E02 Ep.mkv", d.all.first { it.id == "x" }.path)
        } finally { far.deleteRecursively(); noRename = false; more = emptyList() }
    }
    /** One downloaded in a folder of its own before: moved into its show's when the app opens. */
    @Test fun keptBeforeMovedUp() = on {
        shared = true
        val ep = File(dir, "A show/S01E02 Ep").also { it.mkdirs() }; ep.resolve("source name.mkv").writeText("v"); ep.resolve("source name.0.English.srt").writeText("s")
        val old = Download("x", t, "Ep", 1, 2, "d2", dir = ep.path, state = Saved2.Done, path = "$ep/source name.mkv", texts = listOf(SavedText("English", "$ep/source name.0.English.srt", "srt")))
        files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(old))
        val d = ready().downloads
        until("moved") { d.all.single().loose }
        assertEquals(listOf("A show S01E02 Ep.0.English.srt", "A show S01E02 Ep.mkv"), File(dir, "Shows/A show").list()!!.sorted())
        assertEquals("$dir/Shows/A show/A show S01E02 Ep.mkv", d.all.single().path)
    }

    /**
     * Downloaded before kinds had folders (issue 39): moved once as the app opens, into the folder of their kind under their title's
     * name, folders named by a number too; not one still coming, nor a folder the app didn't make, nor over one there already.
     */
    @Test fun keptBeforeTidied() = on {
        shared = true
        fun json(l: List<Download>) = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), l)
        // A show's, in one folder by its name, its episodes gone up into it.
        val show = File(dir, "A show").also { it.mkdirs() }; show.resolve("A show S01E01 Ep.mp4").writeText("1"); show.resolve("A show S01E01 Ep.0.English.srt").writeText("s")
        val one = Download("a", t, "Ep", 1, 1, "d1", dir = "$show/S01E01 Ep", state = Saved2.Done, path = "$show/A show S01E01 Ep.mp4", texts = listOf(SavedText("English", "$show/A show S01E01 Ep.0.English.srt", "srt")), loose = true)
        // An anime's by a number.
        val num = File(dir, "n1").also { it.mkdirs() }; num.resolve("video.mp4").writeText("2")
        val anime = Download("n1", Title("One Piece", "o", "P/S", type = "Anime"), "Ep", 1, 5, "o5", dir = num.path, state = Saved2.Done, path = "$num/video.mp4")
        // A film by its name, and one still coming, which stays.
        val film = File(dir, "A film").also { it.mkdirs() }; film.resolve("A film.mkv").writeText("3")
        val movie = Download("f", Title("A film", "f", "P/S"), null, null, null, "f", dir = film.path, state = Saved2.Done, path = "$film/A film.mkv", film = true)
        val half = File(dir, "Half").also { it.mkdirs() }
        val coming = Download("h", Title("Half", "h", "P/S"), "Ep", 1, 1, "h1", dir = "$half/S01E01 Ep", state = Saved2.Paused)
        // Not the app's: a folder of another name.
        val other = File(dir, "mine").also { it.mkdirs() }; other.resolve("v.mp4").writeText("4")
        val elsewhere = Download("x", t, "Ep", 1, 9, "d9", dir = other.path, state = Saved2.Done, path = "$other/v.mp4")
        files["downloads.json"] = json(listOf(one, anime, movie, coming, elsewhere))
        val d = ready().downloads; d.pauseAll()
        until("moved") { d.all.first { it.id == "f" }.dir == "$dir/Movies/A film" && d.all.first { it.id == "n1" }.loose }
        val a = d.all.first { it.id == "a" }
        assertEquals("$dir/Shows/A show/A show S01E01 Ep.mp4", a.path); assertEquals("$dir/Shows/A show/S01E01 Ep", a.dir); assertEquals(listOf("$dir/Shows/A show/A show S01E01 Ep.0.English.srt"), a.texts.map { it.path })
        assertTrue(File(a.path!!).isFile); assertFalse(show.exists())
        val n = d.all.first { it.id == "n1" }
        assertEquals("$dir/Anime/One Piece/One Piece S01E05 Ep.mp4", n.path); assertEquals("2", File(n.path!!).readText()); assertFalse(num.exists())
        assertEquals("$dir/Movies/A film/A film.mkv", d.all.first { it.id == "f" }.path); assertTrue(File("$dir/Movies/A film/A film.mkv").isFile)
        assertEquals("$half/S01E01 Ep", d.all.first { it.id == "h" }.dir); assertTrue(half.exists())
        assertEquals("$other/v.mp4", d.all.first { it.id == "x" }.path)
        until("kept so") { "Movies/A film" in files["downloads.json"].orEmpty() }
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

    /** A server that never answers the first request: asked again by itself, with no Pause and Resume. */
    @Test fun begunAgainWhereNothingComes() = on {
        val s = ready(); val d = s.downloads; d.beginsWithin = 150; mute = 1
        fun add(n: Int) = "https://a.example/$n.mp4".let { u -> d.add(directTitle(u, "Film $n"), listOf(Episode("Film $n", null, null, u, null, null, null)), true, null, 0) }
        add(1)
        until("asked again") { begun.size == 2 && d.all[0].part > 0 }; assertEquals(Saved2.Running, d.all[0].state)
        // Begun, it is left to it, however slow.
        delay(500); assertEquals(2, begun.size)
        gates.getValue(d.all[0].dir).complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        // Paused while it waits, it stays paused.
        mute = 1; begun.clear(); add(2)
        until("asked") { begun.size == 1 }; d.pause(d.all[1].id); delay(400)
        assertEquals(1, begun.size); assertEquals(Saved2.Paused, d.all[1].state)
    }

    /** An iPhone's app moved to another folder by its update: another video of the same name has a folder of its own, not the first one's and its file. */
    @Test fun sameNameAfterAnUpdate() = on {
        home = "/home1"; val s = ready(); val d = s.downloads
        fun add(n: Int) = "https://a.example/$n.mp4".let { u -> d.add(directTitle(u, "Watch online"), listOf(Episode("Watch online", null, null, u, null, null, null)), true, null, 0) }
        add(1); until("begun") { gates.isNotEmpty() }; gates.values.first().complete(Unit); until("done") { d.all[0].state == Saved2.Done }
        assertTrue(File(dir, "home1").renameTo(File(dir, "home2"))); home = "/home2"
        add(2); until("its own folder, not ${d.all.map { it.dir }}") { d.all.size == 2 && d.all[1].dir.startsWith(dir.path + "/home2") }
        assertNotEquals(d.all[0].dir.substringAfter("/home1"), d.all[1].dir.substringAfter("/home2"))
        val song = { id: String -> Song(id, "Song", WebSound.SOURCE, artist = "A", keepable = true) }
        d.addSongs(listOf(song("x"))); home = "/home3"; d.addSongs(listOf(song("y")))
        val songs = d.all.filter { it.song != null }.map { it.dir.substringAfter("/home").drop(1) }; assertEquals(2, songs.toSet().size, "$songs")
    }

    /** Failed the moment they are begun (a DASH video from the Browser), on a main thread that begins them inside launch, as Android's: their places in the queue are free again. */
    @Test fun failedAtOnceLeavesTheQueue() = on {
        val at = Thread.currentThread()
        val immediate = object : CoroutineDispatcher() {
            override fun isDispatchNeeded(context: kotlin.coroutines.CoroutineContext) = Thread.currentThread() !== at
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) = pool.dispatch(context, block)
        }
        val own = CoroutineScope(SupervisorJob() + immediate)
        try {
            val d = ready(own).downloads
            fun add(u: String) = d.add(directTitle(u, u), listOf(Episode(u, null, null, u, null, null, null)), true, null, 0)
            for (n in 1..3) add("https://a.example/$n.mpd")
            until("failed") { d.all.count { it.state == Saved2.Failed } == 3 }
            add("https://a.example/film.mp4"); until("begun") { d.all.last().state == Saved2.Running && begun.isNotEmpty() }
        } finally { own.cancel() }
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
