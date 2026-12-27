package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Where putting a new version in place is: coming down, being put in place, asked of the person (Android), or stopped. */
enum class UpdateStep { Idle, Down, Ready, Asked, Failed }

/** A newer version on GitHub: its file for this device, if it can put that in place itself. */
@Immutable data class Release(val version: String, val notes: String, val page: String, val url: String?, /** Its file's size in bytes; -1 where it isn't known. */ val size: Long = -1L, /** GitHub's copy of it, where [url] is Streamlah's own and it fails. */ val github: String? = null,
    /** Where it can't be put in place by the app but by another (an iPhone's .ipa, for SideStore or AltStore): its file. */ val sideload: String? = null,
    /** Its file's SHA-256, as GitHub says it. */ val sha: String? = null, /** What of it would come down here, the rest being on this device already; -1 where that isn't known. */ val takes: Long = -1L) {
    /** How much it takes to get it, as far as is known. */ val down get() = if (takes > 0) takes else size
}

/** A release's file at StreamLah's downloads, for GitHub's [github] address of it; null when it isn't a plain release file. */
fun mirrored(tag: String, name: String, github: String): String? =
    if (github == "https://github.com/$APP_REPO/releases/download/$tag/$name" && Regex("""v\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?""").matches(tag) && Regex("""[0-9A-Za-z][0-9A-Za-z._-]*""").matches(name) && ".." !in name)
        "$DOWNLOADS/$tag/$name" else null

/** "0.9.0-beta.2" after "0.9.0-beta.1", "0.9.0" after both. */
fun newerVersion(a: String, b: String): Boolean {
    fun parts(v: String): Pair<List<Int>, List<String>> { val (main, pre) = v.removePrefix("v").split('-', limit = 2).let { it[0] to it.getOrNull(1) }; return main.split('.').map { it.toIntOrNull() ?: 0 } to (pre?.split('.') ?: emptyList()) }
    val (am, ap) = parts(a); val (bm, bp) = parts(b)
    for (i in 0 until maxOf(am.size, bm.size)) { val x = am.getOrElse(i) { 0 }; val y = bm.getOrElse(i) { 0 }; if (x != y) return x > y }
    if (ap.isEmpty() || bp.isEmpty()) return ap.isEmpty() && bp.isNotEmpty()
    for (i in 0 until maxOf(ap.size, bp.size)) {
        val x = ap.getOrNull(i) ?: return false; val y = bp.getOrNull(i) ?: return true
        val xn = x.toIntOrNull(); val yn = y.toIntOrNull()
        val c = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y)
        if (c != 0) return c > 0
    }
    return false
}

/** StreamLah's own updates: asked of GitHub once a day, put in place by the app where the device allows it. */
class Updates(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    var found by mutableStateOf<Release?>(null); private set
    var checking by mutableStateOf(false); private set
    var said by mutableStateOf<String?>(null); private set
    /** Where the update being put in place is. */
    var step by mutableStateOf(UpdateStep.Idle); internal set
    /** The version being put in place. */
    var coming by mutableStateOf<Release?>(null); internal set
    /** Bytes come down, and their whole (-1 where the server doesn't say). */
    var got by mutableLongStateOf(0L); internal set
    var whole by mutableLongStateOf(-1L); internal set
    /** Bytes a second, smoothed: 0 until it is known. */
    var speed by mutableLongStateOf(0L); internal set
    /** Why it stopped, once it has. */
    var failed by mutableStateOf<String?>(null); internal set
    /** Its panel open; hidden, a pill over the page says how far it is. */
    var open by mutableStateOf(false)
    /** A new version offered by itself, in the bar at the top until it is taken or put away. */
    var offered by mutableStateOf<Release?>(null)
    /** Swiped away while it comes down: neither the card nor the pill shows until it needs the person again (Install, or it failed). */
    var away by mutableStateOf(false)
    /** How to put it in place by hand (an iPhone), in its panel: this version's. */
    var sideloading by mutableStateOf<Release?>(null)
    /** The version whose update was said, on a TV, to keep it from opening for a while ([updateAsk]): said once, not at Try again or Install too. */
    private var told: String? = null
    private var job: Job? = null
    /** Coming down or being put in place. */
    val busy get() = step == UpdateStep.Down || step == UpdateStep.Ready
    /** 0 to 1 while it comes down and its whole is known; -1 otherwise. */
    val part get() = if (step == UpdateStep.Down && whole > 0) (got.toFloat() / whole).coerceIn(0f, 1f) else -1f
    /** Seconds still to wait, roughly; -1 where that can't be told. */
    val secondsLeft get() = if (step == UpdateStep.Down && whole > 0 && speed > 0) ((whole - got).coerceAtLeast(0) + speed - 1) / speed else -1L
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when there is nothing newer; what went wrong comes as [said]. */
    suspend fun check(): Release? {
        checking = true; said = null
        try {
            val a = withTimeout(20_000) { platform.send(platform.updatesFrom ?: "https://api.github.com/repos/$APP_REPO/releases?per_page=15", mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "StreamLah/$APP_VERSION"), null) }
            if (a.code == 404) { found = null; said = tr("You have the newest version"); return null }
            if (a.code !in 200..299) { said = tr("GitHub answered {1}", a.code); return null }
            val all = json.parseToJsonElement(a.text).jsonArray.map { it.jsonObject }.filter { it["draft"]?.jsonPrimitive?.booleanOrNull != true }
            val best = all.mapNotNull { o -> o["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v")?.let { it to o } }.filter { newerVersion(it.first, APP_VERSION) }.maxWithOrNull { x, y -> if (newerVersion(x.first, y.first)) 1 else if (newerVersion(y.first, x.first)) -1 else 0 }
            if (best == null) { found = null; said = tr("You have the newest version"); return null }
            val (v, o) = best
            val files = o["assets"]?.jsonArray.orEmpty().mapNotNull { x -> x.jsonObject.let { (it["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null) to ((it["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null) to (it["size"]?.jsonPrimitive?.longOrNull ?: -1L)) } }.toMap()
            val mine = platform.updateFile(files.keys.toList())
            val by = platform.sideloadFile(files.keys.toList())?.let { n -> files[n]?.first?.let { g -> o["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { platform.updatesFrom == null }?.let { mirrored(it, n, g) } ?: g } }
            val github = mine?.let { files[it]?.first }
            // From StreamLah's own downloads, GitHub's copy only where they fail; a test's own releases (updatesFrom) as they say.
            val own = if (platform.updatesFrom == null && mine != null && github != null) o["tag_name"]?.jsonPrimitive?.contentOrNull?.let { mirrored(it, mine, github) } else null
            val r = Release(v, o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/$APP_REPO/releases", own ?: github, mine?.let { files[it]?.second } ?: platform.sideloadFile(files.keys.toList())?.let { files[it]?.second } ?: -1L, github.takeIf { own != null }, by)
                .copy(sha = mine?.let { n -> o["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == n } }?.get("digest")?.jsonPrimitive?.contentOrNull?.takeIf { Regex("sha256:[0-9a-f]{64}").matches(it) }?.removePrefix("sha256:"))
            found = r; said = tr("Streamlah {1} is out", v)
            // What it really takes here, for its size to say so: told once it is known, wherever it is offered.
            if (r.url != null) scope.launch {
                val n = try { platform.updateTakes(r) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@launch
                if (found == r) found = r.copy(takes = n)
                if (offered == r) offered = r.copy(takes = n)
            }
            return r
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { said = tr("GitHub can't be reached"); return null } finally { checking = false }
    }

    /** Downloads it and puts it in place, its panel open ([show]; else the bar at the top says how far); where that can't be done here, its page. */
    fun install(r: Release, show: Boolean = true) {
        if (r.url == null) { if (r.sideload != null) sideloading = r else platform.openPage(r.page); return }
        if (busy) { if (show) open = true; return }
        // Android doesn't let the app open while it compiles it, minutes on a TV's slow chip: said before, as nothing can be then.
        if (platform.isTv && platform.updateAsks && told != r.version) NavHolder.nav?.let { it.sheet = updateAsk(r) { told = r.version; install(r, show) }; return }
        coming = r; step = UpdateStep.Down; away = false; got = 0L; whole = r.down; speed = 0L; failed = null; open = show; offered = null; said = tr("Downloading the update")
        job = scope.launch {
            val me = coroutineContext.job
            // Told from the download's own thread, many times a second: the screen hears of it a few times a second, its speed each second.
            var shownAt = 0L; var spedAt = platform.now(); var spedGot = -1L
            suspend fun from() = platform.update(r, { g, w ->
                    me.ensureActive()
                    // What had come before it stopped counts for no speed, nor what is asked again.
                    val now = platform.now(); if (spedGot !in 0..g) { spedGot = g; spedAt = now }
                    if (now - shownAt >= 150 || g == w) { shownAt = now; scope.launch { if (me.isActive) { got = g; whole = w } } }
                    if (now - spedAt >= 1000) {
                        val s = (g - spedGot) * 1000 / (now - spedAt); spedAt = now; spedGot = g
                        scope.launch { if (me.isActive) speed = if (speed == 0L) s else (speed * 2 + s) / 3 }
                    }
                }) { scope.launch { if (me.isActive) step = UpdateStep.Ready } }
            val error = try { from() } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("The update didn't download") }
            if (error == null && platform.updateAsks) { away = false; step = UpdateStep.Asked; said = tr("Streamlah {1} is out", r.version); return@launch }
            if (error == null) return@launch // The app closes and opens again as the new one.
            failed = if (error != tr("The update didn't download")) error
                else if (whole > 0 && got > 0) tr("The connection stopped at {1}%", (got * 100 / whole).toInt()) else tr("Check the connection and try again")
            away = false; step = UpdateStep.Failed; said = tr("The update didn't finish")
            if (!open) store.notice = tr("The update didn't finish")
        }
    }

    /** Stopped by the person, and what came down of it thrown away. */
    fun cancel() {
        job?.cancel(); job = null
        step = UpdateStep.Idle; open = false; failed = null; said = coming?.let { tr("Streamlah {1} is out", it.version) }
    }

    /** Its panel put away: while it goes on, the pill says how far; ended, it is done with. */
    fun hide() { open = false; if (step == UpdateStep.Failed || step == UpdateStep.Asked) step = UpdateStep.Idle }

    /** At most once a day, a while after the app opens; each version is offered once, then waits in Settings. */
    fun quietly(offer: (Release) -> Unit) = scope.launch {
        delay(15_000)
        val last = platform.read("updates.txt")?.lines().orEmpty()
        val at = last.getOrNull(0)?.toLongOrNull() ?: 0L; val offered = last.getOrNull(1).orEmpty()
        if (platform.now() - at < 20 * 3600_000L && platform.updatesFrom == null) { if (offered.isNotEmpty() && newerVersion(offered, APP_VERSION)) check(); return@launch }
        val r = check()
        platform.write("updates.txt", "${platform.now()}\n${r?.version ?: offered}")
        if (r != null && r.version != offered) offer(found ?: r)
    }
}

/** What a release's notes say of it, as the update sheet shows them: their first lines, then each part's points. */
@Immutable data class ReleaseNotes(val lead: String?, val parts: List<NotesPart>)
@Immutable data class NotesPart(val heading: String, val points: List<NotePoint>)
/** "- **Name:** what it does": [name] is null for a point without one; [runsOn] where the name begins its sentence ("**Live TV on Home** shows again"). */
@Immutable data class NotePoint(val name: String?, val text: String, val runsOn: Boolean = false)

/** Parts of a release's notes that are for the download page, not for an app already installed. */
private val notForTheApp = setOf("which file?", "licences", "licenses", "privacy")

/**
 * A release's notes (dist/v…/NOTES.md, as GitHub has them) read for the app: links, code marks and bold marks taken
 * out, the line on updating by itself left off (this is that), and only the parts that say what changed.
 */
fun releaseNotes(md: String): ReleaseNotes {
    fun plain(s: String) = s.replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1").replace("`", "").replace("**", "").replace("__", "").trim()
    var lead: String? = null
    val parts = ArrayList<NotesPart>()
    var heading: String? = null; var points = ArrayList<NotePoint>()
    fun end() { heading?.let { h -> if (points.isNotEmpty() && h.lowercase() !in notForTheApp) parts += NotesPart(h, points) }; points = ArrayList() }
    for (raw in md.lines()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        val whole = Regex("""^(?:#{1,6}\s+(.+?)|\*\*([^*]+?)\*\*:?)$""").find(line)
        when {
            whole != null -> { end(); heading = plain(whole.groupValues[1].ifEmpty { whole.groupValues[2] }).trimEnd(':') }
            line.startsWith("- ") || line.startsWith("* ") -> if (heading != null) {
                val b = line.drop(2).trim()
                val named = Regex("""^\*\*(.+?)\*\*(:?)\s*(.*)$""").find(b)
                val name = named?.groupValues?.get(1)?.let(::plain)?.trim()
                val rest = named?.groupValues?.get(3)?.let(::plain)
                val colon = named != null && (named.groupValues[2] == ":" || name!!.endsWith(":"))
                points += when {
                    name == null || rest.isNullOrEmpty() -> NotePoint(null, plain(b))
                    colon -> NotePoint(name.trimEnd(':').trim(), rest.replaceFirstChar { it.uppercaseChar() })
                    else -> NotePoint(name, rest, runsOn = true)
                }
            }
            heading == null && lead == null -> lead = plain(line).let { l -> Regex("""\s*Already on [^?]*\?.*$""").replace(l, "") }.trim().ifEmpty { null }
        }
    }
    end()
    return ReleaseNotes(lead, parts)
}

/** A part's heading in the person's language where it is one the notes always have. */
fun notesHeading(h: String) = when (h.lowercase()) { "new" -> tr("New"); "fixed" -> tr("Fixed"); else -> h }

/** What a new version brings, and the way to it. */
fun updateSheet(store: Store, r: Release): Sheet {
    val notes = releaseNotes(r.notes).takeIf { it.lead != null || it.parts.isNotEmpty() }
    return Sheet(tr("Streamlah {1} is out", r.version), null, listOf(
        (if (r.url != null) tr("Update now") else if (r.sideload != null) tr("How to install") else tr("Open the download page")) to { store.selfUpdate.install(r) },
        tr("Later") to {},
    ), notes = notes)
}

/** Said by a computer that can't put the new one in its place. */
fun cantUpdateHere() = tr("This copy of Streamlah can't update itself. Download the new one from GitHub")
fun cantWriteHere() = tr("Streamlah can't write where it is kept. Download the new one from GitHub")
/** On Android, once the new version is in place. */
fun updatedNote() = tr("Updated. Tap to open")
