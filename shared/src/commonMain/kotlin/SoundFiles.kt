package com.streamlah

/** A WAV's sound: 16-bit samples from [at], [size] bytes of them. */
class Wav(val rate: Int, val channels: Int, val at: Int, val size: Int)

private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xff
private fun small(b: ByteArray, i: Int, n: Int): Int { var v = 0; for (k in n - 1 downTo 0) v = (v shl 8) or u(b, i + k); return v }

/** Where the sound is in a WAV as a voice writes it; null where it is none, not 16-bit, or empty. One whose sizes were never filled in goes to the file's end. */
fun wavIn(b: ByteArray): Wav? {
    if (b.size < 44 || b.decodeToString(0, 4) != "RIFF" || b.decodeToString(8, 12) != "WAVE") return null
    var i = 12; var rate = 0; var channels = 0; var bits = 0
    while (i + 8 <= b.size) {
        val id = b.decodeToString(i, i + 4); val n = small(b, i + 4, 4); val at = i + 8
        if (id == "fmt " && at + 16 <= b.size) { channels = small(b, at + 2, 2); rate = small(b, at + 4, 4); bits = small(b, at + 14, 2) }
        if (id == "data") {
            val left = b.size - at; val size = (if (n in 1..left) n else left).let { it - it % maxOf(2, channels * 2) }
            return Wav(rate, channels, at, size).takeIf { bits == 16 && rate > 0 && channels in 1..2 && size > 0 }
        }
        if (n < 0) return null
        i = at + n + (n and 1)
    }
    return null
}

private val rates = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

/** What is put before each packet of AAC (low complexity) so that packets can follow each other in a file (ADTS): [size] the packet's own bytes. */
fun adtsHead(rate: Int, channels: Int, size: Int): ByteArray {
    val r = rates.indexOf(rate); require(r >= 0) { "$rate Hz" }
    val n = size + 7
    return byteArrayOf(0xFF.toByte(), 0xF1.toByte(), ((1 shl 6) or (r shl 2) or (channels shr 2)).toByte(), ((channels and 3 shl 6) or (n shr 11)).toByte(), (n shr 3).toByte(), ((n and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte())
}

/** Whether [b] is AAC in ADTS (a device's own voice), not MP3: both begin with the same bits, their layer tells them apart. */
fun isAdts(b: ByteArray) = b.size > 7 && u(b, 0) == 0xFF && u(b, 1) and 0xF6 == 0xF0

/**
 * AAC in pieces (each ADTS, all by one voice), as one M4A any player plays and seeks in: [name] the chapter's, [book] its book, [by] who
 * says it, [number] which of the book it is, and its [cover] (a JPEG or PNG). Everything about it comes first, then the sound.
 */
fun m4a(pieces: List<ByteArray>, name: String, book: String, by: String, number: Int, cover: ByteArray? = null): ByteArray {
    // Each packet: which piece, where in it, how long.
    val piece = ArrayList<Int>(); val from = ArrayList<Int>(); val sizes = ArrayList<Int>()
    var kind = -1; var rate = 0; var channels = 0
    pieces.forEachIndexed { p, b ->
        var i = 0
        while (i + 7 <= b.size) {
            require(u(b, i) == 0xFF && u(b, i + 1) and 0xF6 == 0xF0) { "not AAC" }
            val head = if (u(b, i + 1) and 1 == 1) 7 else 9
            val n = (u(b, i + 3) and 3 shl 11) or (u(b, i + 4) shl 3) or (u(b, i + 5) shr 5)
            // Cut short: what is whole of it.
            if (n <= head || i + n > b.size) break
            val r = u(b, i + 2) shr 2 and 15; val c = (u(b, i + 2) and 1 shl 2) or (u(b, i + 3) shr 6); val k = u(b, i + 2) shr 6
            if (kind < 0) { kind = k; rate = r; channels = c } else require(kind == k && rate == r && channels == c) { "another sound" }
            piece += p; from += i + head; sizes += n - head
            i += n
        }
    }
    require(sizes.isNotEmpty() && rate in rates.indices) { "no sound" }
    val hz = rates[rate]; val many = sizes.size; val long = many * 1024L; val total = sizes.sumOf { it.toLong() }

    fun n(v: Long, bytes: Int) = ByteArray(bytes) { (v shr (8 * (bytes - 1 - it))).toByte() }
    fun n4(vararg v: Int) = ByteArray(v.size * 4) { (v[it / 4] shr (24 - it % 4 * 8)).toByte() }
    fun join(vararg p: ByteArray): ByteArray { val out = ByteArray(p.sumOf { it.size }); var at = 0; for (x in p) { x.copyInto(out, at); at += x.size }; return out }
    // A name's letters, a byte each: "©nam" begins with A9.
    fun box(id: String, vararg p: ByteArray): ByteArray { val said = join(*p); return join(n4(said.size + 8), ByteArray(4) { id[it].code.toByte() }, said) }
    // As it is, unturned.
    val square = n4(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)

    // What it is (MPEG-4 Audio's own description): AAC low complexity, its rate and channels.
    val own = n(((kind + 1) shl 11 or (rate shl 7) or (channels shl 3)).toLong(), 2)
    val bits = (total * 8 * hz / long).toInt()
    val decoder = join(byteArrayOf(0x40, 0x15, 0, 0, 0), n4(bits, bits), byteArrayOf(5, own.size.toByte()), own)
    val esds = join(n4(0), byteArrayOf(3, (3 + 2 + decoder.size + 3).toByte(), 0, 0, 0, 4, decoder.size.toByte()), decoder, byteArrayOf(6, 1, 2))
    val mp4a = box("mp4a", ByteArray(6), n(1, 2), ByteArray(8), n(channels.toLong(), 2), n(16, 2), ByteArray(4), n4(hz shl 16), box("esds", esds))
    // About a second in each chunk: players go to a place by them.
    val per = (hz / 1024).coerceAtLeast(1); val chunks = (many + per - 1) / per; val last = many - (chunks - 1) * per
    val stsc = if (last == per || chunks == 1) n4(0, 1, 1, if (chunks == 1) last else per, 1) else n4(0, 2, 1, per, 1, chunks, last, 1)

    fun data(type: Int, b: ByteArray) = box("data", n4(type, 0), b)
    val tags = join(
        box("\u00A9nam", data(1, name.encodeToByteArray())), box("\u00A9alb", data(1, book.encodeToByteArray())), box("\u00A9ART", data(1, by.encodeToByteArray())),
        box("\u00A9gen", data(1, "Audiobook".encodeToByteArray())), box("trkn", data(0, byteArrayOf(0, 0, (number shr 8).toByte(), number.toByte(), 0, 0, 0, 0))), box("stik", data(21, byteArrayOf(2))),
        if (cover == null) ByteArray(0) else box("covr", data(if (u(cover, 0) == 0x89) 14 else 13, cover)),
    )
    val meta = box("udta", box("meta", n4(0), box("hdlr", n4(0, 0), "mdirappl".encodeToByteArray(), ByteArray(9)), box("ilst", tags)))
    fun moov(sound: Int): ByteArray {
        val starts = IntArray(chunks); var at = sound
        for (i in 0 until many) { if (i % per == 0) starts[i / per] = at; at += sizes[i] }
        return box("moov",
            box("mvhd", n4(0, 0, 0, hz, long.toInt(), 0x10000, 0x01000000, 0, 0), square, ByteArray(24), n4(2)),
            box("trak",
                box("tkhd", n4(7, 0, 0, 1, 0, long.toInt(), 0, 0, 0, 0x01000000), square, n4(0, 0)),
                box("mdia",
                    box("mdhd", n4(0, 0, 0, hz, long.toInt(), 0x55C40000)),
                    box("hdlr", n4(0, 0), "soun".encodeToByteArray(), ByteArray(13)),
                    box("minf", box("smhd", n4(0, 0)), box("dinf", box("dref", n4(0, 1), box("url ", n4(1)))),
                        box("stbl", box("stsd", n4(0, 1), mp4a), box("stts", n4(0, 1, many, 1024)), box("stsc", stsc),
                            box("stsz", n4(0, 0, many), n4(*sizes.toIntArray())), box("stco", n4(0, chunks), n4(*starts)))))),
            meta)
    }
    val head = box("ftyp", "M4A ".encodeToByteArray(), n4(0), "M4A mp42isom".encodeToByteArray())
    val about = moov(head.size + moov(0).size + 8)
    val out = ByteArray(head.size + about.size + 8 + total.toInt())
    head.copyInto(out); about.copyInto(out, head.size); var at = head.size + about.size
    n4(total.toInt() + 8).copyInto(out, at); "mdat".encodeToByteArray().copyInto(out, at + 4); at += 8
    for (i in 0 until many) { pieces[piece[i]].copyInto(out, at, from[i], from[i] + sizes[i]); at += sizes[i] }
    return out
}
