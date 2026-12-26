package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** What a device has, as a test says it. */
internal class FakeVideos(var here: DeviceList, override val all: Boolean = true, override val adds: Boolean = false, override var asks: Boolean = false, override val bins: Boolean = false) : DeviceFiles {
    var allows = true; var deletes = true; val deleted = mutableListOf<String>(); val forgot = mutableListOf<String>(); var adding: String? = null; var settings = 0; var peeked = 0
    override suspend fun allow(): Boolean { if (allows) asks = false; return allows }
    override fun openSettings(): Boolean { settings++; return true }
    override suspend fun list() = here
    override fun addFolder(onAdded: (String?) -> Unit) = onAdded(adding)
    override suspend fun forgetFolder(id: String) { forgot += id; here = DeviceList(here.folders.filter { it.id != id }, here.videos.filter { !it.path.startsWith("$id/") }) }
    override suspend fun peek(v: DeviceVideo, picture: String): Long? { peeked++; return null }
    override suspend fun delete(v: DeviceVideo): Boolean { if (deletes) deleted += v.path; return deletes }
    companion object {
        fun video(path: String, mb: Long = 100, at: Long = 1_766_000_000_000, minutes: Long = 10) = DeviceVideo(path, "file://$path", path, path.substringBeforeLast('/'), path.substringAfterLast('/'), mb * 1_000_000, at, minutes * 60_000)
        fun of(vararg v: DeviceVideo) = DeviceList(v.map { it.dir }.distinct().map { VideoFolder(it, it.substringAfterLast('/')) }, v.toList())
    }
}

/** Downloads › On device: the person's own videos, kept to the device. */
class DeviceVideosTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("own", "").let { it.delete(); it.mkdirs(); it.canonicalFile }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val a = FakeVideos.video("/m/Camera/a.mp4", 300, 3000); private val b = FakeVideos.video("/m/Camera/Trip 10.mp4", 100, 2000); private val c = FakeVideos.video("/m/Camera/Trip 2.mp4", 200, 1000); private val d = FakeVideos.video("/m/Movies/Dune.mkv", 900, 500, 120)
    private val fake = FakeVideos(FakeVideos.of(a, b, c, d))
    @AfterTest fun shut() { scope.cancel(); pool.close(); dir.deleteRecursively() }
    private fun store(): Store { val real = DesktopPlatform(dir, dir, scope)
        return Store(object : Platform by real {
            override val deviceFiles get() = fake
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String) = """{"id":1,"result":{}}"""
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = throw java.io.IOException("offline")
            override suspend fun fetch(url: String): String = throw java.io.IOException("offline")
        }, scope) }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { withTimeout(50_000) { f() } } }
    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(8000) { while (!f()) delay(10) } ?: fail(why) }
    private suspend fun ready(): Store { val s = store(); s.start(); until("read") { s.downloads.ready }; s.deviceVideos.refresh(); return s }

    @Test fun whatIsAVideo() {
        val l = videosAmong("id", "/r", listOf("a.mp4", "In/b.MKV", "In/b.srt", "In/._b.mkv", ".trash/x.mp4", "No/.nomedia", "No/c.mp4", "No/In/c.mp4", "Nope/c.mp4", "Hls/i.m3u8", "Hls/1.ts", "Photos.photoslibrary/o/v.mov", "empty.mp4", "note.txt")
            .map { FoundFile("/r/$it", if (it == "empty.mp4") 0 else 9, 5) } + FoundFile("/rest/z.mp4", 9, 5)) { "u:$it" }
        assertEquals(listOf("id/a.mp4", "id/In/b.MKV", "id/Nope/c.mp4"), l.map { it.id })
        assertEquals("id" to "id/In", l[0].dir to l[1].dir); assertEquals("/r/In/b.MKV" to "u:/r/In/b.MKV", l[1].path to l[1].url)
        // Windows' own strokes.
        assertEquals(listOf("C:\\V/In/b.mp4" to "C:\\V/In"), videosAmong("C:\\V", "C:\\V", listOf(FoundFile("C:\\V\\In\\b.mp4", 9, 5))) { it }.map { it.id to it.dir })
    }
    @Test fun subtitlesBesideIt() = assertEquals(listOf("/r/Dune.en.srt", "/r/Dune.srt"), subtitlesBeside("/r/Dune.mkv", listOf("/r/Dune.mkv", "/r/Dune.srt", "/r/Dune.en.srt", "/r/Dune 2.srt", "/r/Dune.txt")) { it }.map { it.url })
    @Test fun inOrder() { assertEquals(listOf("part 1", "Part 2", "Part 10", "Part 010b"), listOf("Part 10", "Part 010b", "Part 2", "part 1").sortedWith(::byNumbers)); assertTrue(byNumbers("a", "a") == 0) }

    @Test fun shownAndSorted() = on {
        val v = ready().deviceVideos
        assertEquals(listOf("Camera", "Movies"), v.folders().map { it.name })
        assertEquals(listOf(a, b, c), v.videosIn("/m/Camera"))
        v.sort(DeviceSort.Name); assertEquals(listOf(a, c, b), v.videosIn("/m/Camera"))
        v.sort(DeviceSort.Length); assertEquals(d, v.sorted(v.videos()).first()); assertEquals(listOf("Movies", "Camera"), v.folders().map { it.name })
        assertEquals(listOf(c), v.find("trip 2")); assertEquals(listOf(d), v.find("MOVIES dune")); assertEquals(emptyList(), v.find(" "))
        v.hide("/m/Camera"); assertEquals(listOf(d), v.videos()); assertEquals(emptyList(), v.find("trip")); v.show("/m/Camera"); assertEquals(4, v.videos().size)
    }

    /** Its place is kept here, by profile, across a restart; and nowhere else: not in what was watched, what syncs or a backup. */
    @Test fun keptHereOnly() = on {
        val s = ready(); val v = s.deviceVideos; val before = s.saved
        val p = v.play(b); assertTrue(p.title.onDevice); assertEquals(1, p.index); assertEquals(listOf("a", "Trip 10", "Trip 2"), p.episodes.map { it.name }); assertTrue(p.episodes.all { it.number == null })
        s.watchedIn(p, p.episodes[1], 240_000, 600_000)
        assertEquals(listOf(b), v.going()); assertEquals(360_000, v.leftMs(b)); assertEquals(.4f, v.part(b))
        assertEquals(before, s.saved, "nothing of it among what the app keeps"); assertTrue(s.saved.history.none { it.title.source == DIRECT })
        assertFalse(files.filterKeys { it != DEVICE_FILE }.values.any { "Trip 10" in it }); assertFalse("Trip 10" in s.backup())
        until("written") { files[DEVICE_FILE]?.contains("Trip 10") == true }
        val again = ready().deviceVideos; assertEquals(listOf(b), again.going())
        assertEquals(240_000, again.play(b).startMs); assertEquals(0, again.play(b, start = true).startMs)
        // To its end: watched, and out of Keep watching.
        again.watched(p.episodes[1], 599_000, 600_000); assertEquals(emptyList(), again.going()); assertEquals(1f, again.part(b)); again.setWatched(b, false); assertEquals(0f, again.part(b))
        assertEquals(listOf("file:///m/Camera/Trip 10.mp4"), again.streams(b.id).links.map { it.url }); assertFailsWith<ServerError> { again.streams("/m/Camera/none.mp4") }
    }

    @Test fun deletedOrNot() = on {
        val s = ready(); val v = s.deviceVideos; v.watched(v.play(b).episodes[1], 240_000, 600_000)
        fake.deletes = false; v.delete(b); until("said") { s.notice != null }; assertEquals("It couldn't be deleted", s.notice); assertTrue(b in v.videos()); assertEquals(listOf(b), v.going())
        fake.deletes = true; v.delete(b); until("gone") { b !in v.videos() }; assertEquals(listOf(b.path), fake.deleted); assertEquals(emptyList(), v.going()); until("said") { s.notice == "Deleted" }
    }
    @Test fun refusedThenAllowed() = on {
        fake.asks = true; fake.allows = false; val v = ready().deviceVideos; assertTrue(v.asks); assertNull(v.list); assertFalse(v.kept.refused)
        v.allow(); until("refused") { v.kept.refused }; fake.asks = false; v.refresh(); assertFalse(v.asks || v.kept.refused); assertEquals(4, v.videos().size)
    }
    /** A folder that is elsewhere now takes its videos' places with it. */
    @Test fun foundElsewhere() = on {
        val v = ready().deviceVideos; v.watched(v.play(d).episodes[0], 1_200_000, 7_200_000)
        val moved = FakeVideos.video("/usb/Films/Dune.mkv", 900, 500, 120); fake.here = FakeVideos.of(moved); fake.adding = "/usb/Films"
        v.addFolder("/m/Movies"); until("moved") { v.going() == listOf(moved) }; assertEquals(listOf("/m/Movies"), fake.forgot)
    }

    /** A computer's folder with real files: found, a frame and its length by the player's own mpv, subtitles beside it, another folder added and taken out. */
    @Test fun realFolder() = on {
        val home = File(dir, "Movies").apply { mkdirs() }; val other = File(dir, "Other").apply { mkdirs() }
        val clip = File(home, "Trip/Boat ride.mp4").apply { parentFile.mkdirs() }
        val made = runCatching { ProcessBuilder("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc=s=1280x720:r=25:d=8", "-pix_fmt", "yuv420p", clip.path).inheritIO().start().waitFor() == 0 }.getOrDefault(false)
        if (!made) return@on println("no ffmpeg: not tried")
        File(home, "Trip/Boat ride.en.srt").writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n"); clip.copyTo(File(other, "x.mp4"))
        val p = DesktopPlatform(dir, dir, scope); val f = DesktopVideos(p, home, File(dir, "folders.txt"), scope) { it(other) }
        val v = f.list().videos.single(); assertEquals("${home.path}/Trip", v.dir); assertEquals(1, f.subtitles(v).size)
        File("../desktopApp/native/macos").canonicalFile.takeIf { System.getProperty("streamlah.native") == null && File(it, "libmpv.dylib").exists() }?.let { System.setProperty("streamlah.native", it.path) }
        if (JvmMpv.make()?.also { it.end() } != null) {
            val out = File(dir, "pictures/p.jpg"); val ms = assertNotNull(f.peek(v, out.path), "no frame"); assertTrue(ms in 7_500..8_500, "$ms")
            val img = javax.imageio.ImageIO.read(out); assertEquals(480 to 270, img.width to img.height); assertTrue((0 until 480 step 40).map { img.getRGB(it, 60) }.distinct().size > 4, "one colour"); assertEquals(1, out.parentFile.listFiles()!!.size)
            // Filmed with the phone upright, on its other side and on its head: turned as its own player turns it (each ended the app, or stood on its head).
            fun turned(by: String) = File(dir, "up$by.mp4").also { ProcessBuilder("ffmpeg", "-v", "error", "-display_rotation", by, "-i", clip.path, "-c", "copy", it.path).start().waitFor() }
            for (by in listOf("90", "270", "180")) {
                val up = turned(by); assertNotNull(f.peek(FakeVideos.video(up.path), out.path)); val got = javax.imageio.ImageIO.read(out)
                val png = File(dir, "up$by.png"); ProcessBuilder("ffmpeg", "-v", "error", "-ss", "0.8", "-i", up.path, "-frames:v", "1", "-vf", "scale=${got.width}:${got.height}", png.path).start().waitFor(); val want = javax.imageio.ImageIO.read(png)
                assertEquals(by != "180", got.height > got.width, by)
                fun apart(a: Int, b: Int) = listOf(0, 8, 16).sumOf { kotlin.math.abs((a shr it and 255) - (b shr it and 255)) }
                val far = (0 until got.width step 9).flatMap { x -> (0 until got.height step 9).map { y -> apart(got.getRGB(x, y), want.getRGB(x, y)) } }.average(); assertTrue(far < 60, "$by: $far apart")
            }
        } else println("no mpv: no frame tried")
        var told: String? = null; f.addFolder { told = it }; until("added") { told == other.path }
        assertEquals(listOf(false, true), f.list().folders.map { it.own }); assertEquals(2, f.list().videos.size)
        other.renameTo(File(dir, "Away")); assertFalse(f.list().folders.last().there); f.forgetFolder(other.path); assertEquals(1, f.list().folders.size)
    }

    /** The computer's own player on videos filmed upright, on their head and lying down, one after another: each in its shape, none ending the app. */
    @Test fun filmedUpright() {
        val native = File("../desktopApp/native/macos").canonicalFile; if (!File(native, "libmpv.dylib").exists() || !System.getProperty("os.name").startsWith("Mac")) return println("no mpv: not tried")
        System.setProperty("streamlah.native", native.path)
        val lying = File(dir, "0.mp4"); if (runCatching { ProcessBuilder("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc=s=640x360:r=25:d=20", "-pix_fmt", "yuv420p", lying.path).start().waitFor() }.getOrNull() != 0) return println("no ffmpeg: not tried")
        fun turned(by: Int) = File(dir, "$by.mp4").also { ProcessBuilder("ffmpeg", "-v", "error", "-display_rotation", "$by", "-i", lying.path, "-c", "copy", it.path).start().waitFor() }
        on {
            val p = mpvVideo(okhttp3.OkHttpClient(), File(dir, "cache"), 0, false); p.size(640, 360); p.look(Prefs(volume = 0))
            for ((f, wide) in listOf(turned(90) to 9f / 16, lying to 16f / 9, turned(270) to 9f / 16, turned(180) to 16f / 9)) {
                p.open(Stream("own", f.toURI().toString(), 0, "VIDEO", emptyMap(), false, plain = true), emptyList(), 0, false, 0)
                until("${f.name} shown") { p.showing && p.frame != null && kotlin.math.abs(p.ratio - wide) < .02f }
            }
            p.release()
        }
    }
}
