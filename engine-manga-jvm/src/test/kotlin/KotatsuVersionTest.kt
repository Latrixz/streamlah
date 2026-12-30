import com.streamlah.manga.Kotatsu
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

/** A plugin's build, by its DEX's date; where that says none (Sheby's builds: 1970), by the server's: or no update of it was ever seen. */
class KotatsuVersionTest {
    private fun jar(at: Long) = File.createTempFile("plugin", ".jar").apply {
        deleteOnExit()
        ZipOutputStream(outputStream()).use { z -> z.putNextEntry(ZipEntry("classes.dex").apply { time = at }); z.write(1) }
    }

    @Test fun byTheServerWhereItsDexSaysNone() {
        val undated = jar(0)
        assertEquals(1, Kotatsu.versionOf(undated)); assertEquals(1, Kotatsu.versionOf(undated, null)); assertEquals(1, Kotatsu.versionOf(undated, ""))
        assertEquals(1440, Kotatsu.versionOf(undated, "Thu, 02 Jan 2020 00:00:00 GMT"))
        val dated = jar(1_700_000_000_000)
        assertEquals(Kotatsu.versionOf(dated), Kotatsu.versionOf(dated, "Sat, 26 Dec 2026 21:18:29 GMT"))
    }

    @Test fun namedByItsMaker() {
        assertEquals("Gekkoushi", Kotatsu.nameOf("https://github.com/Shebyyy/kotatsu-multi-parsers/releases/latest/download/Gekkoushi.jar"))
        assertEquals("UMA", Kotatsu.nameOf("https://github.com/InvalidDavid/UMA/releases/latest/download/uma.jar"))
    }
}
