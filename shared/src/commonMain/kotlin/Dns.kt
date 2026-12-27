package com.streamlah

import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Who to ask for addresses over https, and where they are without asking anyone. */
enum class Resolver(val word: String, val url: String, val at: List<String>) {
    Off("The system's", "", emptyList()),
    Cloudflare("Cloudflare", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    Google("Google", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
    AdGuard("AdGuard", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
    Quad9("Quad9", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
    OpenDNS("OpenDNS", "https://doh.opendns.com/dns-query", listOf("146.112.41.2", "2620:119:fc::2")),
    Custom("Another address", "", emptyList());
    val label get() = tr(word)
}

/** A question about [host], as it goes over the wire (RFC 1035): type 1 for IPv4, 28 for IPv6. */
fun dnsQuestion(host: String, type: Int): ByteArray {
    val out = ArrayList<Byte>()
    for (b in listOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)) out += b.toByte()
    for (l in host.trim('.').split('.')) { val raw = l.encodeToByteArray(); require(raw.size in 1..63) { "Not a host" }; out += raw.size.toByte(); out += raw.toList() }
    for (b in listOf(0, 0, type, 0, 1)) out += b.toByte()
    return out.toByteArray()
}

/** The addresses in an answer, and for how many seconds they hold. Null where it isn't an answer. */
class DnsAnswer(val addresses: List<ByteArray>, val seconds: Int)
fun dnsAnswer(b: ByteArray, type: Int): DnsAnswer? = try {
    fun u8(i: Int) = b[i].toInt() and 0xff
    fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
    // After a name, which may end in a pointer back.
    fun past(start: Int): Int { var i = start; while (true) { val n = u8(i); if (n == 0) return i + 1; if (n and 0xC0 == 0xC0) return i + 2; i += n + 1 } }
    val code = u8(3) and 15
    if (u8(2) and 0x80 == 0 || code != 0 && code != 3) null
    else {
        var i = 12
        repeat(u16(4)) { i = past(i) + 4 }
        val found = ArrayList<ByteArray>(); var least = 3600
        repeat(u16(6)) {
            i = past(i)
            val t = u16(i); val ttl = (u16(i + 4).toLong() shl 16 or u16(i + 6).toLong()).coerceAtMost(86_400).toInt(); val n = u16(i + 8)
            if (t == type && n == (if (type == 1) 4 else 16)) { found += b.copyOfRange(i + 10, i + 10 + n); least = minOf(least, ttl) }
            i += 10 + n
        }
        DnsAnswer(found, least.coerceIn(60, 3600))
    }
} catch (_: IndexOutOfBoundsException) { null }

/** GitHub's files by way of jsDelivr, for networks that block them. Lists there can be half a day old. */
fun mirrored(url: String): String {
    val m = Regex("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/(?:refs/heads/)?([^/]+)/([^?#]+)").find(url) ?: return url
    val (user, repo, branch, path) = m.destructured
    return "https://cdn.jsdelivr.net/gh/$user/$repo@$branch/$path"
}

/**
 * What [get] gives for [url] (by jsDelivr where [mirror] is on), else, where that fails and it is GitHub's file, what it
 * gives by the other way. Some places can't reach GitHub's files (an ISP blocking raw.githubusercontent.com), or GitHub keeps
 * a repository from a country: in India, Vega's lists failed ("vega-org", the directory's Zenda-Cross), even though their
 * jsDelivr address worked, and nobody knew to turn the mirror on. The first failure is the one told.
 */
inline fun <T> orMirror(url: String, mirror: Boolean, get: (String) -> T): T {
    val first = if (mirror) mirrored(url) else url
    return try { get(first) } catch (e: Exception) {
        if (e is kotlin.coroutines.cancellation.CancellationException) throw e
        val other = if (mirror) url else mirrored(url)
        if (other == first) throw e
        try { get(other) } catch (again: Exception) { if (again is kotlin.coroutines.cancellation.CancellationException) throw again; throw e }
    }
}

/** The server's name in [url], without its port; null where it names none. */
private fun nameOfServer(url: String): String? = hostOf(url.trim()).substringBefore(':').takeIf { it.isNotEmpty() }

/** The addresses an HLS playlist names in full (its streams, pieces and keys), in its order. */
internal fun namedIn(playlist: String): List<String> = playlist.lineSequence().map { it.trim() }.flatMap { l ->
    if (l.startsWith("#")) Regex("URI=\"(https?://[^\"]+)\"").findAll(l).map { it.groupValues[1] }
    else sequenceOf(l).filter { it.startsWith("http://") || it.startsWith("https://") }
}.toList()

/** Whether a resolver over https (Cloudflare's, else AdGuard's) finds [host]: it exists, wherever this network says it doesn't. */
@OptIn(ExperimentalEncodingApi::class)
internal suspend fun Platform.foundSecurely(host: String): Boolean {
    val q = Base64.UrlSafe.encode(dnsQuestion(host, 1)).trimEnd('=')
    for (r in listOf(Resolver.Cloudflare, Resolver.AdGuard)) {
        val a = runCatching { send(r.url + "?dns=" + q, mapOf("Accept" to "application/dns-message"), null) }.getOrNull() ?: continue
        if (a.ok) return dnsAnswer(a.bytes, 1)?.addresses?.isNotEmpty() == true
    }
    return false
}

/**
 * A server [streams] need whose name this network's own DNS says doesn't exist where a resolver over https finds it: the
 * network blocks it by name, which Secure DNS gets around (a mobile network blocked a live channel's third server so: it
 * played on a computer with AdGuard set, not on the phone). HLS playlists are read, so the servers they name are asked of
 * too. Null where none is, Secure DNS is on already, or it can't be told.
 */
suspend fun Platform.blockedByName(streams: List<Stream>, dns: Resolver): String? = if (!hasDns || dns != Resolver.Off) null else withTimeoutOrNull(20_000) {
    val hosts = LinkedHashSet<String>()
    for (s in streams.take(3)) {
        nameOfServer(s.url)?.let(hosts::add)
        if (s.type != "M3U8") continue
        // The list, the list of one size it names first, and its pieces: their servers may differ from the first's.
        var at = s.url
        for (step in 0..1) {
            val list = runCatching { send(at, s.headers, null) }.getOrNull()?.takeIf { it.ok }?.text?.takeIf { it.trimStart().startsWith("#EXTM3U") } ?: break
            val named = namedIn(list)
            named.mapNotNullTo(hosts, ::nameOfServer)
            at = named.firstOrNull() ?: break
        }
    }
    hosts.firstOrNull { knownHere(it) == false && foundSecurely(it) }
}

private val WRONG_SERVER = Regex("Hostname ([^\\s:]+) (?:\\(no certificates\\) )?(?:was )?not verified", RegexOption.IGNORE_CASE)
private val NO_SERVER = Regex("Unable to resolve host \"?([^\\s\":]+)", RegexOption.IGNORE_CASE)

/**
 * The server a source's [error] says this network keeps from it, which Secure DNS may get around: another one answered in its
 * name, with a certificate not its own (a network's block page: Kisskh's on a tester's phone), or the network's DNS says there
 * is none where a resolver over https finds it. Null where it's neither, the site is gone for everyone, or Secure DNS is on.
 */
suspend fun Platform.blockedIn(error: String?, dns: Resolver): String? {
    if (error == null || !hasDns || dns != Resolver.Off) return null
    val wrong = WRONG_SERVER.find(error)?.groupValues?.get(1)
    val host = wrong ?: NO_SERVER.find(error)?.groupValues?.get(1) ?: return null
    return withTimeoutOrNull(12_000) { host.takeIf { (wrong != null || knownHere(it) == false) && foundSecurely(it) } }
}

/**
 * What a server sent in place of a stream's playlist: a web page ([page], its title, or its status where it has none) or
 * a refusal ([status]). A phone's player says only that the playlist was malformed (ExoPlayer's 3002), which tells nobody why:
 * NetMirror's Disney+ Hotstar failed so on a person's phone, in CloudStream too, where its server answers its playlist with a
 * "404 Not Found" page to a request that doesn't come from its own site. Where it isn't a page, [said] is its first line, as the
 * server wrote it ("File Has been Removed.", as NetMirror's other server says with HTTP 200 to a link it doesn't take), "" where
 * it sent nothing.
 */
data class Refused(val server: String, val status: Int, val page: String?, val said: String? = null)

/** The first line [text] has, as it is written, where it is words (not a video's bytes): what a server said in place of a playlist. */
internal fun firstWords(text: String): String? = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    ?.takeIf { l -> l.none { it.code < 32 || it == '\uFFFD' } }?.let { if (it.length > 80) it.take(80) + "…" else it }

/** The title of an HTML page, else its first heading; null where it has neither. */
internal fun titleOf(html: String): String? = Regex("<(title|h1)[^>]*>([^<]{1,120})<", RegexOption.IGNORE_CASE).find(html)
    ?.groupValues?.get(2)?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

/** [ref] as an address of its own, read from [base]'s place: a playlist may name its others by a path or a name. */
internal fun againstBase(base: String, ref: String): String = when {
    ref.startsWith("http://") || ref.startsWith("https://") -> ref
    ref.startsWith("//") -> base.substringBefore("//") + ref
    ref.startsWith("/") -> base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + ref
    else -> base.substringBefore('?').substringBefore('#').substringBeforeLast('/') + "/" + ref
}

/**
 * The first server among [streams]' HLS playlists (each, and the list of one size it names first) that sends something else
 * than a playlist when asked as the player asks, with the stream's own headers. Null where each sends a playlist, or nothing
 * can be told (no answer at all is the network's: [blockedByName] says that).
 */
suspend fun Platform.refusedBy(streams: List<Stream>): Refused? = withTimeoutOrNull(20_000) {
    for (s in streams.filter { it.type == "M3U8" && (it.url.startsWith("https://") || it.url.startsWith("http://")) }.take(3)) {
        var at = s.url
        for (step in 0..1) {
            val a = runCatching { send(at, s.headers, null) }.getOrNull() ?: break
            val text = runCatching { a.text }.getOrDefault("")
            if (a.ok && text.trimStart().removePrefix("\uFEFF").startsWith("#EXTM3U")) {
                // Its first list of one size (not a piece), read from where this one is.
                at = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?.takeIf { step == 0 && (".m3u" in it || "#EXT-X-STREAM-INF" in text) }?.let { againstBase(at, it) } ?: break
                continue
            }
            val page = if (text.trimStart().startsWith("<") || "<html" in text.take(500).lowercase()) titleOf(text) ?: "" else null
            val said = if (page != null) null else if (text.isBlank()) "" else firstWords(text)
            return@withTimeoutOrNull Refused(nameOfServer(at) ?: at, a.code, page, said)
        }
    }
    null
}
