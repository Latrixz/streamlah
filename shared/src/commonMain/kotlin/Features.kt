package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * A whole part of the app that a person may do without (Settings › Features): off, it leaves the navigation bar, Home, the Library,
 * search, Settings and Settings' search. Films, shows, anime and Shorts are no part: they always stay. Nothing is taken away by it: its
 * extensions, lists and downloads are as they were once it is on again, and links into it (a song opened from elsewhere, a sign-in
 * page) still open. Kept by [name] in [Saved.featuresOff].
 */
enum class Feature(val word: String, val more: String, val media: Media? = null) {
    Live("Live TV", "Channels, guide and playlists"),
    Music("Music", "Songs, radio and lyrics", Media.Music),
    Audiobooks("Audiobooks", "Books read aloud", Media.Audiobooks),
    Manga("Manga", "Comics and their reader", Media.Manga),
    Novels("Novels", "Novels, your books and their reader", Media.Novels),
    Browser("Browser", "Its tab, bookmarks and settings");

    val label get() = tr(word); val about get() = tr(more)
    val on get() = this !in Features.off
    internal val icon: ImageVector get() = media?.icon ?: if (this == Live) Icons.tv else Icons.globe
    internal val hue: Color get() = when (this) { Live -> Hue.red; Music -> Hue.pink; Audiobooks -> Hue.violet; Manga, Browser -> Hue.teal; Novels -> Hue.amber }
}

/**
 * Which are off on this device: its own, in its backups and never synced (the owner's choice: a TV only for streaming, with Music and
 * Manga still on the phone), and every profile's on it. As [Store.saved] last had it, for what asks without a store.
 */
object Features {
    var off by mutableStateOf<Set<Feature>>(emptySet()); private set
    internal fun take(names: Set<String>) { val now = of(names); if (now != off) off = now }
    fun of(names: Set<String>) = Feature.entries.filterTo(LinkedHashSet()) { it.name in names }
    /** Those this app has: Streamlah TV has no readers, audiobooks or Browser. */
    fun here(): List<Feature> = Feature.entries.filter { !Lite.on || it == Feature.Live || it.media?.let { m -> m in Lite.media } == true }
    /** All but what is for watching: what Just streaming puts off. */
    fun beside(): Set<Feature> = here().filterTo(LinkedHashSet()) { it != Feature.Live }
}

/** Whether [this] category's part of the app is on ([Feature]); one that is no part always is. */
val Media.on get() = Features.off.none { it.media == this }

/** Whether [s] is left anywhere: in a category that is on. */
fun Prefs.onHere(s: Source): Boolean = Features.off.isEmpty() || mediaOf(s).let { m -> m.isEmpty() || m.any { it.on } }

/** What Explore explores with one Home for everything: the person's choice, unless its part of the app is off. */
val Prefs.exploringNow get() = exploring.takeIf { e -> Media.entries.none { it.exploring == e && !it.on } } ?: Exploring.Films

/** Whether [this] title's part of the app is on: a title of one that is off is kept, and not shown. */
fun Title.partOn(): Boolean = Features.off.isEmpty() || when {
    spoken -> Feature.Audiobooks.on || Feature.Novels.on
    type == MangaParts.KIND -> Feature.Manga.on
    type == NovelParts.KIND -> Feature.Novels.on
    type == "Live" || source == LIVE -> Feature.Live.on
    else -> true
}

/** The part of the app a page of Settings is of: with it off, the page isn't there. */
val Part.feature: Feature? get() = when (this) { Part.Live -> Feature.Live; Part.Music -> Feature.Music; Part.Manga -> Feature.Manga; Part.Novels -> Feature.Novels; Part.Browser -> Feature.Browser; else -> null }
val Part.on get() = feature?.on != false
