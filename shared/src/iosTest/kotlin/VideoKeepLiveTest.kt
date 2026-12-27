package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.*
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.posix.getenv
import kotlin.test.*

/** The iPhone's video cache over real sockets: KEPT=<address of a file whose server sends parts>, SIMCTL_CHILD_KEPT in a simulator. */
class VideoKeepLiveTest {
    @OptIn(ExperimentalForeignApi::class)
    @Test fun kept() {
        val url = getenv("KEPT")?.toKString() ?: return
        runBlocking {
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kept-test"; FileSystem.SYSTEM.deleteRecursively(dir)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            suspend fun keep() = IosKeep(dir, scope).also { it.rules.limit(500_000_000); withTimeout(8000) { while (!it.rules.on) delay(20) } }
            suspend fun get(u: String, range: String) = withTimeout(40_000) { Net.ask(Net.request(u, mapOf("Range" to range))).let { it.code to it.data.toBytes() } }
            val far = get(url, "bytes=0-").second; println("kept: ${far.size} bytes there")
            val k = keep(); val u = k.through(url, "own", false, "https://far.example/film")!!
            get(u, "bytes=5000000-5999999").let { (c, b) -> assertEquals(206, c); assertContentEquals(far.copyOfRange(5_000_000, 6_000_000), b) }
            assertContentEquals(far, get(u, "bytes=0-").second)
            (0 until 8).map { i -> async(Dispatchers.Default) { val from = i * 1_000_003; assertContentEquals(far.copyOfRange(from, far.size), get(u, "bytes=$from-").second) } }.awaitAll()
            assertEquals(far.size.toLong(), k.rules.used())
            // The app started anew, and the server unreachable: all of it from the disk.
            val again = keep().through("http://127.0.0.1:9/film", "own", false, "https://far.example/film")!!
            assertContentEquals(far, get(again, "bytes=0-").second)
            k.rules.limit(0); withTimeout(8000) { while (k.rules.used() > 0) delay(50) }
            scope.cancel()
        }
    }
}
