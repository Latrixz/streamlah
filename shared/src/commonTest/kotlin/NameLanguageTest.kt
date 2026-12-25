package com.streamlah

import kotlin.test.*

/** A name in other letters is looked for on TMDB in them too: 愤怒的小鸟3 is no English title's name (the owner's TV Home). */
class NameLanguageTest {
    @Test fun byItsLetters() {
        assertEquals("zh-CN", nameLanguage("愤怒的小鸟3"))
        assertEquals("ja-JP", nameLanguage("進撃の巨人"))
        assertEquals("ko-KR", nameLanguage("닥터X"))
        assertEquals("th-TH", nameLanguage("ฉลาดเกมส์โกง"))
        assertNull(nameLanguage("Train to Busan"))
        assertNull(nameLanguage("Amélie"))
    }
}
