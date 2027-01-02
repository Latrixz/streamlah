package com.streamlah

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * A profile's music between StreamLah devices, in sealed entries of StreamLah's own, as its collections are: a liked
 * song, an artist followed (or an album or playlist saved), a playlist's name, each of its songs and where in it, and
 * what was played lately (one entry, the latest few), the lists kept downloaded and the playlists pinned (one entry each), the sources' order and those hidden (one entry), and the choices of how songs
 * downloaded elsewhere come (one entry, sent only once they aren't as they begin), the sounds and the player's looks they saved and the look chosen, how songs follow each other, what is shown under their lines, the words of a song that the person chose or moved, and what they say a song is. SkyStream Dev passes over them.
 */

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
@Serializable private data class Placed(val song: Song, val at: Int)
private const val SENT_RECENT = 25

fun isMusicKey(key: String) = key.startsWith("SLm") && !key.startsWith("SLm|")
/** Whose a music entry is. */
fun musicProfile(key: String) = key.split('|').getOrNull(1)

/** Every entry of [m], by key (without its "k|"), as plain text. */
fun musicEntries(profile: String, m: MusicSaved): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (s in m.liked) out["SLmL|$profile|" + md5(s.key)] = json.encodeToString(Song.serializer(), s)
    for (i in m.following + m.kept) out["SLmA|$profile|" + md5(i.key)] = json.encodeToString(MusicItem.serializer(), i)
    for (l in m.lists) if (!l.shared) {
        out["SLmP|$profile|${l.id}"] = l.name
        l.songs.forEachIndexed { n, s -> out["SLmS|$profile|${l.id}|" + md5(s.key)] = json.encodeToString(Placed.serializer(), Placed(s, n)) }
    }
    if (m.recent.isNotEmpty()) out["SLmR|$profile"] = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), m.recent.take(SENT_RECENT))
    for (id in m.keptDown) out["SLmK|$profile|$id"] = "1"
    for (id in m.pinned) out["SLmN|$profile|$id"] = "1"
    // Of playlists shared with friends: when they were last looked at, and those left. What is in them comes from their own server ([SharedLists]).
    for ((id, at) in m.sharedSeen) out["SLmH|$profile|$id"] = "$at"
    for (id in m.sharedLeft) out["SLmG|$profile|$id"] = "1"
    if (m.sources != SourceOrder()) out["SLmO|$profile"] = json.encodeToString(SourceOrder.serializer(), m.sources)
    for (w in m.words) out["SLmW|$profile|" + md5(w.key)] = json.encodeToString(SongWords.serializer(), w)
    for (d in m.details) out["SLmD|$profile|" + md5(d.key)] = json.encodeToString(SongDetails.serializer(), d)
    for (s in m.sounds) out["SLmX|$profile|${s.id}"] = json.encodeToString(SongSound.serializer(), s)
    for (l in m.looks) out["SLmV|$profile|${l.id}"] = json.encodeToString(OwnLook.serializer(), l)
    if (m.look.isNotEmpty()) out["SLmZ|$profile"] = m.look
    if (m.flow != MusicFlow()) out["SLmB|$profile"] = json.encodeToString(MusicFlow.serializer(), m.flow)
    if (m.under != LyricsShown()) out["SLmT|$profile"] = json.encodeToString(LyricsShown.serializer(), m.under)
    if (m.choices != MusicChoices()) out["SLmC|$profile"] = json.encodeToString(MusicChoices.serializer(), m.choices)
    return out
}

/** What changed from [old] to [now]: new or changed entries with their text, gone ones with null. */
fun musicChanges(profile: String, old: MusicSaved, now: MusicSaved): Map<String, String?> {
    // Those said of songs, with pictures in them, only where one changed: this is asked at every song's start.
    val same = old.details === now.details
    val was = musicEntries(profile, if (same) old.copy(details = emptyList()) else old); val is_ = musicEntries(profile, if (same) now.copy(details = emptyList()) else now)
    return is_.filter { (k, v) -> was[k] != v } + (was.keys - is_.keys).associateWith { null }
}

/** [m] with what came from other devices: entries by key, null for gone. */
fun MusicSaved.taking(came: Map<String, String?>): MusicSaved {
    var liked = liked; var following = following; var kept = kept; var recent = recent; var keptDown = keptDown; var choices = choices; var words = words; var pinned = pinned; var sources = sources; var sounds = sounds; var looks = looks; var look = look; var flow = flow; var under = under; var seen = sharedSeen; var left = sharedLeft
    val said = ArrayList<Pair<String, SongDetails?>>()
    val lists = LinkedHashMap<String, OwnPlaylist>(); this.lists.forEach { lists[it.id] = it }
    val songs = LinkedHashMap<String, LinkedHashMap<String, Placed?>>()
    for ((key, v) in came) {
        val p = key.split('|')
        when (p[0]) {
            "SLmL" -> { liked = liked.filter { md5(it.key) != p.getOrNull(2) }; if (v != null) runCatching { json.decodeFromString(Song.serializer(), v) }.getOrNull()?.let { liked = listOf(it) + liked } }
            "SLmA" -> {
                following = following.filter { md5(it.key) != p.getOrNull(2) }; kept = kept.filter { md5(it.key) != p.getOrNull(2) }
                if (v != null) runCatching { json.decodeFromString(MusicItem.serializer(), v) }.getOrNull()?.let { if (it.kind == MusicKind.Artist) following = listOf(it) + following else kept = listOf(it) + kept }
            }
            "SLmW" -> { words = words.filter { md5(it.key) != p.getOrNull(2) }; if (v != null) runCatching { json.decodeFromString(SongWords.serializer(), v) }.getOrNull()?.let { words = words + it } }
            "SLmD" -> p.getOrNull(2)?.let { k -> val d = v?.let { runCatching { json.decodeFromString(SongDetails.serializer(), it) }.getOrNull() }
                if (d != null) said += d.key to d else if (v == null) details.firstOrNull { md5(it.key) == k }?.let { said += it.key to null } }
            "SLmP" -> { val id = p.getOrNull(2) ?: continue; if (lists[id]?.shared == true) continue; if (v == null) lists.remove(id) else lists[id] = lists[id]?.copy(name = v) ?: OwnPlaylist(id, v) }
            "SLmS" -> { val id = p.getOrNull(2) ?: continue; val k = p.getOrNull(3) ?: continue; if (lists[id]?.shared == true) continue; songs.getOrPut(id) { LinkedHashMap() }[k] = v?.let { runCatching { json.decodeFromString(Placed.serializer(), it) }.getOrNull() } }
            // Played lately as the device that changed it last has it (newest wins), so a song taken out, or all cleared, goes
            // everywhere; past the [SENT_RECENT] it sends, the older ones here stay.
            "SLmK" -> { val id = p.getOrNull(2) ?: continue; keptDown = if (v == null) keptDown - id else if (id in keptDown) keptDown else keptDown + id }
            "SLmN" -> { val id = p.getOrNull(2) ?: continue; pinned = if (v == null) pinned - id else if (id in pinned) pinned else pinned + id }
            "SLmH" -> { val id = p.getOrNull(2) ?: continue; seen = if (v == null) seen - id else seen + (id to maxOf(seen[id] ?: 0, v.toLongOrNull() ?: 0)) }
            "SLmG" -> { val id = p.getOrNull(2) ?: continue; left = if (v == null) left - id else { lists.remove(id); left - id + id } }
            "SLmO" -> sources = if (v == null) SourceOrder() else runCatching { json.decodeFromString(SourceOrder.serializer(), v) }.getOrNull() ?: sources
            // One changed stays where it is in the list; a new one comes as it does where it was made (sounds first, looks last).
            "SLmX" -> { val id = p.getOrNull(2) ?: continue; val s = v?.let { x -> runCatching { json.decodeFromString(SongSound.serializer(), x) }.getOrNull()?.tidy() ?: continue }
                sounds = if (s == null) sounds.filter { it.id != id } else if (sounds.any { it.id == id }) sounds.map { if (it.id == id) s else it } else listOf(s) + sounds }
            "SLmV" -> { val id = p.getOrNull(2) ?: continue; val l = v?.let { x -> runCatching { json.decodeFromString(OwnLook.serializer(), x) }.getOrNull()?.tidy() ?: continue }
                looks = if (l == null) looks.filter { it.id != id } else if (looks.any { it.id == id }) looks.map { if (it.id == id) l else it } else looks + l }
            "SLmZ" -> look = v.orEmpty()
            "SLmB" -> flow = if (v == null) MusicFlow() else runCatching { json.decodeFromString(MusicFlow.serializer(), v) }.getOrNull()?.tidy() ?: flow
            "SLmT" -> under = if (v == null) LyricsShown() else runCatching { json.decodeFromString(LyricsShown.serializer(), v) }.getOrNull() ?: under
            // As they begin where it was set back ("" gone), else as they were chosen.
            "SLmC" -> choices = if (v == null) MusicChoices() else runCatching { json.decodeFromString(MusicChoices.serializer(), v) }.getOrNull() ?: choices
            "SLmR" -> if (v == null) recent = emptyList() else runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), v) }.getOrNull()?.let { theirs ->
                recent = (theirs + recent.drop(SENT_RECENT).filter { r -> theirs.none { it.key == r.key } }).take(MusicSaved.RECENT)
            }
        }
    }
    // A playlist gone takes its songs with it.
    val gone = came.filter { it.key.startsWith("SLmP|") && it.value == null }.keys.mapNotNull { it.split('|').getOrNull(2) }.toSet()
    for ((id, changed) in songs) {
        if (id in gone) continue
        val l = lists[id] ?: OwnPlaylist(id, "")
        val placed = l.songs.mapIndexed { n, s -> md5(s.key) to Placed(s, n) }.toMap(LinkedHashMap())
        for ((k, x) in changed) if (x == null) placed.remove(k) else placed[k] = x
        lists[id] = l.copy(songs = placed.values.sortedBy { it.at }.map { it.song })
    }
    return copy(liked = liked.distinctBy { it.key }, following = following.distinctBy { it.key }, kept = kept.distinctBy { it.key }, lists = lists.values.toList(), recent = recent, keptDown = keptDown, choices = choices, words = words, pinned = pinned, sources = sources, sounds = sounds, looks = looks, look = look, flow = flow, under = under, sharedSeen = seen, sharedLeft = left)
        // Last, over what came of the songs themselves, which a device that hadn't heard of it yet may have sent as they were.
        .let { m -> said.fold(m) { a, (k, d) -> a.saying(k, d) }.detailed() }
}
