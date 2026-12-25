package com.streamlah

import kotlin.test.*

class MkvHeadsTest {
    private fun vsize(n: Long): ByteArray = when {
        n < 0x7F -> byteArrayOf((0x80 or n.toInt()).toByte())
        n < 0x3FFF -> byteArrayOf((0x40 or (n shr 8).toInt()).toByte(), n.toByte())
        else -> byteArrayOf(0x08, (n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }
    private fun id(v: Long): ByteArray { val n = when { v > 0xFFFFFF -> 4; v > 0xFFFF -> 3; v > 0xFF -> 2; else -> 1 }; return ByteArray(n) { (v shr (8 * (n - 1 - it))).toByte() } }
    private fun el(v: Long, vararg data: ByteArray): ByteArray { val d = data.fold(ByteArray(0)) { a, b -> a + b }; return id(v) + vsize(d.size.toLong()) + d }
    private fun num(v: Long, size: Int) = ByteArray(size) { (v shr (8 * (size - 1 - it))).toByte() }
    private fun seek(what: Long, at: Long, size: Int = 5) = el(0x4DBB, el(0x53AB, id(what)), el(0x53AC, num(at, size)))
    private val ebml = el(0x1A45DFA3, el(0x4282, "matroska".encodeToByteArray()))
    private val info = el(0x1549A966, el(0x2AD7B1, num(1_000_000, 3)))
    private val cluster = el(0x1F43B675, el(0xE7, num(0, 1)))

    /** A segment of [parts], unknown in size as a file being written is; the file's bytes and where the segment's data begins. */
    private fun file(vararg parts: ByteArray): Pair<ByteArray, Int> {
        val head = ebml + id(0x18538067) + byteArrayOf(0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        return head + parts.fold(ByteArray(0)) { a, b -> a + b } to head.size
    }

    @Test fun secondSeekHeadNamesTheIndex() {
        // As the Forrest Gump file from HubCloud: the first SeekHead names only a second one, 20 GB on; the second names the Cues.
        val (bytes, segment) = file(el(0x114D9B74, seek(0x114D9B74, 20_170_333_268)), info, cluster)
        val hop = MkvHeads.hop(bytes)!!
        assertEquals(segment + 20_170_333_268, hop.to)
        val second = el(0x114D9B74, seek(0x1C53BB6B, 20_170_120_143), seek(0x1549A966, 84))
        val patch = MkvHeads.patch(hop, second)!!
        // Read as Media3 reads, in small pieces: the first SeekHead now names the Cues where the second was.
        val read = bytes.copyOf()
        var at = 0
        while (at < read.size) { val n = minOf(7, read.size - at); MkvHeads.apply(patch, at.toLong(), read, at, n); at += n }
        val (again, _) = file(el(0x114D9B74, seek(0x1C53BB6B, 20_170_120_143)), info, cluster)
        assertContentEquals(again, read)
        // A file whose first SeekHead names its Cues is left alone; so is one already patched.
        assertNull(MkvHeads.hop(again))
    }

    @Test fun thirdSeekHeadNamesTheIndex() {
        // As HDHub4u's Doraemon film on PixelDrain: the first names a second at the end, that one a third, and the third the Cues.
        val (bytes, segment) = file(el(0x114D9B74, seek(0x114D9B74, 2_481_739_810)), info, cluster)
        val hop = MkvHeads.hop(bytes)!!
        assertEquals(segment + 2_481_739_810, hop.to)
        val second = el(0x114D9B74, seek(0x114D9B74, 2_481_713_688))
        assertNull(MkvHeads.patch(hop, second))
        val next = MkvHeads.onward(hop, second)!!
        assertEquals(segment + 2_481_713_688, next)
        val third = el(0x114D9B74, seek(0x1C53BB6B, 2_481_662_531), seek(0x1654AE6B, 128), seek(0x1549A966, 22))
        val onThird = hop.copy(to = next)
        assertNull(MkvHeads.onward(onThird, third))
        val patch = MkvHeads.patch(onThird, third)!!
        val read = bytes.copyOf(); MkvHeads.apply(patch, 0, read, 0, read.size)
        assertContentEquals(file(el(0x114D9B74, seek(0x1C53BB6B, 2_481_662_531)), info, cluster).first, read)
        // One naming itself goes nowhere.
        assertNull(MkvHeads.onward(onThird, el(0x114D9B74, seek(0x114D9B74, 2_481_713_688))))
    }

    @Test fun otherFilesLeftAlone() {
        assertNull(MkvHeads.hop(file(el(0x114D9B74, seek(0x1549A966, 0), seek(0x1C53BB6B, 5000)), info, cluster).first))
        // No SeekHead at all, or Cues before the pictures.
        assertNull(MkvHeads.hop(file(info, cluster).first))
        assertNull(MkvHeads.hop(file(el(0x114D9B74, seek(0x114D9B74, 9000)), el(0x1C53BB6B, el(0xBB, num(0, 1))), cluster).first))
        // Not Matroska.
        assertNull(MkvHeads.hop("RIFF....WAVEfmt ".encodeToByteArray()))
        assertNull(MkvHeads.hop(ByteArray(0)))
        // A second SeekHead that isn't one, or names no Cues, or whose place doesn't fit: nothing changed.
        val hop = MkvHeads.hop(file(el(0x114D9B74, seek(0x114D9B74, 9000, 2)), info, cluster).first)!!
        assertNull(MkvHeads.patch(hop, info))
        assertNull(MkvHeads.patch(hop, el(0x114D9B74, seek(0x1549A966, 84))))
        assertNull(MkvHeads.patch(hop, el(0x114D9B74, seek(0x1C53BB6B, 70_000))))
        assertNotNull(MkvHeads.patch(hop, el(0x114D9B74, seek(0x1C53BB6B, 60_000))))
    }

    /** MKV_HEAD=<the first bytes of a real file> MKV_SECOND=<its bytes at the second SeekHead>. */
    @Test fun realFile() {
        val head = System.getenv("MKV_HEAD") ?: return
        val hop = MkvHeads.hop(java.io.File(head).readBytes()); println("MKV hop $hop")
        System.getenv("MKV_SECOND")?.let { println("MKV patch ${MkvHeads.patch(hop!!, java.io.File(it).readBytes())?.map { (at, b) -> at to b.joinToString(" ") { "%02x".format(it) } }}") }
    }
}
