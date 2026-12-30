package com.streamlah

/**
 * A website's audio file as a song (an MP3, M4A, FLAC… a page offered or played), kept from the Browser into Music: its id the
 * file's address, its [Song.page] the page it was on. Played and kept from that address, on any of the person's devices, as it
 * came by sync. A site's address may last only a while, or only for the device that asked: then the song plays from one of
 * Music's sources that has it (the same name and artist), else it says to open its page, where the person downloads it again.
 * Never listed among Music's sources: it has nothing to look through.
 */
class WebSound(private val store: Store) : MusicSource {
    override val id = SOURCE
    override val name = tr("Websites")
    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    override suspend fun page(item: MusicItem): MusicPage = throw MusicError(tr("Nothing found"))

    override suspend fun stream(t: Song): MusicStream {
        val own = MusicStream(t.id, headersOf(t))
        if (works(t)) return own
        // Gone from where it was: the same song from one of Music's sources, played from there.
        elsewhere(t)?.let { return it }
        throw MusicError(tr("Its link has expired. Open its page to download it again"))
    }
    /** Kept from its address alone: a song found elsewhere may not be kept as one of this site's. */
    override suspend fun keep(t: Song): MusicStream? = MusicStream(t.id, headersOf(t))

    /** What the Browser asked it with on this device (its cookies, its agent), for as long as the app runs; elsewhere its page as where it came from. */
    private fun headersOf(t: Song): Map<String, String> = caught[t.id] ?: t.page?.let { mapOf("Referer" to it) }.orEmpty()

    /** Whether its address still gives the file: asked for its first byte. A server that won't say (no answer to that) is let try. */
    private suspend fun works(t: Song): Boolean {
        val a = runCatching { store.platform.send(t.id, headersOf(t) + ("Range" to "bytes=0-0"), null, "GET") }.getOrNull() ?: return true
        return a.code !in GONE
    }

    /** The same song, by its name and artist, from the first of Music's sources that has it. */
    internal suspend fun elsewhere(t: Song): MusicStream? {
        val all = store.music.sources.all()
        val words = listOfNotNull(t.artist, t.title).joinToString(" ")
        for (s in all) {
            if (s.id == RadioBrowser.ID || s.catalogue) continue
            val found = runCatching { s.search(words).tracks }.getOrNull().orEmpty()
            val same = found.firstOrNull { sameSong(it, t) } ?: continue
            return runCatching { s.stream(same) }.getOrNull() ?: continue
        }
        return null
    }

    companion object {
        const val SOURCE = "web"
        /** What its server says of an address that no longer gives the file. */
        private val GONE = setOf(401, 403, 404, 410)
        /** The headers the Browser asked a file with on this device, by its address: its cookies never leave it. */
        val caught = HashMap<String, Map<String, String>>()

        /** Whether [a] and [b] are one song: their names alike (what is around them taken away), and their artists where both say one. */
        fun sameSong(a: Song, b: Song): Boolean {
            fun plain(x: String) = x.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), " ").filter { it.isLetterOrDigit() }
            if (plain(a.title).isEmpty() || plain(a.title) != plain(b.title)) return false
            val x = a.artist?.let(::plain).orEmpty(); val y = b.artist?.let(::plain).orEmpty()
            return x.isEmpty() || y.isEmpty() || x == y || x in y || y in x
        }

        /**
         * A song of a website's file at [url], found on [page] (whose name is [pageName], whose picture is [art]): its name and artist as
         * the file's name says them ("Artist - Song.mp3"), else as the page's does. A file's own tags tell better once it is here ([tagged]).
         */
        fun songOf(url: String, page: String?, pageName: String?, art: String?): Song {
            val file = runCatching { unescaped(url.substringBefore('?').substringBefore('#').substringAfterLast('/')) }.getOrNull().orEmpty()
                .substringBeforeLast('.').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
            // A file named by a number or a code ("a8f3c1", "track_01") says nothing: the page's name then.
            val meaningful = file.count { it.isLetter() } >= 3 && !Regex("^[0-9a-f]{8,}$", RegexOption.IGNORE_CASE).matches(file.replace(" ", ""))
            val name = if (meaningful) file else pageName?.trim()?.takeIf { it.isNotEmpty() } ?: file.ifEmpty { hostIn(url) ?: url }
            val (title, artist) = name.split(Regex("\\s+[-–—]\\s+"), limit = 2).let { if (it.size == 2 && it[0].isNotBlank() && it[1].isNotBlank()) it[1].trim() to it[0].trim() else name to null }
            return Song(url, title, SOURCE, artist = artist, art = art, keepable = true, page = page)
        }

        /** [s] as the tags in its file's first bytes ([head]) name it (ID3's title, artist and album); [s] where they say nothing. */
        fun tagged(s: Song, head: ByteArray?): Song {
            val t = id3(head ?: return s)
            val title = t["TIT2"]?.takeIf { it.isNotBlank() }; val artist = t["TPE1"]?.takeIf { it.isNotBlank() }; val album = t["TALB"]?.takeIf { it.isNotBlank() }
            if (title == null && artist == null && album == null) return s
            return s.copy(title = title ?: s.title, artist = artist ?: s.artist, album = album ?: s.album)
        }

        /** An ID3v2 tag's text frames (version 3 or 4), by their names. */
        internal fun id3(b: ByteArray): Map<String, String> {
            if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return emptyMap()
            val v = b[3].toInt()
            if (v != 3 && v != 4) return emptyMap()
            fun syncsafe(i: Int) = ((b[i].toInt() and 0x7f) shl 21) or ((b[i + 1].toInt() and 0x7f) shl 14) or ((b[i + 2].toInt() and 0x7f) shl 7) or (b[i + 3].toInt() and 0x7f)
            fun plain(i: Int) = ((b[i].toInt() and 0xff) shl 24) or ((b[i + 1].toInt() and 0xff) shl 16) or ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)
            val end = minOf(b.size, 10 + syncsafe(6))
            var at = 10
            // An extended header, where it says there is one, passed over.
            if (b[5].toInt() and 0x40 != 0 && at + 4 <= end) at += if (v == 4) syncsafe(at) else plain(at) + 4
            val out = HashMap<String, String>()
            while (at + 10 <= end) {
                val id = b.decodeToString(at, at + 4)
                if (!id.all { it.isUpperCase() || it.isDigit() }) break
                val size = if (v == 4) syncsafe(at + 4) else plain(at + 4)
                if (size <= 0 || at + 10 + size > end) break
                if (id.startsWith("T") && id != "TXXX") text(b, at + 10, size)?.let { out[id] = it }
                at += 10 + size
            }
            return out
        }

        /** A text frame's words, in the encoding its first byte names. */
        internal fun words(b: ByteArray, from: Int, size: Int): String? = if (size < 1 || size > b.size) null else text(b, from, size)
        private fun text(b: ByteArray, from: Int, size: Int): String? {
            val body = b.copyOfRange(from + 1, from + size)
            val words = when (b[from].toInt()) {
                0 -> CharArray(body.size) { (body[it].toInt() and 0xff).toChar() }.concatToString()
                1, 2 -> utf16(body, b[from].toInt() == 2)
                else -> body.decodeToString()
            }
            return words.trim('\u0000', ' ', '\uFEFF').takeIf { it.isNotEmpty() }
        }
        private fun utf16(x: ByteArray, bigByDefault: Boolean): String {
            var big = bigByDefault; var i = 0
            if (x.size >= 2 && (x[0].toInt() and 0xff) == 0xFF && (x[1].toInt() and 0xff) == 0xFE) { big = false; i = 2 }
            else if (x.size >= 2 && (x[0].toInt() and 0xff) == 0xFE && (x[1].toInt() and 0xff) == 0xFF) { big = true; i = 2 }
            val sb = StringBuilder()
            while (i + 1 < x.size) {
                val c = if (big) ((x[i].toInt() and 0xff) shl 8) or (x[i + 1].toInt() and 0xff) else ((x[i + 1].toInt() and 0xff) shl 8) or (x[i].toInt() and 0xff)
                if (c == 0) break
                sb.append(c.toChar()); i += 2
            }
            return sb.toString()
        }
    }
}

/** A website's audio file, as the page asks for it or a link to it is pressed: an MP3, M4A, AAC, FLAC, OGG, Opus or WAV, not an ad's. */
fun isAudioAddress(url: String): Boolean {
    if (!url.startsWith("http", true)) return false
    val host = hostIn(url) ?: return false
    if (AdShield.blocks(host)) return false
    val path = url.substringBefore('#').substringBefore('?').lowercase().trimEnd('/')
    if (!Regex("\\.(mp3|m4a|aac|flac|ogg|oga|opus|wav)$").containsMatchIn(path)) return false
    return !Regex("(?i)(preroll|/ads?/|vast|promo|beep|notification|/sounds?/ui|click\\.)").containsMatchIn(url)
}

/** Songs kept from the Browser: a website's file, a YouTube video's sound. On the person's other devices they download from where they came. */
fun fromBrowser(s: Song) = s.source == WebSound.SOURCE || s.source == YouTubeSound.SOURCE
