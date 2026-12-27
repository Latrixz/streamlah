package com.streamlah

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.*

/** The app's update: only what changed comes down, and it goes on where it stopped. */
class UpdateFetchTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "update-fetch-${System.nanoTime()}").apply { mkdirs() }
    private val servers = ArrayList<HttpServer>()
    @AfterTest fun over() { servers.forEach { it.stop(0) }; dir.deleteRecursively() }

    /** [file] served as a release's is; [cut] bytes at most each time, then the connection drops; [ranges] false: always all of it; [odd]: as streamlah-get once said its pieces. */
    private inner class Serving(val file: File, val cut: Long = Long.MAX_VALUE, val ranges: Boolean = true, val odd: Boolean = false, var down: Boolean = false) {
        val sent = AtomicLong(); @Volatile var asked = 0
        private val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                asked++
                try {
                    if (down) { x.sendResponseHeaders(503, -1); return@createContext }
                    val m = Regex("bytes=(\\d+)-(\\d*)").find(x.requestHeaders.getFirst("Range").orEmpty()).takeIf { ranges }
                    val from = m?.groupValues?.get(1)?.toLong() ?: 0L; val to = m?.groupValues?.get(2)?.toLongOrNull()?.plus(1) ?: file.length()
                    if (m != null) x.responseHeaders.add("Content-Range", if (odd) "bytes NaN-NaN/${file.length()}" else "bytes $from-${to - 1}/${file.length()}")
                    x.sendResponseHeaders(if (m != null) 206 else 200, to - from)
                    var left = minOf(to - from, cut); val b = ByteArray(64 * 1024)
                    java.io.RandomAccessFile(file, "r").use { f -> f.seek(from); while (left > 0) { val k = f.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (k < 0) break; x.responseBody.write(b, 0, k); sent.addAndGet(k.toLong()); left -= k } }
                    x.responseBody.flush()
                } catch (_: IOException) {} finally { x.close() }
            }
            executor = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }; start()
        }.also { servers += it }
        val url = "http://127.0.0.1:${s.address.port}/new"
    }
    private val part = File(dir, "new.part"); private val out = File(dir, "new.out")
    private fun fetch(r: Release) = UpdateFetch(OkHttpClient(), r, part, "Test", pause = {})
    private fun sha(f: File) = java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    private fun release(s: Serving, github: Serving? = null, sha: String? = sha(s.file)) = Release("2.0.0", "", "", s.url, s.file.length(), github?.url, sha = sha)
    private fun noise(seed: Int, size: Int) = Random(seed).nextBytes(size)
    private fun zip(name: String, files: Map<String, ByteArray>, stored: Boolean = false) = File(dir, name).also { f -> ZipOutputStream(f.outputStream()).use { z ->
        for ((n, b) in files) { z.putNextEntry(ZipEntry(n).apply { if (stored && !n.endsWith("/")) { method = ZipEntry.STORED; size = b.size.toLong(); crc = CRC32().apply { update(b) }.value } }); z.write(b); z.closeEntry() }
    } }
    private fun unpacked(f: File) = ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory }.associate { it.name to z.getInputStream(it).readBytes().toList() } }

    private val old = mapOf("S/" to ByteArray(0), "S/app/mpv.dll" to noise(1, 3_000_000), "S/app/words.txt" to "same ".repeat(40_000).toByteArray(), "S/app/shared.jar" to noise(2, 400_000), "S/app/gone.jar" to noise(3, 1000), "S/runtime/modules" to noise(4, 2_000_000))
    private val new = old - "S/app/gone.jar" + mapOf("S/app/shared.jar" to noise(5, 410_000), "S/app/été.jar" to noise(6, 900), "S/empty" to ByteArray(0))
    private fun installed() = File(dir, "home").also { h -> for ((n, b) in old) if (!n.endsWith("/")) File(h, n.substringAfter('/')).apply { parentFile.mkdirs(); writeBytes(b) } }

    @Test fun onlyWhatChanged() {
        val s = Serving(zip("new.zip", new)); val r = release(s); val told = ArrayList<Pair<Long, Long>>()
        val takes = assertNotNull(fetch(r).size(InstalledFolder(installed())))
        assertTrue(takes in 410_000..600_000, "takes $takes")
        fetch(r).get(InstalledFolder(installed()), out) { g, w -> told += g to w }
        assertEquals(new.filterKeys { !it.endsWith("/") }.mapValues { it.value.toList() }, unpacked(out))
        // As the app unpacks it on Windows, from its start on.
        java.util.zip.ZipInputStream(out.inputStream()).use { z -> var n = 0; while (true) { val e = z.nextEntry ?: break; assertContentEquals(new[e.name], z.readBytes(), e.name); n++ }; assertEquals(new.size, n) }
        assertEquals(takes to takes, told.last()); assertTrue(s.sent.get() < 1_800_000, "${s.sent} sent")
        assertFalse(part.exists()); assertFalse(File(part.path + ".from").exists())
    }
    /** A file the person's disk or another program changed isn't taken for the release's. */
    @Test fun changedHereIsFetched() {
        val h = installed(); File(h, "app/mpv.dll").let { f -> val b = f.readBytes(); b[1_000_000] = (b[1_000_000] + 1).toByte(); f.writeBytes(b) }
        fetch(release(Serving(zip("new.zip", new)))).get(InstalledFolder(h), out) { _, _ -> }
        assertEquals(new.getValue("S/app/mpv.dll").toList(), unpacked(out)["S/app/mpv.dll"])
    }
    @Test fun goesOnByItself() {
        val f = File(dir, "whole.bin").apply { writeBytes(noise(7, 5_000_000)) }; val s = Serving(f, cut = 700_000)
        val told = ArrayList<Long>()
        fetch(release(s)).get(null, out) { g, _ -> told += g }
        assertContentEquals(f.readBytes(), out.readBytes()); assertEquals(f.length(), s.sent.get(), "asked again for what it had")
        assertEquals(told.sorted(), told)
        // In pieces too.
        val z = Serving(zip("new.zip", new), cut = 150_000)
        fetch(release(z)).get(InstalledFolder(installed()), File(dir, "p")) { _, _ -> }
        assertEquals(unpacked(z.file), unpacked(File(dir, "p"))); assertTrue(z.sent.get() < 1_800_000)
    }
    /** Failed, then Try again, or the app opened again: from where it was. Cancel throws it away. */
    @Test fun keptForLater() {
        val f = File(dir, "whole.bin").apply { writeBytes(noise(8, 3_000_000)) }; val s = Serving(f, cut = 1_000_000); val r = release(s)
        assertFailsWith<IOException> { fetch(r).get(null, out) { g, _ -> if (g >= 1_000_000) s.down = true } }
        assertEquals(1_000_000, part.length()); assertFalse(out.exists())
        s.down = false; var first = -1L
        fetch(r).get(null, out) { g, _ -> if (first < 0) first = g }
        assertEquals(1_000_000, first); assertContentEquals(f.readBytes(), out.readBytes()); assertEquals(f.length(), s.sent.get())
        assertFailsWith<kotlinx.coroutines.CancellationException> { fetch(r).get(null, out) { g, _ -> if (g > 500_000) throw kotlinx.coroutines.CancellationException() } }
        assertFalse(part.exists()); assertFalse(out.exists())
        // Another version's isn't gone on with.
        s.down = false; assertFailsWith<IOException> { fetch(r).get(null, out) { g, _ -> if (g >= 1_000_000) s.down = true } }; s.down = false
        val g = File(dir, "other.bin").apply { writeBytes(noise(9, 2_000_000)) }
        fetch(release(Serving(g)).copy(version = "3.0.0")).get(null, out) { _, _ -> }
        assertContentEquals(g.readBytes(), out.readBytes())
    }
    @Test fun noPiecesThere() {
        val s = Serving(zip("new.zip", new), ranges = false)
        fetch(release(s)).get(InstalledFolder(installed()), out) { _, _ -> }
        assertContentEquals(s.file.readBytes(), out.readBytes())
        // Its own downloads wrong about pieces, or down: GitHub's copy, still in pieces.
        for (own in listOf(Serving(s.file, odd = true), Serving(s.file, down = true))) {
            val git = Serving(s.file)
            fetch(release(own, git)).get(InstalledFolder(installed()), out) { _, _ -> }
            assertEquals(unpacked(s.file), unpacked(out)); assertTrue(git.sent.get() < 1_800_000)
        }
    }
    @Test fun notTheReleases() {
        val s = Serving(File(dir, "whole.bin").apply { writeBytes(noise(10, 200_000)) })
        assertFailsWith<IOException> { fetch(release(s, sha = "0".repeat(64))).get(null, out) { _, _ -> } }
        assertFalse(out.exists()); assertFalse(part.exists())
    }
    /** An APK is signed as a whole: byte for byte the release's. */
    @Test fun apkToTheByte() {
        val lib = noise(11, 2_000_000); val small = noise(12, 500)
        val now = zip("now.apk", linkedMapOf("a.dex" to noise(13, 300_000), "lib/x.so" to lib, "b" to small, "z" to small), stored = true)
        val s = Serving(zip("new.apk", linkedMapOf("first" to small, "a.dex" to noise(14, 310_000), "lib/x.so" to lib, "b" to small, "z" to small), stored = true)); val r = release(s)
        assertTrue(fetch(r).size(InstalledApk(now))!! < 320_000)
        fetch(r).get(InstalledApk(now), out) { _, _ -> }
        assertContentEquals(s.file.readBytes(), out.readBytes()); assertTrue(s.sent.get() < 900_000)
        // Without its sum it can't be known to be the same: whole.
        assertNull(fetch(r.copy(sha = null)).size(InstalledApk(now)))
    }
    /** With real releases: UPDATE_OLD (an APK, or an unpacked app), UPDATE_NEW (the release's file) and UPDATE_MADE (what is put together). */
    @Test fun real() {
        val now = File(System.getenv("UPDATE_OLD") ?: return); val s = Serving(File(System.getenv("UPDATE_NEW"))); val made = File(System.getenv("UPDATE_MADE"))
        // UPDATE_FROM and UPDATE_GITHUB: from the servers themselves.
        val r = release(s).let { x -> System.getenv("UPDATE_FROM")?.let { x.copy(url = it, github = System.getenv("UPDATE_GITHUB")) } ?: x }; val have = if (now.isDirectory) InstalledFolder(now) else InstalledApk(now)
        val t = System.currentTimeMillis(); val takes = fetch(r).size(have); val planned = System.currentTimeMillis() - t
        fetch(r).get(have, made) { _, _ -> }
        println("REAL ${s.file.name}: ${s.file.length()} whole, $takes in pieces, ${s.sent} sent in ${s.asked} requests, planned in $planned ms, all in ${System.currentTimeMillis() - t} ms, the same file: ${sha(made) == r.sha}")
    }
}
