package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A Mac reads words off a manga page with Apple's Vision, through `pagewords` (desktopApp/vision, built with the app,
 * beside the player in its native folder). Windows and Linux: [TesseractPageWords].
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

    /**
     * Read carefully once yet, since the app opened. The first time a copy of pagewords reads carefully, macOS readies
     * Vision's model for it through its Neural Engine compiler (a minute or more), then keeps it; where that compiler is
     * stuck (seen at full load for hours) it fails after minutes and keeps nothing, so every page waited again (the owner's
     * Mac, 2026-12-16). Until it is ready, pages are read quickly (a fraction of a second, rougher, not kept as the page's)
     * while one careful reading readies it on its own; from then on, carefully.
     */
    @Volatile private var ready = false
    @Volatile private var readying = false
    private val readyScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** [rows] only where given: a band of a long page ([readBands]). */
    suspend fun words(path: String, lang: String?, rows: IntRange? = null, say: (String) -> Unit = {}): List<PageWords>? {
        if (ready) return read(path, lang, rows, 90, say)
        // Vision reads only these quickly: another language (Chinese, Japanese, Korean…) read so is made up of other letters.
        // Those wait for the careful reading instead.
        if (!quickly(lang)) return read(path, lang, rows, 400, say)?.also { w -> if (w.all { it.sure }) ready = true }
        startReadying(path, lang, say)
        return read(path, lang, rows, 60, say, quick = true)
    }

    private fun startReadying(path: String, lang: String?, say: (String) -> Unit) {
        if (readying || ready) return
        readying = true
        readyScope.launch {
            val sure = read(path, lang, null, 400, say) != null
            // Read carefully throughout: ready. Else tried again with a later page.
            if (sure && lastSure) { ready = true; say("translate: the careful reading is ready") } else say("translate: the careful reading isn't ready yet, pages read quickly meanwhile")
            readying = false
        }
    }

    /** Back once the careful reading is ready: a page read quickly meanwhile is then read again ([Platform.carefulReading]). */
    suspend fun awaitReady(path: String, lang: String?, say: (String) -> Unit) {
        while (!ready) { startReadying(path, lang, say); kotlinx.coroutines.delay(2000) }
    }

    private fun quickly(lang: String?) = lang == null || lang.lowercase().substringBefore('-') in setOf("en", "fr", "it", "de", "es", "pt")

    /** Whether the last careful reading was careful throughout (pagewords left with 0, not 3). */
    @Volatile private var lastSure = false

    private suspend fun read(path: String, lang: String?, rows: IntRange?, most: Long, say: (String) -> Unit, quick: Boolean = false): List<PageWords>? = withContext(Dispatchers.IO) {
        val h = helper ?: return@withContext null
        runCatching {
            val err = File.createTempFile("pagewords", ".txt")
            val p = ProcessBuilder(listOf(h.path, path, lang ?: "-") + (rows?.let { listOf("${it.first}", "${it.last + 1}") } ?: emptyList()))
                .redirectError(err).apply { if (quick) environment()["PAGEWORDS_QUICK"] = "1" }.start()
            // Read as it goes, so the time limit holds: reading to the end first waited as long as Vision did.
            val got = java.io.ByteArrayOutputStream()
            val reading = Thread { runCatching { p.inputStream.copyTo(got) } }.apply { isDaemon = true; start() }
            val done = p.waitFor(most, TimeUnit.SECONDS)
            if (!done) p.destroyForcibly()
            reading.join(2000)
            val why = err.readText().trim().take(300).also { err.delete() }
            if (!done) { say("translate: the page's words took over $most s to read, left: ${File(path).name}"); return@runCatching null }
            // 3: read, some of it roughly (quickly, the careful reading failing).
            val sure = p.exitValue() == 0
            if (!quick) lastSure = sure
            if (!sure && p.exitValue() != 3) { say("translate: the page's words couldn't be read (${p.exitValue()}): $why"); return@runCatching null }
            if (!sure && !quick) say("translate: read roughly, not kept: $why")
            val out = got.toByteArray().decodeToString()
            val lines = Json.parseToJsonElement(out).jsonArray.map { e ->
                val o = e as JsonObject
                fun n(k: String) = o[k]!!.jsonPrimitive.double
                PageLine(n("x"), n("y"), n("w"), n("h"), o["text"]!!.jsonPrimitive.content)
            }
            pageBlocks(lines, lang?.lowercase()?.substringBefore('-') !in setOf("ja", "zh"))
                .map { if (sure) it else PageWords(it.x, it.y, it.w, it.h, it.text, it.lines, false) }
        }.getOrNull()
    }
}
