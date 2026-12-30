package com.streamlah

import kotlinx.serialization.Serializable

const val MAIN = "main"
const val MOST_PROFILES = 8
/** How long a locked profile may be away before it asks its PIN again ([Profile.lockAgain]), in minutes; 0, never. */
val lockAgainChoices = listOf(0, 5, 30, 60)
/** A number means the same picture here and in SkyStream Dev, as sync carries the number: new ones go at the end. */
const val PICTURES = 64
private const val FLAT = 16
const val ROBOT = 20

/** The 3D ones first. */
val pictureOrder = (FLAT until PICTURES) + (0 until FLAT)
fun pictureFile(n: Int): String { val i = n.mod(PICTURES); return "files/avatars/avatar_${(i + 1).toString().padStart(2, '0')}.${if (i < FLAT) "png" else "webp"}" }

/** A person's own Keep watching, list and searches, and the colours they see. The first one is always there. */
@Serializable
data class Profile(
    val id: String, val name: String = "", val avatar: Int = ROBOT, val pin: String? = null, val createdAt: Long = 0, val updatedAt: Long = 1,
    /** Null until this profile has been left or has chosen: then it is as it was. */
    val room: Room? = null, val accent: Accent? = null,
    /** The rest of its look, as a look code (see LookCode): cards, banner, spacing, letters. Kept as it is left; null until then. */
    val look: String? = null,
    /** Locked with a password of letters and digits rather than four digits; [pin] holds its hash either way. */
    val password: Boolean = false,
    /** Has extensions, lists and add-ons of its own, kept in [kitFile]; otherwise it shares those of every profile that doesn't. Not synced itself: its extensions sync where it has its own on the other device too. */
    val ownExtensions: Boolean = false,
    /** A picture of the person's own in place of [avatar]: the name of its file ([photoFile]), made from its text. Synced apart from the profile, in pieces ([photoKey]). */
    val photo: String? = null,
    /** Locked: the app put away this many minutes, its PIN or password is asked again as it is come back to; 0, only as the app starts. */
    val lockAgain: Int = 0,
    /** The player's look, as a [PlayerStyle]'s code: kept as it is left, as [look] is; null until then. */
    val player: String? = null,
) {
    val locked get() = pin != null
    val label get() = name.trim().ifEmpty { tr("Me") }
    fun opens(with: String) = pin == null || pin == pinHash(id, with)
}

/** A profile's own picture, its bytes in base64: a JPEG, or a GIF as it was chosen, that moves. */
fun photoFile(id: String) = "photo-$id.txt"
/** What sync's pieces call it. */
fun photoUrl(id: String) = "photo:$id"
/** Its name, from its text: what was put together from pieces is what was sent. */
fun photoId(text: String) = md5(text).take(16)

/** What a profile that isn't in use keeps in a file of its own. */
@Serializable
data class Shelf(
    val library: List<Title> = emptyList(), val history: List<Progress> = emptyList(),
    val marks: Map<String, Map<String, Float>> = emptyMap(), val searches: List<String> = emptyList(),
    val collections: List<OwnList> = emptyList(),
    val music: MusicSaved = MusicSaved(),
    val plans: List<OwnList> = emptyList(),
)
fun shelfFile(id: String) = "shelf-$id.json"
fun Saved.shelf() = Shelf(library, history, marks, searches, collections, music, plans)
fun Saved.with(s: Shelf) = copy(library = s.library, history = s.history, marks = s.marks, searches = s.searches, collections = s.collections, music = s.music, plans = s.plans)

/** What brings titles: the extensions, their lists, the add-ons and Nuvio lists. That of the profile in use is in [Saved]; the others' are in files. */
@Serializable
data class Kit(
    val repos: List<Repo> = emptyList(), val installed: List<Installed> = emptyList(), val addons: List<Addon> = emptyList(), val nuvio: List<NuvioList> = emptyList(),
    val currentSource: String? = null, val categorised: Set<String> = emptySet(),
)
/** Where [p]'s extensions are kept while another profile is in use: those that share, share one file. The extension files themselves are shared by all. */
const val SHARED_KIT = "kit-shared.json"
fun kitFile(p: Profile) = if (p.ownExtensions) "kit-${p.id}.json" else SHARED_KIT
fun Saved.kit() = Kit(repos, installed, addons, nuvio, currentSource, categorised)
fun Saved.with(k: Kit) = copy(repos = k.repos, installed = k.installed, addons = k.addons, nuvio = k.nuvio, currentSource = k.currentSource, categorised = k.categorised)
/** How a new profile, or one that changes, comes by its extensions. */
enum class Kits { Shared, Fresh, Copy }
/** The settings a profile that starts empty begins with: these, but for what names sources it doesn't have (the category and source Home was at, their order and rows). */
fun Prefs.startingEmpty(): Prefs { val d = Prefs(); return copy(media = d.media, mediaSource = d.mediaSource, mediaOrder = d.mediaOrder, homeMix = d.homeMix, rowsOff = d.rowsOff, catalogs = d.catalogs, orders = orders.copy(first = d.orders.first)) }

fun pinHash(id: String, pin: String) = sha256("skystream-profile:$id:$pin")
/** In hexadecimal. */
expect fun sha256(text: String): String
/** A file's, in hexadecimal. */
expect fun sha256Hex(bytes: ByteArray): String

fun newProfileId(random: kotlin.random.Random = kotlin.random.Random) = (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789".random(random) }.joinToString("")
/** The first picture nobody wears. */
fun unusedPicture(all: List<Profile>): Int { val worn = all.map { it.avatar.mod(PICTURES) }.toSet(); return pictureOrder.firstOrNull { it !in worn } ?: pictureOrder.first() }
/** The first one leads; the others by age. */
fun ordered(all: List<Profile>) = (if (all.any { it.id == MAIN }) all else all + Profile(MAIN)).sortedWith(compareBy({ it.id != MAIN }, { it.createdAt }))
