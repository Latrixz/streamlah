package com.streamlah

import kotlin.test.*

class HashTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    /** From the standard's own examples (cases 3 and 13, with keys of 16 and 32 bytes). */
    @Test fun gcm() {
        val plain = hex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255")
        val sealed = Gcm(hex("feffe9928665731c6d6a8f9467308308")).seal(hex("cafebabefacedbaddecaf888"), plain)
        assertContentEquals(hex("42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e091473f59854d5c2af327cd64a62cf35abd2ba6fab4"), sealed)
        assertContentEquals(plain, Gcm(hex("feffe9928665731c6d6a8f9467308308")).open(hex("cafebabefacedbaddecaf888"), sealed))
        assertContentEquals(hex("530f8afbc74536b9a963b4f1c4cb738b"), Gcm(ByteArray(32)).seal(ByteArray(12), ByteArray(0)))
        sealed[3] = 0; assertNull(Gcm(hex("feffe9928665731c6d6a8f9467308308")).open(hex("cafebabefacedbaddecaf888"), sealed))
    }
    /** With data beside it (the standard's case 4). */
    @Test fun gcmBeside() {
        val key = Gcm(hex("feffe9928665731c6d6a8f9467308308")); val nonce = hex("cafebabefacedbaddecaf888"); val beside = hex("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        val plain = hex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39")
        val sealed = key.seal(nonce, plain, beside)
        assertContentEquals(hex("42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e0915bc94fbc3221a5db94fae95ae7121a47"), sealed)
        assertContentEquals(plain, key.open(nonce, sealed, beside)); assertNull(key.open(nonce, sealed))
    }
    /** Made by another AES-GCM, with the key other devices use. */
    @Test fun seals() {
        assertEquals("keys 中文", unseal("ABCD-EFGH", "nWTp+cS/uHHApjDlPMM4F4x6RsrYseW0yV87yDx7mMMFEefqgViR"))
        assertEquals("a", unseal("X", seal("X", "a"))); assertNull(unseal("Y", seal("X", "a")))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc")); assertEquals("900150983cd24fb0d6963f7d28e17f72", md5("abc")); assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1("abc"))
    }
    @Test fun texts() {
        assertEquals("字幕", textOf(byteArrayOf(0xD7.toByte(), 0xD6.toByte(), 0xC4.toByte(), 0xBB.toByte()), null))
        assertEquals("hi é", textOf("hi é".encodeToByteArray(), null))
    }
}
