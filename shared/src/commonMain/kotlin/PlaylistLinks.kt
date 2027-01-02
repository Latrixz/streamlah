package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import androidx.compose.ui.unit.dp

/*
 * Playlists sent by link, in two ways. A copy: the playlist as it is now, for anyone, kept sealed by StreamLah Assistant under a code
 * (bot/playlist.js). An invite: into a playlist friends fill together, for whoever has the link while it is on ([SharedLists.peek]).
 * What opens either is after the link's #, which a browser never sends: nobody but who has the link can read them.
 */

/** A playlist someone sent: its name, its songs, and where the source of each is had. */
class PlaylistCopy(val name: String, val songs: List<Pair<Song, SongFrom?>>)

private val LINK_KEY = Regex("[A-Za-z0-9_-]{43}")
/** "CODE.key" of a copy's link, or null where it isn't whole. */
fun copyAddress(code: String?, key: String?): String? = packCode(code)?.let { c -> key?.takeIf(LINK_KEY::matches)?.let { "$c.$it" } }
/** An invite's list, key and secret, as they are after its #; or null. */
fun fillAddress(raw: String?): String? = raw?.trim()?.takeIf { Regex("[A-Za-z0-9_-]{8,40}\\.[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{16,64}").matches(it) }

object PlaylistLinks {
    const val MOST = 1000
    /** As the Assistant takes it (SEALED_MOST there is of what is sealed, a third longer). */
    private const val MOST_TEXT = 290 * 1024
    fun link(address: String) = "$ASSISTANT/playlist/" + address.replaceFirst('.', '#')
    fun invite(l: SharedList) = l.door?.let { "$ASSISTANT/fill#${l.id}.${l.key}.$it" }

    /** [songs] as others may be told them ([tellable]); where that is too long, without their covers, and then by name alone. */
    fun said(store: Store, name: String, songs: List<Song>): String {
        val told = songs.map(store::tellable); val from = told.mapNotNull { it.second }.distinct()
        fun of(f: (Int, Song) -> Song, places: Boolean = true) = buildJsonObject {
            put("n", name.take(120)); if (places) put("f", JsonArray(from.map { songSaid(told[0].first, it)["f"]!! }))
            put("s", JsonArray(told.mapIndexed { i, (s, at) -> JsonObject(songSaid(f(i, s), null) + if (places && at != null) mapOf("i" to JsonPrimitive(from.indexOf(at))) else emptyMap()) }))
        }.toString()
        val whole = of({ _, s -> s }); if (whole.encodeToByteArray().size <= MOST_TEXT) return whole
        val bare = of({ _, s -> s.copy(art = null, artistId = null, albumId = null, genre = null) }); if (bare.encodeToByteArray().size <= MOST_TEXT) return bare
        return of({ i, s -> Song(songId("", songs[i].key), s.title.take(80), FriendSongs.ID, s.artist?.take(60), ms = s.ms, keepable = true) }, places = false)
    }
    fun heard(text: String): PlaylistCopy? = runCatching {
        val o = Json.parseToJsonElement(text).jsonObject; val from = (o["f"] as? JsonArray).orEmpty()
        val songs = (o["s"] as JsonArray).take(MOST).mapNotNull { e -> val x = e as? JsonObject ?: return@mapNotNull null
            songHeard(JsonObject(listOfNotNull(x["s"]?.let { "s" to it }, (x["i"] as? JsonPrimitive)?.intOrNull?.let(from::getOrNull)?.let { "f" to it }).toMap())) }
        PlaylistCopy((o["n"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().take(120).ifEmpty { tr("My playlist") }, songs.distinctBy { it.first.key }).takeIf { it.songs.isNotEmpty() }
    }.getOrNull()

    /** A copy kept under a code: "CODE.key", or why it couldn't be. */
    suspend fun make(store: Store, name: String, songs: List<Song>): Pair<String?, String?> = answered(tr("The link couldn't be made. Try again")) {
        val key = randomBytes(32); val sealed = withContext(Dispatchers.Default) { sealWith(key, said(store, name, songs)) }
        val a = store.platform.send("$ASSISTANT/playlist", mapOf("content-type" to "application/json"), buildJsonObject { put("sealed", sealed) }.toString())
        val code = runCatching { Json.parseToJsonElement(a.text).jsonObject["code"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        copyAddress(code.takeIf { a.ok }, b64u(key))?.let { it to null } ?: (null to if (a.code == 429) tr("Too many links made from here. Try again in an hour") else tr("The link couldn't be made. Try again"))
    }
    suspend fun read(platform: Platform, address: String): Pair<PlaylistCopy?, String?> = answered(tr("The playlist can't be reached. Try again")) {
        val a = platform.send("$ASSISTANT/playlist/${address.substringBefore('.')}.json", emptyMap(), null)
        val over = null to tr("That link is over, or isn't whole. Ask for it again")
        if (a.code == 404) over else if (!a.ok) null to tr("The playlist can't be reached. Try again")
        else withContext(Dispatchers.Default) { runCatching { unsealWith(unb64u(address.substringAfter('.'))!!, Json.parseToJsonElement(a.text).jsonObject["sealed"]!!.jsonPrimitive.content) }.getOrNull()?.let(::heard) }?.let { it to null } ?: over
    }
    private suspend fun <T> answered(failed: String, ask: suspend () -> Pair<T?, String?>): Pair<T?, String?> =
        try { withTimeout(30_000) { ask() } } catch (_: TimeoutCancellationException) { null to failed } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to failed }
}

/** Sends a copy of a playlist by link, as it is now: whoever opens it has their own. */
fun shareCopy(store: Store, nav: Nav, name: String, songs: List<Song>) {
    if (songs.size > PlaylistLinks.MOST) { store.notice = tr("A playlist sent by link holds up to {1} songs", PlaylistLinks.MOST); return }
    store.scope.launch {
        val making = tr("Making the link").also { store.notice = it }
        val (at, why) = PlaylistLinks.make(store, name, songs)
        if (store.notice == making) store.notice = null
        if (at == null) store.notice = why else shareTone(store, nav, name, PlaylistLinks.link(at))
    }
}

/** A copy's link followed: what it is, and to have it. */
fun openCopy(store: Store, nav: Nav, address: String) {
    store.scope.launch { val (c, why) = PlaylistLinks.read(store.platform, address); if (c == null) store.notice = why else showCopy(store, nav, c) }
}
internal fun showCopy(store: Store, nav: Nav, c: PlaylistCopy) {
    val songs = c.songs.map { it.first }
    // Sources it plays with that aren't here: offered, never by themselves.
    val lacks = c.songs.filter { (s, from) -> from != null && store.sources.none { CloudMusic.ID + it.id == s.source } && store.saved.musicPlugins.none { it.id == s.source } }.mapNotNull { it.second }.distinct().take(3)
    nav.sheet = menuOf(c.name, counted(songs.size, "song"), listOf<Doing?>(
        Doing(tr("Add to your playlists"), Icons.plus) { val id = store.music.newList(c.name, songs); store.notice = tr("{1} is in your playlists", c.name); nav.push(Screen.OwnMusic(id)) },
        Doing(tr("Play"), Icons.play) { store.music.player.play(songs, 0) },
    ) + lacks.map { from -> Doing(tr("Install {1}", from.name), Icons.download, 2, note = listPlace(from.list)) {
        store.scope.launch {
            val doing = tr("Installing {1}", from.name).also { store.notice = it }
            val wrong = store.installFrom(from)
            if (store.notice == doing) store.notice = null
            if (wrong != null) store.notice = wrong
            showCopy(store, nav, c)
        }
    } }, main = true, over = tr("Shared with you"), note = if (lacks.isEmpty()) null else tr("Some songs play with a source you don't have. Install only what you trust: without it, they are looked for in yours.")) { Covers(c.name, songs, 56.dp, 10.dp) }
}

/** An invite's link followed: which playlist it is, and into it. */
fun openFill(store: Store, nav: Nav, address: String) {
    val (id, key, door) = address.split('.'); val s = store.music.shared
    if (s.of(id) != null) { nav.push(Screen.OwnMusic(id)); return }
    store.scope.launch { val (a, why) = s.peek(id, key, door); if (a == null) store.notice = why else showFill(store, nav, a, door) }
}
internal fun showFill(store: Store, nav: Nav, a: SharedAsk, door: String) {
    nav.sheet = menuOf(a.name, listOfNotNull(counted(a.songs, "song"), tr("{1} people", a.people).takeIf { a.people > 1 }).joinToString(" · "), listOf(
        Doing(tr("Join"), Icons.people) { store.scope.launch { val wrong = store.music.shared.join(a, door); if (wrong != null) store.notice = wrong else if (store.music.shared.of(a.id) != null) nav.push(Screen.OwnMusic(a.id)) } },
        Doing(tr("Not now"), Icons.close, 2) {},
    ), main = true, over = tr("Fill a playlist together"), note = tr("You add songs to it, and everyone in it sees your name and what you add."), art = signArt(Icons.people, Hue.pink))
}
