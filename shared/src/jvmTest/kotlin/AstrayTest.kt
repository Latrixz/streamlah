package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URLDecoder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AstrayTest {
    @AfterTest fun google() { ownAi = { null } }

    private fun words(text: String, said: String, to: String, leaks: Boolean = false) = astray(text, said, to, leaks).map { said.substring(it) }
    private val reported = "ينبغي أن يكون الأمر בסדר الآن!"
    private val right = "ينبغي أن يكون الأمر على ما يرام الآن!"

    @Test fun found() {
        assertEquals(listOf("בסדר"), words("It should be okay now!", reported, "ar"))
        assertEquals(listOf("בסדר גמור"), words("It is okay", "الأمر בסדר גמור الآن", "ar"))
        assertEquals(listOf("灵气"), words("他吸收了灵气。", "He absorbed the 灵气.", "en"))
        assertEquals(listOf("すごい"), words("すごい力だ", "一股すごい的力量", "zh"))
        assertEquals(listOf("привет"), words("Hello there", "नमस्ते привет", "hi"))
        // A name left in the source's own letters is not a slip of a third language.
        assertEquals(emptyList(), words("他吸收了灵气。", "He absorbed the 灵气.", "en", leaks = true))
        assertEquals(listOf("בסדר"), words("It should be okay now!", reported, "ar", leaks = true))
    }

    @Test fun letBe() {
        assertEquals(emptyList(), words("It should be okay now!", right, "ar"))
        assertEquals(emptyList(), words("Room 999, OK?", "الغرفة 999، OK؟", "ar"))
        for ((to, s) in listOf("ta" to "எனக்குத் தெரியாது!", "th" to "ฉันไม่รู้ว่าเขาไปไหน", "hi" to "मुझे नहीं पता।", "bn" to "আমি জানি না।", "ja" to "これは大丈夫なはずだ、コーヒー・タイム！", "ko" to "괜찮을 거야ㅋㅋ", "vi" to "Tôi không biết ở đâu", "ru" to "Всё ещё здесь", "zh-Hant" to "現在應該沒問題了！", "tr" to "Şimdi iyi olmalı", "ar" to "لَا أَعْرِفُ، «حسنًا»؟ ١٢"))
            assertEquals(emptyList(), words("I don't know", s, to), to)
        assertEquals(emptyList(), words("The rune 木 means wood, 森林 a forest", "La rune 木 signifie bois, 森林 une forêt", "fr"))
        assertEquals(emptyList(), words("天魔来了", "The Heavenly Demon (天魔) is here", "en"))
        assertEquals(emptyList(), words("Particle α (゜Д゜)", "Particule α (゜Д゜)", "fr"))
        assertEquals(emptyList(), words("灵气", "灵气", "en"))
    }

    @Test fun specks() {
        for (s in listOf("071F", "0343071F", "l", "T", "ト", "B2", "1 F")) assertFalse(worthSaying(s), s)
        for (s in listOf("I...", "Eh?", "OK", "No. 1871", "Room 999", "何", "네", "え", "ア！", "A!", "لا", "ใช่", "2nd floor", "It's 10 PM")) assertTrue(worthSaying(s), s)
    }

    private class Net(val ai: (List<String>) -> List<String>?, val google: (String, List<String>) -> List<String>? = { _, _ -> null }) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        val asked = ArrayList<List<String>>()
        override fun note(text: String) {}
        override suspend fun sendLong(url: String, headers: Map<String, String>, body: String): Answer {
            val texts = Json.parseToJsonElement(Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content).jsonArray.map { it.jsonPrimitive.content }
            asked += texts
            val said = ai(texts) ?: return Answer(500, ByteArray(0))
            return Answer(200, """{"choices":[{"message":{"content":${JsonPrimitive(JsonArray(said.map(::JsonPrimitive)).toString())}}}]}""".encodeToByteArray())
        }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            val texts = body!!.split('&').map { URLDecoder.decode(it.removePrefix("q="), "UTF-8") }.flatMap { it.split('\n') }
            asked += texts
            val said = google(url, texts) ?: return Answer(500, ByteArray(0))
            return if ("translate_a/t" in url) Answer(200, JsonArray(said.map(::JsonPrimitive)).toString().encodeToByteArray())
            else Answer(200, JsonArray(listOf(JsonArray(listOf(JsonArray(listOf(JsonPrimitive(said.joinToString("\n")))))))).toString().encodeToByteArray())
        }
    }
    private val page = listOf("You can store it or...", "It should be okay now!")
    private fun ai() { ownAi = { OwnAi("https://x.y/v1", "m", "k") } }

    @Test fun askedAgain() = runBlocking<Unit> {
        ai(); var n = 0
        val p = Net({ t -> n++; if (n == 1) listOf("يمكنك تخزينه أو...", reported) else t.map { right } })
        assertEquals(listOf("يمكنك تخزينه أو...", right), translateAll(p, page, "ar", "en"))
        assertEquals(listOf(page, page.drop(1)), p.asked)
    }

    @Test fun thatWordAlone() = runBlocking<Unit> {
        ai()
        val p = Net({ t -> t.map { when (it) { page[0] -> "يمكنك تخزينه أو..."; page[1] -> reported; "בסדר" -> "على ما يرام."; else -> error(it) } } })
        assertEquals(right, translateAll(p, page, "ar", "en")!![1])
        // Left in a sentence written without spaces around it: put apart from the words beside it.
        val q = Net({ t -> t.map { if (it == "灵气") "spirit energy" else "He absorbed灵气and rose." } })
        assertEquals(listOf("He absorbed spirit energy and rose."), translateAll(q, listOf("他吸收了灵气，站了起来。"), "en", "zh"))
    }

    @Test fun busyMeanwhileKeepsWhatCame() = runBlocking<Unit> {
        ai(); var n = 0
        val p = Net({ if (n++ == 0) listOf("يمكنك تخزينه أو...", reported) else null })
        var missed = 0
        assertEquals(reported, translateAll(p, page, "ar", "en", missed = { missed = it })!![1])
        assertEquals(3, n); assertEquals(0, missed)
    }

    @Test fun googleToo() = runBlocking<Unit> {
        val p = Net({ null }, { url, t -> t.map { if (it == page[1]) (if ("translate_a/t" in url) reported else right) else "يمكنك تخزينه أو..." } })
        assertEquals(listOf("يمكنك تخزينه أو...", right), translateAll(p, page, "ar", "en"))
        assertEquals(2, p.asked.size)
        // Names it leaves in the source's letters aren't asked for: a film's are many, and it turns away who asks too much.
        val q = Net({ null }, { _, t -> t.map { "He absorbed the 灵气." } })
        translateAll(q, listOf("他吸收了灵气。"), "en", "zh"); assertEquals(1, q.asked.size)
    }
}
