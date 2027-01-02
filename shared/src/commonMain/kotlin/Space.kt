package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * A private space: a profile's own hidden place for what is for adults. Nothing outside it says it is there: no profile,
 * no lock, no setting. It is opened by a way only its owner knows (holding the source's name on Home for three seconds,
 * by default) and its password; inside, its own extensions, Keep watching, history, lists and searches, and 18+ shown.
 *
 * Kept in a file of its own, sealed (AES-GCM) with a key made from its password (PBKDF2, as a locked backup's): what it holds
 * can't be read without it, and a forgotten password can't be got round. A profile may have more than one: a password that
 * opens none, typed twice, makes another, so the box can't tell anyone whether there is one already.
 */

private val spaceJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

const val SPACE_ROUNDS = 210_000
/** A password shorter than this is guessed too soon by whoever has the file. */
const val SPACE_SHORTEST = 6
/** A space goes to the other devices up to this, in text: what is in it is the person's own, not a playlist's. */
const val SPACE_MOST = 2_000_000
/** The most bookmarks an import leaves a space with: with more of them, it may be too big to sync ([SPACE_MOST]). */
const val SPACE_BOOKS_MOST = 1500
/** Locked once the app has been left this long, by default: at once. */
const val SPACE_LOCK_AFTER = 0

/** How a profile's space is opened: shown to nobody but its owner, inside it. */
enum class SpaceWay(val word: String) {
    Hold("Hold the source's name on Home for 3 seconds"),
    Version("Tap Version in Settings 7 times"),
    Search("Search for its password");
    val label get() = tr(word)
}

/** What a space holds, sealed: the profile's shelf and extensions while it is open, and how soon it locks. */
@Serializable
data class SpaceData(val shelf: Shelf = Shelf(), val kit: Kit = Kit(), /** Minutes away from the app before it locks; 0 at once. */ val lockAfter: Int = SPACE_LOCK_AFTER,
    /** Its owner has made it theirs: a setting changed, or something moved in. Kept then, even with nothing in it. */ val kept: Boolean = false,
    /** What plays (a video, music) pauses when the app is left: another window chosen (Alt+Tab, ⌘Tab), or the app put away. */ val pauseAway: Boolean = true,
    /** Its CloudStream extensions' own settings, by their store (as [Platform.extensionPrefs] gives them): kept here, out of the engine while it is locked. */
    val settings: Map<String, Map<String, String>> = emptyMap(),
    /** Its Mihon sources' settings the person changed, by source and key: kept here, not synced as the profile's. */
    val mangaSettings: Map<String, Map<String, kotlinx.serialization.json.JsonElement>> = emptyMap(),
    /** The secret half of its drop box ([SpaceFile.box]), base64url: what was left for it outside opens with this alone. */
    val box: String? = null,
    /** Its own websites (Extensions › Websites): those of outside aren't shown in it, nor its own outside. */
    val sites: List<MediaServer> = emptyList(),
    /** Its own bookmarks in the Browser: those of outside aren't shown in it, nor its own outside. */
    val marks: List<SitePin> = emptyList(),
    /** Its novels' glossaries, by "title key|place" ([termPlace]). */
    val terms: Map<String, Term> = emptyMap(),
    /** Its titles' bookmarks and highlights, by the keys [Saved.bookmarks] has: those of outside aren't shown in it, nor its own outside. */
    val books: Map<String, Bookmark> = emptyMap(),
    /** Its own settings, whatever they are outside ([SpaceOwn]). */
    val own: SpaceOwn = SpaceOwn()) {
    /** Nothing in it, and never made theirs: one made by a mistyped password, or by someone trying, goes when it locks. */
    val empty get() = !kept && shelf == Shelf() && kit.repos.isEmpty() && kit.installed.isEmpty() && kit.addons.isEmpty() && kit.nuvio.isEmpty() && sites.isEmpty() && marks.isEmpty() && terms.isEmpty() && books.isEmpty()
}

/**
 * What a private space has of its own among the settings, over the profile's while it is open (Du5ht, Discord): the speed every video in it
 * starts at, and who is asked for addresses ([Prefs.dns]); [dns] null, as outside. Sealed with it: it syncs and is backed up in it, and says nothing outside.
 */
@Serializable data class SpaceOwn(val speed: Float = 1f, val dns: Resolver? = null, val dnsUrl: String = "",
    /** NSFW titles saved outside it are taken in each time it opens ([Store.bringNsfwIn]). */ val bringNsfw: Boolean = true,
    /** It locks as the device's screen does, however long it may be left ([Store.screenLocked]). */ val lockWithScreen: Boolean = true)

/** Its lists of extensions keep only what is installed from them: the rest is fetched again when it opens. */
fun Kit.slim() = copy(repos = repos.map { r -> r.copy(plugins = r.plugins.filter { p -> installed.any { it.info.internalName == p.internalName } }) })

/**
 * A space as it is kept here and synced: whose (a hash of the profile's id), how it opens, and the rest sealed. [box] is the
 * public half of its drop box (X25519, as friends' letters): outside it, what is for it (a Mihon backup's NSFW titles) is sealed
 * with that into [drops], which only the space can open, and goes into it the next time it is opened. None until it was
 * opened once since drop boxes came.
 */
@Serializable
data class SpaceFile(val id: String, val of: String, val way: SpaceWay = SpaceWay.Hold, val salt: String, val rounds: Int = SPACE_ROUNDS, val data: String, val at: Long = 0,
    val box: String? = null, val drops: List<String> = emptyList())

/** What was left in a space's drop box: one kind for now, a Mihon backup's titles. */
@Serializable
data class SpaceDrop(val mihon: MihonBackup? = null, val at: Long = 0)
/** [d] sealed for the space whose box is [box]; null for a box that is no key. */
fun dropFor(box: String, d: SpaceDrop): String? = sealFor(box, spaceJson.encodeToString(SpaceDrop.serializer(), d))
/** A drop opened with the space's own [seed]; null where it isn't its. */
fun openDrop(seed: ByteArray, sealed: String): SpaceDrop? = openSealed(Identity(seed), sealed)?.let { runCatching { spaceJson.decodeFromString(SpaceDrop.serializer(), it) }.getOrNull() }

/** Whose a space is, without saying which profile to whoever reads the file. */
fun spaceOwner(profile: String) = sha256("streamlah-space:$profile").take(24)
fun spaceFileName(id: String) = "space-$id.txt"
/** The spaces here, by id. */
const val SPACES = "spaces.json"
/** Sync's entry for a space: the address of its text, which goes in pieces ([spaceUrl]); "" when it was taken away. */
fun spaceKey(id: String) = "SLV|$id"
/** What sync calls a space's text: changed, it is another. */
fun spaceUrl(id: String, text: String) = "space:$id:" + md5(text).take(16)

fun spaceKeyOf(password: String, f: SpaceFile): ByteArray = passwordKey(password, kotlin.io.encoding.Base64.decode(f.salt), f.rounds.coerceIn(1, 10_000_000))

/** A new space for [profile], sealed with [password]; its key with it, so it is sealed again without the password. */
fun newSpace(profile: String, password: String, way: SpaceWay, now: Long, rounds: Int = SPACE_ROUNDS): Pair<SpaceFile, ByteArray> {
    val salt = randomBytes(16)
    val key = passwordKey(password, salt, rounds)
    val id = newProfileId(secureRandom()) + newProfileId(secureRandom()).take(6)
    return SpaceFile(id, spaceOwner(profile), way, kotlin.io.encoding.Base64.encode(salt), rounds, sealWith(key, spaceJson.encodeToString(SpaceData.serializer(), SpaceData())), now) to key
}
fun SpaceFile.sealed(key: ByteArray, d: SpaceData, now: Long) = copy(data = sealWith(key, spaceJson.encodeToString(SpaceData.serializer(), d)), at = now)
/** What it holds; null for a wrong key. */
fun SpaceFile.open(key: ByteArray): SpaceData? = unsealWith(key, data)?.let { runCatching { spaceJson.decodeFromString(SpaceData.serializer(), it) }.getOrNull() }
fun spaceText(f: SpaceFile) = spaceJson.encodeToString(SpaceFile.serializer(), f)
fun spaceOf(text: String?): SpaceFile? = text?.takeIf { it.isNotBlank() }?.let { runCatching { spaceJson.decodeFromString(SpaceFile.serializer(), it) }.getOrNull() }

/** Whose something played is: the [profile]'s, in its private [space] (its file's id) or, null, out of it. */
data class Whose(val profile: String, val space: String?)

/** A space that is open: the profile's own shelf and extensions wait in memory meanwhile, and are what is saved and synced. */
class OpenSpace(val file: SpaceFile, val key: ByteArray, val outside: Shelf, val outsideKit: Kit, val lockAfter: Int, val kept: Boolean = false, val pauseAway: Boolean = true,
    /** The secret half of its drop box ([SpaceData.box]). */ val boxSeed: ByteArray? = null,
    /** The websites of outside, waiting meanwhile as its shelf and extensions do. */ val outsideSites: List<MediaServer> = emptyList(),
    /** Its own settings ([SpaceData.own]). */ val own: SpaceOwn = SpaceOwn()) {
    fun with(file: SpaceFile = this.file, key: ByteArray = this.key, outsideKit: Kit = this.outsideKit, outside: Shelf = this.outside, lockAfter: Int = this.lockAfter, kept: Boolean = this.kept, pauseAway: Boolean = this.pauseAway, own: SpaceOwn = this.own, outsideSites: List<MediaServer> = this.outsideSites) =
        OpenSpace(file, key, outside, outsideKit, lockAfter, kept, pauseAway, boxSeed, outsideSites, own)
    /** As it is now, to be sealed. */
    fun data(shelf: Shelf, kit: Kit, kept: Boolean, settings: Map<String, Map<String, String>>, manga: Map<String, Map<String, kotlinx.serialization.json.JsonElement>>, sites: List<MediaServer>, marks: List<SitePin> = emptyList(), terms: Map<String, Term> = emptyMap(), books: Map<String, Bookmark> = emptyMap()) =
        SpaceData(shelf, kit, lockAfter, kept, pauseAway, settings, manga, boxSeed?.let(::b64u), sites, marks, terms, books, own)
}

/** While a private space is open, pictures aren't written to the disk's cache: those there already are read, the rest kept in memory only. */
object SpacePictures : coil3.intercept.Interceptor {
    @kotlin.concurrent.Volatile var hushed = false
    override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult =
        if (!hushed) chain.proceed() else chain.withRequest(chain.request.newBuilder().diskCachePolicy(coil3.request.CachePolicy.READ_ONLY).build()).proceed()
}

/** Wrong PINs, in a row, after which this device forgets its PINs for the profile's spaces, and their password is asked for. */
const val SPACE_PIN_TRIES = 5

/**
 * A space's PIN on this device: its key, sealed with four digits. Only here, in the device's own secret store, never synced
 * nor backed up: what syncs stays sealed with the password, which four digits would let anyone holding it guess at once.
 */
@Serializable
data class SpacePin(val id: String, val salt: String, val rounds: Int = SPACE_ROUNDS, val key: String)
/** A profile's PINs here, and the wrong ones typed since the last right one. */
@Serializable
data class SpacePins(val pins: List<SpacePin> = emptyList(), val wrong: Int = 0)
/** The secret a profile's PINs are kept in, named without saying which profile. */
fun spacePinSecret(profile: String) = "space-pins-" + spaceOwner(profile)
fun spacePinOf(id: String, pin: String, key: ByteArray, rounds: Int = SPACE_ROUNDS): SpacePin {
    val salt = randomBytes(16)
    return SpacePin(id, kotlin.io.encoding.Base64.encode(salt), rounds, sealWith(passwordKey(pin, salt, rounds), b64u(key)))
}
/** The space's key, where [pin] is its PIN; null otherwise. */
fun SpacePin.unwrap(pin: String): ByteArray? = runCatching { unsealWith(passwordKey(pin, kotlin.io.encoding.Base64.decode(salt), rounds.coerceIn(1, 10_000_000)), key)?.let(::unb64u) }.getOrNull()
fun spacePinsOf(text: String?): SpacePins = text?.let { runCatching { spaceJson.decodeFromString(SpacePins.serializer(), it) }.getOrNull() } ?: SpacePins()
fun spacePinsText(p: SpacePins) = spaceJson.encodeToString(SpacePins.serializer(), p)

/** What a PIN typed into the box did. */
enum class PinOpened { Opened, Wrong, Forgotten, Changed }

/**
 * [then], each time the app is left: another window chosen (Alt+Tab, ⌘Tab), or the app put away. Beside another app
 * (Android's split screen) that one being touched isn't leaving: this one is in sight, and is left once it is put away.
 * Listened to, not composed: out of sight Android composes nothing.
 */
@Composable
internal fun OnLeft(store: Store, then: () -> Unit) {
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val now by rememberUpdatedState(then)
    LaunchedEffect(window, life) {
        combine(snapshotFlow { window.isWindowFocused }, life.currentStateFlow) { focused, state -> !state.isAtLeast(Lifecycle.State.STARTED) || !focused && !store.platform.besideOthers }
            .distinctUntilChanged().collect { left -> if (left) now() }
    }
}

/**
 * A private space locks once the app is left: at once, or as long after as it says. Not under a video that plays on
 * out of sight: that is closed, and the space locked, when the app is come back to. Nor for the system's file or picture
 * chooser (Import in My list's menu, a backup, a subtitle): that is still the app (Discord: swiped back, the space was shut).
 * When it was left is the [store]'s to know: a window Android made again meanwhile began the count anew, and the space stayed
 * open. Only out of sight or back counts: back in sight, then in front, a moment later, called the locking off halfway.
 */
@Composable
internal fun LocksSpaceAway(store: Store, nav: Nav, life: Lifecycle) {
    LaunchedEffect(store.ready, nav, life) {
        if (!store.ready) return@LaunchedEffect
        life.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { here ->
            if (store.space == null) { store.spaceLeftAt = 0L; return@collectLatest }
            if (!here) {
                if (store.platform.choosing) return@collectLatest
                if (store.spaceLeftAt == 0L) store.spaceLeftAt = store.platform.now()
                if (store.spaceDue(store.spaceLeftAt) && nav.stack.lastOrNull() !is Screen.Play && nav.mini?.whose?.space == null) { nav.spaceShut(); store.lockSpace() }
            } else if (store.spaceLeftAt > 0L) {
                if (store.spaceDue(store.spaceLeftAt)) { if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(600) }; nav.spaceShut(); store.lockSpace() }
                store.spaceLeftAt = 0L
            }
        }
    }
}
