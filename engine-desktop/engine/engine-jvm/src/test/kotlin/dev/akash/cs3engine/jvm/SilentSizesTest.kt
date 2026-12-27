package dev.akash.cs3engine.jvm

import com.lagradost.cloudstream3.utils.M3u8Helper
import com.lagradost.cloudstream3.utils.M3u8Helper2
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** CloudStream's M3u8Helper, which extensions split a master playlist with: no size without its sound (tools/cloudstream-library/0002). */
class SilentSizesTest {
    private val lists = mutableMapOf<String, String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val body = lists[x.requestURI.path]?.toByteArray()
            x.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let { x.responseBody.write(it) }
            x.close()
        }
        start()
    }
    private val at = "http://127.0.0.1:${server.address.port}"

    @AfterTest
    fun stop() = server.stop(0)

    private fun given(list: String): List<Pair<String, Int>> {
        lists["/m.m3u8"] = list.trimIndent()
        return runBlocking { M3u8Helper.generateM3u8("Kisskh", "$at/m.m3u8", "$at/") }.map { it.url.removePrefix(at) to it.quality }
    }

    private val unknown = 400 // Qualities.Unknown

    @Test
    fun `sizes whose sound is a list of its own are given as the master playlist`() {
        // As Kisskh's donghua come (hls22.cdnvideo11.shop).
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="0_aac_q1",NAME="(original)",AUTOSELECT=YES,DEFAULT=YES,URI="$at/a1.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="0_aac_q2",NAME="(original)",AUTOSELECT=YES,DEFAULT=YES,URI="$at/a2.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=6221600,CODECS="mp4a.40.2,avc1.640028",RESOLUTION=1920x816,NAME="1080",AUDIO="0_aac_q2"
            $at/1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=460560,CODECS="mp4a.40.2,avc1.42001e",RESOLUTION=512x216,NAME="380",AUDIO="0_aac_q1"
            $at/380.m3u8
        """
        assertEquals(listOf("/m.m3u8" to unknown), given(master))
        // Asked for the sizes alone, too: there is nothing else with sound.
        val sizes = runBlocking { M3u8Helper2.m3u8Generation(M3u8Helper.M3u8Stream("$at/m.m3u8"), returnThis = false) }
        assertEquals(listOf("$at/m.m3u8"), sizes.map { it.streamUrl })
    }

    @Test
    fun `sizes with their sound in them are given as before`() {
        val plain = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=6221600,RESOLUTION=1920x1080
            $at/1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=460560,RESOLUTION=640x360
            $at/360.m3u8
        """
        assertEquals(listOf("/1080.m3u8" to 1080, "/360.m3u8" to 360, "/m.m3u8" to unknown), given(plain))
        // A sound named without an address of its own is in the size's own list.
        val named = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="English",DEFAULT=YES
            #EXT-X-STREAM-INF:BANDWIDTH=6221600,RESOLUTION=1920x1080,AUDIO="a"
            $at/1080.m3u8
        """
        assertEquals(listOf("/1080.m3u8" to 1080, "/m.m3u8" to unknown), given(named))
        val sizes = runBlocking { M3u8Helper2.m3u8Generation(M3u8Helper.M3u8Stream("$at/m.m3u8"), returnThis = false) }
        assertEquals(listOf("$at/1080.m3u8"), sizes.map { it.streamUrl })
    }
}
