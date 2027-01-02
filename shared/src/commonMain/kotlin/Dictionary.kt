package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/*
 * The novel reader's dictionary (Lims, Discord): a word held and Define pressed, what it means from Wiktionary, free and with no
 * key, in English and put into the reader's language. Only the word is sent, and only when it is asked for.
 */

/** A kind of word (noun, verb) and what it means as one. */
@Serializable data class WordKind(val name: String, val says: List<String>, /** It says only what it is a form of. */ val form: Boolean = false)
/** What [word] means: in the [tongue] it is a word of; [of], the word asked for where that is a form of this one ("relented" of "relent"). */
@Serializable data class WordMeaning(val word: String, val tongue: String, val kinds: List<WordKind>, val of: String? = null) {
    val page get() = "https://en.wiktionary.org/wiki/" + encodePart(word.replace(' ', '_'))
}

/** No page of it, or none that says what it means. */
class NoSuchWord : Exception()

object Dictionary {
    private const val API = "https://en.wiktionary.org/api/rest_v1/page/definition/"
    private const val KEPT = "$CACHE/words.json"
    private const val MOST = 300
    /** The most meanings shown of each kind of word, and the most kinds. */
    private const val SAYS = 4
    private const val KINDS = 5
    @Serializable private data class Kept(val key: String, val meaning: WordMeaning)
    private val lock = Mutex()
    private var kept: List<Kept>? = null
    private suspend fun known(p: Platform) = kept ?: (p.read(KEPT)?.let { runCatching { Json { ignoreUnknownKeys = true }.decodeFromString<List<Kept>>(it) }.getOrNull() } ?: emptyList()).also { kept = it }
    private suspend fun had(p: Platform, key: String) = lock.withLock { known(p).firstOrNull { it.key == key }?.meaning }
    private suspend fun keep(p: Platform, key: String, m: WordMeaning) = lock.withLock {
        val all = (listOf(Kept(key, m)) + known(p).filter { it.key != key }).take(MOST); kept = all
        runCatching { p.write(KEPT, Json.encodeToString(all)) }
    }

    /**
     * What [word] means, in English, as a word of [lang] where it is one. [begins]: it begins a sentence, so its capital says nothing.
     * [keeps]: the answer is kept, to be there with no connection (not in a private space). [NoSuchWord] where there is none; else what went wrong.
     */
    suspend fun find(p: Platform, word: String, lang: String?, begins: Boolean, keeps: Boolean): WordMeaning {
        val plain = bare(word); val low = plain.lowercase(); val whose = Regex("['’]s$")
        val asks = (if (begins) listOf(low, plain) else listOf(plain, low)).flatMap { listOf(it, it.replace(whose, "")) }.filter { it.isNotEmpty() }.distinct()
        for (ask in asks) {
            val key = "${lang.orEmpty()}|$ask"
            had(p, key)?.let { return it }
            // A word in simplified Chinese, or in kana, often has no more than where its page is.
            val m = page(p, ask, lang) ?: elsewhere(p, ask)?.let { base -> page(p, base, lang)?.let { it.first.copy(of = ask) to null } } ?: continue
            val base = m.second?.takeIf { it != ask }?.let { page(p, it, lang)?.first }?.takeIf { it.kinds.isNotEmpty() }
            val (forms, rest) = m.first.kinds.partition { it.form }
            // "Relented" says only that it is relent's past: relent says what it means. "Went" is go's, and an old word of its own: go's after its first line.
            val whole = if (base == null) m.first else if (rest.isEmpty()) base.copy(of = ask) else m.first.copy(kinds = (forms + base.kinds.map { it.copy(name = it.name + " · " + base.word) } + rest).take(KINDS))
            if (whole.kinds.isEmpty()) continue
            if (keeps) keep(p, key, whole)
            return whole
        }
        throw NoSuchWord()
    }
    /** [m] in the language [to], as it is where that says it the same; null where it couldn't be translated. */
    suspend fun into(p: Platform, m: WordMeaning, to: String, keeps: Boolean): WordMeaning? {
        val key = "$to${translatorMark()}|${m.tongue}|${m.word}|${m.of.orEmpty()}"
        had(p, key)?.let { return it }
        val flat = m.kinds.flatMap { listOf(it.name) + it.says }
        val said = translateAll(p, flat, to, "en") ?: return null
        if (said == flat) return m
        var i = 0
        return m.copy(kinds = m.kinds.map { k -> k.copy(name = said[i++], says = k.says.map { said[i++] }) }).also { if (keeps) keep(p, key, it) }
    }

    private suspend fun page(p: Platform, word: String, lang: String?): Pair<WordMeaning, String?>? {
        val a = p.send(API + encodePart(word.replace(' ', '_')), agent + ("Accept" to "application/json"), null, "GET")
        if (a.code == 404) return null
        if (a.code != 200) throw Exception("Wiktionary: ${a.code}")
        return read(a.text, word, lang)
    }
    /** The word whose page has what [word], in Chinese or Japanese, means: {{zh-see|修煉}} on 修炼's. */
    private suspend fun elsewhere(p: Platform, word: String): String? {
        if (word.none { it in '\u3040'..'\u9FFF' }) return null
        val a = p.send("https://en.wiktionary.org/w/index.php?action=raw&title=" + encodePart(word), agent, null, "GET")
        return if (a.code != 200) null else Regex("\\{\\{(?:zh|ja)-see\\|([^|}]+)").find(a.text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != word }
    }
    private val agent get() = mapOf("User-Agent" to "StreamLah/$APP_VERSION (https://github.com/Latrixz/streamlah)")
    /** A page's answer as what [word] means, and the word it is first of all a form of. Null where it isn't one. */
    internal fun read(text: String, word: String, lang: String?): Pair<WordMeaning, String?>? {
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        fun of(key: String?) = (key?.let { o[it] } as? JsonArray)?.filterIsInstance<JsonObject>()?.takeIf { it.isNotEmpty() }
        val own = when (val b = lang?.substringBefore('-')?.lowercase()) { "fil" -> "tl"; "in" -> "id"; else -> b }
        val all = of(own) ?: of("en") ?: o.keys.firstNotNullOfOrNull(::of) ?: return null
        // Under "other" are several languages: the first one's.
        val tongue = all.first().say("language").orEmpty(); val mine = all.filter { it.say("language").orEmpty() == tongue }
        var form: String? = null
        val kinds = mine.mapNotNull { e ->
            val says = (e["definitions"] as? JsonArray)?.mapNotNull { d ->
                val html = (d as? JsonObject)?.say("definition") ?: return@mapNotNull null
                plain(html).takeIf { it.isNotEmpty() }?.let { Triple(it, "form-of-definition" in html, html) }
            }.orEmpty()
            if (says.isEmpty()) null else WordKind(e.say("partOfSpeech").orEmpty(), says.map { it.first }.distinct().take(SAYS), says.all { it.second }).also { k -> if (k.form && form == null) form = says.firstNotNullOfOrNull { formOf(it.third) } }
        }.groupBy { it.name to it.form }.map { (n, ks) -> WordKind(n.first, ks.flatMap { it.says }.distinct().take(SAYS), n.second) }.take(KINDS)
        return WordMeaning(word, tongue, kinds) to form.takeIf { kinds.firstOrNull()?.form == true }
    }
    private fun JsonObject.say(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun formOf(html: String) = html.substringAfter("form-of-definition-link", "").let { Regex("title=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }?.let(::signs)?.takeIf { ':' !in it }
    private val hidden = Regex("<(style|script)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val tags = Regex("<[^>]+>")
    private val spaces = Regex("\\s+")
    private fun plain(html: String) = signs(html.replace(hidden, "").replace(tags, "")).replace(spaces, " ").trim()
    private val named = mapOf("nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "ndash" to "–", "mdash" to "—", "hellip" to "…")
    private fun signs(s: String) = Regex("&(#[xX]?[0-9a-fA-F]+|[a-z]+);").replace(s) { m ->
        val x = m.groupValues[1]
        if (x[0] != '#') named[x] ?: m.value
        else (if (x[1] in "xX") x.drop(2).toIntOrNull(16) else x.drop(1).toIntOrNull())?.takeIf { it in 32..0xFFFF }?.toChar()?.toString() ?: ""
    }
    /** [word] without what stands round it: quotes, a comma, brackets. */
    internal fun bare(word: String) = word.trim().trim { !it.isLetterOrDigit() && it.category != CharCategory.NON_SPACING_MARK && it.category != CharCategory.COMBINING_SPACING_MARK }.replace(spaces, " ")
}
