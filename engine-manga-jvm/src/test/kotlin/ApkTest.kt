import com.streamlah.manga.jvm.Apk
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * An Android extension's DEX opened through the engine's own classes, as they are in engine-desktop/lib. They are reached
 * by name (Apk), so no compiler says when one changes: in 1.5.1 Dex2Jar.convert had a third choice, and no Aniyomi
 * extension opened on a computer or iPhone (Rebecca, on Windows). Offline: tools/release.sh runs it before building.
 */
class ApkTest {
    @Test fun opensDex() {
        val dex = File("../engine-desktop/engine/test-fixtures/SkyStreamTest.cs3")
        val opened = Apk.plugin(dex, javaClass.classLoader)
        val name = "dev.akash.cs3test.TestPlugin"
        assertNotNull(opened.loader.getResource(name.replace('.', '/') + ".class"), "its classes are there")
        assertEquals("kotatsu", opened.packageName)
    }
}
