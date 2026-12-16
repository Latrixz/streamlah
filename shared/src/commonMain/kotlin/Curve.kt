package com.streamlah

/**
 * Ed25519 (signing, RFC 8032) and X25519 (agreeing a key, RFC 7748) in plain Kotlin, after TweetNaCl (public domain):
 * the same on Android 6 and up, computers and iPhone, where Java has them only from Android 13 and Apple only for Swift.
 * Friends use them (Friends.kt): a profile's key is its friend id. Not quick, but a message is signed or sealed in milliseconds.
 */
object Curve {
    /**
     * The platform's own, where it has a quick one (Bouncy Castle on Android and computers): this one makes an array for each
     * multiplication, and a 32-bit TV spent half its processor on it and a quarter on clearing those away, as friends' letters
     * were sealed and opened. The same answers (CurveTest.sameAsOwn); null: this one, as on the iPhone.
     */
    internal var fast: CurveOps? = platformCurve
    private fun gf(vararg init: Long) = LongArray(16).also { init.copyInto(it) }
    private val gf0 = gf()
    private val gf1 = gf(1)
    private val n121665 = gf(0xDB41, 1)
    private val D = gf(0x78a3, 0x1359, 0x4dca, 0x75eb, 0xd8ab, 0x4141, 0x0a4d, 0x0070, 0xe898, 0x7779, 0x4079, 0x8cc7, 0xfe73, 0x2b6f, 0x6cee, 0x5203)
    private val D2 = gf(0xf159, 0x26b2, 0x9b94, 0xebd6, 0xb156, 0x8283, 0x149a, 0x00e0, 0xd130, 0xeef3, 0x80f2, 0x198e, 0xfce7, 0x56df, 0xd9dc, 0x2406)
    private val X = gf(0xd51a, 0x8f25, 0x2d60, 0xc956, 0xa7b2, 0x9525, 0xc760, 0x692c, 0xdc5c, 0xfdd6, 0xe231, 0xc0a4, 0x53fe, 0xcd6e, 0x36d3, 0x2169)
    private val Y = gf(0x6658, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666)
    private val I = gf(0xa0b0, 0x4a0e, 0x1b27, 0xc4ee, 0xe478, 0xad2f, 0x1806, 0x2f43, 0xd7a7, 0x3dfb, 0x0099, 0x2b4d, 0xdf0b, 0x4fc1, 0x2480, 0x2b83)
    private val L = longArrayOf(0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58, 0xd6, 0x9c, 0xf7, 0xa2, 0xde, 0xf9, 0xde, 0x14, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10)

    private fun u(b: Byte) = b.toLong() and 0xff
    private fun set(r: LongArray, a: LongArray) = a.copyInto(r)
    private fun car(o: LongArray) {
        var c = 1L
        for (i in 0 until 16) { val v = o[i] + c + 65535; c = v shr 16; o[i] = v - (c shl 16) }
        o[0] += c - 1 + 37 * (c - 1)
    }
    private fun sel(p: LongArray, q: LongArray, b: Int) {
        val c = (b - 1).toLong().inv()
        for (i in 0 until 16) { val t = c and (p[i] xor q[i]); p[i] = p[i] xor t; q[i] = q[i] xor t }
    }
    private fun pack(o: ByteArray, n: LongArray, at: Int = 0) {
        val m = gf(); val t = n.copyOf()
        car(t); car(t); car(t)
        repeat(2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) { m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1); m[i - 1] = m[i - 1] and 0xffff }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val b = ((m[15] shr 16) and 1).toInt()
            m[14] = m[14] and 0xffff
            sel(t, m, 1 - b)
        }
        for (i in 0 until 16) { o[at + 2 * i] = (t[i] and 0xff).toByte(); o[at + 2 * i + 1] = ((t[i] shr 8) and 0xff).toByte() }
    }
    private fun same(a: ByteArray, b: ByteArray): Boolean { var d = 0; for (i in a.indices) d = d or (a[i].toInt() xor b[i].toInt()); return d == 0 && a.size == b.size }
    private fun neq(a: LongArray, b: LongArray): Boolean { val c = ByteArray(32); val d = ByteArray(32); pack(c, a); pack(d, b); return !same(c, d) }
    private fun par(a: LongArray): Int { val d = ByteArray(32); pack(d, a); return d[0].toInt() and 1 }
    private fun unpack(o: LongArray, n: ByteArray) { for (i in 0 until 16) o[i] = u(n[2 * i]) + (u(n[2 * i + 1]) shl 8); o[15] = o[15] and 0x7fff }
    private fun A(o: LongArray, a: LongArray, b: LongArray) { for (i in 0 until 16) o[i] = a[i] + b[i] }
    private fun Z(o: LongArray, a: LongArray, b: LongArray) { for (i in 0 until 16) o[i] = a[i] - b[i] }
    private fun M(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) { val x = a[i]; for (j in 0 until 16) t[i + j] += x * b[j] }
        for (i in 0 until 15) t[i] += 38 * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        car(o); car(o)
    }
    private fun S(o: LongArray, a: LongArray) = M(o, a, a)
    private fun inv(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 253 downTo 0) { S(c, c); if (a != 2 && a != 4) M(c, c, i) }
        set(o, c)
    }
    private fun pow2523(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 250 downTo 0) { S(c, c); if (a != 1) M(c, c, i) }
        set(o, c)
    }

    /** X25519: [scalar] times the point [point] (both 32 bytes). */
    fun x25519(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == 32 && point.size == 32)
        fast?.let { return it.x25519(scalar, point) }
        val z = scalar.copyOf(); z[31] = ((z[31].toInt() and 127) or 64).toByte(); z[0] = (z[0].toInt() and 248).toByte()
        val x = gf(); unpack(x, point)
        val a = gf(1); val b = x.copyOf(); val c = gf(); val d = gf(1); val e = gf(); val f = gf()
        for (i in 254 downTo 0) {
            val r = (z[i ushr 3].toInt() ushr (i and 7)) and 1
            sel(a, b, r); sel(c, d, r)
            A(e, a, c); Z(a, a, c); A(c, b, d); Z(b, b, d); S(d, e); S(f, a); M(a, c, a); M(c, b, e)
            A(e, a, c); Z(a, a, c); S(b, a); Z(c, d, f); M(a, c, n121665); A(a, a, d); M(c, c, a); M(a, d, f); M(d, b, x); S(b, e)
            sel(a, b, r); sel(c, d, r)
        }
        inv(c, c); M(a, a, c)
        return ByteArray(32).also { pack(it, a) }
    }
    private val nine = ByteArray(32).also { it[0] = 9 }
    fun x25519Base(scalar: ByteArray) = x25519(scalar, nine)

    // Edwards points, as four coordinates.
    private fun add(p: Array<LongArray>, q: Array<LongArray>) {
        val a = gf(); val b = gf(); val c = gf(); val d = gf(); val t = gf(); val e = gf(); val f = gf(); val g = gf(); val h = gf()
        Z(a, p[1], p[0]); Z(t, q[1], q[0]); M(a, a, t)
        A(b, p[0], p[1]); A(t, q[0], q[1]); M(b, b, t)
        M(c, p[3], q[3]); M(c, c, D2)
        M(d, p[2], q[2]); A(d, d, d)
        Z(e, b, a); Z(f, d, c); A(g, d, c); A(h, b, a)
        M(p[0], e, f); M(p[1], h, g); M(p[2], g, f); M(p[3], e, h)
    }
    private fun cswap(p: Array<LongArray>, q: Array<LongArray>, b: Int) { for (i in 0 until 4) sel(p[i], q[i], b) }
    private fun packPoint(r: ByteArray, p: Array<LongArray>) {
        val tx = gf(); val ty = gf(); val zi = gf()
        inv(zi, p[2]); M(tx, p[0], zi); M(ty, p[1], zi)
        pack(r, ty); r[31] = (r[31].toInt() xor (par(tx) shl 7)).toByte()
    }
    private fun point() = Array(4) { gf() }
    private fun scalarmult(p: Array<LongArray>, q: Array<LongArray>, s: ByteArray) {
        set(p[0], gf0); set(p[1], gf1); set(p[2], gf1); set(p[3], gf0)
        for (i in 255 downTo 0) {
            val b = (s[i / 8].toInt() ushr (i and 7)) and 1
            cswap(p, q, b); add(q, p); add(p, p); cswap(p, q, b)
        }
    }
    private fun scalarbase(p: Array<LongArray>, s: ByteArray) {
        val q = point(); set(q[0], X); set(q[1], Y); set(q[2], gf1); M(q[3], X, Y)
        scalarmult(p, q, s)
    }
    private fun modL(r: ByteArray, at: Int, x: LongArray) {
        for (i in 63 downTo 32) {
            var carry = 0L; var j = i - 32
            while (j < i - 12) { x[j] += carry - 16 * x[i] * L[j - (i - 32)]; carry = (x[j] + 128) shr 8; x[j] -= carry shl 8; j++ }
            x[j] += carry; x[i] = 0
        }
        var carry = 0L
        for (j in 0 until 32) { x[j] += carry - (x[31] shr 4) * L[j]; carry = x[j] shr 8; x[j] = x[j] and 255 }
        for (j in 0 until 32) x[j] -= carry * L[j]
        for (i in 0 until 32) { x[i + 1] += x[i] shr 8; r[at + i] = (x[i] and 255).toByte() }
    }
    private fun reduce(r: ByteArray) { val x = LongArray(64) { u(r[it]) }; r.fill(0); modL(r, 0, x) }
    private fun expand(seed: ByteArray): ByteArray {
        val d = Sha512.of(seed)
        d[0] = (d[0].toInt() and 248).toByte(); d[31] = ((d[31].toInt() and 127) or 64).toByte()
        return d
    }

    /** The public key of a 32-byte secret [seed]. */
    fun publicKey(seed: ByteArray): ByteArray {
        require(seed.size == 32)
        fast?.let { return it.publicKey(seed) }
        val p = point(); scalarbase(p, expand(seed))
        return ByteArray(32).also { packPoint(it, p) }
    }
    /** [message] signed with the secret [seed] (64 bytes). */
    fun sign(message: ByteArray, seed: ByteArray): ByteArray {
        fast?.let { return it.sign(message, seed) }
        val d = expand(seed); val pk = publicKey(seed)
        val r = Sha512.of(d.copyOfRange(32, 64) + message); reduce(r)
        val p = point(); scalarbase(p, r.copyOf(32))
        val sig = ByteArray(64); packPoint(sig, p)
        val h = Sha512.of(sig.copyOf(32) + pk + message); reduce(h)
        val x = LongArray(64); for (i in 0 until 32) x[i] = u(r[i])
        for (i in 0 until 32) for (j in 0 until 32) x[i + j] += u(h[i]) * u(d[j])
        modL(sig, 32, x)
        return sig
    }
    private fun unpackneg(r: Array<LongArray>, p: ByteArray): Boolean {
        val t = gf(); val chk = gf(); val num = gf(); val den = gf(); val den2 = gf(); val den4 = gf(); val den6 = gf()
        set(r[2], gf1); unpack(r[1], p); S(num, r[1]); M(den, num, D); Z(num, num, r[2]); A(den, r[2], den)
        S(den2, den); S(den4, den2); M(den6, den4, den2); M(t, den6, num); M(t, t, den)
        pow2523(t, t); M(t, t, num); M(t, t, den); M(t, t, den); M(r[0], t, den)
        S(chk, r[0]); M(chk, chk, den); if (neq(chk, num)) M(r[0], r[0], I)
        S(chk, r[0]); M(chk, chk, den); if (neq(chk, num)) return false
        if (par(r[0]) == (u(p[31]).toInt() ushr 7)) Z(r[0], gf0, r[0])
        M(r[3], r[0], r[1])
        return true
    }
    /** Whether [sig] is [message] signed by the owner of [publicKey]. */
    fun verify(message: ByteArray, sig: ByteArray, publicKey: ByteArray): Boolean {
        if (sig.size != 64 || publicKey.size != 32) return false
        fast?.let { return it.verify(message, sig, publicKey) }
        // S under L, as every other Ed25519 asks: no second signature from the first.
        for (i in 31 downTo 0) { val s = u(sig[32 + i]); if (s < L[i]) break; if (s > L[i] || i == 0) return false }
        val q = point(); if (!unpackneg(q, publicKey)) return false
        val h = Sha512.of(sig.copyOf(32) + publicKey + message); reduce(h)
        val p = point(); scalarmult(p, q, h)
        val q2 = point(); scalarbase(q2, sig.copyOfRange(32, 64)); add(p, q2)
        val t = ByteArray(32); packPoint(t, p)
        return same(t, sig.copyOf(32))
    }
    /** The X25519 secret that goes with an Ed25519 [seed] (as libsodium's crypto_sign_ed25519_sk_to_curve25519). */
    fun agreeSecret(seed: ByteArray): ByteArray = expand(seed).copyOf(32)
    /** The X25519 public key that goes with an Ed25519 [publicKey]: u = (1 + y) / (1 - y). Null for one that is no point. */
    fun agreeKey(publicKey: ByteArray): ByteArray? {
        if (publicKey.size != 32 || !unpackneg(point(), publicKey)) return null
        val y = gf(); unpack(y, publicKey)
        val a = gf(); val b = gf(); A(a, gf1, y); Z(b, gf1, y); inv(b, b); M(a, a, b)
        return ByteArray(32).also { pack(it, a) }
    }
}

/** What [Curve] can have done by the platform's own: the same in and out as its own functions of these names. */
internal interface CurveOps {
    fun x25519(scalar: ByteArray, point: ByteArray): ByteArray
    fun publicKey(seed: ByteArray): ByteArray
    fun sign(message: ByteArray, seed: ByteArray): ByteArray
    fun verify(message: ByteArray, sig: ByteArray, publicKey: ByteArray): Boolean
}
internal expect val platformCurve: CurveOps?

/** SHA-512 (FIPS 180-4), for Ed25519 and for sealing between friends. */
@OptIn(ExperimentalUnsignedTypes::class)
object Sha512 {
    private val K = ulongArrayOf(
        0x428a2f98d728ae22uL, 0x7137449123ef65cduL, 0xb5c0fbcfec4d3b2fuL, 0xe9b5dba58189dbbcuL, 0x3956c25bf348b538uL, 0x59f111f1b605d019uL, 0x923f82a4af194f9buL, 0xab1c5ed5da6d8118uL, 0xd807aa98a3030242uL, 0x12835b0145706fbeuL, 0x243185be4ee4b28cuL, 0x550c7dc3d5ffb4e2uL, 0x72be5d74f27b896fuL, 0x80deb1fe3b1696b1uL, 0x9bdc06a725c71235uL, 0xc19bf174cf692694uL, 0xe49b69c19ef14ad2uL, 0xefbe4786384f25e3uL, 0x0fc19dc68b8cd5b5uL, 0x240ca1cc77ac9c65uL, 0x2de92c6f592b0275uL, 0x4a7484aa6ea6e483uL, 0x5cb0a9dcbd41fbd4uL, 0x76f988da831153b5uL, 0x983e5152ee66dfabuL, 0xa831c66d2db43210uL, 0xb00327c898fb213fuL, 0xbf597fc7beef0ee4uL, 0xc6e00bf33da88fc2uL, 0xd5a79147930aa725uL, 0x06ca6351e003826fuL, 0x142929670a0e6e70uL, 0x27b70a8546d22ffcuL, 0x2e1b21385c26c926uL, 0x4d2c6dfc5ac42aeduL, 0x53380d139d95b3dfuL, 0x650a73548baf63deuL, 0x766a0abb3c77b2a8uL, 0x81c2c92e47edaee6uL, 0x92722c851482353buL, 0xa2bfe8a14cf10364uL, 0xa81a664bbc423001uL, 0xc24b8b70d0f89791uL, 0xc76c51a30654be30uL, 0xd192e819d6ef5218uL, 0xd69906245565a910uL, 0xf40e35855771202auL, 0x106aa07032bbd1b8uL, 0x19a4c116b8d2d0c8uL, 0x1e376c085141ab53uL, 0x2748774cdf8eeb99uL, 0x34b0bcb5e19b48a8uL, 0x391c0cb3c5c95a63uL, 0x4ed8aa4ae3418acbuL, 0x5b9cca4f7763e373uL, 0x682e6ff3d6b2b8a3uL, 0x748f82ee5defb2fcuL, 0x78a5636f43172f60uL, 0x84c87814a1f0ab72uL, 0x8cc702081a6439ecuL, 0x90befffa23631e28uL, 0xa4506cebde82bde9uL, 0xbef9a3f7b2c67915uL, 0xc67178f2e372532buL, 0xca273eceea26619cuL, 0xd186b8c721c0c207uL, 0xeada7dd6cde0eb1euL, 0xf57d4f7fee6ed178uL, 0x06f067aa72176fbauL, 0x0a637dc5a2c898a6uL, 0x113f9804bef90daeuL, 0x1b710b35131c471buL, 0x28db77f523047d84uL, 0x32caab7b40c72493uL, 0x3c9ebe0a15c9bebcuL, 0x431d67c49c100d4cuL, 0x4cc5d4becb3e42b6uL, 0x597f299cfc657e2auL, 0x5fcb6fab3ad6faecuL, 0x6c44198c4a475817uL).asLongArray()
    private val H = ulongArrayOf(0x6a09e667f3bcc908uL, 0xbb67ae8584caa73buL, 0x3c6ef372fe94f82buL, 0xa54ff53a5f1d36f1uL, 0x510e527fade682d1uL, 0x9b05688c2b3e6c1fuL, 0x1f83d9abfb41bd6buL, 0x5be0cd19137e2179uL).asLongArray()
    private fun rotr(x: Long, n: Int) = (x ushr n) or (x shl (64 - n))

    fun of(data: ByteArray): ByteArray {
        val h = H.copyOf()
        val padded = (data.size + 17 + 127) / 128 * 128
        val m = data.copyOf(padded); m[data.size] = 0x80.toByte()
        val bits = data.size.toLong() * 8
        for (i in 0 until 8) m[padded - 1 - i] = (bits ushr (8 * i)).toByte()
        val w = LongArray(80)
        for (block in 0 until padded / 128) {
            for (t in 0 until 16) { var v = 0L; for (k in 0 until 8) v = (v shl 8) or (m[block * 128 + t * 8 + k].toLong() and 0xff); w[t] = v }
            for (t in 16 until 80) {
                val s0 = rotr(w[t - 15], 1) xor rotr(w[t - 15], 8) xor (w[t - 15] ushr 7)
                val s1 = rotr(w[t - 2], 19) xor rotr(w[t - 2], 61) xor (w[t - 2] ushr 6)
                w[t] = w[t - 16] + s0 + w[t - 7] + s1
            }
            var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
            for (t in 0 until 80) {
                val t1 = hh + (rotr(e, 14) xor rotr(e, 18) xor rotr(e, 41)) + ((e and f) xor (e.inv() and g)) + K[t] + w[t]
                val t2 = (rotr(a, 28) xor rotr(a, 34) xor rotr(a, 39)) + ((a and b) xor (a and c) xor (b and c))
                hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
        }
        return ByteArray(64) { i -> (h[i / 8] ushr (56 - 8 * (i % 8))).toByte() }
    }
}
