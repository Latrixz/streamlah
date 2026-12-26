package com.streamlah

/** What a backup's file holds, as readable text: to look for what must, or mustn't, be in it. Null for a wrong password. */
fun plainBackup(text: String, password: String? = null): String? = (if (password == null) parseBackup(text) else unlockBackup(text, password)?.backup)?.let { backupJson.encodeToString(Backup.serializer(), it) }
/** One locked as to 1.5.0: its JSON as text, not packed. */
fun oldLocked(json: String, password: String, rounds: Int = 1000): String { val salt = randomBytes(16)
    return backupJson.encodeToString(LockedBackup.serializer(), LockedBackup(salt = kotlin.io.encoding.Base64.encode(salt), rounds = rounds, data = sealWith(passwordKey(password, salt, rounds), json))) }
