package com.streamlah

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A model really run on this computer: MODEL=<a .gguf> with native/llama-server built (tools/llama.sh). Skipped otherwise.
 * `MODEL=.deps-models/Qwen3-1.7B-Q8_0.gguf ./gradlew :shared:jvmTest --tests '*DeviceLive*'`
 */
class DeviceLiveTest {
    private val model = System.getenv("MODEL")?.let { File(it).let { f -> if (f.isAbsolute) f else File("..", it) } }?.takeIf { it.exists() }
    private val program = File("../desktopApp/native/macos/llama-server").takeIf { it.exists() }

    private class Here(val ai: DeviceAi) : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), kotlinx.coroutines.GlobalScope) {
        override val deviceAi get() = ai
        override fun note(text: String) { println("note: $text") }
    }

    @Test fun translates() = runBlocking<Unit> {
        if (model == null || program == null) return@runBlocking println("skipped: MODEL and native/llama-server")
        val server = LlamaServer(program, File("/tmp/streamlah-live").apply { mkdirs() }, okhttp3.OkHttpClient(), kotlinx.coroutines.GlobalScope)
        val p = Here(server)
        ownAi = { OwnAi(DEVICE, "Qwen3 1.7B", model.absolutePath) }
        try {
            val lines = (1..30).map { "大家好，这是第${it}句话。" }.toMutableList().also {
                it[3] = "你在干什么？"; it[7] = "我不知道他去哪儿了。"; it[12] = "快跑！"; it[20] = "谢谢你救了我。"
            }
            var t = System.currentTimeMillis()
            val got = translateAll(p, lines, "en", "zh-CN")!!
            println("30 lines in ${System.currentTimeMillis() - t} ms"); got.forEachIndexed { i, s -> println("$i: $s") }
            assertEquals(30, got.size)
            assertTrue(got.all { s -> s.none { it in '\u4e00'..'\u9fff' } }, "still Chinese")
            assertTrue("doing" in got[3].lowercase() || "what" in got[3].lowercase(), got[3])
            val novel = listOf(
                "林凡站在山顶，望着远处的云海，心中涌起一股说不出的感慨。三年前，他还是一个被所有人看不起的废物，如今却已是宗门的首席弟子。",
                "\"师兄，长老们都在大殿等你。\"一个年轻的弟子跑上山来，气喘吁吁地说道。",
            )
            t = System.currentTimeMillis()
            val n = translateAll(p, novel, "en", "zh-CN")!!
            println("novel in ${System.currentTimeMillis() - t} ms"); n.forEach(::println)
            assertEquals(2, n.size); assertTrue("Lin Fan" in n[0], n[0])
            // Into scripts that take several tokens a letter, held by the answer's limit and DRY: whole, and none left in English.
            val page = listOf("Home", "Latest chapters", "The hero walks into the old temple at night, looking for his lost sister.", "Sign in", "Read more", "Popular this week", "Comments (12)", "Next chapter")
            for (to in listOf("ta", "ja", "ko")) {
                t = System.currentTimeMillis()
                val g = translateAll(p, page, to, "en")!!
                println("$to in ${System.currentTimeMillis() - t} ms"); g.forEach(::println)
                assertEquals(page.size, g.size)
                assertTrue(g.count { s -> s.any { it in 'a'..'z' } } <= 1, "still English: $g")
            }
        } finally { server.free(); ownAi = { null } }
    }

    /** A manga page into Arabic, many times over: no word of another language left in it (Hebrew's, Telegram 2026-12-25), and how often one came. */
    @Test fun arabicWhole() = runBlocking<Unit> {
        if (model == null || program == null) return@runBlocking println("skipped: MODEL and native/llama-server")
        val server = LlamaServer(program, File("/tmp/streamlah-live").apply { mkdirs() }, okhttp3.OkHttpClient(), kotlinx.coroutines.GlobalScope)
        val p = Here(server); val ai = OwnAi(DEVICE, "Qwen3 1.7B", model.absolutePath)
        val page = listOf("With this...", "Okay... all done!", "It should be all right now!", "You can store it or...", "...we can dispose of it.", "What do you mean? The contents can't be read now.", "Please get rid of it.", "What do you wish to do?")
        ownAi = { ai }
        try {
            var came = 0; var left = 0; val times = 8
            repeat(times) {
                aiOnce(p, ai, page, "ar", "en")?.forEachIndexed { i, s -> if (astray(page[i], s, "ar").isNotEmpty()) { came++; println("astray: $s") } }
                translateAll(p, page, "ar", "en")!!.forEachIndexed { i, s -> if (astray(page[i], s, "ar").isNotEmpty()) { left++; println("left: $s") } else if (it == 0) println(s) }
            }
            println("astray in $came of ${times * page.size} as it answers, $left of as many as translated")
            assertTrue(left <= 1, "$left left")
        } finally { server.free(); ownAi = { null } }
    }
}
