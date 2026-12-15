package com.streamlah

import kotlin.test.*

class SitePassesTest {
    @AfterTest fun clean() { SitePasses.lasting = null }

    /** SakuraNovel's covers are on its own site, behind the Cloudflare check its pages passed in the app's browser. */
    @Test fun coversGoAsTheBrowserWent() {
        SitePasses.keep("sakuranovel.id", mapOf("cf_clearance" to "abc", "_ga" to "1"), "Mozilla/5.0 (Linux; Android 14; wv)")
        val h = SitePasses.of("https://sakuranovel.id/wp-content/uploads/2024/10/romance.jpg")
        assertEquals("cf_clearance=abc; _ga=1", h?.get("Cookie"))
        assertEquals("Mozilla/5.0 (Linux; Android 14; wv)", h?.get("User-Agent"))
        // Of the same site under another name, too.
        assertNotNull(SitePasses.of("https://cdn.sakuranovel.id/a.jpg"))
        // Not another site's, not a picture with cookies of its own, not what isn't of the web.
        assertNull(SitePasses.of("https://i0.wp.com/sakuranovel.id/a.jpg"))
        assertNull(SitePasses.of("https://sakuranovel.id/a.jpg") { if (it == "Cookie") "mine=1" else null })
        assertNull(SitePasses.of("data:image/png;base64,AAAA"))
    }

    /** A pass the platform kept from an earlier run (Android's web view's cookies) is asked for where none is held now. */
    @Test fun keptFromBefore() {
        SitePasses.lasting = { url -> if ("novelsite.example" in url) mapOf("Cookie" to "cf_clearance=old", "User-Agent" to "wv") else null }
        assertEquals("cf_clearance=old", SitePasses.of("https://novelsite.example/cover.jpg")?.get("Cookie"))
        assertNull(SitePasses.of("https://elsewhere.example/cover.jpg"))
        SitePasses.lasting = { error("no web view") }
        assertNull(SitePasses.of("https://elsewhere.example/cover.jpg"))
    }
}
