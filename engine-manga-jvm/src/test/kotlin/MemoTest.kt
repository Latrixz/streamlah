import com.streamlah.manga.withMemo
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.IOException
import kotlin.test.*

/** A title kept without what its extension keeps with it (its memo) finds that again (GitHub issue 51: Kayn Scans). */
class MemoTest {
    private val memo = buildJsonObject { put("slug", "love-zero") }
    private var searched = 0
    private fun ask(given: JsonObject?, found: JsonObject? = memo, fails: (JsonObject?) -> Unit) = runBlocking {
        withMemo(given, { searched++; found }) { m -> fails(m); m }
    }
    private val needs = { m: JsonObject? -> if (m?.get("slug") == null) throw NullPointerException() }

    @Test fun given() { assertEquals(memo, ask(memo, fails = needs)); assertEquals(0, searched) }
    @Test fun foundAgain() { assertEquals(memo, ask(null, fails = needs)); assertEquals(1, searched) }
    /** An extension that keeps nothing is never searched. */
    @Test fun none() { assertNull(ask(null) {}); assertEquals(0, searched) }
    /** What went wrong is told as it was where there is nothing to find, and a site that didn't answer isn't asked more. */
    @Test fun told() {
        assertFailsWith<NullPointerException> { ask(null, JsonObject(emptyMap()), needs) }
        assertFailsWith<NullPointerException> { runBlocking { withMemo(null, { error("search") }) { needs(it) } } }
        searched = 0
        assertFailsWith<IOException> { ask(null) { throw IOException("reset") } }
        assertFailsWith<HttpException> { ask(null) { throw HttpException(403) } }
        assertFailsWith<NullPointerException> { ask(memo) { throw NullPointerException() } }
        assertEquals(0, searched)
    }
}
