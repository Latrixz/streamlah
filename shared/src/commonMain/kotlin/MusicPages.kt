package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Sources' front pages, and the albums, artists and playlists opened, kept on this device as Home's rows are ([CACHE]): shown at once the
 * next time while they are asked for again, and while the source can't be reached. Not songs, nor where they play from; never synced.
 * The oldest go beyond [most]; nothing is kept of what is looked at in a private space ([may]).
 */
class MusicPages(private val platform: Platform, private val may: () -> Boolean, most: Int = if (platform.lowMemory) 60 else 200, /** What else of music Clear cache takes: the words found. */ private val also: suspend () -> Unit = {}) {
    @Serializable private class Kept(val key: String, val rows: List<MusicShelf>? = null, val page: MusicPage? = null, val more: ArtistMore? = null)
    private val json = Json { ignoreUnknownKeys = true }
    private val files = KeptFiles(platform, "$CACHE/music-pages.txt", most)

    private fun file(key: String) = "$CACHE/music-" + sha256(key).take(24) + ".json"
    // Their rows' names and genres are said in the app's language.
    private fun homeKey(source: String) = "home|$source|${Lang.code}"
    private fun pageKey(i: MusicItem) = "page|${i.key}|${Lang.code}"

    suspend fun home(source: String): List<MusicShelf>? = read(homeKey(source))?.rows
    suspend fun keep(source: String, rows: List<MusicShelf>) { if (rows.isNotEmpty()) write(Kept(homeKey(source), rows = rows)) }
    suspend fun page(i: MusicItem): MusicPage? = read(pageKey(i))?.page
    suspend fun keep(i: MusicItem, p: MusicPage) { if (p.tracks.isNotEmpty() || p.albums.isNotEmpty() || p.playlists.isNotEmpty()) write(Kept(pageKey(i), page = p)) }

    private fun moreKey(i: MusicItem) = "more|${i.key}"
    suspend fun more(i: MusicItem): ArtistMore? = read(moreKey(i))?.more
    suspend fun keep(i: MusicItem, m: ArtistMore) { if (m.songs.isNotEmpty() || m.alike.isNotEmpty()) write(Kept(moreKey(i), more = m)) }

    private suspend fun read(key: String): Kept? {
        if (!may()) return null
        return withContext(Dispatchers.Default) {
            try { platform.read(file(key))?.takeIf { it.isNotBlank() }?.let { json.decodeFromString<Kept>(it) }?.takeIf { it.key == key }?.also { touch(file(key)) } }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        }
    }
    private suspend fun write(k: Kept) {
        if (!may()) return
        withContext(Dispatchers.Default) {
            try { platform.write(file(k.key), json.encodeToString(k)); touch(file(k.key)) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        }
    }
    private suspend fun touch(f: String) = files.touch(f)
    /** Clear cache: all of it. */
    suspend fun clear() { files.clear(); also() }
}

/** Files of this device that load again by themselves, the [most] used last of them kept: [list] says which, in order. */
internal class KeptFiles(private val platform: Platform, private val list: String, private val most: Int) {
    private val one = Mutex()
    /** The files, the one read or written last at the end. */
    private var order: LinkedHashSet<String>? = null
    private suspend fun order(): LinkedHashSet<String> = order ?: runCatching { platform.read(list) }.getOrNull().orEmpty().lines().filterTo(LinkedHashSet()) { it.isNotBlank() }.also { order = it }
    suspend fun touch(f: String) = one.withLock {
        val o = order(); if (o.lastOrNull() == f) return@withLock
        o.remove(f); o.add(f)
        while (o.size > most) { val old = o.first(); o.remove(old); gone(old) }
        platform.write(list, o.joinToString("\n"))
    }
    private suspend fun gone(f: String) { runCatching { platform.dataPath(f)?.let { if (platform.fileThere(it)) platform.delete(it) } } }
    suspend fun clear() = one.withLock { for (f in order().toList()) gone(f); order = LinkedHashSet(); runCatching { platform.write(list, "") }; Unit }
}
