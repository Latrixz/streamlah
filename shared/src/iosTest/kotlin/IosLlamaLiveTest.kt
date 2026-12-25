@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * llama.cpp's server inside the app (IosLlama) answering with a real model, started twice in the same process as the app does
 * after it stopped (IDLE). Skipped without one: `SIMCTL_CHILD_MODEL=<absolute .gguf> xcrun simctl spawn <udid> …/test.kexe`.
 */
class IosLlamaLiveTest {
    private val model = platform.posix.getenv("MODEL")?.toKString()?.takeIf { with(okio.Path.Companion) { okio.FileSystem.SYSTEM.exists(it.toPath()) } }

    @Test fun answersAndStartsAgain() = runBlocking<Unit> {
        if (model == null) return@runBlocking println("skipped: MODEL")
        val ai = IosLlama(GlobalScope)
        // Asked as the app asks (aiAsk), read as it reads (aiAnswer).
        val lines = listOf("你在干什么？", "谢谢你救了我。")
        val ask = aiAsk(OwnAi(DEVICE, "Qwen3 1.7B", model), lines, "en", "zh-CN")
        repeat(2) { time ->
            val got = aiAnswer(ai.chat(model, ask))
            println("answer $time: $got")
            assertTrue(got != null && got.size == 2 && "thank" in got[1].lowercase(), "$got")
            ai.free()
        }
        ai.ended()
    }
}
