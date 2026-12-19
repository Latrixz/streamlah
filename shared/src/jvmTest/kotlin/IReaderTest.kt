package com.streamlah

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.*

/**
 * IReader's extensions (GitHub issue 30): run by the manga host as Tsundoku's are, their titles novels read in the novel
 * reader, their lists with the novels' ones, shown in Discover as IReader's. The host's side: engine-manga-jvm's IReaderJvmTest.
 */
class IReaderTest {
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private val url = "https://raw.githubusercontent.com/IReaderorg/IReader-extensions/repov2/index.min.json"
    /** As the host reads IReader's list ([com.streamlah.manga.Index]). */
    private val list = MangaParts.repo(url, obj("""{"name":"IReader","extensions":[
        {"novel":true,"name":"Lunox","package":"ireader.lunox.en","apk":"a/ireader-en-lunox-v2.1.apk","jar":"j/ireader-en-lunox-v2.1.jar","icon":"i.png","version":1,"versionName":"2.1","nsfw":false,"lang":"en"},
        {"name":"Armtl","package":"ireader.armtl.ar","apk":"a/ireader-ar-armtl-v2.2.apk","jar":"j/ireader-ar-armtl-v2.2.jar","version":2,"versionName":"2.2","nsfw":false,"lang":"ar"}]}"""))
    /** As the host answers "load" for one of them. */
    private val loaded = obj("""{"name":"Lunox","package":"ireader.lunox.en","novel":true,"ireader":true,
        "sources":[{"id":"30","name":"Lunox","lang":"en","latest":false,"baseUrl":"https://lunox.example","novel":true}]}""")

    @Test fun novelsTheMangaHostRuns() {
        assertTrue(list.manga && !list.anime && !list.novel && list.hostNovel && list.ireader && !list.kotatsu)
        assertEquals(listOf(listOf(NovelParts.KIND)), list.plugins.map { it.tvTypes }.distinct(), "known by its package too, where the list doesn't say")
        assertTrue(list.plugins.all { it.ireader && it.hostNovel && it.jar != null })
        assertEquals(Kind.Novels, kindOfList(list))
        val source = MangaParts.sources(loaded, "k", null, setOf("en")).single()
        assertTrue(source.hostNovel); assertEquals(listOf(NovelParts.KIND), source.types); assertEquals(setOf(Media.Novels), source.mediaCan())
        assertEquals(NovelParts.KIND, MangaParts.title(obj("""{"title":"x","url":"y"}"""), source)!!.type, "its titles are novels")
    }

    @Test fun inDiscover() {
        // A directory that names it, or doesn't: an IReader list either way, which apps before this one skip.
        assertEquals("ireader", Directory.kindAt(url))
        assertEquals(listOf("ireader"), Directory.read(url, """[{"pkg":"ireader.lunox.en","apk":"ireader-en-lunox-v2.1.apk","name":"Lunox","id":1,"lang":"en","code":1,"version":"2.1","nsfw":false}]""")!!.map { it.kind })
        assertEquals(listOf("mihon"), Directory.read("https://m/index.min.json", """[{"pkg":"eu.kanade.tachiyomi.extension.en.asura","apk":"a.apk"}]""")!!.map { it.kind })
        assertEquals(Kind.Novels, Ecosystem.IReader.kind)
    }
}
