package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A live channel that played on a computer with AdGuard set and failed on a phone (Channel 8, iptv-org's Singapore list):
 * the phone's mobile network said one of its servers, named only inside its playlist, doesn't exist. [blockedByName] finds
 * that server, so the player can offer Secure DNS; a server that is gone for everyone, or Secure DNS already on, is not it.
 */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
class DnsBlockedTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)

    /** A resolver's answer of one address for [host], as it comes over https. */
    private fun answer(host: String, found: Boolean): ByteArray {
        val q = dnsQuestion(host, 1)
        val out = q.copyOf(); out[2] = (out[2].toInt() or 0x80).toByte()
        if (!found) { out[3] = 3; return out }
        out[7] = 1
        return out + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 1, 44, 0, 4, 104, 21, 14, 7)
    }

    /** This network blocks [blocked] by name; [gone] exists for no one. */
    private fun network(blocked: Set<String>, gone: Set<String> = emptySet()) = object : Platform by real {
        override suspend fun knownHere(host: String) = host !in blocked && host !in gone
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val host = url.substringAfter("://").substringBefore('/')
            if ("dns=" in url) {
                val asked = url.substringAfter("dns=")
                val name = (blocked + gone + "cdn.qd.je").first { kotlin.io.encoding.Base64.UrlSafe.encode(dnsQuestion(it, 1)).trimEnd('=') == asked }
                return Answer(200, answer(name, name !in gone))
            }
            if (host in blocked || host in gone) throw java.net.UnknownHostException(host)
            return when (url) {
                // Its first server sends it on (as cdn.qd.je does, to another); that one names the third in full.
                "https://cdn.qd.je/163189/ch8" -> Answer(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000\nhttps://cdn6.cc.cd/163189/ch8\n".encodeToByteArray())
                "https://dead.example/live" -> Answer(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=5000000\nhttps://gone.example/live\n".encodeToByteArray())
                else -> Answer(404, ByteArray(0))
            }
        }
    }
    private val ch8 = Stream("Channel 8", "https://cdn.qd.je/163189/ch8", 0, "M3U8", emptyMap(), false)

    @Test fun serverInsideThePlaylistBlocked() = runBlocking {
        assertEquals("cdn6.cc.cd", network(setOf("cdn6.cc.cd")).blockedByName(listOf(ch8), Resolver.Off))
    }

    @Test fun firstServerBlocked() = runBlocking {
        assertEquals("cdn.qd.je", network(setOf("cdn.qd.je")).blockedByName(listOf(ch8), Resolver.Off))
    }

    @Test fun notWithSecureDnsOn() = runBlocking {
        assertNull(network(setOf("cdn6.cc.cd")).blockedByName(listOf(ch8), Resolver.AdGuard))
    }

    @Test fun nothingBlocked() = runBlocking {
        assertNull(network(emptySet()).blockedByName(listOf(ch8), Resolver.Off))
    }

    @Test fun goneForEveryoneIsNotBlocked() = runBlocking {
        val dead = Stream("Dead", "https://dead.example/live", 0, "M3U8", emptyMap(), false)
        assertNull(network(emptySet(), gone = setOf("gone.example")).blockedByName(listOf(dead), Resolver.Off))
    }

    /** What a tester's phone said of Kisskh's title: another server answered in its name. */
    private val notVerified = "Hostname kisskh.co not verified:\n    certificate: sha256/tFNpSQrke25SgFWs6Owb7Ju0NCmWy7R+Bx7RR37aTmE=\n    DN: CN=blocked"

    @Test fun anotherServerInItsName() = runBlocking {
        assertEquals("kisskh.co", network(setOf("kisskh.co")).blockedIn(notVerified, Resolver.Off))
        assertNull(network(setOf("kisskh.co")).blockedIn(notVerified, Resolver.AdGuard))
        assertNull(network(emptySet(), gone = setOf("kisskh.co")).blockedIn(notVerified, Resolver.Off))
    }

    @Test fun sourceNotResolvedHere() = runBlocking {
        val said = "Unable to resolve host \"kisskh.co\": No address associated with hostname"
        assertEquals("kisskh.co", network(setOf("kisskh.co")).blockedIn(said, Resolver.Off))
        assertNull(network(emptySet(), gone = setOf("kisskh.co")).blockedIn(said, Resolver.Off))
        assertNull(network(setOf("kisskh.co")).blockedIn("HTTP 404", Resolver.Off))
    }

    @Test fun playlistNamesFullAddresses() {
        val list = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"https://keys.example/k\"\n#EXTINF:8,\n/api/ch8/1\n#EXTINF:8,\nhttps://pieces.example/2.ts\n"
        assertEquals(listOf("https://keys.example/k", "https://pieces.example/2.ts"), namedIn(list))
    }
}
