package com.streamlah

import kotlin.test.*

class LockTest {
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    /** RFC 7914's PBKDF2-HMAC-SHA256 example, and a lock opened only by its password, the same on every system. */
    @Test fun lock() {
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", hex(passwordKey("passwd", "salt".encodeToByteArray(), 1)))
        val text = lockBackup("""{"app":"StreamLah","saved":{}}""", "pässword 中", rounds = 1000)
        assertTrue(lockedBackup(text)); assertNull(parseBackup(text))
        assertEquals("""{"app":"StreamLah","saved":{}}""", unlockBackup(text, "pässword 中")); assertNull(unlockBackup(text, "password"))
    }
}
