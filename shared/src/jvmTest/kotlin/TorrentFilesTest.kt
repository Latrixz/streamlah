package com.streamlah

import java.io.File
import kotlin.test.*

class TorrentFilesTest {
    /** Made here: one file, with trackers; and its info hash worked out apart from the reader. */
    @Test fun made() {
        val info = "d6:lengthi1234e4:name9:Film .mkv12:piece lengthi16384e6:pieces20:${"a".repeat(20)}e"
        val t = "d8:announce30:udp://tracker.example.org:133713:announce-listll30:udp://tracker.example.org:1337el25:https://t.example.com/annee4:info${info}e".encodeToByteArray()
        val m = magnetOfTorrent(t)!!
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(info.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("magnet:?xt=urn:btih:$hash&dn=Film%20.mkv&tr=udp%3A%2F%2Ftracker.example.org%3A1337&tr=https%3A%2F%2Ft.example.com%2Fann", m)
        assertEquals("Film .mkv", nameOfMagnet(m))
        assertNull(magnetOfTorrent("not a torrent".encodeToByteArray())); assertNull(magnetOfTorrent(ByteArray(0)))
    }
    /** Real ones, where they were fetched (/tmp/tt), against their published hashes. */
    @Test fun real() {
        for ((f, hash) in listOf("bbb" to "dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c", "sintel" to "08ada5a7a6183aae1e09d831df6748d566095a10")) {
            val file = File("/tmp/tt/$f.torrent").takeIf { it.isFile } ?: continue
            val m = magnetOfTorrent(file.readBytes())!!
            println("MAGNET $m".take(200))
            assertTrue(m.startsWith("magnet:?xt=urn:btih:$hash"), m)
        }
    }
    @Test fun played() {
        assertTrue(isPlayable("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny"))
        val s = directStreams("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny").links.single()
        assertEquals(TORRENT, s.type); assertEquals("Big Buck Bunny", s.name)
        assertEquals("Big Buck Bunny", directTitle("magnet:?xt=urn:btih:dd82&dn=Big+Buck+Bunny", null).name)
    }
}

/** TORRENT_FILE=<a .torrent> plays it as the app does: its magnet through TorrServer, then mpv, for a few seconds. */
class TorrentFileLive {
    @Test fun plays() {
        val file = System.getenv("TORRENT_FILE")?.let(::File) ?: return
        val native = File("../desktopApp/native/macos").canonicalPath
        System.setProperty("streamlah.native", native)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/tt/data").apply { mkdirs() }, File("/tmp/none"), scope)
        val magnet = magnetOfTorrent(file.readBytes())!!
        val stream = directStreams(magnet).links.single()
        val torrents = Torrents(platform, { Keys() }, { true })
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            val t0 = System.currentTimeMillis()
            val ready = torrents.playable(stream)
            println("READY  ${ready.url} in ${System.currentTimeMillis() - t0} ms")
            val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/tt/subs"), 0, false)
            p.size(640, 360); p.look(Prefs(volume = 0)); p.open(ready, emptyList(), 0, false, 0)
            val t1 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t1 < 60_000 && !(p.showing && p.positionMs > 3000)) kotlinx.coroutines.delay(100)
            println("MPV    showing=${p.showing} pos=${p.positionMs}/${p.durationMs} h=${p.height} fail=${p.failure}")
            p.frame?.let { File("/tmp/tt/frame.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            assertTrue(p.showing && p.positionMs > 0)
            p.release(); kotlinx.coroutines.delay(500)
        }
    }
}
