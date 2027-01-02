package com.streamlah

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import okio.Buffer

/**
 * Pictures of the person's own files, by addresses that are the same on each of their devices: a book's cover ([BOOK_COVER]) and the one
 * inside a song's file ([SONG_ART]), or chosen for a song ([OWN_PICK]: with what was said of it). Read from the file where it is here; else asked for from the device that has it, where it can be reached.
 */
object OwnPictures : Fetcher.Factory<Uri> {
    /** The app's store, once there is one. */
    @kotlin.concurrent.Volatile var store: Store? = null
    /** One at a time: a page of covers mustn't take the network or the disk from what plays. */
    private val room = kotlinx.coroutines.sync.Semaphore(2)

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        val a = data.toString()
        if (!a.startsWith(BOOK_COVER) && !a.startsWith(SONG_ART) && !a.startsWith(OWN_PICK)) return null
        return Fetcher { bytes(a)?.let { b -> SourceFetchResult(ImageSource(Buffer().write(b), options.fileSystem), null, DataSource.DISK) as FetchResult } ?: throw IllegalStateException("No picture") }
    }
    /** The headers a picture that shows by its address alone (what plays: Music's player, the lock screen) is asked for with, by its address: the last few. */
    @kotlin.concurrent.Volatile private var asked: Map<String, Map<String, String>> = emptyMap()
    fun asks(url: String, headers: Map<String, String>?) { if (!headers.isNullOrEmpty() && asked[url] != headers) asked = (asked.entries.map { it.key to it.value }.filter { it.first != url }.takeLast(7) + (url to headers)).toMap() }
    fun headersOf(url: String): Map<String, String>? = asked[url]

    /** Any picture's bytes, one's own or a site's (asked for with [headers]); null where it can't be had. */
    suspend fun any(url: String, headers: Map<String, String>? = headersOf(url)): ByteArray? = try {
        if (url.startsWith("own:")) bytes(url)
        else if (!url.startsWith("http")) null
        else store?.platform?.send(url, headers.orEmpty() + SignIns.of(url).orEmpty(), null)?.takeIf { it.ok && it.bytes.isNotEmpty() }?.bytes
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }

    private suspend fun bytes(a: String): ByteArray? {
        val s = store ?: return null
        if (a.startsWith(OWN_PICK)) return (ChosenCover.now?.takeIf { it.first == a }?.second ?: s.saved.music.details.firstOrNull { it.art == a }?.picture)?.let { kotlin.io.encoding.Base64.decode(it) }
        room.acquire()
        try {
            if (a.startsWith(BOOK_COVER)) { val id = a.removePrefix(BOOK_COVER)
                return s.ownBooks.coverOf(id)?.let { s.platform.readBytes(it) } ?: s.nearby.small(Hands.Cover, id, s.ownBooks.holders(id)) }
            val id = a.removePrefix(SONG_ART)
            return s.ownSongs.artHere(id) ?: s.ownSongs.artThere(id)
        } finally { room.release() }
    }
}
