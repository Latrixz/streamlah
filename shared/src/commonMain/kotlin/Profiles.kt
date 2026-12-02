package com.streamlah

import kotlinx.serialization.Serializable

const val MAIN = "main"
const val MOST_PROFILES = 8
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
) {
    val locked get() = pin != null
    val label get() = name.trim().ifEmpty { tr("Me") }
    fun opens(with: String) = pin == null || pin == pinHash(id, with)
}

/** What a profile that isn't in use keeps in a file of its own. */
@Serializable
data class Shelf(
    val library: List<Title> = emptyList(), val history: List<Progress> = emptyList(),
    val marks: Map<String, Map<String, Float>> = emptyMap(), val searches: List<String> = emptyList(),
    val collections: List<OwnList> = emptyList(),
)
fun shelfFile(id: String) = "shelf-$id.json"
fun Saved.shelf() = Shelf(library, history, marks, searches, collections)
fun Saved.with(s: Shelf) = copy(library = s.library, history = s.history, marks = s.marks, searches = s.searches, collections = s.collections)

fun pinHash(id: String, pin: String) = sha256("skystream-profile:$id:$pin")
/** In hexadecimal. */
expect fun sha256(text: String): String

fun newProfileId(random: kotlin.random.Random = kotlin.random.Random) = (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789".random(random) }.joinToString("")
/** The first picture nobody wears. */
fun unusedPicture(all: List<Profile>): Int { val worn = all.map { it.avatar.mod(PICTURES) }.toSet(); return pictureOrder.firstOrNull { it !in worn } ?: pictureOrder.first() }
/** The first one leads; the others by age. */
fun ordered(all: List<Profile>) = (if (all.any { it.id == MAIN }) all else all + Profile(MAIN)).sortedWith(compareBy({ it.id != MAIN }, { it.createdAt }))
