package com.streamlah

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslateAiTest {
    @AfterTest fun google() { ownAi = { null } }

    @Test fun addresses() {
        assertEquals("http://localhost:11434/v1/chat/completions", aiUrl("http://localhost:11434"))
        assertEquals("http://localhost:11434/v1/chat/completions", aiUrl("localhost:11434/"))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", aiUrl("https://openrouter.ai/api/v1"))
        assertEquals("https://api.deepseek.com/v1/chat/completions", aiUrl("https://api.deepseek.com"))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", aiUrl("https://generativelanguage.googleapis.com/v1beta/openai"))
        assertEquals("https://x.y/chat/completions", aiUrl("https://x.y/chat/completions"))
        assertTrue(aiNearby("http://192.168.1.20:11434")); assertTrue(aiNearby("localhost:1234")); assertTrue(aiNearby("http://172.20.0.2"))
        assertFalse(aiNearby("https://api.deepseek.com")); assertFalse(aiNearby("http://172.40.0.2"))
    }

    @Test fun answers() {
        assertEquals(listOf("Bonjour", "Merci"), aiArray("<think>\nhm, French.\n</think>\n```json\n[\"Bonjour\", \"Merci\"]\n```"))
        assertNull(aiArray("Bonjour"))
        assertEquals(listOf("a"), aiAnswer("""{"choices":[{"message":{"role":"assistant","content":"[\"a\"]"}}]}"""))
    }

    @Test fun kinds() {
        assertEquals(AiKind.OpenAi, AiKind.of("https://api.openai.com/v1")); assertEquals(AiKind.DeepSeek, AiKind.of("https://api.deepseek.com/"))
        assertEquals(AiKind.Ollama, AiKind.of("http://192.168.1.5:11434")); assertEquals(AiKind.LmStudio, AiKind.of("localhost:1234"))
        assertEquals(AiKind.Other, AiKind.of("https://api.groq.com/openai/v1")); assertNull(AiKind.of(""))
        // Each known one's address is asked where it answers.
        assertEquals("https://api.openai.com/v1/models", aiUrl(AiKind.OpenAi.address).removeSuffix("/chat/completions") + "/models")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/models", aiUrl(AiKind.Gemini.address).removeSuffix("/chat/completions") + "/models")
        assertEquals(listOf("gemini-2.5-flash", "gpt-4.1-mini", "qwen3:8b"), aiModelList("""{"data":[{"id":"gpt-4.1-mini"},{"id":"text-embedding-3-small"},{"id":"whisper-1"},{"id":"models/gemini-2.5-flash"},{"id":"qwen3:8b"},{"id":"dall-e-3"}]}"""))
    }

    @Test fun chosen() {
        val k = Keys(aiAddress = "http://localhost:11434", aiModel = "qwen3:8b")
        assertNull(ownAiOf(Prefs(), k))
        assertEquals("qwen3:8b", ownAiOf(Prefs(translator = "ai"), k)?.model)
        assertNull(ownAiOf(Prefs(translator = "ai"), Keys(aiAddress = "http://localhost:11434")))
    }

    /** The style chosen is what the AI is told, and how freely it writes; each kept apart from the others' chapters. */
    @Test fun styles() {
        val k = Keys(aiAddress = "http://localhost:11434", aiModel = "m")
        val literary = ownAiOf(Prefs(translator = "ai", aiStyle = "literary"), k)!!
        assertEquals(AiStyle.Literary, literary.style); assertEquals(AiStyle.Natural, ownAiOf(Prefs(translator = "ai"), k)!!.style)
        fun asked(ai: OwnAi) = Json.parseToJsonElement(aiAsk(ai, listOf("x"), "en", null)).jsonObject
        val o = asked(literary)
        assertEquals(0.5, (o["temperature"] as JsonPrimitive).content.toDouble())
        assertTrue("published novel" in o["messages"]!!.jsonArray[0].jsonObject["content"].toString())
        assertTrue("word for word" in asked(literary.copy(style = AiStyle.Literal))["messages"].toString())
        ownAi = { literary }; val a = translatorMark(); ownAi = { literary.copy(style = AiStyle.Literal) }
        assertTrue(a != translatorMark())
    }

    /** The person's own instructions are told besides the style's, and keep their chapters apart; none, nothing more is told. */
    @Test fun ownInstructions() {
        val k = Keys(aiAddress = "http://localhost:11434", aiModel = "m")
        val plain = ownAiOf(Prefs(translator = "ai"), k)!!
        val mine = ownAiOf(Prefs(translator = "ai", aiPrompt = "  Keep honorifics\nsuch as -san  "), k)!!
        assertEquals("Keep honorifics\nsuch as -san", mine.told)
        fun told(ai: OwnAi) = Json.parseToJsonElement(aiAsk(ai, listOf("x"), "en", null)).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"].toString()
        assertTrue("Keep honorifics such as -san" in told(mine)); assertTrue("The reader also asks" !in told(plain))
        assertEquals(AI_PROMPT_MOST, ownAiOf(Prefs(translator = "ai", aiPrompt = "x".repeat(5000)), k)!!.told.length)
        ownAi = { plain }; val a = translatorMark(); ownAi = { mine }; val b = translatorMark(); ownAi = { mine.copy(told = "Other") }
        assertTrue(a != b && b != translatorMark()); ownAi = { null }
    }

    /** A fake AI: each string upper-cased, its key checked; [short] answers one fewer than asked where more than one is. */
    private class Fake(val short: Boolean = false, val key: String = "", var busy: Int = 0, var answers: Int = -1) : Platform by DesktopPlatform(java.io.File("/tmp/none"), java.io.File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        val asked = mutableListOf<List<String>>(); val urls = mutableListOf<String>(); var told = ""
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer = error("Google asked: $url")
        override suspend fun sendLong(url: String, headers: Map<String, String>, body: String): Answer {
            urls += url
            if (answers > 0) answers-- else if (answers == 0) busy = -1
            if (busy != 0) { busy--; return Answer(429, """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED"}}""".encodeToByteArray()) }
            if (key.isNotEmpty() && headers["Authorization"] != "Bearer $key") return Answer(401, "{}".encodeToByteArray())
            val o = Json.parseToJsonElement(body).jsonObject
            val msgs = o["messages"]!!.jsonArray
            told = (msgs[0].jsonObject["content"] as JsonPrimitive).content
            val texts = Json.parseToJsonElement((msgs[1].jsonObject["content"] as JsonPrimitive).content).jsonArray.map { (it as JsonPrimitive).content }
            asked += texts
            val out = texts.map { it.uppercase() }.let { if (short && it.size > 1) it.drop(1) else it }
            val content = Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), out)
            return Answer(200, """{"choices":[{"message":{"content":${JsonPrimitive(content)}}}]}""".encodeToByteArray())
        }
        override fun note(text: String) {}
    }

    /** The model on the device is sent each line numbered and held to answer each number (it lost its place in a plain array). */
    @Test fun onDeviceNumbered() {
        val o = Json.parseToJsonElement(aiAsk(OwnAi(DEVICE, "Qwen3 1.7B", "/m.gguf"), listOf("a", "b"), "en", "zh")).jsonObject
        assertEquals("""{"1":"a","2":"b"}""", (o["messages"]!!.jsonArray[1].jsonObject["content"] as JsonPrimitive).content)
        val schema = o["response_format"]!!.jsonObject["json_schema"]!!.jsonObject["schema"]!!.jsonObject
        assertEquals("[\"1\",\"2\"]", schema["required"].toString())
        assertEquals(listOf("A", "B"), aiArray("""{"1":"A","2":"B"}"""))
        assertNull(aiArray("""{"1":"A","3":"B"}"""))
        assertEquals(listOf("A", "B"), aiArray("""["A","B"]"""))
    }

    @Test fun translatesWithIt() = runBlocking<Unit> {
        val p = Fake()
        ownAi = { OwnAi("http://localhost:11434", "qwen3:8b", "") }
        val texts = (1..70).map { "line $it" } + "..."
        val got = translateAll(p, texts, "zh-Hant", "ko")!!
        assertEquals(texts.dropLast(1).map { it.uppercase() } + "...", got)
        // A few dozen at a time, what has no letters not asked; told the languages, and Qwen 3 not to think aloud.
        assertEquals(listOf(30, 30, 10), p.asked.map { it.size })
        assertTrue("from Korean (ko) into Traditional Chinese (zh-TW)" in p.told, p.told); assertTrue(p.told.endsWith("/no_think"))
        assertEquals("http://localhost:11434/v1/chat/completions", p.urls.first())
    }

    /** As many not coming back: asked again, then in halves, down to one. */
    @Test fun halves() = runBlocking<Unit> {
        val p = Fake(short = true)
        val got = aiAll(p, OwnAi("https://api.example.com/v1", "m", ""), listOf("a", "b", "c", "d"), "en", null)
        assertEquals(listOf("A", "B", "C", "D"), got)
        assertEquals(listOf(4, 4, 2, 2, 1, 1, 2, 2, 1, 1), p.asked.map { it.size })
    }

    /**
     * Busy (429, as Gemini's free one says asked too fast): the same question asked again a while later, not in halves down to
     * one a paragraph, which asked so much that only a chapter's first line was translated (Telegram, 2026-12-18, into Arabic).
     */
    @Test fun busyWaits() = runBlocking<Unit> {
        AI_BUSY_WAIT = 1
        try {
            val p = Fake(busy = 2)
            var missed = 0
            val got = aiAll(p, OwnAi("https://api.example.com/v1", "m", ""), listOf("a", "b", "c", "d"), "ar", "en", missed = { missed = it })
            assertEquals(listOf("A", "B", "C", "D"), got); assertEquals(0, missed)
            assertEquals(listOf(4), p.asked.map { it.size }); assertEquals(3, p.urls.size)
            // Busy for good (a day's limit): a few times, then nothing more asked; none translated, it couldn't be.
            val q = Fake(busy = -1)
            assertNull(aiAll(q, OwnAi("https://api.example.com/v1", "m", ""), (1..70).map { "line $it" }, "ar", "en"))
            assertTrue(q.urls.size <= 12, "${q.urls.size}")
            // Busy after its first answer: that part translated, the rest left as it was, told, and the chapter not kept.
            ownAi = { OwnAi("https://api.example.com/v1", "m", "") }
            val chapter = (1..70).map { Passage.Text("Paragraph $it") }; val key = "t|c1-busy-" + System.nanoTime()
            var partly = false
            val r = Fake(answers = 1)
            val some = translateChapter(r, key, chapter, "ar", "en") { partly = true }!!.map { (it as Passage.Text).text }
            assertTrue(partly); assertTrue(some.count { it.startsWith("PARAGRAPH") } in listOf(10, 30), "$some")
            // Not kept: asked again, once it answers, and all of it translated.
            r.answers = -1; r.busy = 0; partly = false
            assertEquals(chapter.map { it.text.uppercase() }, translateChapter(r, key, chapter, "ar", "en") { partly = true }?.map { (it as Passage.Text).text })
            assertFalse(partly)
        } finally { AI_BUSY_WAIT = 5_000L }
    }

    /** A chapter kept with paragraphs still as they were (1.3.0 kept it so): not taken, asked again. */
    @Test fun leftOverNotTaken() {
        val words = listOf("Chapter 1", "_Editor:Hellscythe", "Shi Feng held a folder of documents as he sat silently on the leather sofa.")
        assertTrue(leftOver(words, listOf("الفصل 1", "_Editor:Hellscythe", words[2])))
        assertTrue(!leftOver(words, listOf("الفصل 1", "_Editor:Hellscythe", "جلس شي فنغ")))
    }

    /** A wrong key: turned away once, nothing else asked, and said so. */
    @Test fun wrongKey() = runBlocking<Unit> {
        val p = Fake(key = "right")
        assertNull(aiAll(p, OwnAi("https://api.example.com/v1", "m", "wrong"), (1..70).map { "x$it" }, "en", null))
        assertTrue(p.urls.size <= 3, "${p.urls.size}")
        assertEquals(tr("That key wasn't accepted"), aiCheck(p, OwnAi("https://api.example.com/v1", "m", "wrong")))
        assertNull(aiCheck(p, OwnAi("https://api.example.com/v1", "m", "right")))
    }
}
