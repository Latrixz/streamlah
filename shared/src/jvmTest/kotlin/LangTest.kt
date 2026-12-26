package com.streamlah

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.*

private val spokenSources = listOf("commonMain", "javaMain", "androidMain").flatMap { File("src/$it/kotlin").listFiles().orEmpty().toList() }.filter { it.extension == "kt" && it.name != "Lang.kt" }
/** All the app says. */
internal val spoken by lazy {  (spokenSources.flatMap { f -> Regex("""(?<![A-Za-z])tr\("((?:[^"\\]|\\.)*)"""").findAll(f.readText()).map { it.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"") } }.toSet() + spokenData()).toSortedSet() }

/** Every language says all the app says. KEYS=<file> writes what there is to say. */
class LangTest {
    private val keys get() = spoken
    private fun holes(s: String) = Regex("\\{\\d\\}").findAll(s).map { it.value }.sorted().toList()
    @Test fun complete() {
        assertTrue(keys.size > 600, "${keys.size}"); assertTrue(keys.none { "$" in it }, "${keys.filter { "$" in it }}")
        System.getenv("KEYS")?.let { File(it).writeText(Json.encodeToString(keys.toList())) }
        val wrong = ArrayList<String>()
        for (l in appLanguages.keys - "en") {
            val f = File("src/commonMain/composeResources/files/lang/$l.json")
            val m = if (f.exists()) Json.decodeFromString<Map<String, String>>(f.readText()) else emptyMap()
            (keys - m.keys).let { if (it.isNotEmpty()) wrong += "$l lacks ${it.size}: ${it.take(5)}" }
            (m.keys - keys).let { if (it.isNotEmpty()) wrong += "$l has ${it.size} no longer said: ${it.take(5)}" }
            // A count of one need not be said as a number.
            m.forEach { (k, v) -> if (v.isBlank() || holes(k) != holes(v).distinct() && !(k.startsWith("{1} ") && holes(v).isEmpty() && counted(1, k.drop(4)) == "1 " + k.drop(4))) wrong += "$l: \"$k\" is \"$v\"" }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }
    private fun labels(n: String) = Json.decodeFromString<Map<String, String>>(File("src/commonMain/composeResources/files/labels/$n.json").readText())
    /** Settings' search finds only what a page says: a name left in settingsIndex after its line went has no words in the other languages. */
    @Test fun searchedSaid() {
        val gone = settingsIndex.map { it.second }.filter { it !in keys }
        assertTrue(gone.isEmpty(), "settingsIndex names no line says: $gone")
    }
    @Test fun labelled() {
        val means = labels("meant").values.toSet()
        for (l in appLanguages.keys - "en") assertEquals(means, labels(l).filter { it.value.isNotBlank() }.keys, l)
        Labels.meant = labels("meant")
        try {
            assertEquals("Movies · Popular", said("电影 · 热播")); assertEquals("Latest Update", said("Latest Update")); assertEquals("ReelShort", said("ReelShort")); assertEquals("🌏 Japan", said("🌏 日本")); assertEquals("Movies", said("电影 Movies"))
            val two = saidAll(listOf("恋爱", "爱情", "动作")); assertEquals(3, two.toSet().size); assertEquals("Action", two[2])
        } finally { Labels.meant = emptyMap(); Labels.called = emptyMap() }
    }
    @Test fun chosen() {
        assertEquals(listOf("zh", "zh-Hant", "zh-Hant", "zh", "fil", "en", "ms", "id", "tr", "my"), listOf("zh-CN", "zh-TW", "zh-Hant-HK", "zh-Hans-SG", "tl-PH", "sw", "ms-MY", "in_ID", "tr-TR", "my-MM").map { appLanguage(it) })
        assertEquals("2 episodes", counted(2, "episode")); assertEquals("1 source", counted(1, "source"))
    }
    /** Turkish's i keeps its dot in capitals, and İngilizce is found however its first letter is typed. */
    @Test fun turkish() {
        val was = Lang.code
        try {
            kotlinx.coroutines.runBlocking { Lang.use("tr") }
            assertEquals("ŞİMDİ", capitals("Şimdi")); assertEquals("CANLI", capitals(tr("Live")))
            for (q in listOf("ingilizce filmler", "İngilizce filmler")) Asking.asked(q).let { assertEquals(setOf("en"), it.languages, q); assertTrue(it.kinds.isNotEmpty() && it.rest.isEmpty(), q) }
        } finally { kotlinx.coroutines.runBlocking { Lang.use(was) } }
        assertEquals("SHIFT", capitals("shift"))
    }
    /** Burmese, written without spaces between its words: what is asked for in it is found, and its letters are known as its own. */
    @Test fun burmese() {
        val was = Lang.code
        try {
            kotlinx.coroutines.runBlocking { Lang.use("my") }
            for (q in listOf("ကိုရီးယားရုပ်ရှင်", "ကိုရီးယား ရုပ်ရှင်")) Asking.asked(q).let { assertEquals(setOf("ko"), it.languages, q); assertTrue(it.kinds.isNotEmpty() && it.rest.isEmpty(), "$q ${it.rest}") }
        } finally { kotlinx.coroutines.runBlocking { Lang.use(was) } }
        assertEquals(true, inScriptOf("my", 'မ')); assertEquals(false, inScriptOf("my", 'a'))
        assertEquals("Burmese", languageNamed("mya")); assertEquals("MY", languageCode("Burmese"))
        assertTrue(astray("It is fine.", "အဆင်ပြေပါတယ်။", "my").isEmpty()); assertEquals(1, astray("It is fine.", "အဆင် בסדר ပြေပါတယ်။", "my").size)
    }
}
