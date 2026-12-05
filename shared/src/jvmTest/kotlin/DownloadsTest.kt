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
    private val names = java.util.Collections.synchronizedList(ArrayList<String>())
    private val dir = File.createTempFile("down", "").let { it.delete(); it.mkdirs(); it }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override val metered get() = metered2
            override fun places() = listOf(KeepPlace(dir.path, "Here", shared))
            override suspend fun engine(request: String) = when {
                "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"A","url":"http://a/v.mp4","quality":1080,"type":"VIDEO"},{"name":"B","url":"http://b/v.m3u8","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
                else -> """{"id":1,"result":{}}"""
            }
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
                begun += "${stream.name} ${dir.takeLast(4)}"; names += name; fail?.let { throw it }
                told(5, 10, .5f); gates.getOrPut(dir) { CompletableDeferred() }.await()
                val f = File(dir).also { it.mkdirs() }.resolve("video.mp4"); f.writeText("video"); return f.path
            }
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(5000) { while (!f()) delay(10) } ?: fail(why) }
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
    }
    @Test fun others() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        fail = SaveError("copy protected"); d.add(mine, listOf(e(1)), false, null, 0); until("failed") { d.all[0].state == Saved2.Failed }
        assertEquals(listOf("A", "B"), begun.map { it.take(1) }); assertEquals("copy protected", d.all[0].why)
        fail = null; begun.clear(); metered2 = true; d.resume(d.all[0].id); delay(150); assertTrue(begun.isEmpty()); assertEquals("Waiting for Wi-Fi", d.all[0].why)
    }
    // In a place others see, as people would name them; a film of the same name not over the show's.
    @Test fun folders() = on {
        shared = true
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1), e(2)), false, null, 720)
        assertEquals(listOf("$dir/A show/S01E01 Ep", "$dir/A show/S01E02 Ep"), d.all.map { it.dir })
        d.add(Title("A show", "f", mine.source), listOf(Episode("A show", null, null, "f", null, null, null)), true, null, 720)
        assertEquals("$dir/A show (2)", d.all[2].dir)
        until("begun") { names.size >= 2 }; assertTrue("A show S01E01 Ep" in names, "$names")
        // The title's folder goes with its last episode, and not before.
        d.remove(listOf(d.all[0].id)); until("one gone") { !File("$dir/A show/S01E01 Ep").exists() }; assertTrue(File("$dir/A show").isDirectory)
        d.remove(listOf(d.all[0].id)); until("the title's folder gone") { !File("$dir/A show").exists() }
    }
}
