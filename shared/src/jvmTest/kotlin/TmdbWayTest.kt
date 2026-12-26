package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException
import kotlin.test.*

/** TMDB on a network that blocks it (Jio, in India, which answers its name with an address that never connects). */
@OptIn(ExperimentalTestApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class)
class TmdbWayTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    /** A network where [blocked] hosts don't connect by their own DNS; [asked] is each try, "secure" where it went to the address found over https. */
    private class Net(var blocked: Set<String>, var https: Boolean = true) {
        val asked = ArrayList<String>()
        // What TmdbDetour's own client has and the app's hasn't: 15 seconds for a call.
        val plain = OkHttpClient.Builder().addInterceptor { c ->
            val secure = c.call().timeout().timeoutNanos() == 15_000_000_000L; val host = c.request().url.host
            asked += (if (secure) "secure " else "") + host
            if (if (secure) !https else host in blocked) throw java.net.SocketTimeoutException("failed to connect to $host after 10000ms")
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(c.request().url.toString().toResponseBody()).build()
        }.build()
        // The detour is asked before the network is, as in the app's client.
        val http = plain.newBuilder().apply { interceptors().add(0, TmdbDetour(plain)) }.build()
        fun get(url: String, post: Boolean = false) = http.newCall(Request.Builder().url(url).apply { if (post) post("{}".toByteArray().let { okhttp3.RequestBody.create(null, it) }) }.build()).execute().use { it.body.string() }
        fun tried() = asked.toList().also { asked.clear() }
    }

    @Test fun straightWhereItIsntBlocked() {
        val n = Net(emptySet()); n.get("https://$TMDB_HOST/3/tv/1?api_key=k"); assertEquals(listOf(TMDB_HOST), n.tried())
    }

    @Test fun otherNameThenKept() {
        val n = Net(setOf(TMDB_HOST))
        assertEquals("https://$TMDB_OTHER/3/tv/1?api_key=k&page=2", n.get("https://$TMDB_HOST/3/tv/1?api_key=k&page=2")); assertEquals(listOf(TMDB_HOST, TMDB_OTHER), n.tried())
        // The blocked one is waited for once.
        n.get("https://$TMDB_HOST/3/tv/2"); assertEquals(listOf(TMDB_OTHER), n.tried())
        // That one blocked too, later: the next is gone.
        n.blocked = setOf(TMDB_HOST, TMDB_OTHER); n.get("https://$TMDB_HOST/3/tv/2"); assertEquals(listOf(TMDB_OTHER, "secure $TMDB_HOST"), n.tried())
    }

    @Test fun picturesByTheirTrueAddress() {
        val n = Net(setOf(TMDB_PICTURES)); n.get("https://$TMDB_PICTURES/t/p/w342/a.jpg"); assertEquals(listOf(TMDB_PICTURES, "secure $TMDB_PICTURES"), n.tried())
        n.get("https://$TMDB_PICTURES/t/p/w342/b.jpg"); assertEquals(listOf("secure $TMDB_PICTURES"), n.tried())
    }

    @Test fun firstFailureToldAndOthersLeftAlone() {
        val n = Net(setOf(TMDB_HOST, TMDB_OTHER, "example.com"), https = false)
        assertTrue(TMDB_HOST in assertFailsWith<IOException> { n.get("https://$TMDB_HOST/3/tv/1") }.message!!); assertEquals(3, n.tried().size)
        assertFailsWith<IOException> { n.get("https://example.com/") }; assertEquals(listOf("example.com"), n.tried())
        // What changes something there may have arrived: not sent twice.
        assertFailsWith<IOException> { n.get("https://$TMDB_HOST/3/list", post = true) }; assertEquals(listOf(TMDB_HOST), n.tried())
    }

    /** The real servers: `LIVE=1`. */
    @Test fun live() {
        if (System.getenv("LIVE") != "1") return
        val plain = OkHttpClient(); val names = HttpsNames(plain)
        assertTrue(names.lookup(TMDB_HOST).isNotEmpty()); assertTrue(names.lookup(TMDB_PICTURES).isNotEmpty())
        // This network's own answer for TMDB's names is made Jio's, as the person's phone had it.
        val jio = plain.newBuilder().dns(object : okhttp3.Dns { override fun lookup(hostname: String) = if (hostname.startsWith("api.")) listOf(java.net.InetAddress.getByAddress(hostname, byteArrayOf(49, 44, 79, 236.toByte()))) else okhttp3.Dns.SYSTEM.lookup(hostname) }).build()
        val http = jio.newBuilder().addInterceptor(TmdbDetour(plain)).build()
        for (n in 1..2) { val from = System.currentTimeMillis(); http.newCall(Request.Builder().url("https://$TMDB_HOST/3/configuration").build()).execute().use { assertEquals(401, it.code); assertTrue("Invalid API key" in it.body.string()) }; println("TMDB in ${System.currentTimeMillis() - from} ms") }
    }

    private class Blocked(val real: Platform, val tv: Boolean) : Platform by real {
        var blocked = true; var internet = true; var fetched = 0
        override val isTv = tv; override val hasTouch = !tv; override val hasWindow = false; override val keyed get() = tv
        override val keys get() = tv; override val hasDns get() = true
        override fun network(prefs: Prefs) {}
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun fetch(url: String): String {
            if (TMDB_HOST !in url) return "{}"
            fetched++
            if (blocked) throw IOException("failed to connect to $TMDB_HOST/49.44.79.236 (port 443) from /192.0.0.2 (port 43134) after 10000ms")
            return """{"results":[{"id":1,"media_type":"tv","name":"A new series","poster_path":"/a.jpg","first_air_date":"2026-01-01","popularity":9}],"total_pages":1}"""
        }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if ("dns=" !in url) return Answer(503, ByteArray(0))
            if (!internet) throw IOException("Unable to resolve host")
            val q = dnsQuestion(TMDB_HOST, 1); q[2] = (q[2].toInt() or 0x80).toByte(); q[7] = 1
            return Answer(200, q + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 1, 44, 0, 4, 13, 1, 2, 3))
        }
    }

    /** The page the person sent: New Series. It says what is wrong; Secure DNS goes to Settings, and once it is on the titles come by themselves. */
    @Test fun saidWithWhatToDo() {
        for ((where, lang) in listOf("phone" to "en", "phone" to "ta", "phone" to "zh", "tv" to "en")) runComposeUiTest {
            try {
                val tv = where == "tv"; val p = Blocked(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), tv)
                val s = Store(p, scope).also { runBlocking { it.start().join() } }; val nav = Nav()
                if (!s.explore.hasKey) return@runComposeUiTest
                runBlocking { Lang.use(lang) }
                val page = Screen.Listing("New Series", "TMDB", Pager(scope, null) { Page(s.explore.find(Exploring.Films, "new").items, false) })
                val (w, h) = if (tv) 960.dp to 540.dp else 390.dp to 844.dp
                setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides tv) { Box(Modifier.size(w, h).background(Ink.base)) { ListingScreen(page, nav) } } }
                val said = tr("This network seems to block TMDB, where these titles come from. Secure DNS gets around most blocks.")
                waitUntil(timeoutMillis = 20_000) { onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
                mainClock.advanceTimeBy(1500); waitForIdle()
                System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "tmdb-blocked-$where-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
                onNodeWithText("failed to connect", substring = true).assertDoesNotExist()
                val dns = onNode(hasText(tr("Secure DNS")) and hasClickAction())
                if (tv) dns.assertIsFocused()
                val before = p.fetched
                onNode(hasText(tr("Try again")) and hasClickAction()).performClick()
                waitUntil(timeoutMillis = 20_000) { p.fetched > before && onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
                onNode(hasText(tr("Secure DNS")) and hasClickAction()).performClick(); waitForIdle()
                assertEquals(Part.Network, (nav.stack.last() as Screen.Setting).page)
                p.blocked = false; runOnIdle { s.setPrefs { it.copy(dns = Resolver.Cloudflare) } }
                waitUntil(timeoutMillis = 20_000) { page.pager.items.isNotEmpty() }
            } finally { runBlocking { Lang.use("en") } }
        }
    }

    /** With no connection at all, or Secure DNS on already, it isn't put on the network's blocking. */
    @Test fun notBlamedOnTheNetwork() = runBlocking {
        val p = Blocked(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), false)
        val s = Store(p, scope).also { it.start().join() }
        if (!s.explore.hasKey) return@runBlocking
        s.setPrefs { it.copy(dns = Resolver.Cloudflare) }
        assertEquals(tr("TMDB isn't reachable") to false, assertFailsWith<TmdbUnreached> { s.explore.find(Exploring.Films, "new") }.let { it.message to it.blocked })
        val q = Blocked(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), false).apply { internet = false }
        val t = Store(q, scope).also { it.start().join() }
        assertFalse(assertFailsWith<TmdbUnreached> { t.explore.find(Exploring.Films, "new") }.blocked)
    }
}
