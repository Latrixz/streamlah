package dev.akash.cs3engine.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** The app's pages and the extensions go by Chrome's agent, not by an app's WebView's, which sites turn away (MangaHub, from Discord). */
class BrowserAgentTest {
    private val chrome = "Mozilla/5.0 (Linux; Android 16; Pixel 8 Build/BP2A.250605.031) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

    @Test fun webViewsMarksGo() =
        assertEquals(chrome, plainAgent("Mozilla/5.0 (Linux; Android 16; Pixel 8 Build/BP2A.250605.031; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/143.0.0.0 Mobile Safari/537.36"))

    @Test fun othersStay() {
        assertEquals(chrome, plainAgent(chrome))
        val safari = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1"
        assertEquals(safari, plainAgent(safari))
    }
}
