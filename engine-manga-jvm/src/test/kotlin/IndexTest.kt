package com.streamlah.manga

import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

/** Lists as an index.pb: Mihon's, and Aniyomi's, whose extensions' sources are at another number, with a word for torrents where Mihon's are. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
class IndexTest {
    @Serializable internal class Ext(@ProtoNumber(1) val name: String, @ProtoNumber(2) val pkg: String, @ProtoNumber(5) val code: Long, @ProtoNumber(8) val torrent: Boolean? = null, @ProtoNumber(9) val sources: List<Index.Source>)
    @Serializable internal class Exts(@ProtoNumber(1) val all: List<Ext>)
    @Serializable internal class Whole(@ProtoNumber(1) val name: String, @ProtoNumber(101) val list: Exts? = null, @ProtoNumber(102) val at: String? = null)

    private fun anime(name: String, torrent: Boolean? = null) =
        Ext(name, "eu.kanade.tachiyomi.animeextension.en.${name.lowercase()}", 12, torrent, listOf(Index.Source(7, name, "en", "https://$name.example")))
    private val none: (String) -> ByteArray = { error("nothing is asked for") }

    @Test fun aniyomis() {
        // With a torrent extension, without one, and with its extensions at an address of their own.
        val torrent = Exts(listOf(anime("Gg"), anime("Nyaa", true))); val plain = Exts(listOf(anime("Gg")))
        for ((bytes, more) in listOf(
            ProtoBuf.encodeToByteArray(Whole("Yuzono", torrent)) to none,
            ProtoBuf.encodeToByteArray(Whole("Yuzono", plain)) to none,
            ProtoBuf.encodeToByteArray(Whole("Yuzono", at = "https://x/list.pb")) to { u: String -> assertEquals("https://x/list.pb", u); ProtoBuf.encodeToByteArray(torrent) },
        )) {
            val s = Index.store(bytes, more)
            assertEquals("Yuzono", s.name)
            val e = s.extensionList!!.extensions.first()
            assertEquals("Gg", e.name); assertEquals(12, e.versionCode); assertEquals(listOf("en"), e.sources.map { it.language }); assertEquals("https://Gg.example", e.sources[0].homeUrl)
        }
    }

    @Test fun mihons() {
        val e = Index.Extension("Dex", "eu.kanade.tachiyomi.extension.all.dex", versionCode = 3, sources = listOf(Index.Source(1, "Dex", "en", "https://dex.example")))
        val s = Index.store(ProtoBuf.encodeToByteArray(Index.Store("Kei", extensionList = Index.Extensions(listOf(e)))), none)
        assertEquals("https://dex.example", s.extensionList!!.extensions.single().sources.single().homeUrl)
        assertFails { Index.store("404: Not Found".encodeToByteArray(), none) }
    }
}
