package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A clock set ahead for a season's frame, then back, over several starts (jeckson): nothing but the frames goes. */
class ClockWipeTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val dir = File.createTempFile("clock", "").let { it.delete(); it.mkdirs(); it }
    @AfterTest fun end() { pool.close(); dir.deleteRecursively() }
    private var ahead = 0L
    private fun <T> open(f: suspend (Store) -> T): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + pool); val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real { override fun now() = System.currentTimeMillis() + ahead; override suspend fun fetch(url: String): String = throw Exception("offline") }
        withContext(pool) { val s = Store(p, scope); s.start().join(); val r = f(s); delay(600); s.leaving(); r }.also { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }
    @Test fun nothingGoes() {
        val lib = (1..5).map { Title("T$it", "https://x/$it", "Src/Src", type = "Movie") }
        val file = File(dir, "downloads/Film/Film.mp4").apply { parentFile.mkdirs(); writeText("video") }
        val down = Download("d1", lib[0], "Film", null, null, "x", state = Saved2.Done, dir = file.parent, path = file.path, film = true)
        val j = kotlinx.serialization.json.Json
        File(dir, "saved.json").writeText(j.encodeToString(Saved.serializer(), Saved(library = lib, history = lib.map { Progress(it, "d", positionMs = 1000, durationMs = 5000, at = System.currentTimeMillis()) })))
        File(dir, "downloads.json").writeText(j.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(down)))
        val day = 86_400_000L
        for ((n, d) in listOf(0L, 60 * day, 365 * day, 3650 * day, -4000 * day, 0L).withIndex()) {
            ahead = d
            // As the versions before did: the season by the device's clock; then as now, by the server's.
            val christmas = java.time.Instant.parse("2027-12-24T12:00:00Z").toEpochMilli()
            open { s -> s.frames.seasons(christmas); s.frames.earn(); assertTrue(s.frames.look().earned.keys.any { "blossom" in it || "christmas" in it }, s.frames.look().earned.keys.toString()) }
            // The server's day heard: a day in no season.
            open { s -> s.frames.seasons(java.time.Instant.parse("2026-12-15T12:00:00Z").toEpochMilli()); s.frames.earn(); assertTrue(s.frames.look().earned.keys.none { "christmas" in it }, s.frames.look().earned.keys.toString()) }
            open { s -> assertEquals(5, s.saved.library.size, "library at step $n"); assertEquals(5, s.saved.history.size, "history at step $n"); assertEquals(1, s.downloads.all.size, "downloads at step $n") }
        }
        assertTrue(file.exists())
    }
}
