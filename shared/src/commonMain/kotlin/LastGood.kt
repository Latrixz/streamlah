package com.streamlah

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.*

/**
 * What is saved can come back empty or half written: a phone that died of a flat battery as it was written started as on its first
 * day (Discord: Du5ht), its library, extensions and settings gone. So a file goes to the disk whole before it takes the old one's
 * place ([goesThrough]), and a copy of what matters most is kept beside it, from a time it surely read well ([Store.keepLast]).
 */
const val SAVED = "saved.json"
const val SAVED_LAST = "saved.last.json"
const val SYNC_FILE = "sync.json"
const val SYNC_LAST = "sync.last.json"
const val DOWNS_FILE = "downloads.json"
const val DOWNS_LAST = "downloads.last.json"

/** Whether [name] is worth waiting for the disk: not what is simply fetched again. */
fun goesThrough(name: String) = !name.startsWith("$CACHE/") && !name.startsWith("filters-") && !name.startsWith("discover") && name != "live.json"

/** How a file was found: as it was left (or never there), but for a part of it that couldn't be read, its copy in its place, or neither to be read. */
enum class ReadAs { Well, Mended, Last, Lost }

/** [name] as [parse] has it, else without what [mend] had to leave out, else its copy [last]; one that can't be read is put aside as [aside], where there is anything in it. */
suspend fun <T : Any> Platform.readKept(name: String, last: String, aside: String? = null, mend: (String) -> T? = { null }, parse: (String) -> T): Pair<T?, ReadAs> {
    val text = read(name)
    text?.let { t -> runCatching { parse(t) }.getOrNull() }?.let { return it to ReadAs.Well }
    // A file whose text never reached the disk is empty, or as long as it was and all zeros.
    if (aside != null && text != null && text.any { it != '\u0000' && !it.isWhitespace() }) runCatching { write(aside, text) }
    // Newer than the copy, and nearly all of it there.
    text?.let { t -> runCatching { mend(t) }.getOrNull() }?.let { return it to ReadAs.Mended }
    val copy = runCatching { read(last) }.getOrNull()?.takeIf { it.isNotBlank() }
    copy?.let { t -> runCatching { parse(t) }.getOrNull() }?.let { return it to ReadAs.Last }
    return null to if (text == null && copy == null) ReadAs.Well else ReadAs.Lost
}

/**
 * [text], an object all of whose fields can be missing, without what of it can't be read: one value of a kind this version doesn't
 * know (saved by a newer or an older one) took everything with it. Of a field that can't be read, the entries that can stay.
 */
fun <T : Any> mended(json: Json, of: KSerializer<T>, text: String, left: (String) -> Unit = {}): T? {
    val all = json.parseToJsonElement(text) as? JsonObject ?: return null
    fun reads(k: String, v: JsonElement) = runCatching { json.decodeFromJsonElement(of, JsonObject(mapOf(k to v))) }.isSuccess
    val good = LinkedHashMap<String, JsonElement>()
    for ((k, v) in all) {
        if (reads(k, v)) { good[k] = v; continue }
        left(k)
        val some = when (v) {
            is JsonObject -> JsonObject(v.filter { (a, b) -> reads(k, JsonObject(mapOf(a to b))) })
            is JsonArray -> JsonArray(v.filter { reads(k, JsonArray(listOf(it))) })
            else -> continue
        }
        if (reads(k, some)) good[k] = some
    }
    return if (good.isEmpty()) null else json.decodeFromJsonElement(of, JsonObject(good))
}
