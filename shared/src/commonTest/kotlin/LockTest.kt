package com.streamlah

import kotlin.test.*

class LockTest {
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    /** RFC 7914's PBKDF2-HMAC-SHA256 example, and a lock opened only by its password, the same on every system. */
    @Test fun lock() {
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", hex(passwordKey("passwd", "salt".encodeToByteArray(), 1)))
        assertEquals("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56", hex(passwordKey("Password", "NaCl".encodeToByteArray(), 80000)))
        // As backups locked before (Java's PBKDF2WithHmacSHA256, UTF-8) are opened
        assertEquals("cd8016bd458e60b702ea85a564c208a51d34d8fcd605479264713c73fc276211", hex(passwordKey("pässword 中", "salt".encodeToByteArray(), 1000)))
        val b = Backup(version = "1", saved = Saved(library = listOf(Title("影片 é", "m/1", "T"))), files = mapOf("a" to "b"))
        // Packed, and as to 1.5.0.
        for (text in listOf(writeBackup(b, "pässword 中", 1000), oldLocked(backupJson.encodeToString(Backup.serializer(), b), "pässword 中"))) {
            assertTrue(lockedBackup(text)); assertNull(parseBackup(text))
            assertEquals(b, unlockBackup(text, "pässword 中")!!.backup); assertNull(unlockBackup(text, "password"))
        }
        for (text in listOf(writeBackup(b), backupJson.encodeToString(Backup.serializer(), b))) { assertFalse(lockedBackup(text)); assertEquals(b, parseBackup(text)) }
    }
}
