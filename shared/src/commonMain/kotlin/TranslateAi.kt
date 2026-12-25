package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A person's own AI, asked the way OpenAI's is (Ollama, LM Studio, DeepSeek, OpenRouter, OpenAI…): where, which model, and its key (none for one on their own computer). */
data class OwnAi(val address: String, val model: String, val key: String, val style: AiStyle = AiStyle.Natural, val told: String = "")

/** As much of the person's own instructions as is told ([Prefs.aiPrompt]). */
const val AI_PROMPT_MOST = 1000

/** How the person's own AI writes a translation ([Prefs.aiStyle]): what it is told, and how freely ([temperature]). Google has one way only. */
enum class AiStyle(val key: String, val word: String, val about: String, val told: String, val temperature: Double) {
    Natural("", "Natural", "Smooth, as people speak",
        "Keep it natural, as people speak, and about as short as the original.", 0.2),
    Literal("literal", "Literal", "Close to the original's words and order",
        "Keep as close as you can to the original: word for word, in its order, its idioms translated as they are said rather than by what they mean, while still grammatical.", 0.1),
    Literary("literary", "Literary", "Rich and expressive, as a novel is written",
        "Write it as a published novel's translation: rich, expressive and vivid, the characters' voices, feelings and idioms kept, honorifics and terms of a genre (cultivation, ranks, titles) as its readers know them.", 0.5);
    val label get() = tr(word)
    val note get() = tr(about)
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: Natural }
}

/** The person's own AI, where they chose it to translate and said where it is; else null, and Google translates. Set by the [Store]. */
var ownAi: () -> OwnAi? = { null }

/** The model on this device, where one is here and can run ([Models.asAi]); else null. Set by the [Store]. */
var deviceModel: () -> OwnAi? = { null }

/**
 * What translates as [p] says: the person's own AI, or the model on this device (where none is here, as on a TV the choice came
 * to by sync, Google does); null for Google.
 */
fun ownAiOf(p: Prefs, k: Keys) = when {
    p.translator == DEVICE -> deviceModel()?.copy(style = AiStyle.of(p.aiStyle), told = p.aiPrompt.trim().take(AI_PROMPT_MOST))
    p.translator == "ai" && k.aiAddress.isNotBlank() && k.aiModel.isNotBlank() -> OwnAi(k.aiAddress.trim(), k.aiModel.trim(), k.aiKey.trim(), AiStyle.of(p.aiStyle), p.aiPrompt.trim().take(AI_PROMPT_MOST))
    else -> null
}

/** On this device: its model, not a server. */
val OwnAi.onDevice get() = address == DEVICE

/** Where it is asked: an address as it is given (a server's, "…/v1", the whole "…/chat/completions") to the one that translates. */
internal fun aiUrl(address: String): String {
    var a = address.trim().trimEnd('/')
    if (!a.startsWith("http://") && !a.startsWith("https://")) a = "http://$a"
    return when {
        a.endsWith("/chat/completions") -> a
        Regex("/v\\d+[a-z0-9]*$").containsMatchIn(a) || a.endsWith("/openai") -> "$a/chat/completions"
        else -> "$a/v1/chat/completions"
    }
}

/** On the person's own computer or network: asked one question at a time, as it thinks on one. */
internal fun aiNearby(address: String): Boolean {
    val host = address.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':').lowercase()
    return host == "localhost" || host == "127.0.0.1" || host.endsWith(".local") || host.startsWith("192.168.") || host.startsWith("10.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host)
}

/** A language as an AI is told it: its English name and code. */
internal fun aiLanguage(code: String) = when (code) { "zh" -> "Simplified Chinese (zh-CN)"; "zh-Hant" -> "Traditional Chinese (zh-TW)"; "fil" -> "Filipino (fil)"; "ms" -> "Malay (ms)"; "id" -> "Indonesian (id)"; else -> "${tongueOf(code)?.english ?: languageNamed(code)} ($code)" }

private val aiJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** What is asked: [texts] as a JSON array, into [to], from [from] (null: whatever it is). */
internal fun aiAsk(ai: OwnAi, texts: List<String>, to: String, from: String?): String {
    val fromName = from?.takeIf { it.isNotBlank() && it != "all" && it != "multi" }?.let(::aiLanguage)
    val system = "You translate for a reading and watching app: manga speech balloons, subtitles and novel paragraphs. " +
        // A small model on the device loses its place in a long array (one left out, the last said twice): each one numbered.
        (if (ai.onDevice) "The user sends a JSON object of numbered strings. Translate each one " + (fromName?.let { "from $it " } ?: "") + "into ${aiLanguage(to)}. " +
            "Answer with only a JSON object with the same ${texts.size} numbers, each the translation of the string with that number: no notes, no explanations, no code fences. "
        else "The user sends a JSON array of strings. Translate each one " + (fromName?.let { "from $it " } ?: "") + "into ${aiLanguage(to)}. " +
            "Answer with only a JSON array of exactly ${texts.size} strings, in the same order, each the translation of the string in its place: no notes, no explanations, no code fences. ") +
        // It slips in a word of another language now and then (Hebrew in Arabic, Chinese in English): told not to, and looked for ([mended]).
        "Write every translation wholly in ${aiLanguage(to)}: never a word in another language or its letters. " +
        "Keep names as they are. " + ai.style.told + " A string with nothing to translate comes back as it was." +
        // The person's own words, followed so far as the answer stays a list of as many.
        (if (ai.told.isNotBlank()) " The reader also asks this of the translation; follow it, but always answer with the JSON array as said: ${ai.told.replace('\n', ' ').trim()}" else "") +
        // Qwen 3 thinks aloud first unless told not to: slow, and nothing to do with a translation.
        (if ("qwen3" in ai.model.lowercase()) " /no_think" else "")
    return buildJsonObject {
        put("model", ai.model); put("temperature", ai.style.temperature); put("stream", false)
        // A small model now and then says one word over and over inside a string, which the grammar can't end: on a phone that was
        // 4,000 words for a few lines, eight minutes of it running hot. Held to a few times as long as what it is given (a script as
        // Tamil's takes several for each letter), and kept from saying again what it just said (llama.cpp's DRY).
        if (ai.onDevice) {
            put("max_tokens", 256 + 10 * texts.size + 3 * texts.sumOf { it.length })
            put("dry_multiplier", 0.8); put("dry_base", 1.75); put("dry_allowed_length", 3)
        }
        // A small model on the device leaves out a comma now and then: held to each number, in order, by llama.cpp's grammar.
        if (ai.onDevice) putJsonObject("response_format") {
            put("type", "json_schema")
            putJsonObject("json_schema") {
                put("name", "translations")
                putJsonObject("schema") {
                    put("type", "object"); put("additionalProperties", false)
                    putJsonObject("properties") { texts.indices.forEach { putJsonObject("${it + 1}") { put("type", "string") } } }
                    putJsonArray("required") { texts.indices.forEach { add("${it + 1}") } }
                }
            }
        }
        putJsonArray("messages") {
            addJsonObject { put("role", "system"); put("content", system) }
            addJsonObject { put("role", "user"); put("content", if (ai.onDevice) buildJsonObject { texts.forEachIndexed { i, t -> put("${i + 1}", t) } }.toString() else buildJsonArray { texts.forEach { add(it) } }.toString()) }
        }
    }.toString()
}

/** Its answer's words: a JSON array of strings, found in what it said (its thinking and any fences left out); null where there isn't one. */
internal fun aiAnswer(text: String): List<String>? = runCatching {
    val said = ((aiJson.parseToJsonElement(text).jsonObject["choices"] as JsonArray)[0].jsonObject["message"]!!.jsonObject["content"] as JsonPrimitive).content
    aiArray(said)
}.getOrNull()

internal fun aiArray(said: String): List<String>? {
    val plain = said.replace(Regex("(?s)<think>.*?</think>"), "").trim()
    // The model on the device answers numbered: in its numbers' order, null where one is missing.
    if (plain.startsWith("{")) return runCatching {
        val o = aiJson.parseToJsonElement(plain).jsonObject
        (1..o.size).map { (o["$it"] as JsonPrimitive).content }
    }.getOrNull()
    val start = plain.indexOf('['); val end = plain.lastIndexOf(']')
    if (start < 0 || end <= start) return null
    return runCatching { aiJson.parseToJsonElement(plain.substring(start, end + 1)).jsonArray.map { (it as JsonPrimitive).content } }.getOrNull()
}

/** Asked and turned away for good (a wrong key, a model it hasn't): said as it is, not asked again. */
class AiRefused(val why: String, val short: Boolean = false) : Exception(why)

/**
 * Why the last translation by an AI was turned away: a model on this device short of memory just then ([AiRefused.short]), a
 * wrong key...; null once one goes. The reader offers Google for that chapter where it was memory.
 */
@kotlin.concurrent.Volatile var aiTurnedAway: AiRefused? = null

/** Asked too much or too fast (429), or busy (5xx): the same question is asked again a while later, not in pieces, which asks more. */
class AiBusy(val code: Int) : Exception("busy $code")

/** One question: [texts] into [to]. As many as were asked, or null where it didn't answer so. */
internal suspend fun aiOnce(platform: Platform, ai: OwnAi, texts: List<String>, to: String, from: String?): List<String>? {
    if (ai.onDevice) {
        val engine = platform.deviceAi ?: throw AiRefused(tr("This device can't translate on its own"))
        val said = try { engine.chat(ai.key, aiAsk(ai, texts, to, from)) } catch (e: DeviceShort) { throw AiRefused(tr("Not enough memory free to translate here. Closing other apps frees it"), short = true) }
            catch (e: DeviceCant) { throw AiRefused(tr("This device can't translate on its own")) }
        val got = aiAnswer(said)
        if (got == null || got.size != texts.size) { platform.note("translate: model here answered ${got?.size ?: "no list"} for ${texts.size}"); return null }
        return got
    }
    val head = buildMap { put("Content-Type", "application/json"); if (ai.key.isNotEmpty()) put("Authorization", "Bearer ${ai.key}") }
    val a = platform.sendLong(aiUrl(ai.address), head, aiAsk(ai, texts, to, from))
    if (a.code == 401 || a.code == 403) throw AiRefused(tr("That key wasn't accepted"))
    if (a.code == 404 && "model" in a.text.lowercase()) throw AiRefused(tr("It has no model called {1}", ai.model))
    if (a.code == 429 || a.code in 500..599) { platform.note("translate: own AI said ${a.code} ${a.text.take(200)}"); throw AiBusy(a.code) }
    if (!a.ok) { platform.note("translate: own AI said ${a.code} ${a.text.take(200)}"); return null }
    val got = aiAnswer(a.text)
    if (got == null || got.size != texts.size) { platform.note("translate: own AI answered ${got?.size ?: "no list"} for ${texts.size}"); return null }
    return got
}

/** As many asked at once: a few dozen lines, as a small model on a phone or computer keeps count of. */
private const val AI_LINES = 30
private const val AI_LETTERS = 2400
/** How long a busy AI is given before it is asked again: then three times as long, twice; then the rest is left. */
internal var AI_BUSY_WAIT = 5_000L

/**
 * [texts] into [to], by the person's own AI: as [translateAll] does with Google. Asked a few dozen at a time; where as many don't
 * come back, in halves, down to one at a time. One it couldn't stays as it was; null where none could be (no answer, turned away).
 */
suspend fun aiAll(platform: Platform, ai: OwnAi, texts: List<String>, to: String, from: String?, progress: (Float) -> Unit = {}, missed: (Int) -> Unit = {}, sofar: (List<String>) -> Unit = {}): List<String>? {
    if (texts.isEmpty()) return texts
    val flat = texts.map { it.replace('\n', ' ').trim() }
    val out = flat.toMutableList()
    val parts = ArrayList<IntRange>()
    var i = 0
    while (i < flat.size) {
        var j = i; var size = 0
        while (j < flat.size && (j == i || (j - i < AI_LINES && size + flat[j].length + 1 <= AI_LETTERS))) { size += flat[j].length + 1; j++ }
        parts += i until j; i = j
    }
    val gate = Semaphore(if (ai.onDevice || aiNearby(ai.address)) 1 else 3)
    val count = Mutex(); var done = 0; var left = 0
    var refused: AiRefused? = null
    // Still busy after waiting a minute and more: the rest isn't asked either (a day's limit reached, as Gemini's free one).
    var tired = false
    // One question, asked again while it is busy: a while later each time, the others waiting too, as none is sent meanwhile.
    suspend fun asked(texts: List<String>): List<String>? {
        var wait = AI_BUSY_WAIT
        while (true) {
            if (refused != null || tired) return null
            try { return aiOnce(platform, ai, texts, to, from) }
            catch (e: CancellationException) { throw e }
            catch (e: AiRefused) { refused = e; return null }
            catch (e: AiBusy) { if (wait > AI_BUSY_WAIT * 9) { tired = true; platform.note("translate: own AI still busy, the rest left as it was"); return null }; kotlinx.coroutines.delay(wait); wait *= 3 }
            catch (e: Throwable) { platform.note("translate: own AI didn't answer: ${e.message}"); return null }
        }
    }
    // Asked besides, for a word astray: once, not waited for nor taken as turned away, as what it is about is translated already.
    suspend fun besides(texts: List<String>, from: String?) =
        try { aiOnce(platform, ai, texts, to, from) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    suspend fun ask(texts: List<String>): List<String>? {
        if (refused != null || tired) return null
        val got = asked(texts) ?: asked(texts)
        if (got != null || texts.size == 1 || refused != null || tired) return got
        val half = texts.size / 2
        val a = ask(texts.subList(0, half)); val b = ask(texts.subList(half, texts.size))
        return if (a == null && b == null) null else (a ?: texts.subList(0, half)) + (b ?: texts.subList(half, texts.size))
    }
    val worked = coroutineScope {
        parts.map { r ->
            async {
                gate.withPermit {
                    val part = flat.subList(r.first, r.last + 1)
                    val asked = part.indices.filter { part[it].any(Char::isLetter) }
                    var any = false
                    if (asked.isNotEmpty() && refused == null) {
                        val lines = ask(asked.map { part[it] })?.let { got ->
                            val texts = asked.map { part[it] }
                            // Those given back as they were ([ask]) stay the same strings: they are counted by that just below.
                            // The person's own words may ask for a term to stay as it is: only a third language's is astray then.
                            mended(texts, got, to, leaks = ai.told.isNotBlank(), again = { besides(it, from) }, word = { besides(it, null) })
                        }
                        if (lines != null) any = true
                        // Halves that couldn't be are given back as they were: counted, so a chapter with some left isn't kept as translated.
                        val missing = asked.indices.count { k -> lines == null || lines[k] === part[asked[k]] || lines[k].isBlank() }
                        if (missing > 0) count.withLock { left += missing }
                        if (lines != null) asked.forEachIndexed { k, at -> out[r.first + at] = lines[k].trim().ifEmpty { part[at] } }
                    }
                    // What is translated so far, shown while the rest is asked (a model on a phone takes a while for a chapter).
                    count.withLock { done++; progress(done.toFloat() / parts.size); if (any && done < parts.size) sofar(out.toList()) }
                    any
                }
            }
        }.awaitAll().any { it }
    }
    aiTurnedAway = refused
    refused?.let { platform.note("translate: own AI turned it away: ${it.why}"); return null }
    if (left > 0) missed(left)
    return if (worked || flat.none { t -> t.any(Char::isLetter) }) out else null
}

/** Whether [ai] translates: null where it does, else what is wrong, as said to the person. */
suspend fun aiCheck(platform: Platform, ai: OwnAi): String? = try {
    kotlinx.coroutines.withTimeout(150_000) {
        val got = aiOnce(platform, ai, listOf("Good morning", "Thank you"), "fr", "en")
        if (got == null) tr("It answered, but not with a translation") else null
    }
} catch (e: AiRefused) { e.why } catch (e: kotlinx.coroutines.TimeoutCancellationException) { tr("It didn't answer") } catch (e: CancellationException) { throw e } catch (e: Throwable) { tr("It didn't answer") }

/**
 * The AIs a person is likely to have, as they are chosen in Your own AI: where each is asked, the models to start with, where its
 * key comes from (none for one on their own computer), and what to know of it. [Other]: any asked as OpenAI is, all said by hand.
 */
enum class AiKind(val label: String, val address: String, val models: List<String>, val page: String?, val local: Boolean = false) {
    OpenAi("OpenAI", "https://api.openai.com/v1", listOf("gpt-4.1-mini", "gpt-4o-mini", "gpt-4.1"), "https://platform.openai.com/api-keys"),
    DeepSeek("DeepSeek", "https://api.deepseek.com", listOf("deepseek-chat"), "https://platform.deepseek.com/api_keys"),
    Gemini("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", listOf("gemini-2.5-flash", "gemini-2.5-flash-lite"), "https://aistudio.google.com/apikey"),
    OpenRouter("OpenRouter", "https://openrouter.ai/api/v1", listOf("qwen/qwen-2.5-72b-instruct", "deepseek/deepseek-chat", "google/gemini-2.5-flash", "openai/gpt-4.1-mini"), "https://openrouter.ai/keys"),
    Ollama("Ollama", "http://localhost:11434", listOf("qwen3:8b"), "https://ollama.com/download", local = true),
    LmStudio("LM Studio", "http://localhost:1234", emptyList(), "https://lmstudio.ai", local = true),
    Other("", "", emptyList(), null);
    val shown get() = if (this == Other) tr("Other") else label
    val note get() = when (this) {
        OpenAi -> tr("Paid by use, about a cent a chapter. Add credit under Billing first: ChatGPT Plus doesn't include it")
        DeepSeek -> tr("Paid by use, and cheap. Good with Chinese and Japanese")
        Gemini -> tr("Free up to a limit each day, with a Google account")
        OpenRouter -> tr("One key for many models, Qwen among them. Paid by use")
        Ollama -> tr("Free, on your computer. Install Ollama, then in Terminal: ollama pull qwen3:8b")
        LmStudio -> tr("Free, on your computer. Download a Qwen model in it and turn on its server")
        Other -> tr("Any service asked as OpenAI is: its address, model and key")
    }
    companion object {
        /** Which one an address is: the same host as one of them, the same port as one on the person's computer; else [Other]. Null for none. */
        fun of(address: String): AiKind? {
            if (address.isBlank()) return null
            fun host(a: String) = a.trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
            val h = host(address)
            return entries.firstOrNull { it != Other && !it.local && host(it.address) == h }
                ?: entries.firstOrNull { it.local && aiNearby(address) && h.substringAfter(':', "") == host(it.address).substringAfter(':') } ?: Other
        }
    }
}

/** The models [address] has, as it lists them: those that write (not pictures, voices or embeddings); null where it didn't say. */
suspend fun aiModels(platform: Platform, address: String, key: String): List<String>? = try {
    val url = aiUrl(address).removeSuffix("/chat/completions") + "/models"
    val a = platform.send(url, if (key.isNotBlank()) mapOf("Authorization" to "Bearer ${key.trim()}") else emptyMap(), null)
    if (!a.ok) null else aiModelList(a.text)
} catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

internal fun aiModelList(text: String): List<String>? = runCatching {
    val skip = Regex("embed|whisper|tts|dall-e|image|audio|realtime|moderation|transcribe|search|computer-use|aqa|imagen|veo|babbage|davinci")
    (aiJson.parseToJsonElement(text).jsonObject["data"] as JsonArray).mapNotNull { e -> ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.removePrefix("models/") }
        .filter { !skip.containsMatchIn(it.lowercase()) }.distinct().sorted()
}.getOrNull()
