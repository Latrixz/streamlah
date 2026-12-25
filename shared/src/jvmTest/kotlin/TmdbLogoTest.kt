package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which of TMDB's logos a title draws: English first, then one of no language, then its own language's; never another's. */
class TmdbLogoTest {
    private fun of(lang: String, vararg logos: Pair<String?, String>) = tmdbLogo(Json.parseToJsonElement(
        """{"original_language":"$lang","images":{"logos":[${logos.joinToString(",") { (l, p) -> """{"iso_639_1":${l?.let { "\"$it\"" } ?: "null"},"file_path":"$p"}""" }}]}}""").jsonObject)?.substringAfterLast('/')

    @Test fun order() {
        assertEquals("en.png", of("zh", "zh" to "/zh.png", null to "/none.png", "en" to "/en.png"))
        assertEquals("none.png", of("zh", "zh" to "/zh.png", null to "/none.png"))
        // Only its own language's: that one, as a Chinese drama's Chinese logo.
        assertEquals("zh.png", of("zh", "zh" to "/zh.png"))
        assertEquals("ko.png", of("ko", "ko" to "/ko.png", "vi" to "/vi.png"))
        // Another language's than its own, or not a PNG: none.
        assertEquals(null, of("zh", "vi" to "/vi.png"))
        assertEquals(null, of("zh", "zh" to "/zh.svg"))
    }
}
