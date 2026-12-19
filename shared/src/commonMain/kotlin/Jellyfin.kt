package com.streamlah

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

/** A Jellyfin or Emby channel's [Title.url]: this, then its id on the server. */
const val JELLYFIN_LIVE = "live:"

private val isoForm = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?(Z|[+-]\\d{2}:?\\d{2})?$")
/** Jellyfin's times ("2026-12-18T20:00:00.0000000Z") in ms; null where it isn't one. */
fun isoMs(x: String): Long? {
    val m = isoForm.find(x.trim()) ?: return null
    val g = m.groupValues
    val base = utcMs(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
    val zone = g[8].takeIf { it.isNotEmpty() && it != "Z" }?.let { z -> val d = z.replace(":", ""); (if (d[0] == '-') -1 else 1) * (d.substring(1, 3).toInt() * 60 + d.substring(3, 5).toInt()) * 60_000L } ?: 0L
    return base - zone
}
/** [ms] as Jellyfin asks for a time, in UTC. */
fun isoTime(ms: Long): String {
    val days = ms.floorDiv(86_400_000L); val rest = ms - days * 86_400_000L
    val (y, mo, d) = civil(days.toInt())
    fun two(n: Long) = n.toString().padStart(2, '0')
    return "$y-${two(mo.toLong())}-${two(d.toLong())}T${two(rest / 3_600_000)}:${two(rest / 60_000 % 60)}:${two(rest / 1000 % 60)}Z"
}

/** Signed in to a Jellyfin or Emby server: its token, and who the person is there. */
class JellyfinLogin(val token: String, val userId: String, val serverName: String?)

private fun jellyfinAuth(device: String, token: String?) =
    "MediaBrowser Client=\"StreamLah\", Device=\"StreamLah\", DeviceId=\"$device\", Version=\"$APP_VERSION\"" + (token?.let { ", Token=\"$it\"" } ?: "")

/** Signs in with a name and password; throws [ServerError] in words where it can't. */
suspend fun jellyfinSignIn(platform: Platform, address: String, user: String, password: String, device: String): JellyfinLogin {
    val headers = mapOf("X-Emby-Authorization" to jellyfinAuth(device, null), "Authorization" to jellyfinAuth(device, null), "Content-Type" to "application/json", "Accept" to "application/json")
    val body = buildJsonObject { put("Username", user); put("Pw", password); put("Password", password) }.toString()
    val a = try { platform.send("$address/Users/AuthenticateByName", headers, body, "POST") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is the address right, and is this device on the same network?", address)) }
    if (a.code == 401 || a.code == 403) throw ServerError(tr("The name or password isn't right"))
    if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", address, a.code))
    val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull() ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val token = o.jStr("AccessToken") ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val id = o.jObj("User")?.jStr("Id") ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val name = runCatching { Json.parseToJsonElement(platform.send("$address/System/Info/Public", mapOf("Accept" to "application/json"), null, "GET").text).jsonObject.jStr("ServerName") }.getOrNull()
    return JellyfinLogin(token, id, name)
}

/**
 * A Jellyfin or Emby server's library, which it has already named and pictured: its own rows (Recently added, then each
 * library, collection and playlist), its search, and each title's page and file. The file is played as it is, the server converting nothing.
 */
class JellyfinShelf(private val platform: Platform, private val s: MediaServer, private val token: String, private val device: String) : ServerShelf {
    private val base = s.address.trimEnd('/')
    private val user = s.userId.orEmpty()
    /** Jellyfin 12 reads only Authorization; Emby, X-Emby-Token. */
    private val own get() = mapOf("Authorization" to jellyfinAuth(device, token), "X-Emby-Token" to token)
    private val headers get() = own + ("Accept" to "application/json")
    private val fields = "PrimaryImageAspectRatio,ProductionYear,CommunityRating,Overview,Genres,ProviderIds,RunTimeTicks,Status,ImageTags,BackdropImageTags"

    private suspend fun ask(path: String, method: String = "GET"): JsonElement {
        if (token.isEmpty()) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        val a = try { platform.send(base + path, headers, null, method) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is this device on the same network?", s.name)) }
        if (a.code == 401) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", s.name, a.code))
        return if (a.bytes.isEmpty()) JsonNull else Json.parseToJsonElement(a.text)
    }
    private fun picture(id: String, tag: String?, kind: String = "Primary", width: Int = 400) = tag?.let { "$base/Items/$id/Images/$kind?maxWidth=$width&tag=$it&quality=90" }

    private fun title(o: JsonObject): Title? {
        val id = o.jStr("Id") ?: return null
        val kind = when (o.jStr("Type")) { "Movie", "Video", "MusicVideo" -> "Movie"; "Series" -> "TvSeries"; "BoxSet", "Folder", "CollectionFolder" -> return null; "Episode" -> "TvSeries"; else -> "Movie" }
        // An episode found by a search opens its series.
        if (o.jStr("Type") == "Episode") { val series = o.jStr("SeriesId") ?: return null; return Title(o.jStr("SeriesName") ?: return null, series, s.sourceId, picture(series, o.jStr("SeriesPrimaryImageTag")), type = kind) }
        return Title(o.jStr("Name") ?: return null, id, s.sourceId, picture(id, o.jObj("ImageTags")?.jStr("Primary")), type = kind, year = o.jInt("ProductionYear"), score = o.jNum("CommunityRating"))
    }
    private fun titles(e: JsonElement) = ((e as? JsonObject)?.get("Items") as? JsonArray ?: e as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::title) }.distinctBy { it.url }

    private val size = 40
    /** At most so many of the server's collections, and of its playlists, each a row of its own. */
    private val sets = 30
    override suspend fun rows(): List<Row> = coroutineScope {
        val latest = async { runCatching { titles(ask("/Users/$user/Items?SortBy=DateCreated&SortOrder=Descending&IncludeItemTypes=Movie,Series&Recursive=true&Limit=$size&Fields=$fields")) }.getOrNull() }
        val views = (ask("/Users/$user/Views") as? JsonObject)?.jObjs("Items").orEmpty()
        // Each library a row; its collections (boxsets) and playlists each one of their own, where the server puts them.
        val parts = views.map { v -> async {
            val id = v.jStr("Id") ?: return@async emptyList()
            when (val kind = v.jStr("CollectionType")) {
                "boxsets", "playlists" -> {
                    val type = if (kind == "boxsets") "BoxSet" else "Playlist"
                    val each = runCatching { (ask("/Users/$user/Items?ParentId=${encodePart(id)}&IncludeItemTypes=$type&Recursive=true&SortBy=SortName&Limit=$sets") as? JsonObject)?.jObjs("Items") }.getOrNull().orEmpty()
                        .filter { it.jStr("MediaType") != "Audio" }
                    each.map { c -> async {
                        val cid = c.jStr("Id") ?: return@async null
                        val section = (if (type == "BoxSet") "set:" else "list:") + cid
                        runCatching { page(section, 1) }.getOrNull()?.takeIf { it.items.isNotEmpty() }?.let { p -> Row(c.jStr("Name") ?: return@async null, p.items, section, p.more) }
                    } }.awaitAll().filterNotNull()
                }
                null, "movies", "tvshows", "homevideos", "mixed", "musicvideos" ->
                    listOfNotNull(runCatching { page("view:$id", 1) }.getOrNull()?.takeIf { it.items.isNotEmpty() }?.let { p -> Row(v.jStr("Name") ?: tr("Titles"), p.items, "view:$id", p.more) })
                else -> emptyList()
            }
        } }.awaitAll().flatten()
        val first = latest.await()?.takeIf { it.isNotEmpty() }?.let { listOf(Row(tr("Recently added"), it, "latest", it.size >= size)) }.orEmpty()
        // Home knows a row by its name: a collection named as a library is left out.
        (first + parts).distinctBy { it.name }
    }
    override suspend fun page(section: String, page: Int): Page {
        val start = (page - 1) * size
        val e = when {
            section == "latest" -> ask("/Users/$user/Items?SortBy=DateCreated&SortOrder=Descending&IncludeItemTypes=Movie,Series&Recursive=true&StartIndex=$start&Limit=$size&Fields=$fields")
            // A collection in the order its films came out; a playlist in its own.
            section.startsWith("set:") -> ask("/Users/$user/Items?ParentId=${encodePart(section.removePrefix("set:"))}&SortBy=ProductionYear,PremiereDate,SortName&SortOrder=Ascending&StartIndex=$start&Limit=$size&Fields=$fields")
            section.startsWith("list:") -> ask("/Playlists/${encodePart(section.removePrefix("list:"))}/Items?UserId=$user&StartIndex=$start&Limit=$size&Fields=$fields")
            else -> ask("/Users/$user/Items?ParentId=${encodePart(section.removePrefix("view:"))}&SortBy=DateCreated,SortName&SortOrder=Descending&IncludeItemTypes=Movie,Series,Video&Recursive=true&StartIndex=$start&Limit=$size&Fields=$fields")
        }
        val total = (e as? JsonObject)?.jInt("TotalRecordCount") ?: 0
        return Page(titles(e), start + size < total)
    }
    override suspend fun search(query: String): List<Title> =
        titles(ask("/Users/$user/Items?SearchTerm=${encodePart(query.trim())}&IncludeItemTypes=Movie,Series&Recursive=true&Limit=60&Fields=$fields"))

    override suspend fun details(t: Title): Details {
        val o = ask("/Users/$user/Items/${encodePart(t.url)}?Fields=$fields,People,MediaSources") as? JsonObject ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val series = o.jStr("Type") == "Series"
        val episodes = if (!series) emptyList() else (ask("/Shows/${encodePart(t.url)}/Episodes?UserId=$user&Fields=Overview,ImageTags") as? JsonObject)?.jObjs("Items").orEmpty().mapNotNull { e ->
            Episode(e.jStr("Name"), e.jInt("ParentIndexNumber"), e.jInt("IndexNumber"), e.jStr("Id") ?: return@mapNotNull null, picture(e.jStr("Id")!!, e.jObj("ImageTags")?.jStr("Primary")), e.jStr("Overview"), null)
        }
        val ids = o.jObj("ProviderIds").orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { k.lowercase() to it } }.toMap()
        val backdrop = (o["BackdropImageTags"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
        return Details(
            (title(o) ?: t).copy(source = t.source),
            o.jStr("Overview")?.trim(), picture(t.url, backdrop, "Backdrop", 1280), (o["Genres"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }, o.jLong("RunTimeTicks")?.let { (it / 600_000_000).toInt() }?.takeIf { it > 0 },
            if (series) null else t.url, episodes, emptyList(),
            o.jObjs("People").filter { it.jStr("Type") == "Actor" }.mapNotNull { p -> Person(p.jStr("Name") ?: return@mapNotNull null, p.jStr("Id")?.let { picture(it, p.jStr("PrimaryImageTag"), width = 200) }, p.jStr("Role")) }.take(30),
            if (o.jStr("Status") == "Ended") "Completed" else null, false, ids, o.jStr("OfficialRating")?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * Its Live TV's channels (a server with none answers with none), in the server's order: each plays from the server
     * ([liveStreams]); radio's in a group of its own.
     */
    suspend fun liveChannels(): List<Channel> {
        val all = (ask("/LiveTv/Channels?UserId=$user&EnableImages=true&ImageTypeLimit=1&EnableUserData=false&AddCurrentProgram=false&EnableFavoriteSorting=false") as? JsonObject)?.jObjs("Items").orEmpty()
        return all.mapNotNull { c ->
            val id = c.jStr("Id") ?: return@mapNotNull null
            val t = Title(c.jStr("Name") ?: return@mapNotNull null, JELLYFIN_LIVE + id, s.sourceId, picture(id, c.jObj("ImageTags")?.jStr("Primary"), width = 300), type = "Live")
            Channel(t, if (c.jStr("ChannelType") == "Radio") tr("Radio") else "", s.sourceId, s.shown, number = c.jStr("ChannelNumber") ?: c.jStr("Number"))
        }
    }
    /** What its channels show from [from] to [to] (ms), by channel title key: the server's own guide. */
    suspend fun programmes(from: Long, to: Long): Map<String, List<Programme>> {
        val out = HashMap<String, ArrayList<Programme>>()
        var start = 0; val page = 2000
        while (true) {
            val e = ask("/LiveTv/Programs?UserId=$user&MinEndDate=${encodePart(isoTime(from))}&MaxStartDate=${encodePart(isoTime(to))}&Fields=Overview&EnableImages=false&EnableUserData=false&EnableTotalRecordCount=false&SortBy=StartDate&StartIndex=$start&Limit=$page") as? JsonObject
            val items = e?.jObjs("Items").orEmpty()
            for (o in items) {
                val ch = o.jStr("ChannelId") ?: continue
                val a = o.jStr("StartDate")?.let(::isoMs) ?: continue; val b = o.jStr("EndDate")?.let(::isoMs) ?: continue
                out.getOrPut(Title("", JELLYFIN_LIVE + ch, s.sourceId).key) { ArrayList() } += Programme(a, b, o.jStr("Name") ?: continue, o.jStr("EpisodeTitle")?.takeIf { it.isNotBlank() }, o.jStr("Overview")?.trim()?.takeIf { it.isNotEmpty() })
            }
            if (items.size < page || start > 40_000) break
            start += page
        }
        return out.mapValues { (_, l) -> l.sortedBy { it.start } }
    }
    /**
     * A channel opened for watching: the server starts it (AutoOpenLiveStream) and gives its HLS, made by the server from
     * whatever the tuner has, so every player here takes it; then the tuner's own address, where the server says it may be played as it is.
     */
    private suspend fun liveStreams(id: String): Streams {
        val profile = buildJsonObject { put("DeviceProfile", buildJsonObject {
            put("MaxStreamingBitrate", 120_000_000)
            put("DirectPlayProfiles", buildJsonArray { add(buildJsonObject { put("Type", "Video"); put("Container", "ts,mpegts,mp4,mkv,hls,m3u8") }) })
            put("TranscodingProfiles", buildJsonArray { add(buildJsonObject { put("Type", "Video"); put("Container", "ts"); put("Protocol", "hls"); put("VideoCodec", "h264,hevc"); put("AudioCodec", "aac,mp3,ac3"); put("Context", "Streaming"); put("BreakOnNonKeyFrames", true) }) })
        }) }
        if (token.isEmpty()) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        // Patient: the server opens the tuner first, which can take a while (and longer the first time).
        val a = try { platform.sendLong("$base/Items/${encodePart(id)}/PlaybackInfo?UserId=$user&AutoOpenLiveStream=true&IsPlayback=true&DeviceId=$device", headers + ("Content-Type" to "application/json"), profile.toString()) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is this device on the same network?", s.name)) }
        if (a.code == 401) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", s.name, a.code))
        val m = runCatching { Json.parseToJsonElement(a.text).jsonObject.jObjs("MediaSources").firstOrNull() }.getOrNull() ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val links = ArrayList<Stream>()
        m.jStr("TranscodingUrl")?.let { links += Stream(s.name, base + it, 0, "M3U8", own, false) }
        val live = m.jStr("LiveStreamId")
        if ((m["SupportsDirectStream"] as? JsonPrimitive)?.booleanOrNull == true || links.isEmpty()) links += Stream(s.name + " · " + tr("Direct"), "$base/Videos/${encodePart(id)}/stream?static=true&MediaSourceId=${encodePart(m.jStr("Id") ?: id)}&DeviceId=$device" + (live?.let { "&LiveStreamId=" + encodePart(it) } ?: ""), 0, "VIDEO", own, false)
        // The tuner's own address, as the server has it: played from here, without the server, where it can be reached.
        m.jStr("Path")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { path ->
            val asks = m.jObj("RequiredHttpHeaders").orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
            links += Stream(nameOfAddress(path), path, 0, if (m.jStr("Container") == "hls" || ".m3u8" in path) "M3U8" else "VIDEO", asks, false)
        }
        return Streams(links, emptyList())
    }

    override suspend fun streams(data: String): Streams {
        if (data.startsWith(JELLYFIN_LIVE)) return liveStreams(data.removePrefix(JELLYFIN_LIVE))
        val o = ask("/Users/$user/Items/${encodePart(data)}?Fields=MediaSources") as? JsonObject ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val sources = o.jObjs("MediaSources").ifEmpty { listOf(buildJsonObject { put("Id", data) }) }
        val links = sources.map { m ->
            val id = m.jStr("Id") ?: data
            val video = m.jObjs("MediaStreams").firstOrNull { it.jStr("Type") == "Video" }
            val label = listOfNotNull(s.name, m.jStr("Name")?.takeIf { sources.size > 1 }, m.jStr("Container")?.uppercase()).joinToString(" · ")
            Stream(label, "$base/Videos/${encodePart(data)}/stream?static=true&MediaSourceId=${encodePart(id)}&DeviceId=$device", video?.jInt("Height") ?: 0, "VIDEO", own, false)
        }
        // Subtitles in files of their own beside the video; those inside it the player finds there.
        val first = sources.first(); val sid = first.jStr("Id") ?: data
        val subtitles = first.jObjs("MediaStreams").filter { it.jStr("Type") == "Subtitle" && (it["IsExternal"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { m ->
            val index = m.jInt("Index") ?: return@mapNotNull null
            val kind = when (m.jStr("Codec")?.lowercase()) { "ass", "ssa" -> "ass"; "vtt", "webvtt" -> "vtt"; else -> "srt" }
            Subtitle(m.jStr("DisplayTitle") ?: m.jStr("Language") ?: tr("Subtitle"), "$base/Videos/${encodePart(data)}/${encodePart(sid)}/Subtitles/$index/Stream.$kind", own, kind)
        }
        return Streams(links, subtitles, resumeMs = (o.jObj("UserData")?.jLong("PlaybackPositionTicks") ?: 0) / 10_000)
    }

    override suspend fun played(data: String, positionMs: Long, durationMs: Long) {
        if (data.startsWith(JELLYFIN_LIVE)) return
        runCatching {
            // At the end, Jellyfin forgets the place by itself, and keeps that it was seen.
            post("/Sessions/Playing/Stopped", buildJsonObject { put("ItemId", data); put("PositionTicks", positionMs * 10_000) })
            if (finished(positionMs, durationMs)) ask("/Users/$user/PlayedItems/${encodePart(data)}", "POST")
        }
    }
    private suspend fun post(path: String, body: JsonObject) { platform.send(base + path, headers + ("Content-Type" to "application/json"), body.toString(), "POST") }
}
