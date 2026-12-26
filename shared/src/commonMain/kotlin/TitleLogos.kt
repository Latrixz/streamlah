package com.streamlah

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Titles' logos once looked for, kept on this device (logos.json) by the title's key: its logo's address, or "" where it has none.
 * A page opened again draws its logo, or its name, at once, never one then the other. What is fetched isn't the person's: it neither syncs nor backs up.
 */
class TitleLogos(private val platform: Platform, private val scope: CoroutineScope) {
    private val known = LinkedHashMap<String, String>()
    private var read = false
    private var saving: Job? = null
    init { scope.launch { load() } }

    internal suspend fun load() {
        if (read) return
        val kept = withContext(Dispatchers.Default) { platform.read(FILE)?.takeIf { it.isNotEmpty() }?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() } }.orEmpty()
        // What was learnt meanwhile is newer.
        val now = LinkedHashMap(known); known.clear(); known.putAll(kept); known.putAll(now); read = true
    }

    /** Null: never looked for here (or not read yet). "": it has none. */
    fun of(key: String): String? = known[key]

    suspend fun keep(key: String, logo: String?) {
        load()
        val v = logo.orEmpty()
        if (known[key] == v) return
        known.remove(key); known[key] = v
        while (known.size > MOST) known.remove(known.keys.first())
        saving?.cancel()
        saving = scope.launch { delay(1500); val text = Json.encodeToString(known.toMap()); withContext(Dispatchers.Default) { platform.write(FILE, text) } }
    }

    /** The wide picture, without its name on it, a banner found for a title ([BannerLooks]), beside its logo; null: none known. */
    fun pictureOf(key: String): String? = known[PICTURE + key]?.takeIf { it.isNotEmpty() && !Shapes.poster(it) }
    suspend fun keepPicture(key: String, url: String) = keep(PICTURE + key, url)

    private companion object { const val PICTURE = "picture:"; const val FILE = "logos.json"; const val MOST = 3000 }
}
