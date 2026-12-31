package com.streamlah

import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.*

/** The glossary through Google itself, and the reader's dictionary from Wiktionary: only with GLOSSARY=1, as it asks them. */
class GlossaryLive {
    @Test fun real() = runBlocking<Unit> {
        if (System.getenv("GLOSSARY") == null) return@runBlocking
        val p = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), GlobalScope)
        val g = Glossary(listOf(Term("Constellation", said = "Rasi"), Term("Star Stream", said = "Arus Bintang"), Term("Seo-yeon", TermWay.Keep)))
        val said = listOf("The Constellations of the Star Stream looked down on Seo-yeon.", "Seo-yeon's sword sang, and the Constellation fell silent.", "It was raining.")
        for (to in listOf("id", "ta", "zh", "ar", "ja")) { val got = translateWith(p, g, said, to, "en")!!; println("$to: " + got.joinToString(" | "))
            assertTrue("Rasi" in got[0] && "Arus Bintang" in got[0] && "Seo-yeon" in got[0] && "Seo-yeon" in got[1] && "Rasi" in got[1] && got.none { "XQ" in it }, "$to $got"); assertNotEquals(said[2], got[2]) }
        for ((w, l) in listOf("relented" to "en", "修炼" to "zh", "went" to "en", "menghitung" to "id", "Gift" to "de")) Dictionary.find(p, w, l, false, false).let { m -> println("$w ($l) = ${m.word} [${m.tongue}] of=${m.of}: " + m.kinds.joinToString("; ") { it.name + ": " + it.says.joinToString(" / ") }.take(300)); assertTrue(m.kinds.isNotEmpty() && m.kinds.none { k -> k.says.any { '<' in it || "&" in it && ";" in it } }) }
        val m = Dictionary.find(p, "lantern", "en", false, false); println(Dictionary.into(p, m, "ta", false)!!.kinds.first())
        assertFailsWith<NoSuchWord> { Dictionary.find(p, "Voidwardenx", "en", false, false) }
    }
}
