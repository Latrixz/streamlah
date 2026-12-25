package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.*

/** Downloads found again in their folder after the list lost them (Discord: jeckson). */
class FindDownloadsTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("find", "").let { it.delete(); it.mkdirs(); it }
    private val base = File(dir, "Download/StreamLah")
    /** A folder of the person's own (Choose another folder). */
    private val card = File(dir, "card").apply { mkdirs() }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(Download.serializer())
    private var asks = false; private var asked = 0; private var hidden = false
    @AfterTest fun shut() { scope.cancel(); pool.close(); dir.deleteRecursively() }
    private fun put(path: String, text: String = "video") = File(base, path).also { it.parentFile.mkdirs(); it.writeText(text) }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        return Store(object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override fun places() = listOf(KeepPlace(base.path, "Download folder", shared = true), KeepPlace(card.path, "My card", shared = true))
            override suspend fun filesUnder(dir: String) = if (hidden) emptyList() else real.filesUnder(dir)
            override val asksToFind get() = asks
            override suspend fun mayFind(): Boolean { asked++; asks = false; hidden = false; return true }
            override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
            // No connection.
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = throw java.io.IOException("offline")
            override suspend fun fetch(url: String): String = throw java.io.IOException("offline")
        }, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { withTimeout(50_000) { f() } } }
    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(8000) { while (!f()) delay(10) } ?: fail(why) }
    private suspend fun ready(): Store { val s = store(); s.start(); until("read") { s.downloads.ready }; return s }
    private fun found(mark: String? = null, strict: Boolean = false) = foundIn(base.path, base.walkTopDown().filter { it.isFile }.map { FoundFile(it.path, it.length(), 5) }.toList().sortedBy { it.path }, mark, strict)
    private fun tree() = base.walkTopDown().filter { it.isFile }.associate { it.path to it.readText() + it.lastModified() }

    /** As 1.4.1 put them (a folder an episode) and as they are put now; each with what is beside it, and nothing that isn't a whole video. */
    @Test fun bothLayouts() {
        put("One Piece/E89 Episode 89/[Grp] One Piece 1080p.mkv"); put("One Piece/E89 Episode 89/[Grp] One Piece 1080p.0.English.srt"); put("One Piece/E90 A name/v.mp4"); put("One Piece/E90 A name/audio/v audio.m4a")
        put("One Piece/E91/video.part"); put("One Piece/E91/size")
        put("Old film/Old.Film.2019.1080p.mkv")
        put("Anime/Mob Psycho 100/Mob Psycho 100 S02E03 Hole.mkv"); put("Anime/Mob Psycho 100/Mob Psycho 100 S02E03 Hole.1.Malay.srt"); put("Anime/Mob Psycho 100/Mob Psycho 100 S02E03 Hole audio.m4a"); put("Anime/Mob Psycho 100/Mob Psycho 100 S02E04.mp4"); put("Anime/Mob Psycho 100/Mob Psycho 100 S02E04.en.vtt")
        put("Movies/A film (2020)/A film (2020).mp4"); put("Movies/Coming/half.mp4"); put("Movies/Coming/x.part")
        put("Shows/Listed/S01E01 One/index.m3u8"); put("Shows/Listed/S01E01 One/vs0"); put("Shows/Listed/S01E01 One/vs1"); put("Shows/Listed/S01E01 One/extra.ts")
        put("Manga/M/Chapter 1/1.jpg"); put("Music/Artist/Song.m4a"); put("Novels/N/1.html"); put("loose.mp4"); put("k3j5h2g1f0d9/v.mp4")
        val got = found().associateBy { it.name }
        assertEquals(setOf("One Piece", "Old film", "Mob Psycho 100", "A film (2020)", "Listed"), got.keys)
        val op = got.getValue("One Piece"); assertFalse(op.film); assertNull(op.kind)
        assertEquals(listOf(Triple(null, 89, "Episode 89"), Triple(null, 90, "A name")), op.videos.map { Triple(it.season, it.number, it.name) })
        assertEquals(listOf("English"), op.videos[0].texts.map { it.lang }); assertEquals(listOf("v audio.m4a"), op.videos[1].audio.map { File(it).name })
        assertTrue(got.getValue("Old film").film)
        val mob = got.getValue("Mob Psycho 100"); assertEquals(listOf(Triple(2, 3, "Hole"), Triple(2, 4, null)), mob.videos.map { Triple(it.season, it.number, it.name) })
        assertEquals(listOf(listOf("Malay"), listOf("English")), mob.videos.map { v -> v.texts.map { it.lang } }); assertEquals(1, mob.videos[0].audio.size); assertEquals(0, mob.videos[1].audio.size)
        assertEquals(2020 to true, got.getValue("A film (2020)").let { it.year to it.film })
        assertEquals("index.m3u8", File(got.getValue("Listed").videos.single().path).name)
        // In a folder of the person's own (a computer's), only what is named as this app names it.
        assertEquals(setOf("Mob Psycho 100", "A film (2020)", "Listed"), found(strict = true).map { it.name }.toSet())
    }
    /** A private space's are never listed, nor said to be there; in it, only its own. */
    @Test fun spacesStayPrivate() {
        put("Anime/Secret [3fa2]/Secret S01E01.mp4"); put("Movies/Secret film [3fa2] (2)/x.mp4"); put("Old [3fa2]/S01E01/v.mp4"); put("Shows/Hidden/Hidden S01E01.mp4"); put("Shows/Hidden/.nomedia", ""); put("Shows/Seen/Seen S01E01.mp4")
        assertEquals(listOf("Seen"), found().map { it.name })
        assertEquals(setOf("Secret", "Secret film", "Old"), found("[3fa2]").map { it.name }.toSet())
        assertEquals(emptyList(), found("[ffff]"))
    }
    /** What is in the list stays exactly as it is, done, paused or failed, and no file is touched; only what is missing is added, once. */
    @Test fun neverOverwrites() = on {
        val t = Title("A show", "t", "P/S", poster = "http://p", type = "TvSeries")
        fun d(n: Int, state: Saved2, dir: String, path: String?) = Download("d$n", t, "Mine $n", 1, n, "e$n", state = state, dir = File(base, dir).path, path = path?.let { File(base, it).path }, bytes = 7, at = n.toLong(), texts = listOf(SavedText("English", "/x.srt")), quality = 720)
        put("Shows/A show/A show S01E01 Mine 1.mp4", "one"); put("Shows/A show/S01E02 Mine 2/v.mp4", "half"); put("Shows/A show/S01E03 Mine 3/v.mp4", "three")
        put("Shows/A show/A show S01E04 New.mp4", "four"); put("Shows/A show/A show S01E01 Copy.mkv", "again")
        val had = listOf(d(1, Saved2.Done, "Shows/A show/S01E01 Mine 1", "Shows/A show/A show S01E01 Mine 1.mp4").copy(loose = true), d(2, Saved2.Paused, "Shows/A show/S01E02 Mine 2", null), d(3, Saved2.Done, "Shows/A show/S01E03 Mine 3", "Shows/A show/S01E03 Mine 3/v.mp4").copy(film = true))
        files[DOWNS_FILE] = json.encodeToString(list, had)
        val s = ready(); delay(300); val before = s.downloads.all; val disk = tree()
        assertEquals("Back in Downloads: 1 title", s.downloads.find()); delay(300)
        assertEquals(before, s.downloads.all.filter { !it.found })
        val new = s.downloads.all.single { it.found }
        assertEquals(listOf(t, 4, "New", Saved2.Done), listOf(new.title, new.number, new.name, new.state)); assertEquals(disk, tree())
        // Again: nothing twice.
        assertEquals("No other downloads were found", s.downloads.find()); assertEquals(4, s.downloads.all.size)
        until("kept") { "A show S01E04" in files[DOWNS_FILE].orEmpty() }
        // The next start leaves them where they are.
        val after = ready(); delay(500); assertTrue(File(new.path!!).isFile); assertEquals(new.path, after.downloads.all.single { it.found }.path)
        // Taken away: its own file alone.
        after.downloads.remove(listOf(new.id)); until("gone") { !File(new.path!!).exists() }
        assertEquals(disk.keys - new.path!!, tree().keys)
    }
    /** An empty list, no connection: named by the folder; it plays, and once said which title it is, has its picture, and still plays by its old place. */
    @Test fun saidWhich() = on {
        put("One Piece/E89 Episode 89/v.mkv"); put("One Piece/E89 Episode 89/v.0.English.srt"); put("One Piece/E90 Episode 90/v.mkv")
        val s = ready(); assertTrue(s.downloads.find().startsWith("Back in Downloads: 1 title. "))
        val old = s.downloads.all[0]; assertEquals("One Piece" to DIRECT, old.title.let { it.name to it.source }); assertEquals(1, s.downloads.all.map { it.title.key }.distinct().size)
        assertEquals("file://" + old.path, s.downloads.local(old.title, old.data)!!.links.single().url); assertEquals("English", s.downloads.local(old.title, old.data)!!.subtitles.single().lang)
        val t = Title("ONE PIECE", "21", ANILIST, poster = "http://pic", type = "Anime")
        s.downloads.retitle(old.title.key, t)
        assertTrue(s.downloads.all.all { it.title == t && !it.film }); assertNotNull(s.downloads.local(old.title, old.data)); assertIs<Screen.Play>(s.downloads.play(s.downloads.all[0]))
    }
    /** Moved to a folder of the person's own with the rest, those found play on and aren't found again; in that folder what isn't named as the app names it isn't taken for a download. */
    @Test fun inAChosenFolder() = on {
        put("One Piece/E89 Episode 89/v.mkv"); put("Shows/B/B S01E01.mp4"); put("Movies/A film/A film.mp4")
        File(card, "Movies/Home video/birthday.mp4").apply { parentFile.mkdirs(); writeText("mine") }; File(card, "Holiday/beach.mp4").apply { parentFile.mkdirs(); writeText("mine") }
        val lost = File(card, "Anime/C/C S01E02 Two.mkv").apply { parentFile.mkdirs(); writeText("video") }
        val s = ready(); s.downloads.find(); val d = s.downloads
        assertEquals(setOf("One Piece", "B", "A film", "C"), d.all.map { it.title.name }.toSet()); assertEquals(lost.path, d.all.single { it.title.name == "C" }.path)
        val before = d.all.associateBy { it.id }
        d.moveTo(s.platform.places().last()); until("moving") { d.moving != null || s.notice == "Downloads moved" }; until("moved") { d.moving == null && s.notice == "Downloads moved" }
        assertEquals(before.keys, d.all.map { it.id }.toSet())
        assertTrue(d.all.all { it.path!!.startsWith(card.path + "/") && File(it.path!!).isFile && d.local(it.title, it.data) != null })
        assertTrue(File(card, "Movies/Home video/birthday.mp4").isFile && File(card, "Holiday/beach.mp4").isFile)
        assertEquals("No other downloads were found", d.find()); assertEquals(4, d.all.size)
        // The next start: all still there.
        until("kept") { card.path in files[DOWNS_FILE].orEmpty() && base.path !in files[DOWNS_FILE].orEmpty().replace("file://" + base.path, "") }
        assertEquals(4, ready().downloads.all.size)
    }
    /** After it was installed again Android hides them until it is asked: asked only where nothing is seen. */
    @Test fun asksOnlyWhenNeeded() = on {
        put("Shows/B/B S01E01.mp4"); asks = true
        val s = ready(); s.downloads.find(); assertEquals(0, asked); assertEquals(1, s.downloads.all.size)
        put("Shows/C/C S01E01.mp4"); hidden = true
        s.downloads.find(); assertEquals(1, asked); assertEquals(2, s.downloads.all.size)
    }
    /** The list lost, or one entry of it not to be read: the copy, or the rest, comes back. */
    @Test fun listHasACopy() = on {
        val v = put("Movies/A film/A film.mp4"); val d = Download("a", Title("A film", "f", "P/S", type = "Movie"), null, null, null, "x", state = Saved2.Done, dir = v.parent, path = v.path, film = true)
        files[DOWNS_FILE] = json.encodeToString(list, listOf(d)); val s = ready(); s.downloads.keepLast(); assertTrue("A film" in files[DOWNS_LAST].orEmpty())
        files[DOWNS_FILE] = "\u0000\u0000"; assertEquals(listOf("a"), ready().downloads.all.map { it.id })
        files[DOWNS_FILE] = json.encodeToString(list, listOf(d)).dropLast(1) + ",{\"id\":3}]"; assertEquals(listOf("a"), ready().downloads.all.map { it.id })
        files[DOWNS_FILE] = "[]"; assertEquals(0, ready().downloads.all.size)
    }
    @Test fun whichEpisode() {
        fun e(s: Int?, n: Int, data: String) = Episode("x", s, n, data, null, null, null)
        val d = Download("i", Title("t", "u", "s"), null, null, 5, "f")
        assertEquals("b", sameEpisode(d, listOf(e(1, 4, "a"), e(1, 5, "b")))?.data)
        assertEquals("c", sameEpisode(d.copy(season = 2), listOf(e(1, 5, "b"), e(2, 5, "c")))?.data)
        assertNull(sameEpisode(d.copy(season = 3), listOf(e(1, 5, "b"), e(2, 5, "c"))))
    }
}
