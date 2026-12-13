package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A Mac reads words off a manga page with Apple's Vision, through `pagewords` (desktopApp/vision, built with the app,
 * beside the player in its native folder); the translation is lettered with Skia. Windows and Linux: [TesseractPageWords].
 */
internal object DesktopPageWords {
    private val helper: File? by lazy {
        if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) return@lazy null
        listOfNotNull(System.getenv("STREAMLAH_PAGEWORDS"), System.getProperty("streamlah.native")?.let { "$it/pagewords" },
            System.getProperty("compose.application.resources.dir")?.let { "$it/native/pagewords" })
            // The packager leaves it without leave to run, as it does the others: given it here.
            .map(::File).firstOrNull { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }?.takeIf { it.canExecute() }
    }
    val here get() = helper != null

    suspend fun words(path: String, lang: String?): List<PageWords>? = withContext(Dispatchers.IO) {
        val h = helper ?: return@withContext null
        runCatching {
            val p = ProcessBuilder(h.path, path, lang ?: "-").redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val out = p.inputStream.readBytes().decodeToString()
            if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); return@runCatching null }
            if (p.exitValue() != 0) return@runCatching null
            Json.parseToJsonElement(out).jsonArray.map { e ->
                val o = e as JsonObject
                fun n(k: String) = o[k]!!.jsonPrimitive.int
                PageWords(n("x"), n("y"), n("w"), n("h"), o["text"]!!.jsonPrimitive.content, n("lines"))
            }
        }.getOrNull()
    }

    suspend fun letter(path: String, out: String, words: List<PageWords>, said: List<String>): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val raw = File(path).readBytes()
            // What Skia can't read (AVIF, HEIC), the Mac's own ImageIO does.
            val pixels = pagePixels(raw) ?: ApplePictures.read(raw, null, null) ?: return@runCatching false
            val bytes = letterSkia(pixels, words, said) ?: return@runCatching false
            val part = File("$out.part"); part.writeBytes(bytes); part.renameTo(File(out))
        }.getOrDefault(false)
    }
}
