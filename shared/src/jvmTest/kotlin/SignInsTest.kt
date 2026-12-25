package com.streamlah


import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A Komga server's sign-in, as the manga host found it (KomgaSignInTest): added to the covers of that server alone, kept
 * outside a private space only, forgotten when the extension has none; and its covers never put in place of by AniList's
 * (Discord, 2026-12-23: a Komga library showed no covers, and "Infinity" a Korean webtoon's).
 */
class SignInsTest {
    private fun signIn(host: String, port: Int, auth: String?) = buildJsonObject {
        put("host", host); put("port", port); putJsonObject("headers") { auth?.let { put("Authorization", it) } }
    }

    @Test fun coversOfItsServerOnly() {
        var told = 0
        SignIns.keeping = { true }; SignIns.onKept = { told++ }
        val source = buildJsonObject {
            putJsonArray("sources") {
                addJsonObject { put("id", "1"); put("name", "Komga"); put("lang", "all"); put("baseUrl", "https://comics.example.org"); put("signIn", signIn("comics.example.org", 443, "Basic cmVhZGVyOnNlY3JldA==")) }
            }
        }
        val komga = MangaParts.sources(source, "komga", null, setOf("en")).single()
        assertEquals(mapOf("Authorization" to "Basic cmVhZGVyOnNlY3JldA=="), SignIns.of("https://comics.example.org/api/v1/series/S1/thumbnail"))
        assertEquals(mapOf("Authorization" to "Basic cmVhZGVyOnNlY3JldA=="), SignIns.of("https://Comics.Example.org:443/api/v1/series/S1/thumbnail"))
        assertNull(SignIns.of("http://comics.example.org/api/v1/series/S1/thumbnail"), "not another port")
        assertNull(SignIns.of("https://cdn.example.org/a.jpg"), "not another server")
        assertNull(SignIns.of("https://comics.example.org.evil.com/a.jpg"))
        // Never with the title, which is kept, synced and backed up.
        val t = MangaParts.title(buildJsonObject { put("title", "Infinity"); put("url", "https://comics.example.org/api/v1/series/S1"); put("cover", "https://comics.example.org/api/v1/series/S1/thumbnail") }, komga)!!
        assertFalse(t.posterHeaders.orEmpty().containsKey("Authorization"))
        assertTrue(SignIns.own(t.poster), "its covers aren't replaced by another of its name")
        assertTrue("comics.example.org:443" in SignIns.kept); assertTrue(told > 0)

        // Its password taken away: the extension loads with none, and it goes.
        MangaParts.sources(buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "1"); put("name", "Komga"); put("lang", "all"); put("baseUrl", "https://comics.example.org") } } }, "komga", null, setOf("en"))
        assertNull(SignIns.of("https://comics.example.org/api/v1/series/S1/thumbnail"))
        assertFalse("comics.example.org:443" in SignIns.kept)
        assertFalse(SignIns.own(t.poster))
    }

    @Test fun notKeptFromAPrivateSpace() {
        SignIns.keeping = { false }; SignIns.onKept = {}
        try {
            SignIns.take(signIn("hidden.example.net", 8443, "Basic eDp5"))
            assertEquals(mapOf("Authorization" to "Basic eDp5"), SignIns.of("https://hidden.example.net:8443/x"))
            assertFalse("hidden.example.net:8443" in SignIns.kept)
        } finally { SignIns.take(signIn("hidden.example.net", 8443, null)); SignIns.keeping = { true } }
    }

    @Test fun restoredAtStart() {
        SignIns.restore(mapOf("::1:25600" to mapOf("Authorization" to "Basic YTpi"), "10.0.0.5:25600" to mapOf("Authorization" to "Basic Yzpk")))
        assertEquals("Basic YTpi", SignIns.of("http://[::1]:25600/api/v1/series/1/thumbnail")?.get("Authorization"))
        assertEquals("Basic Yzpk", SignIns.of("http://user@10.0.0.5:25600/api/v1/series/1/thumbnail")?.get("Authorization"))
        SignIns.take(signIn("::1", 25600, null)); SignIns.take(signIn("10.0.0.5", 25600, null))
    }

    @Test fun ownServers() {
        listOf("http://192.168.1.20:25600/x", "http://10.0.0.2/x", "http://172.20.0.1/x", "http://100.101.102.103/x", "http://localhost:8080/x",
            "http://komga.local/x", "https://nas.tail1234.ts.net/x", "http://[fd12::1]:25600/x").forEach { assertTrue(SignIns.own(it), it) }
        listOf("https://uploads.mangadex.org/covers/a.jpg", "https://172.32.0.1/x", "https://8.8.8.8/x", null).forEach { assertFalse(SignIns.own(it), "$it") }
    }
}
