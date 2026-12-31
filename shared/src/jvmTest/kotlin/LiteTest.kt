package com.streamlah

import kotlin.test.*

/** Streamlah TV ([Lite]): only films, anime, shorts and music shown, the person's choices untouched, its own APK. */
class LiteTest {
    @AfterTest fun off() { Lite.on = false }

    @Test fun showsOnlyVideosLeavingChoicesAsTheyAre() {
        val p = Prefs(media = Media.Manga, hiddenMedia = setOf(Media.Shorts))
        Lite.on = true
        assertEquals(setOf(Media.Films, Media.Anime, Media.Music), p.mediaShown().toSet())
        assertEquals(Media.Films, p.mediaNow)
        assertTrue(mediaChoices().none { it == Media.Manga || it == Media.Novels })
        // Nothing the person chose is changed, so nothing is synced away from the phones.
        assertEquals(Media.Manga, p.media); assertEquals(setOf(Media.Shorts), p.hiddenMedia)
        Lite.on = false
        assertTrue(Media.Manga in p.mediaShown())
    }

    /** Music as in the whole app (Deco: web radio on a TV): a category, or a tab without them; put away, neither. */
    @Test fun musicButNoBrowserTab() {
        val p = Prefs(categories = false)
        assertTrue(Tab.Music in p.tabs(false))
        Lite.on = true
        assertTrue(Tab.Music in p.tabs(false)); assertTrue(Tab.Browser !in p.tabs(false))
        assertTrue(Tab.Music !in p.copy(hiddenMedia = setOf(Media.Music)).tabs(false)); assertTrue(Media.Music !in Prefs(hiddenMedia = setOf(Media.Music)).mediaShown())
    }

    @Test fun eachAppTakesItsOwnApk() {
        val names = listOf("streamlah-android-arm64-v8a-v1.5.0.apk", "streamlah-android-armeabi-v7a-v1.5.0.apk",
            "streamlah-android-tv-64bit-v1.5.0.apk", "streamlah-android-tv-32bit-v1.5.0.apk", "Streamlah-1.5.0-mac.dmg")
        assertEquals("streamlah-android-tv-32bit-v1.5.0.apk", updateApk(names, wide = false, tv = true))
        assertEquals("streamlah-android-tv-64bit-v1.5.0.apk", updateApk(names, wide = true, tv = true))
        assertEquals("streamlah-android-armeabi-v7a-v1.5.0.apk", updateApk(names, wide = false, tv = false))
        assertEquals("streamlah-android-arm64-v8a-v1.5.0.apk", updateApk(names, wide = true, tv = false))
        // Apps up to 1.4.1 take the first APK with their chip's word in it, whatever the order: never Streamlah TV's.
        for (chip in listOf("arm64-v8a", "armeabi-v7a")) assertEquals(listOf("streamlah-android-$chip-v1.5.0.apk"), names.filter { chip in it })
        // A release from before Streamlah TV: the phones' app, as before.
        assertEquals("streamlah-android-armeabi-v7a-v1.5.0.apk", updateApk(names.filter { "-tv-" !in it }, wide = false, tv = true))
    }
}
