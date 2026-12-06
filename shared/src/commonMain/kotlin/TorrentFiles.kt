package com.streamlah

/** SHA-1 of bytes, as hex. */
expect fun sha1Of(bytes: ByteArray): String

/**
 * A .torrent file as a magnet: its info hash (SHA-1 of its "info" as it is written), its name, and its trackers.
 * Debrid services and TorrServer then get the rest from peers, as for any magnet. Null for what isn't a torrent.
 */
fun magnetOfTorrent(bytes: ByteArray): String? = runCatching {
    var at = 0
    var infoFrom = -1; var infoTo = -1
    fun int(end: Char): Long { val start = at; while (bytes[at].toInt().toChar() != end) at++; return bytes.decodeToString(start, at++).toLong() }
    // Reads one value; [key] is the dictionary key it is under at the top, where "info" is marked.
    fun value(depth: Int, key: String?): Any? {
        val c = bytes[at].toInt().toChar()
        val from = at
        val v: Any? = when {
            c == 'i' -> { at++; int('e') }
            c == 'l' -> { at++; val l = ArrayList<Any?>(); while (bytes[at].toInt().toChar() != 'e') l += value(depth + 1, null); at++; l }
            c == 'd' -> { at++; val m = LinkedHashMap<String, Any?>(); while (bytes[at].toInt().toChar() != 'e') { val k = (value(depth + 1, null) as ByteArray).decodeToString(); m[k] = value(depth + 1, if (depth == 0) k else null) }; at++; m }
            c.isDigit() -> { val n = int(':').toInt(); val s = bytes.copyOfRange(at, at + n); at += n; s }
            else -> error("not bencode")
        }
        if (key == "info" && depth == 1) { infoFrom = from; infoTo = at }
        return v
    }
    @Suppress("UNCHECKED_CAST") val top = value(0, null) as Map<String, Any?>
    if (infoFrom < 0) return null
    val hash = sha1Of(bytes.copyOfRange(infoFrom, infoTo))
    val info = top["info"] as? Map<String, Any?>
    val name = ((info?.get("name.utf-8") ?: info?.get("name")) as? ByteArray)?.decodeToString()
    val trackers = (listOfNotNull(top["announce"] as? ByteArray) + (top["announce-list"] as? List<*>).orEmpty().flatMap { (it as? List<*>).orEmpty() }.filterIsInstance<ByteArray>())
        .map { it.decodeToString() }.filter { it.startsWith("http") || it.startsWith("udp") }.distinct().take(20)
    "magnet:?xt=urn:btih:$hash" + (name?.let { "&dn=" + encodePart(it) } ?: "") + trackers.joinToString("") { "&tr=" + encodePart(it) }
}.getOrNull()

/** A magnet's own name for itself ("dn"); null where it has none. */
fun nameOfMagnet(magnet: String): String? = Regex("[?&]dn=([^&]+)").find(magnet)?.groupValues?.get(1)?.let { decodeAddress(it.replace('+', ' ')) }?.takeIf { it.isNotBlank() }
