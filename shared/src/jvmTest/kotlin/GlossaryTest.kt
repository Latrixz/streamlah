package com.streamlah

import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.*

/** A novel's glossary: where its words are found, how they come through a translator, and only what changed asked again. And the reader's dictionary. */
class GlossaryTest {
    private fun say(word: String, said: String) = Term(word, TermWay.Say, said)
    private fun found(text: String, vararg t: Term) = Glossary(t.toList()).hits(text).map { text.substring(it.from, it.to) }

    @Test fun finds() {
        // The longest first; whole words; one with a capital only with it; several of them.
        assertEquals(listOf("Star Stream", "Star"), found("The Star Stream and the Star.", say("Star", "a"), say("Star Stream", "b")))
        assertEquals(emptyList(), found("It will start; Willow", say("Will", "Guillaume"), say("star", "x")))
        assertEquals(listOf("Will", "WILL"), found("Will said he will. WILL!", say("Will", "Guillaume")))
        assertEquals(listOf("Sect", "sect", "sects"), found("Sect, sect; sects, insect", say("sect", "x")))
        assertEquals(listOf("Lin Feng"), found("Lin Feng's sword", say("Lin Feng", "x")))
        // With no spaces between words, or endings joined on; vowel signs are of their word.
        assertEquals(listOf("修炼", "修炼"), found("他在修炼，修炼者", say("修炼", "x"))); assertEquals(listOf("도깨비"), found("도깨비가 말했다", say("도깨비", "x"))); assertEquals(listOf("พระ"), found("เจ้าพระยา", say("พระ", "x")))
        assertEquals(emptyList(), found("रामायण", say("राम", "x"))); assertEquals(emptyList(), found("கல்வி", say("கல", "x"))); assertEquals(listOf("राम"), found("राम ने", say("राम", "x")))
        // Only noted, or with nothing to be written as: not for a translator.
        assertTrue(Glossary(listOf(Term("a", TermWay.Note, note = "n"), say("b", " "))).empty)
        assertEquals(listOf("Seo-yeon"), found("Seo-yeon.", Term("Seo-yeon", TermWay.Keep)))
    }
    @Test fun swaps() = assertEquals("The Star Streams of Guillaume, Hollow", Glossary(listOf(say("Constellation", "Star Stream"), say("Will", "Guillaume"), Term("Hollow", TermWay.Keep))).swapped("The Constellations of Will, Hollow"))
    @Test fun marks() {
        val m = Glossary(listOf(say("Wen", "Văn"), say("Li", "Lê"))).marked("Wen and Li, then Wen."); assertEquals("XQ1X and XQ2X, then XQ1X.", m.sent); assertEquals("Văn and Lê, then Văn.", m.plain)
        assertEquals("Văn và Lê", m.back("XQ1X và xq 2 x")); assertEquals("ثم Lê و Văn", m.back("ثم XQ٢X و XQ١X"))
        assertNull(m.back("XQ1X, rồi XQ1X")); assertEquals("XQ9X Văn Lê", m.back("XQ9X XQ1X XQ2X"))
    }

    /** Google in capitals, which loses the marks of what has [loses] in it. */
    private class Google(val loses: String? = null) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), GlobalScope) {
        val asked = mutableListOf<String>(); val files = HashMap<String, String>(); var dead = false
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if (dead) throw Exception("offline")
            val qs = body!!.split('&').map { java.net.URLDecoder.decode(it.removePrefix("q="), "UTF-8") }; asked += qs
            return Answer(200, qs.joinToString(",", "[", "]") { q -> JsonPrimitive(q.uppercase().let { if (loses != null && loses.uppercase() in it) it.replace(Regex("XQ\\d+X"), "") else it }).toString() }.encodeToByteArray())
        }
    }
    private val chapter = listOf("Wen went out to the gate.", "The night was cold and still.", "Li saw Wen come back at dawn.").map { Passage.Text(it) }
    private fun List<Passage>?.said() = this?.map { (it as Passage.Text).text }

    /** Every one of them written so; a word added, changed or taken away asks for the paragraphs it is in, and no other; with no connection they stay as they were. */
    @Test fun onlyWhatChanged() = runBlocking<Unit> {
        val p = Google(); val key = "t|glossary-" + System.nanoTime()
        suspend fun read(g: Glossary?) = translateChapter(p, key, chapter, "fr", "en", g).said().also { }
        val one = Glossary(listOf(say("Wen", "Venn"))); val two = Glossary(listOf(say("Wen", "Venn"), say("Li", "Lee")))
        assertEquals(listOf("Venn WENT OUT TO THE GATE.", "THE NIGHT WAS COLD AND STILL.", "LI SAW Venn COME BACK AT DAWN."), read(one)); assertEquals(3, p.asked.size)
        p.asked.clear(); assertEquals("Lee SAW Venn COME BACK AT DAWN.", read(two)!![2]); assertEquals(listOf("XQ1X saw XQ2X come back at dawn."), p.asked)
        p.asked.clear(); read(two); assertTrue(p.asked.isEmpty())
        // None any more: both ask again, the one between doesn't.
        assertEquals(listOf("WEN WENT OUT TO THE GATE.", "THE NIGHT WAS COLD AND STILL.", "LI SAW WEN COME BACK AT DAWN."), read(null)); assertEquals(2, p.asked.size)
        p.dead = true; assertEquals("WEN WENT OUT TO THE GATE.", read(one)!![0]); p.dead = false; assertEquals("Venn WENT OUT TO THE GATE.", read(one)!![0])
    }
    /** From what is kept on disk, as after the app was closed: the words it was made with are kept beside it. */
    @Test fun keptWithItsWords() = runBlocking<Unit> {
        val p = Google(); val key = "t|glossary-kept-" + System.nanoTime(); val g = Glossary(listOf(say("Wen", "Venn")))
        translateChapter(p, key, chapter, "fr", "en", g)
        val kept = p.files.getValue("novels.json"); assertTrue(Regex("\"terms\":\\{\"0\":\"[0-9a-f]{8}\",\"2\":").containsMatchIn(kept), kept)
        assertTrue(p.files.keys.any { it.startsWith("novel-") }); assertEquals("", g.sign("The night"))
    }
    /** Where a translator loses the mark, the word is put in its place itself and asked for once more. */
    @Test fun markLost() = runBlocking<Unit> {
        val p = Google(loses = "dawn")
        val got = translateChapter(p, "t|glossary-lost-" + System.nanoTime(), chapter, "fr", "en", Glossary(listOf(say("Wen", "Venn")))).said()!!
        assertEquals("Venn WENT OUT TO THE GATE.", got[0]); assertEquals("LI SAW VENN COME BACK AT DAWN.", got[2]); assertTrue("Li saw Venn come back at dawn." in p.asked)
    }

    @Test fun tokens() {
        val s = "Lin Feng looked up."; assertEquals(listOf("Lin", "Feng", "looked", "up."), tokens(s).map { s.substring(it.first, it.last + 1) })
        val z = "林风 said修炼"; assertEquals(listOf("林", "风", "said", "修", "炼"), tokens(z).map { z.substring(it.first, it.last + 1) })
    }

    private class Wiki(val pages: Map<String, String>) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), GlobalScope) {
        val asked = mutableListOf<String>()
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { val w = if ("action=raw" in url) "raw " + java.net.URLDecoder.decode(url.substringAfter("title="), "UTF-8") else java.net.URLDecoder.decode(url.substringAfterLast('/'), "UTF-8"); asked += w
            assertTrue("User-Agent" in headers); return pages[w]?.let { Answer(200, it.encodeToByteArray()) } ?: Answer(404, "{}".encodeToByteArray()) }
    }
    private fun page(lang: String, name: String, kind: String, vararg says: String) = "\"$lang\":[{\"partOfSpeech\":\"$kind\",\"language\":\"$name\",\"definitions\":[${says.joinToString(",") { "{\"definition\":${JsonPrimitive(it)}}" }}]}]"
    @Test fun dictionary() = runBlocking<Unit> {
        val w = Wiki(mapOf(
            "relented" to "{${page("en", "English", "Verb", "<span class=\"use-with-mention\">simple past and past participle of <span class=\"form-of-definition-link\"><a href=\"/wiki/relent\" title=\"relent\">relent</a></span></span>").replace("simple past", "<i class='form-of-definition'></i>simple past")}}",
            "relent" to "{${page("en", "English", "Verb", "<style>.a{color:red}</style>To give in&nbsp;or be <b>swayed</b>; to become less hard, harsh, or cruel.", "", "To slacken &amp; abate.")}}",
            "gift" to "{${page("en", "English", "Noun", "Something given to another voluntarily.")},${page("de", "German", "Noun", "poison")}}",
            "修煉" to "{${page("zh", "Chinese", "Verb", "to practise")}}", "raw 修道炼" to "==Chinese==\n{{zh-see|修煉|s}}", "go" to "{${page("en", "English", "Verb", "To move.")}}",
            "went" to "{\"en\":[${page("en", "English", "Verb", "<span class='form-of-definition'>simple past of <span class=\"form-of-definition-link\"><a title=\"go\">go</a></span></span>").substringAfter('[').dropLast(1)},${page("en", "English", "Noun", "A course.").substringAfter('[').dropLast(1)}]}",
            "修炼" to "{${page("zh", "Chinese", "Verb", "to practice asceticism")}}"))
        val m = Dictionary.find(w, "“Relented,”", "en", begins = true, keeps = false)
        assertEquals("relent", m.word); assertEquals("relented", m.of); assertEquals(listOf("To give in or be swayed; to become less hard, harsh, or cruel.", "To slacken & abate."), m.kinds.single().says); assertEquals("English", m.tongue)
        assertEquals(listOf("relented", "relent"), w.asked)
        // In the page's own language where it is a word of it; a capital in a sentence is asked for as it is first; whose it is left out.
        assertEquals("poison", Dictionary.find(w, "Gift", "de", false, false).kinds.single().says.single()); assertEquals("Something given to another voluntarily.", Dictionary.find(w, "gift's", "en", false, false).kinds.single().says.single())
        assertEquals("Chinese", Dictionary.find(w, "修炼", "zh-Hant", false, false).tongue); assertEquals("https://en.wiktionary.org/wiki/%E4%BF%AE%E7%82%BC", Dictionary.find(w, "修炼", null, false, false).page)
        // Only a pointer to its traditional page; and one that is a form first and a word of its own after.
        assertEquals("修煉" to "修道炼", Dictionary.find(w, "修道炼", "zh", false, false).let { it.word to it.of })
        val went = Dictionary.find(w, "went", "en", false, false); assertEquals("went", went.word); assertNull(went.of); assertEquals(listOf("Verb", "Verb · go", "Noun"), went.kinds.map { it.name }); assertEquals("simple past of go", went.kinds[0].says.single())
        assertFailsWith<NoSuchWord> { Dictionary.find(w, "Voidwardenx", "en", false, false) }
    }
}
