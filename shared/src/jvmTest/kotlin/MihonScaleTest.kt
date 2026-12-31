package com.streamlah

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/**
 * A Komikku-sized backup (Discord, Du5ht: 1,590 titles, nine categories, half of them of sources not installed here) imported
 * with sync on: Android said Streamlah isn't responding. Each title went through every extension of the lists added (here
 * 1,200), and sync copied all that was waiting to go and wrote it out again for each title.
 */
class MihonScaleTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Fake(real: Platform, val files: HashMap<String, String>) : Platform by real {
        override suspend fun read(name: String) = files[name]
        var syncWrites = 0
        override suspend fun write(name: String, text: String) { if (name == "sync.json") syncWrites++; files[name] = text }
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer =
            Answer(200, (if ("/v1/changes" in url) """{"seq":0,"entries":[]}""" else "{}").encodeToByteArray())
        override suspend fun manga(request: String): String =
            if ("\"load\"" in request) """{"result":{"sources":[{"id":"9","name":"Asura Scans","lang":"en"}]}}""" else """{"error":"offline"}"""
    }

    @Test fun largeImport() = runBlocking {
        val files = HashMap<String, String>()
        val plugins = (0 until 1200).map { PluginInfo("p$it", "Tachiyomi: Source number $it (EN)", "p$it.apk", tvTypes = listOf("Manga")) }
        files["saved.json"] = Json.encodeToString(Saved.serializer(), Saved(repos = listOf(Repo("https://k/index.min.json", "Keiyoushi", plugins = plugins, manga = true))))
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), files)
        val store = Store(fake, scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        assertNull(store.sync.create())
        val cats = (1..9).map { "Category $it" }
        val manga = (0 until 1600).map { i ->
            val chapters = (1..120).map { n -> MihonBackup.Chapter("/m$i/c/$n", "Chapter $n", n <= 90, 0, n.toFloat()) }
            MihonBackup.Manga(if (i % 2 == 0) "9" else "${1000 + i % 40}", "/m/$i", "Title $i", "https://x/$i.jpg", true, i.toLong(), chapters,
                listOf(cats[i % 9]), mapOf("/m$i/c/90" to 1000L + i))
        }
        val b = MihonBackup(manga, cats, (0 until 40).associate { "${1000 + it}" to "Gone source $it" } + ("9" to "Asura Scans"), emptyList())
        val writes = fake.syncWrites
        val t0 = System.nanoTime()
        store.importMihon(Store.MihonPlan(b, emptyList(), 0), say = false)
        println("Imported in ${(System.nanoTime() - t0) / 1_000_000} ms, sync.json written ${fake.syncWrites - writes} times")
        val s = store.saved
        assertEquals(1600, s.library.size)
        // All of its history too, and Keep reading made of it without holding a screen.
        assertEquals(1600, s.history.size)
        val took = (1..5).minOf { val t1 = System.nanoTime(); assertEquals(1600, store.watchingIn(Media.Manga, true).size); (System.nanoTime() - t1) / 1_000_000 }
        println("Keep reading made in $took ms"); assertTrue(took < 300, "$took ms")
        assertEquals(800, s.library.count { goneMihonId(it.source) != null })
        assertEquals(cats.toSet(), s.collections.map { it.name }.toSet())
        assertTrue(s.collections.all { it.items.size in 177..178 })
        assertTrue(s.library.all { t -> s.marks[t.key].orEmpty().count { it.value == 1f } == 90 })
        // Once a part, not once a title.
        assertTrue(fake.syncWrites - writes < 100, "${fake.syncWrites - writes}")
        // Its posters looked up, its saves: not left going under the tests after it.
        scope.cancel()
    }

    /**
     * The backup read and matched before its page shows (Shadow Monarch: not responding for a minute after "One moment"): 120 sources
     * among 3,000 extensions, 2,000 titles of 300 chapters. The thread that asked, a phone's screen's, is never held long.
     */
    @Test fun planLeavesTheScreen() {
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        runBlocking(one) {
            val s1 = CoroutineScope(one); val files = HashMap<String, String>()
            val plugins = (0 until 3000).map { PluginInfo("p$it", "Tachiyomi: Source number $it (EN)", "p$it.apk", tvTypes = listOf("Manga"), nsfw = it % 7 == 0) }
            files["saved.json"] = Json.encodeToString(Saved.serializer(), Saved(repos = listOf(Repo("https://k/index.min.json", "Keiyoushi", plugins = plugins, manga = true))))
            val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), s1), files), s1)
            store.start().join()
            // The backup as its file says it: protobuf, by hand.
            fun varint(o: java.io.ByteArrayOutputStream, v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { o.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; o.write(x.toInt()) }
            fun bytes(o: java.io.ByteArrayOutputStream, n: Int, b: ByteArray) { varint(o, ((n shl 3) or 2).toLong()); varint(o, b.size.toLong()); o.write(b) }
            fun num(o: java.io.ByteArrayOutputStream, n: Int, v: Long) { varint(o, (n shl 3).toLong()); varint(o, v) }
            val root = java.io.ByteArrayOutputStream()
            for (i in 0 until 2000) bytes(root, 1, java.io.ByteArrayOutputStream().also { m ->
                num(m, 1, 5000L + i % 120); bytes(m, 2, "/m/$i".encodeToByteArray()); bytes(m, 3, "Title $i".encodeToByteArray()); num(m, 100, 1)
                for (c in 1..300) bytes(m, 16, java.io.ByteArrayOutputStream().also { o -> bytes(o, 1, "/m/$i/$c".encodeToByteArray()); bytes(o, 2, "Chapter $c".encodeToByteArray()); num(o, 4, 1) }.toByteArray())
            }.toByteArray())
            for (k in 0 until 120) bytes(root, 101, java.io.ByteArrayOutputStream().also { o -> bytes(o, 1, "Source number ${k * 9} (EN)".encodeToByteArray()); num(o, 2, 5000L + k) }.toByteArray())
            var longest = 0L; var last = System.nanoTime()
            val beat = launch { while (true) { val now = System.nanoTime(); longest = maxOf(longest, now - last); last = now; delay(5) } }
            val t0 = System.nanoTime()
            val plan = store.planMihon(root.toByteArray())!!
            yield(); beat.cancel()
            println("Planned in ${(System.nanoTime() - t0) / 1_000_000} ms, the screen held ${longest / 1_000_000} ms at most")
            assertNotNull(plan.nsfw); assertTrue(plan.install.isNotEmpty())
            assertTrue(longest < 200_000_000, "${longest / 1_000_000} ms")
            s1.cancel()
        }
        one.close()
    }
}
