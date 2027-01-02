package com.streamlah

/**
 * YouTube's videos as songs: their sound alone, kept from the Browser (Download, as Music), in Music's Downloaded and its
 * player. Played and kept as the engine's YouTube extractor finds the video then ([Store.links] of its link), its AAC file
 * (itag 140) first, which every player here plays. Never listed among Music's sources: it has nothing to look through.
 */
class YouTubeSound(private val store: Store) : MusicSource {
    override val id = SOURCE
    override val name = "YouTube"
    override suspend fun home() = emptyList<MusicShelf>()
    override suspend fun search(query: String) = MusicFound()
    override suspend fun page(item: MusicItem): MusicPage = throw MusicError(tr("Nothing found"))
    override suspend fun stream(t: Song) = at(t, store.music.tones.quality == SoundQuality.Saver) ?: throw MusicError(tr("Nothing found"))
    override suspend fun keep(t: Song) = at(t, false)
    private suspend fun at(t: Song, small: Boolean): MusicStream? {
        val u = watch(t.id)
        val sounds = store.links(directTitle(u, t.title), u).links.flatMap { it.audio }.map { it.url }.distinct()
        return ((if (small) sounds.firstOrNull { Regex("[?&]itag=139(&|$)").containsMatchIn(it) } else null) ?: soundOf(sounds))?.let { MusicStream(it) }
    }

    companion object {
        const val SOURCE = "youtube"
        fun watch(id: String) = "https://www.youtube.com/watch?v=$id"
        /** A name that says nothing of the video: its page's title read before YouTube had put the video's name in it. */
        fun generic(name: String?) = name.isNullOrBlank() || name.trim().equals("YouTube", true)
        /** A video's own name and its channel's, as YouTube says them (oEmbed); null where it says nothing. */
        suspend fun ownName(platform: Platform, id: String): Pair<String, String?>? {
            val text = try { platform.fetch("https://www.youtube.com/oembed?format=json&url=" + encodePart(watch(id))) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { return null }
            val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return null
            fun said(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
            val title = said("title")?.takeIf { !generic(it) } ?: return null
            return title to said("author_name")
        }
        /** Of a video's sound files, the one to keep: AAC (itag 140, else any MP4's), which an iPhone plays as well as the rest; else the first. */
        fun soundOf(urls: List<String>): String? = urls.firstOrNull { Regex("[?&]itag=140(&|$)").containsMatchIn(it) } ?: urls.firstOrNull { "mime=audio%2Fmp4" in it } ?: urls.firstOrNull()

        /**
         * A song's name and its artist, from its video's name and its channel's: "Artist - Song | …", "Song｜English name｜Artist｜…",
         * "…《Song》Artist", with what is no part of it taken away ((Official Video), [MV], 【動態歌詞】, Lyrics). The artist is the
         * channel's name where the video's doesn't say one (an artist's "- Topic" channel its own name).
         */
        fun named(video: String, channel: String?): Pair<String, String?> {
            val owner = channel?.trim()?.removeSuffix(" - Topic")?.removeSuffix(" – Topic")?.trim()?.ifEmpty { null }
            fun clean(t: String) = t.replace(junk, " ").replace(Regex("\\s+"), " ").trim().trim('-', '–', '—', '|', '｜', '·', ' ')
            // A song in Chinese marks: its name; the artist named after it, else the channel.
            Regex("《([^》]+)》\\s*([^|｜《]*)").find(video)?.let { m ->
                val after = clean(m.groupValues[2]).ifEmpty { null }
                return clean(m.groupValues[1]) to (after ?: owner)
            }
            val parts = video.split(Regex("\\s*[|｜]\\s*")).map(::clean).filter { it.isNotEmpty() }
            if (parts.isEmpty()) return clean(video).ifEmpty { video } to owner
            val first = parts[0]
            Regex("^(.+?)\\s+[-–—]\\s+(.+)$").find(first)?.let { m -> return clean(m.groupValues[2]) to clean(m.groupValues[1]) }
            // Its artist among its parts (the channel's name, or one with it): the song the first of the rest.
            val by = owner?.let { o -> parts.drop(1).firstOrNull { it.equals(o, true) || it.contains(o, true) || o.contains(it, true) } }
            if (first.equals(owner, true) && parts.size > 1) return parts[1] to owner
            return first to (by ?: owner)
        }
        /** What a video's name says that is no part of its song's: (Official Video), [MV], 【動態歌詞】, Lyrics, HD. */
        private val junk = Regex("(?i)[(\\[【「]\\s*[^)\\]】」]*(official|music video|mv|lyrics?|lyric video|audio|visuali[sz]er|歌词|歌詞|動態歌詞|动态歌词|hd|4k|live)[^)\\]】」]*[)\\]】」]|\\b(official (music )?video|lyrics? video|with lyrics|動態歌詞|动态歌词)\\b|[♫♪🎵🎶💔❤️♥]")
    }
}
