package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A stream that played, with the subtitles it came with, and when; [pick] the name of its title's pick as it did ([Store.picked]), which it may have played in place of. */
@Serializable data class KeptLink(val stream: Stream, val subtitles: List<Subtitle> = emptyList(), val at: Long, val pick: String? = null)

/**
 * The link each episode last played with, so it plays again at once instead of being looked for anew: on this device only,
 * as a source's links are often for one address and a while. The latest [MOST] are kept, in links.json.
 */
class LastLinks(private val platform: Platform, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private var all: MutableMap<String, KeptLink>? = null
    private val writing = Mutex()
    /** In a private space: kept here only while it is open, never in the file. */
    var hushed: () -> Boolean = { false }
    private val inSpace = HashMap<String, KeptLink>()
    suspend fun dropSpace() = writing.withLock { inSpace.clear() }

    private suspend fun read(): MutableMap<String, KeptLink> = all ?: (platform.read(FILE)?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { json.decodeFromString<Map<String, KeptLink>>(it) }.getOrNull() }.orEmpty().toMutableMap()).also { all = it }

    /** The one [key] played with, while it is younger than [hours]. */
    suspend fun of(key: String, hours: Int): Streams? = withContext(Dispatchers.Default) {
        val k = writing.withLock { if (hushed()) inSpace[key] else read()[key] }?.takeIf { platform.now() - it.at < hours * 3_600_000L } ?: return@withContext null
        Streams(listOf(k.stream), k.subtitles)
    }

    /** The name of the pick there was as [key]'s link played ([KeptLink.pick]). */
    suspend fun pickOf(key: String): String? = withContext(Dispatchers.Default) { writing.withLock { if (hushed()) inSpace[key] else read()[key] }?.pick }

    fun keep(key: String, stream: Stream, subtitles: List<Subtitle>, pick: String? = null) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            if (hushed()) { inSpace[key] = KeptLink(stream, subtitles, platform.now(), pick); return@withLock }
            val m = read()
            m.remove(key); m[key] = KeptLink(stream, subtitles, platform.now(), pick)
            m.keys.toList().dropLast(MOST).forEach(m::remove)
            runCatching { platform.write(FILE, json.encodeToString(m.toMap())) }
        }
    }

    /** Subtitles that came once [url] was playing: kept with it, where it is still the one kept for [key]. */
    fun more(key: String, url: String, subtitles: List<Subtitle>) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            if (hushed()) { inSpace[key]?.takeIf { it.stream.url == url && it.subtitles != subtitles }?.let { inSpace[key] = it.copy(subtitles = subtitles) }; return@withLock }
            val m = read(); val k = m[key]?.takeIf { it.stream.url == url && it.subtitles != subtitles } ?: return@withLock
            m[key] = k.copy(subtitles = subtitles)
            runCatching { platform.write(FILE, json.encodeToString(m.toMap())) }
        }
    }

    /** It didn't play: looked for anew next time too. */
    fun forget(key: String) = scope.launch(Dispatchers.Default) {
        writing.withLock { if (hushed()) { inSpace.remove(key); return@withLock }; val m = read(); if (m.remove(key) != null) runCatching { platform.write(FILE, json.encodeToString(m.toMap())) } }
    }

    /** Those of these sources ([Source.id]): their extension was updated, removed or set otherwise. */
    fun forgetSources(ids: Collection<String>) = scope.launch(Dispatchers.Default) {
        if (ids.isEmpty()) return@launch
        fun of(k: String) = ids.any { k.startsWith("$it|") }
        writing.withLock {
            inSpace.keys.removeAll(::of)
            val m = read()
            if (m.keys.removeAll(::of)) runCatching { platform.write(FILE, json.encodeToString(m.toMap())) }
        }
    }

    companion object { const val FILE = "links.json"; const val MOST = 300 }
}
