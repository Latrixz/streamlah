package com.streamlah

import kotlin.test.*

/** Friends' keys on every platform (Kotlin/Native's arithmetic too): RFC 8032's and RFC 7748's vectors, SHA-512's, and sealing between two keys. */
class CurveTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    @Test fun vectors() {
        assertEquals("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f", Sha512.of("abc".encodeToByteArray()).hex())
        val seed = hex("c5aa8df43f9f837bedb7442f31dcb7b166d38535076f094b85ce3a2e0b4458f7")
        assertEquals("fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025", Curve.publicKey(seed).hex())
        val sig = Curve.sign(hex("af82"), seed)
        assertEquals("6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a", sig.hex())
        assertTrue(Curve.verify(hex("af82"), sig, Curve.publicKey(seed))); assertFalse(Curve.verify(hex("af83"), sig, Curve.publicKey(seed)))
        val a = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a"); val b = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", Curve.x25519(a, Curve.x25519Base(b)).hex())
    }
    /** The platform's own (Bouncy Castle on Android and computers) answers as Curve's own does, and each takes the other's. */
    @Test fun sameAsOwn() {
        val fast = Curve.fast ?: return
        val r = kotlin.random.Random(7)
        try {
            repeat(12) { i ->
                val seed = r.nextBytes(32); val other = r.nextBytes(32); val msg = r.nextBytes(i * 37)
                Curve.fast = null
                val pk = Curve.publicKey(seed); val sig = Curve.sign(msg, seed); val x = Curve.x25519(seed, Curve.x25519Base(other))
                val bad = sig.copyOf().also { it[i] = (it[i] + 1).toByte() }
                Curve.fast = fast
                assertEquals(pk.hex(), Curve.publicKey(seed).hex()); assertEquals(sig.hex(), Curve.sign(msg, seed).hex())
                assertEquals(x.hex(), Curve.x25519(seed, Curve.x25519Base(other)).hex())
                assertTrue(Curve.verify(msg, sig, pk)); assertFalse(Curve.verify(msg, bad, pk))
                val theirs = Curve.sign(msg, seed); Curve.fast = null
                assertTrue(Curve.verify(msg, theirs, pk)); assertFalse(Curve.verify(msg, theirs, Curve.publicKey(other)))
            }
        } finally { Curve.fast = fast }
    }
    @Test fun sealedBetweenTwo() {
        val dan = Identity.new(); val mei = Identity.new()
        val l = letter(dan, mei.key, "request", "m1aaaaaaaa", 1, emptyMap())!!
        assertEquals(dan.key, readLetter(mei, dan.key, "request", l)?.text("from"))
        assertNull(readLetter(dan, dan.key, "request", l))
    }
}
