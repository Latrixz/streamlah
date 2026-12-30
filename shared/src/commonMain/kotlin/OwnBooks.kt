package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/*
 * The person's own ebooks (EPUB files), read in the novel reader. A copy of each is kept here, known by what is in it (its SHA-256), so
 * the same file added again, here or on another device, is the same book. What a book is called and where it was read to go with sync;
 * the file itself only from device to device, over the person's own Wi-Fi ([Nearby]).
 */

/** The source of the person's own books, as a title names it. */
const val OWN_BOOKS = "own/Books"
val Title.ownBook get() = source == OWN_BOOKS

/** One book. [by]: the profiles that added it. [chapters] and [pages] are empty until its file is here. */
@Serializable @Immutable data class OwnBook(
    val id: String, val title: String, val author: String? = null, val about: String? = null, val lang: String? = null, val size: Long = 0, val at: Long = 0,
    val by: Set<String> = emptySet(), val cover: Boolean = false, val chapters: List<BookChapter> = emptyList(), val pages: List<String> = emptyList(),
)
@Serializable data class BooksKept(val books: List<OwnBook> = emptyList())

/** A file chosen or dropped: its name, where it is, and whether that is a copy of this app's own, to take away afterwards. */
class PickedFile(val name: String, val path: String, val copy: Boolean)

const val BOOKS_FILE = "own-books.json"
private const val BOOKS_DIR = "own-books"
private const val SLBOOK = "SLBook|"
/** The address of a book's cover: found where the book is ([OwnPictures]). */
const val BOOK_COVER = "own:book:"
/** The largest book a backup carries. */
const val BOOK_BACKUP_MOST = 10_000_000L
private const val BOOK_MOST = 1_500_000_000L

fun bookKeyOf(id: String) = SLBOOK + id
private val plainJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }
/** What syncs of a book: which it is, what it is called and whose; never its words. */
fun ownBookEntries(all: List<OwnBook>): Map<String, String> = all.associate { b -> bookKeyOf(b.id) to
    plainJson.encodeToString(OwnBook(b.id, b.title, b.author, null, b.lang, b.size, b.at, b.by, b.cover)) }
/** [here] with what the others say: a book added there is known here too, one deleted there ("") is gone. */
fun ownBooksWith(here: List<OwnBook>, want: Map<String, String>): List<OwnBook> {
    val out = LinkedHashMap<String, OwnBook>(); for (b in here) out[b.id] = b
    for ((k, v) in want) {
        if (!k.startsWith(SLBOOK)) continue
        val id = k.removePrefix(SLBOOK)
        if (v.isEmpty()) { out.remove(id); continue }
        val b = runCatching { plainJson.decodeFromString<OwnBook>(v) }.getOrNull()?.takeIf { it.id == id && isBookId(id) } ?: continue
        val had = out[id]
        out[id] = had?.copy(by = had.by + b.by) ?: b.copy(chapters = emptyList(), pages = emptyList())
    }
    return out.values.toList()
}
/** A SHA-256 in hex: also what a file here may be named by, whatever another device says. */
internal fun isBookId(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }

class OwnBooks(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    var books by mutableStateOf<List<OwnBook>>(emptyList()); private set
    /** The books whose files are here. */
    var here by mutableStateOf<Set<String>>(emptySet()); private set
    /** Files being added: which, of how many; null when none are. */
    var adding by mutableStateOf<Pair<Int, Int>?>(null); private set
    private var read = false
    private val reading = Mutex(); private val writing = Mutex()
    private val base get() = platform.dataPath(BOOKS_DIR)

    /** A book is added here: where the app keeps files of its own, not on the televisions' app, which has no novels, nor in a private space. */
    val can get() = base != null && !platform.lite && store.space == null

    private fun path(id: String) = base?.let { "$it/$id.epub" }
    private fun folder(id: String) = base?.let { "$it/$id" }
    fun fileOf(id: String): String? = path(id)?.takeIf { isBookId(id) && id in here }
    fun coverOf(id: String): String? = folder(id)?.takeIf { isBookId(id) }?.let { "$it/cover" }?.takeIf { platform.fileThere(it) }
    fun held(): Set<String> = here
    fun book(id: String) = books.firstOrNull { it.id == id }
    /** The profile's books, the last added first: those it added, and any it has in a list. */
    fun of(profile: String): List<OwnBook> = books.filter { profile in it.by || it.by.isEmpty() }.sortedByDescending { it.at }
    fun title(b: OwnBook) = Title(b.title, b.id, OWN_BOOKS, if (b.cover) BOOK_COVER + b.id else null, type = NovelParts.KIND)

    suspend fun ready() = reading.withLock {
        if (read) return@withLock
        val (kept, files) = withContext(Dispatchers.Default) {
            val k = runCatching { platform.read(BOOKS_FILE)?.let { plainJson.decodeFromString<BooksKept>(it) } }.getOrNull()?.books.orEmpty()
            k to k.filter { b -> path(b.id)?.let { platform.fileThere(it) } == true }.mapTo(HashSet()) { it.id }
        }
        books = kept; here = files; read = true
    }
    private suspend fun keep(now: List<OwnBook>, tell: Boolean = true) {
        val was = books; if (now == was) return
        books = now
        if (tell) store.sync.friendsChanged(ownBookEntries(was), ownBookEntries(now))
        writing.withLock { val k = BooksKept(books); withContext(Dispatchers.Default) { platform.write(BOOKS_FILE, plainJson.encodeToString(k)) } }
    }

    /** One just added by hand, for its page to open (App). */
    var toOpen by mutableStateOf<OwnBook?>(null)
    /** Several just added: Your books opens. */
    var toShelf by mutableStateOf(false)
    /** [files] chosen, dropped or opened with the app: added, then the one opened, or the shelf of them ([then] in place of that). */
    fun bring(files: List<PickedFile>, then: (() -> Unit)? = null) { scope.launch {
        while (!store.ready) delay(100)
        if (!can) { for (f in files) if (f.copy) platform.delete(f.path); store.notice = if (store.space != null) tr("Books and music can't be added in a private space") else tr("That book couldn't be added"); return@launch }
        val got = add(files)
        if (then != null) then() else if (got.size == 1) toOpen = got[0] else if (got.size > 1) toShelf = true
    } }
    private val adds = Mutex()
    /** [files] added, each copied here: the books they are, those that were here already too. What couldn't be read is said. */
    suspend fun add(files: List<PickedFile>): List<OwnBook> {
        ready()
        val got = ArrayList<OwnBook>(); var again = 0; var wrong: String? = null
        adds.withLock { try {
            for ((i, f) in files.withIndex()) {
                adding = i + 1 to files.size
                try { val (b, had) = one(f); got += b; if (had) again++ } catch (e: CancellationException) { throw e } catch (e: BookError) { wrong = e.message } catch (e: Throwable) { platform.note("Books: ${e::class.simpleName} ${e.message}"); wrong = tr("That book couldn't be added") }
                finally { if (f.copy) withContext(NonCancellable) { platform.delete(f.path) } }
            }
        } finally { adding = null } }
        val new = got.size - again
        store.notice = when {
            got.isEmpty() -> wrong ?: tr("That book couldn't be added")
            new == 0 -> if (got.size == 1) tr("{1} is in your books already", got[0].title) else tr("They are in your books already")
            new == 1 && got.size == 1 -> tr("{1} is in your books", got[0].title)
            else -> tr("{1} added to your books", counted(new, "book"))
        }
        if (new > 0) scope.launch { store.nearby.settle() }
        return got
    }
    private suspend fun one(f: PickedFile): Pair<OwnBook, Boolean> = withContext(Dispatchers.Default) {
        val size = platform.fileSize(f.path)
        if (size > BOOK_MOST) throw BookError(tr("That file is too large to be a book"))
        val id = platform.sha256Of(f.path)?.lowercase() ?: throw BookError(tr("That book couldn't be added"))
        val me = store.profile.id
        val had = book(id)
        if (had != null && id in here) {
            if (me !in had.by) withContext(Dispatchers.Main) { keep(books.map { if (it.id == id) it.copy(by = it.by + me) else it }) }
            return@withContext book(id)!! to (me in had.by)
        }
        // Read before it is kept: one that can't be read never takes room here.
        val b = parsed(f.path, id, f.name, size)
        val to = path(id)!!
        if (!(if (f.copy) platform.moveFile(f.path, to) else false)) {
            if (!platform.roomFor(to, size)) throw BookError(tr("There isn't enough room on this device"))
            copied(f.path, to)
        }
        val made = b.copy(by = had?.by.orEmpty() + me, at = had?.at?.takeIf { it > 0 } ?: platform.now())
        withContext(Dispatchers.Main) { here = here + id; keep(books.filter { it.id != id } + made) }
        made to (had != null && me in had.by)
    }
    private suspend fun copied(from: String, to: String) {
        val part = "$to.part"; platform.delete(part); var at = 0L
        while (true) {
            val b = platform.readingAt(from) { f -> ByteArray(minOf(1L shl 20, maxOf(0L, f.size - at)).toInt()).let { b -> val n = if (b.isEmpty()) 0 else f.read(at, b, b.size); b.copyOf(maxOf(0, n)) } } ?: throw BookError(tr("That book couldn't be added"))
            if (b.isEmpty()) break
            platform.appendBytes(part, b); at += b.size
        }
        if (!platform.moveFile(part, to)) throw BookError(tr("That book couldn't be added"))
    }
    /** What the file at [file] says it is; its cover written beside where the book goes. */
    private suspend fun parsed(file: String, id: String, name: String, size: Long): OwnBook {
        var cover: ByteArray? = null
        val x = platform.readingAt(file) { f -> runCatching { Epub(BookZip(f)).let { e -> e.facts(name).also { x -> cover = x.cover?.let(e::picture) } } } }?.getOrThrow() ?: throw BookError(tr("That book couldn't be added"))
        cover?.takeIf { it.isNotEmpty() }?.let { platform.writeBytes(folder(id)!! + "/cover", it) }
        return OwnBook(id, x.title.take(300), x.author?.take(300), x.about, x.lang, size, 0, emptySet(), cover?.isNotEmpty() == true, x.chapters, x.pages)
    }

    /** Which devices have [id]'s file, this one left out. */
    fun holders(id: String) = store.nearby.holders().filter { id in it.books }

    /** The book with its file here: fetched from the device that has it, where that can be reached. */
    private suspend fun whole(id: String): OwnBook {
        ready()
        val b = book(id) ?: throw EngineError(tr("This book was deleted"))
        if (id in here && b.chapters.isNotEmpty()) return b
        val file = path(id) ?: throw EngineError(tr("That book couldn't be added"))
        if (id !in here) {
            val of = holders(id)
            if (of.isEmpty()) throw EngineError(tr("The file of this book isn't on this device. Choose it again to read it here"))
            try { store.nearby.fetch(Hands.Book, id, file, of, { tr("This book is on {1}. Open Streamlah there, on the same Wi-Fi, and try again", it) }) { platform.sha256Of(it)?.lowercase() == id } }
            catch (e: AwayError) { throw EngineError(e.message ?: "") } catch (e: MusicError) { throw EngineError(e.message ?: "") }
        }
        val x = withContext(Dispatchers.Default) { try { parsed(file, id, b.title, b.size) } catch (e: BookError) { throw EngineError(e.message ?: "") } }
        val now = x.copy(title = b.title, by = b.by, at = b.at)
        here = here + id; keep(books.map { if (it.id == id) now else it })
        scope.launch { store.nearby.settle() }
        return now
    }

    suspend fun details(t: Title): Details {
        val b = whole(t.url)
        val chapters = b.chapters.mapIndexed { i, c -> Episode(c.name.ifEmpty { if (i == 0 && b.chapters.size > 1) tr("Beginning") else tr("Part {1}", i + 1) }, null, null, c.data, null, null, null) }
        return Details(title(b).copy(name = b.title), b.about, null, emptyList(), null, null, chapters, emptyList(), listOfNotNull(b.author?.let { Person(it, null, tr("Story")) }), "Completed")
    }
    suspend fun chapter(t: Title, e: Episode): List<Passage> {
        val b = whole(t.url); val n = b.chapters.indexOfFirst { it.data == e.data }.takeIf { it >= 0 } ?: throw EngineError(tr("That chapter isn't in this book"))
        val dir = folder(b.id)!!
        return withContext(Dispatchers.Default) {
            val pictures = ArrayList<Pair<String, ByteArray>>()
            val got = try { platform.readingAt(path(b.id)!!) { f -> runCatching { Epub(BookZip(f)).chapter(b.chapters, b.pages, n, dir, { platform.fileThere("$dir/$it") }) { name, bytes -> pictures += name to bytes } } }?.getOrThrow() } catch (x: BookError) { throw EngineError(x.message ?: "") }
            for ((name, bytes) in pictures) platform.writeBytes("$dir/$name", bytes)
            got ?: throw EngineError(tr("The file of this book isn't on this device. Choose it again to read it here"))
        }
    }

    /** Its file taken off this device; the book stays, to be fetched again from a device that has it. */
    suspend fun dropFile(id: String) {
        if (!isBookId(id)) return
        here = here - id
        withContext(Dispatchers.Default) { path(id)?.let { platform.delete(it) }; val c = coverOf(id)?.let { platform.readBytes(it) }; folder(id)?.let { platform.deleteTree(it); if (c != null) platform.writeBytes("$it/cover", c) } }
        store.forgetKnown(OWN_BOOKS + "|" + id); store.nearby.settle()
    }
    /** The book gone, from every device. */
    suspend fun delete(id: String) { if (!isBookId(id)) return; ready(); keep(books.filter { it.id != id }); cleared(id) }
    private suspend fun cleared(id: String) {
        here = here - id
        withContext(Dispatchers.Default) { path(id)?.let { platform.delete(it) }; folder(id)?.let { platform.deleteTree(it) } }
        store.forgetKnown(OWN_BOOKS + "|" + id); store.nearby.settle()
    }

    // Sync and backup

    suspend fun entries(): Map<String, String> { ready(); return ownBookEntries(books) }
    /** What the other devices added or deleted. */
    suspend fun take(want: Map<String, String>) {
        if (want.none { it.key.startsWith(SLBOOK) }) return
        ready()
        val was = books; val now = ownBooksWith(was, want)
        if (now == was) return
        keep(now, tell = false)
        for (b in was) if (now.none { it.id == b.id }) cleared(b.id)
    }
    /** For a backup: what is known of them all, and the files of those of up to [BOOK_BACKUP_MOST]. */
    suspend fun backup(files: Boolean): Map<String, String> {
        ready(); if (books.isEmpty()) return emptyMap()
        return withContext(Dispatchers.Default) {
            val out = LinkedHashMap<String, String>(); out[BOOKS_FILE] = plainJson.encodeToString(BooksKept(books.map { it.copy(chapters = emptyList(), pages = emptyList()) }))
            if (files) for (b in books) if (b.size <= BOOK_BACKUP_MOST) fileOf(b.id)?.let { platform.readBytes(it) }?.let { out["$BOOK_BACKUP${b.id}"] = kotlin.io.encoding.Base64.encode(it) }
            out
        }
    }
    /** How much of a backup the files take. */
    fun backupBytes() = books.filter { it.size <= BOOK_BACKUP_MOST && it.id in here }.sumOf { it.size }
    /** What a backup has and isn't here; those with their files are here again. */
    suspend fun restore(b: Map<String, String>, profiles: Set<String>) {
        ready()
        val theirs = b[BOOKS_FILE]?.let { runCatching { plainJson.decodeFromString<BooksKept>(it) }.getOrNull() }?.books?.filter { isBookId(it.id) } ?: return
        val got = HashSet<String>()
        for (x in theirs) { if (x.id in here) continue
            val bytes = b["$BOOK_BACKUP${x.id}"]?.let { runCatching { kotlin.io.encoding.Base64.decode(it) }.getOrNull() } ?: continue
            if (withContext(Dispatchers.Default) { sha256Hex(bytes).lowercase() != x.id }) continue
            withContext(Dispatchers.Default) { platform.writeBytes(path(x.id)!!, bytes) }; got += x.id }
        here = here + got
        keep(books + theirs.filter { x -> books.none { it.id == x.id } }.map { x -> x.copy(by = x.by.filterTo(HashSet()) { it in profiles }, chapters = emptyList(), pages = emptyList()) })
        for (id in got) try { whole(id) } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
    }
}
/** A book's file in a backup, by its id. */
const val BOOK_BACKUP = "own-book-"
