package com.streamlah

import coil3.disk.DiskCache
import kotlinx.coroutines.*
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class KeptPicturesTest {
    private val dir: File = Files.createTempDirectory("pictures").toFile()
    private fun cache() = DiskCache.Builder().directory(dir.toOkioPath()).maxSizeBytes(1_000_000).build()
    private fun DiskCache.put(key: String) = openEditor(key)!!.let { e -> fileSystem.write(e.metadata) { writeUtf8("m") }; fileSystem.write(e.data) { writeUtf8("picture") }; e.commit() }
    private fun DiskCache.has(key: String) = openSnapshot(key)?.also { it.close() } != null
    /** A picture's two files that the list hasn't, as an app ended (or a second one open) leaves them. */
    private fun stray(name: String, ageMs: Long) = listOf(0, 1).map { File(dir, name.repeat(64) + ".$it").apply { writeText("left over"); setLastModified(System.currentTimeMillis() - ageMs) } }

    @AfterTest fun gone() { dir.deleteRecursively() }

    @Test fun leftOversGoAndTheRestStays() {
        val c = cache(); c.put("one"); c.put("two"); c.remove("two")
        val old = stray("a", 7_200_000); val new = stray("b", 0); val other = File(dir, "notes.txt").apply { writeText("x"); setLastModified(1000) }
        val before = c.bytes(); assertTrue(before > c.size)
        c.sweep(System.currentTimeMillis() - 3_600_000)
        assertTrue(old.none { it.exists() }); assertTrue(new.all { it.exists() }); assertTrue(other.exists())
        assertTrue(c.has("one")); assertFalse(c.has("two"))
        // Opened again, it is as it was.
        c.shutdown(); assertTrue(cache().has("one"))
    }

    @Test fun clearedIsEmpty() {
        val c = cache(); c.put("one"); stray("a", 0)
        c.empty()
        assertEquals(0, c.bytes()); assertFalse(c.has("one"))
        c.put("three"); assertTrue(c.has("three"))
    }

    @Test fun withoutItsListNothingIsTouched() {
        val old = stray("a", 7_200_000)
        cache().sweep(System.currentTimeMillis())
        assertTrue(old.all { it.exists() })
    }

    /** Pieces of what sync brings: gone once done with, the emptied ones of before as the app starts; one with something in it waits on. */
    @Test fun syncPiecesGo() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Unconfined); val p = DesktopPlatform(dir, dir, scope)
        val empty = File(dir, "syncpart-ab-0.txt").apply { writeText("") }; val waits = File(dir, "syncpart-cd-0.txt").apply { writeText("piece") }
        val other = File(dir, "notes.txt").apply { writeText("") }
        Store(object : Platform by p { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(503, ByteArray(0)) }, scope).start().join()
        assertFalse(empty.exists()); assertEquals("piece", waits.readText()); assertTrue(other.exists())
        p.dropPart(waits.name); assertFalse(waits.exists())
        p.dropPart("syncpart-none-0.txt"); assertFalse(File(dir, "syncpart-none-0.txt").exists())
        scope.cancel()
    }

    /** Clear cache takes pictures, pages read online Home's kept rows and streamed video, and nothing else; an add-on taken away takes its rows. */
    @Test fun clearCacheKeepsWhatIsThePersons() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val pics = cache(); pics.put("one")
        val real = DesktopPlatform(dir, dir, scope)
        var video = 5_000L
        val shelf = object : VideoShelf {
            override val there get() = video > 0
            override fun owners() = if (video > 0) mapOf("a" to System.currentTimeMillis()) else emptyMap()
            override fun drop(owners: Set<String>) { if ("a" in owners) video = 0 }
            override fun drop(owner: String, before: Long) {}; override fun used() = video
            override fun most(bytes: Long) {}
            override fun free() = 100_000_000_000L
            override fun finished() = emptySet<String>()
            override fun finished(owners: Set<String>) {}
        }
        val videos = VideoCache(shelf, scope, Dispatchers.Unconfined, System::currentTimeMillis)
        val p = object : Platform by real {
            override val videoCache get() = videos
            override suspend fun pictureBytes() = pics.bytes()
            override suspend fun clearPictures() = pics.empty()
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = Answer(503, ByteArray(0))
        }
        val a = Addon("https://add.on", "One", catalogs = listOf(AddonCatalog("movie", "top", "Top")))
        File(dir, "saved.json").writeText(kotlinx.serialization.json.Json.encodeToString(Saved(addons = listOf(a))))
        val s = Store(p, scope); s.start().join()
        fun file(name: String) = File(dir, name).apply { parentFile.mkdirs(); writeText("{}") }
        val goes = listOf("manga-pages/a.jpg", "engine/cache/manga-pages/b.jpg", "cache/home-123.json", "cache/home--5.json").map(::file)
        val stays = listOf("downloads/1/film.mp4", "plugins/x.cs3", "subtitles/a.srt", "cache/episodes.json", "home.json").map(::file)
        assertTrue(s.cacheBytes() > 5_000)
        s.clearCache()
        assertTrue(goes.none { it.exists() }, goes.filter { it.exists() }.toString()); assertTrue(stays.all { it.exists() }); assertEquals(0, s.cacheBytes()); assertEquals(0, video)
        val id = s.sources.single { it.addon == a.base }.id
        val rows = file("cache/home-${id.hashCode()}.json"); val others = file("cache/home-77.json")
        s.removeAddon(a)
        withTimeout(5_000) { while (rows.exists()) delay(20) }
        assertTrue(others.exists())
        scope.cancel()
    }
}
