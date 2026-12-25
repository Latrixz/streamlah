package com.streamlah

/**
 * A Matroska file whose list of where things are (its SeekHead) says only "the rest is listed at the end", in a second
 * SeekHead there, as big files cut and joined again often are: Media3 reads the first and not the second, so it never finds
 * the file's index of times (Cues), takes the file as one that can't be sought, and every seek starts it again from 0:00
 * (Discord, Forrest Gump from Movies4u's HubCloud, 18.8 GB). mpv and CloudStream's player follow the second.
 *
 * [hop] finds, in the file's first bytes, where the second is; [patch] reads it and says what to change in the first so
 * that it names the index itself in place of the second SeekHead, which Media3 then finds and goes to as it would.
 */
object MkvHeads {
    private const val EBML = 0x1A45DFA3L
    private const val SEGMENT = 0x18538067L
    private const val SEEK_HEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val SEEK_POSITION = 0x53ACL
    private const val CUES = 0x1C53BB6BL
    private const val CLUSTER = 0x1F43B675L

    /** Where the second SeekHead is ([to], from the file's start), and where the first's line naming it lies. */
    data class Hop(val to: Long, val segment: Long, val idAt: Long, val idSize: Int, val positionAt: Long, val positionSize: Int)

    private class Element(val id: Long, val data: Int, val size: Long?)

    /** An element's id (with its marker) and size at [at], or null where [b] ends first. */
    private fun element(b: ByteArray, at: Int): Element? {
        fun vint(p: Int, keepMarker: Boolean): Pair<Long, Int>? {
            if (p >= b.size) return null
            val first = b[p].toInt() and 0xFF
            if (first == 0) return null
            var length = 1
            while (first and (0x80 shr (length - 1)) == 0) length++
            if (p + length > b.size) return null
            var v = (if (keepMarker) first else first and ((0x80 shr (length - 1)) - 1)).toLong()
            for (i in 1 until length) v = (v shl 8) or (b[p + i].toLong() and 0xFF)
            return v to length
        }
        val (id, idLength) = vint(at, true) ?: return null
        val (size, sizeLength) = vint(at + idLength, false) ?: return null
        val unknown = size == (1L shl (7 * sizeLength)) - 1
        return Element(id, at + idLength + sizeLength, if (unknown) null else size)
    }

    private fun uint(b: ByteArray, at: Int, size: Int): Long { var v = 0L; for (i in 0 until size) v = (v shl 8) or (b[at + i].toLong() and 0xFF); return v }

    /** A SeekHead's lines: what each names, where that is, and where in [b] the line's two parts are. */
    private class Line(val id: Long, val position: Long, val idAt: Int, val idSize: Int, val positionAt: Int, val positionSize: Int)
    private fun lines(b: ByteArray, from: Int, end: Int): List<Line> {
        val found = mutableListOf<Line>(); var p = from
        while (p < end) {
            val seek = element(b, p) ?: break; val size = seek.size ?: break
            if (seek.data + size > b.size) break
            if (seek.id == SEEK) {
                var id = -1L; var idAt = -1; var idSize = 0; var position = -1L; var positionAt = -1; var positionSize = 0
                var q = seek.data
                while (q < seek.data + size) {
                    val part = element(b, q) ?: break; val partSize = (part.size ?: break).toInt()
                    if (part.id == SEEK_ID && partSize in 1..4) { id = uint(b, part.data, partSize); idAt = part.data; idSize = partSize }
                    if (part.id == SEEK_POSITION && partSize in 1..8) { position = uint(b, part.data, partSize); positionAt = part.data; positionSize = partSize }
                    q = part.data + partSize
                }
                if (idAt >= 0 && positionAt >= 0) found += Line(id, position, idAt, idSize, positionAt, positionSize)
            }
            p = seek.data + size.toInt()
        }
        return found
    }

    /** From the file's first bytes: the second SeekHead to read first, where the first names no index but names it. */
    fun hop(head: ByteArray): Hop? {
        val ebml = element(head, 0)?.takeIf { it.id == EBML } ?: return null
        val segment = element(head, ebml.data + (ebml.size ?: return null).toInt())?.takeIf { it.id == SEGMENT } ?: return null
        var p = segment.data; var hop: Hop? = null
        while (true) {
            val e = element(head, p) ?: break
            // Its index found before the pictures begin: nothing to do.
            if (e.id == CUES) return null
            if (e.id == CLUSTER) break
            val size = e.size ?: break
            if (e.id == SEEK_HEAD) {
                if (e.data + size > head.size) break
                val lines = lines(head, e.data, e.data + size.toInt())
                if (lines.any { it.id == CUES }) return null
                if (hop == null) lines.firstOrNull { it.id == SEEK_HEAD && it.idSize == 4 }?.let {
                    hop = Hop(segment.data + it.position, segment.data.toLong(), it.idAt.toLong(), it.idSize, it.positionAt.toLong(), it.positionSize)
                }
            }
            if (e.data + size >= head.size) break
            p = (e.data + size).toInt()
        }
        return hop
    }

    /** From the second SeekHead's bytes ([second], read at [Hop.to]): the bytes to put where, from the file's start. */
    fun patch(hop: Hop, second: ByteArray): List<Pair<Long, ByteArray>>? {
        val e = element(second, 0)?.takeIf { it.id == SEEK_HEAD } ?: return null
        val size = e.size ?: return null
        if (e.data + size > second.size) return null
        val cues = lines(second, e.data, e.data + size.toInt()).firstOrNull { it.id == CUES }?.position ?: return null
        // The index's place written in as many bytes as the line had.
        if (hop.positionSize < 8 && cues ushr (8 * hop.positionSize) != 0L) return null
        val id = ByteArray(4) { (CUES ushr (8 * (3 - it))).toByte() }
        val position = ByteArray(hop.positionSize) { (cues ushr (8 * (hop.positionSize - 1 - it))).toByte() }
        return listOf(hop.idAt to id, hop.positionAt to position)
    }

    /**
     * Where to read next when the SeekHead read at [Hop.to] ([second]) names no index but yet another SeekHead, from the
     * file's start, as HDHub4u's files have three (Discord #general, a Doraemon film from JustPlay: the first names the
     * second, that one a third, and the third the Cues). Null where it names the index, or nothing to go on to.
     */
    fun onward(hop: Hop, second: ByteArray): Long? {
        val e = element(second, 0)?.takeIf { it.id == SEEK_HEAD } ?: return null
        val size = e.size ?: return null
        if (e.data + size > second.size) return null
        val lines = lines(second, e.data, e.data + size.toInt())
        if (lines.any { it.id == CUES }) return null
        return lines.firstOrNull { it.id == SEEK_HEAD }?.let { hop.segment + it.position }?.takeIf { it != hop.to }
    }

    /** [n] bytes read into [buffer] at [offset], from [at] in the file, changed where [patch] says. */
    fun apply(patch: List<Pair<Long, ByteArray>>, at: Long, buffer: ByteArray, offset: Int, n: Int) {
        if (n <= 0) return
        for ((where, bytes) in patch) for (i in bytes.indices) {
            val p = where + i - at
            if (p in 0 until n) buffer[offset + p.toInt()] = bytes[i]
        }
    }
}
