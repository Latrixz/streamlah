package com.streamlah

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * Everything this app keeps, in one file a person keeps elsewhere: for another device, or after the app is installed anew.
 * [saved] is as the app keeps it (the profile in use, its extensions, the settings); [shelves] are the other profiles' lists
 * and history, by id; [kits] the other extensions' files, by name. The extensions' own files aren't in it: they are installed
 * again from their lists. The passwords of media servers aren't either.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class Backup(@kotlinx.serialization.EncodeDefault val app: String = BACKUP_APP, val version: String = "", val made: Long = 0, val saved: Saved = Saved(),
    val shelves: Map<String, Shelf> = emptyMap(), val kits: Map<String, Kit> = emptyMap()) {
    /** [id]'s lists and history, as the backup has them. */
    fun shelfOf(id: String) = if (id == saved.profile) saved.shelf() else shelves[id]
    /** [p]'s extensions, as the backup has them; null where they were kept apart and aren't in it. */
    fun kitOf(p: Profile): Kit? {
        val now = ordered(saved.profiles).firstOrNull { it.id == saved.profile } ?: Profile(MAIN)
        return if (kitFile(p) == kitFile(now)) saved.kit() else kits[kitFile(p)]
    }
}

const val BACKUP_APP = "StreamLah"
private val lax = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

/** Null when [text] isn't a backup of this app's. */
fun parseBackup(text: String): Backup? = runCatching {
    val o = lax.parseToJsonElement(text.trim()).jsonObject
    if (o["app"]?.jsonPrimitive?.contentOrNull != BACKUP_APP) null else lax.decodeFromJsonElement<Backup>(o)
}.getOrNull()

/** What is here, with what [b] has that isn't: a title, list or mark is never lost by restoring. */
fun Shelf.merged(b: Shelf): Shelf {
    val keys = library.map { it.key }.toHashSet()
    val history = (history.filter { h -> b.history.none { it.title.key == h.title.key && it.at > h.at } } +
        b.history.filter { n -> history.none { it.title.key == n.title.key && it.at >= n.at } }).sortedByDescending { it.at }.take(80)
    val lists = collections.map { own -> b.collections.firstOrNull { it.id == own.id }?.let { o -> own.copy(items = own.items + o.items.filter { t -> own.items.none { it.key == t.key } }) } ?: own } +
        b.collections.filter { o -> collections.none { it.id == o.id } }
    val m = LinkedHashMap(marks)
    for ((k, got) in b.marks) { val own = m[k].orEmpty(); m[k] = own + got.mapValues { (e, v) -> maxOf(v, own[e] ?: 0f) } }
    return Shelf(library + b.library.filter { it.key !in keys }, history, m, (searches + b.searches).distinctBy { it.lowercase() }.take(50), lists)
}

/** How much more [after] holds than [before]: titles in My list, in Keep watching, in the other lists. */
fun gained(before: Shelf, after: Shelf) = Triple(after.library.size - before.library.size,
    after.history.count { a -> before.history.none { it.title.key == a.title.key } },
    after.collections.sumOf { it.items.size } - before.collections.sumOf { it.items.size })

/** The extensions' lists, add-ons and Nuvio lists of [b] that aren't here. Installed extensions are left out: their files are got again. */
fun Kit.merged(b: Kit) = copy(
    repos = repos + b.repos.filter { r -> repos.none { it.url.trimEnd('/') == r.url.trimEnd('/') } },
    addons = addons + b.addons.filter { a -> addons.none { it.base == a.base } },
    nuvio = nuvio + b.nuvio.filter { l -> nuvio.none { it.url == l.url } },
)

/** A key set here stays; one only the backup has is taken. */
fun Keys.filled(b: Keys) = Keys(osKey.ifEmpty { b.osKey }, osName.ifEmpty { b.osName }, osPassword.ifEmpty { b.osPassword }, subdl.ifEmpty { b.subdl },
    subsource.ifEmpty { b.subsource }, tmdb.ifEmpty { b.tmdb }, rd.ifEmpty { b.rd }, ad.ifEmpty { b.ad }, torbox.ifEmpty { b.torbox })
