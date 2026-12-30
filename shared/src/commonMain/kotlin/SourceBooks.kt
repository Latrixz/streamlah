package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/**
 * The books a Mangayomi source gives as EPUB files (its parseEpub and parseEpubChapter): fetched, read as the person's own are,
 * and the last few kept so each chapter doesn't fetch the whole again. Its words only; a source's pictures aren't shown.
 */
internal class SourceBooks(private val platform: Platform) {
    private class Kept(val url: String, val facts: BookFacts)
    private val last = ArrayList<Kept>()
    private val lock = Mutex()
    private fun file(url: String) = platform.dataPath("cache/source-books")?.let { "$it/${md5(url)}.epub" }

    suspend fun asked(o: JsonObject): String = lock.withLock {
        val url = (o["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: throw EngineError(tr("The source failed"))
        val path = file(url) ?: throw EngineError(tr("The source failed"))
        if (!platform.fileThere(path)) {
            val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            val a = platform.send(url, headers, null)
            if (!a.ok) throw EngineError(tr("The source failed"))
            platform.writeBytes(path, a.bytes)
        }
        try {
            val kept = last.firstOrNull { it.url == url } ?: Kept(url, read(path) { it.facts(url.substringBefore('?').substringAfterLast('/')) }).also {
                last += it; while (last.size > 3) file(last.removeAt(0).url)?.let { p -> platform.delete(p) }
            }
            val b = kept.facts; val names = names(b)
            val chapter = (o["chapter"] as? JsonPrimitive)?.contentOrNull
            if (chapter == null) buildJsonObject { put("title", b.title); put("author", b.author); put("chapters", JsonArray(names.map(::JsonPrimitive))) }.toString()
            else {
                val n = names.indexOf(chapter).takeIf { it >= 0 } ?: throw EngineError(tr("That chapter isn't in this book"))
                val words = read(path) { it.chapter(b.chapters, b.pages, n, "", { true }) { _, _ -> } }
                buildJsonObject { put("html", words.filterIsInstance<Passage.Text>().joinToString("\n") { p -> if (p.heading) "<h2>${plain(p.text)}</h2>" else "<p>${plain(p.text)}</p>" }) }.toString()
            }
        } catch (e: BookError) { platform.delete(path); throw EngineError(e.message ?: "") }
    }
    private suspend fun <T> read(path: String, f: (Epub) -> T): T = withContext(Dispatchers.Default) { platform.readingAt(path) { r -> runCatching { f(Epub(BookZip(r))) } } }?.getOrThrow() ?: throw EngineError(tr("The source failed"))
    /** Each chapter's name, none twice: a source asks for one by it. */
    private fun names(b: BookFacts): List<String> { val seen = HashSet<String>(); return b.chapters.mapIndexed { i, c -> val n = c.name.ifEmpty { tr("Part {1}", i + 1) }; if (seen.add(n)) n else "$n (${i + 1})".also(seen::add) } }
    private fun plain(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")
}
