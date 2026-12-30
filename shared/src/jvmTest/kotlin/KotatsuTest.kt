package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

/** Kotatsu's plugins as the app takes them: their addresses, their list, and their sources' filters as the host describes them. */
class KotatsuTest {
    /** What the Wotaku wiki gives as "raw" is only names of sites: the plugin it is about is added, or said not to open here. */
    @Test fun listsOfSites() {
        val w = "https://kotatsu-83g.pages.dev/kotatsu"
        for (u in listOf("$w/yakateam-kotatsu-parsers.json", "kotatsu-83g.pages.dev/kotatsu/yakateam-kotatsu-parsers.json", "https://github.com/Gekkoushi/plugin-source", "https://github.com/Shebyyy/kotatsu-multi-parsers/releases/latest"))
            assertEquals(listOf(KotatsuParts.GEKKOUSHI), listAddresses(u), u)
        assertEquals(listOf("https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"), listAddresses("$w/uma.json"))
        assertEquals(listOf("https://github.com/dragonx943/manga-repo/releases/latest/download/vn.jar"), listAddresses("$w/manga-repo.json"))
        for (u in listOf("$w/kotatsu-parsers-redo.json", "$w/kaisoku-parsers.json", "https://github.com/Kotatsu-Redo/kotatsu-parsers-redo", "https://github.com/Shebyyy/kotatsu-multi-parsers/releases/latest/download/glitch-228.jar"))
            assertEquals(true, KotatsuParts.unopened(u), u)
        assertEquals(false, KotatsuParts.unopened("$w/kototoro-parsers.json"))
        // The plugins themselves, and anything else, are as they were.
        for (u in listOf(KotatsuParts.GEKKOUSHI, "https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar", "https://github.com/InvalidDavid/UMA", "https://cs.example/repo.json")) {
            assertNull(KotatsuParts.unopened(u), u); assertEquals(listOf(u), listAddresses(u))
        }
    }

    @Test fun addresses() {
        assertTrue(KotatsuParts.isPlugin("https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"))
        assertTrue(KotatsuParts.isPlugin("https://example.com/p.JAR?x=1"))
        assertFalse(KotatsuParts.isPlugin("https://example.com/index.min.json")); assertFalse(KotatsuParts.isPlugin("uma.jar"))
        assertEquals("InvalidDavid" to "UMA", KotatsuParts.repository("https://github.com/InvalidDavid/UMA"))
        assertEquals("InvalidDavid" to "UMA", KotatsuParts.repository("github.com/InvalidDavid/UMA.git"))
        assertEquals("InvalidDavid" to "UMA", KotatsuParts.repository("https://github.com/InvalidDavid/UMA/releases/latest"))
        assertNull(KotatsuParts.repository("https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"))
        val release = Json.parseToJsonElement("""{"assets":[{"name":"uma.json"},{"name":"uma.jar"}]}""")
        assertEquals("uma.jar", KotatsuParts.latestJar(release)); assertNull(KotatsuParts.latestJar(JsonObject(emptyMap())))
        // One file for each build of a list, whichever of its sources fetches it.
        assertEquals(KotatsuParts.fileOf("https://a/uma.jar", 3), KotatsuParts.fileOf("https://a/uma.jar", 3))
        assertNotEquals(KotatsuParts.fileOf("https://a/uma.jar", 3), KotatsuParts.fileOf("https://a/uma.jar", 4))
        assertTrue(KotatsuParts.fileOf("https://a/uma.jar", 3).endsWith(".jar"))
    }

    /** The host's index of a plugin: each source an extension; a broken one there, not installable. */
    @Test fun list() {
        val o = Json.parseToJsonElement("""{"name":"UMA","kotatsu":true,"extensions":[
            {"package":"kotatsu.uma.asurascans","name":"Asura Scans","apk":"https://a/uma.jar","jar":"https://a/uma.jar","version":100,"versionName":"2026-12-18","lang":"en","nsfw":false,"kotatsu":true},
            {"package":"kotatsu.uma.gone","name":"Gone","apk":"https://a/uma.jar","jar":"https://a/uma.jar","version":100,"lang":"en","nsfw":true,"kotatsu":true,"broken":true}]}""").jsonObject
        val r = MangaParts.repo("https://a/uma.jar", o)
        assertTrue(r.kotatsu); assertTrue(r.manga); assertEquals(2, r.plugins.size); assertTrue(r.plugins.all { it.kotatsu })
        assertEquals(0, r.plugins.single { it.internalName == "kotatsu.uma.gone" }.status)
        assertNotEquals(0, r.plugins.single { it.internalName == "kotatsu.uma.asurascans" }.status)
        assertFalse(Repo("https://k/index.min.json", "K", manga = true, plugins = listOf(PluginInfo("asura", "Asura", "a.apk"))).kotatsu)
    }

    /** Its filters in the app's words; a sort one way only without arrows; A to Z upwards first; languages by their names. */
    @Test fun filters() {
        val f = Json.parseToJsonElement("""[
            {"type":"sort","name":"Sort","own":true,"ownValues":true,"values":["Popular","Alphabetical","Relevance"],"oneWay":[2],"upFirst":[1]},
            {"type":"select","name":"Status","own":true,"ownValues":true,"values":["All","Ongoing","Finished"]},
            {"type":"select","name":"Language","own":true,"langs":true,"values":["All","fr","ja"]},
            {"type":"select","name":"Région","values":["All","Ongoing"]}]""").jsonArray
        val c = MangaParts.category(f)!!
        assertEquals(listOf("Popular ↓", "Popular ↑", "Alphabetical ↑", "Alphabetical ↓", "Relevance"), c.sorts.map { it.label })
        assertEquals("0|2|desc", c.sorts.last().value)
        assertEquals(listOf("Ongoing", "Finished"), c.filters[0].options.map { it.label }); assertEquals("Status", c.filters[0].name)
        assertEquals(listOf(languageNamed("fr"), languageNamed("ja")), c.filters[1].options.map { it.label })
        // A source's own word stays its own.
        assertEquals("Région", c.filters[2].name)
        // Every word the host says is one the app says in each language.
        assertTrue(KotatsuParts.words.toSet().size == KotatsuParts.words.size)
    }
}
