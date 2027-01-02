package com.streamlah

import kotlin.test.*

/** Music's folders as a tree: one turned off is off with all in it, one in it can be on again, and a recorder's calls are off until turned on. */
class SongFoldersTest {
    private val s0 = "/storage/emulated/0"
    private fun song(place: String, title: String = place.substringAfterLast('/')) = OwnSong(title + place.hashCode(), place, place.substringBeforeLast('/'), 4_000_000L + place.hashCode() % 1000, 1, title, "A $title", null, 180_000)
    private fun tree(vararg places: String) = places.map(::song).let { f -> folderTree(f.map { it.dir }.distinct().map { VideoFolder(it, it.substringAfterLast('/')) }, f) }

    @Test fun rules() {
        var (out, on) = FolderRules.turned(emptySet(), emptySet(), "$s0/BCR2", false); var r = FolderRules(out, on)
        assertFalse(r.looksIn("$s0/BCR2")); assertFalse(r.looksIn("$s0/BCR2/later")); assertTrue(r.looksIn("$s0/BCR20")); assertTrue(r.putOut("$s0/BCR2/a/b"))
        FolderRules.turned(out, on, "$s0/BCR2/a", true).let { out = it.first; on = it.second }; r = FolderRules(out, on)
        assertTrue(r.looksIn("$s0/BCR2/a/deep")); assertFalse(r.looksIn("$s0/BCR2/b"))
        // The main one again: what was said of those in it goes.
        FolderRules.turned(out, on, "$s0/BCR2", true).let { assertEquals(emptySet<String>() to emptySet(), it) }
    }
    @Test fun calls() {
        var r = FolderRules(emptySet(), emptySet()); assertFalse(r.looksIn("$s0/BCR/2026")); assertFalse(r.putOut("$s0/BCR")); assertTrue(r.looksIn("$s0/Music"))
        val (o, i) = FolderRules.turned(emptySet(), emptySet(), "$s0/BCR", true); r = FolderRules(o, i); assertTrue(r.looksIn("$s0/BCR/2026")); assertTrue(r.wanted("$s0/BCR/2026"))
        assertEquals(emptySet<String>() to emptySet(), FolderRules.turned(o, i, "$s0/BCR", false))
        val f = listOf(song("$s0/BCR/x/call.mp3"), song("$s0/Music/a.mp3"))
        assertEquals(listOf("a.mp3"), SongSort.sorted(f, emptyList(), emptySet(), emptySet(), emptySet(), emptySet()).added.map { it.title })
        assertEquals(2, SongSort.sorted(f, emptyList(), emptySet(), emptySet(), emptySet(), o, i).added.size)
    }
    /** The storage isn't a folder round all the others: turned off, the files right in it go alone. */
    @Test fun storage() { val (o, i) = FolderRules.turned(emptySet(), emptySet(), s0, false); val r = FolderRules(o, i); assertFalse(r.looksIn(s0)); assertTrue(r.looksIn("$s0/Music")) }
    /** From before: a folder off alone, those in it on. */
    @Test fun before() { val (o, i) = FolderRules.from(setOf("/m/a"), listOf("/m/a", "/m/a/b", "/m/a/b/c", "/m/d")); val r = FolderRules(o, i)
        assertFalse(r.looksIn("/m/a")); assertTrue(r.looksIn("/m/a/b/c")); assertEquals(setOf("/m/a/b"), i) }
    @Test fun trees() {
        val t = tree("$s0/Music/Jay/1.mp3", "$s0/Music/Jay/Live/2.mp3", "$s0/Music/3.mp3", "$s0/BCR/a/4.mp3", "$s0/BCR/b/5.mp3", "$s0/6.mp3", "/storage/1A2B-3C4D/Songs/7.mp3")
        assertEquals(listOf("BCR", "Music", "Not in a folder", "SD card").sorted(), t.map { it.label }.sorted())
        val m = t.single { it.label == "Music" }; assertEquals(3, m.songs); assertEquals(2, m.many); assertEquals(1, t.single { it.label == "Not in a folder" }.songs)
        assertEquals(t.size, t.lines(emptySet()).size); assertEquals(listOf("Jay", "Live"), t.lines(setOf(m.key, "${m.key}/Jay")).filter { it.deep > 0 }.map { it.node.label })
        assertEquals("Music › Jay", t.finding("liv").single().at)
        assertEquals(1, m.unlike(FolderRules(setOf("${m.key}/Jay"), emptySet())))
    }
    /** Elsewhere the folder added is the top, and its own folders are seen; a Windows path too. */
    @Test fun added() {
        val f = listOf("D:\\Songs\\x\\1.mp3", "D:\\Songs\\2.mp3").map { song(it).copy(dir = "D:\\Songs") }
        val t = folderTree(listOf(VideoFolder("D:\\Songs", "Songs", own = true)), f); assertEquals("Songs", t.single().label); assertEquals(2, t[0].songs); assertEquals("x", t[0].inside.single().label)
    }
    @Test fun tenThousand() {
        val f = (0 until 10_000).map { song("$s0/Music/Artist ${it % 900}/Album ${it % 1800}/$it.mp3") }; val dirs = f.map { it.dir }.distinct().map { VideoFolder(it, it) }
        folderTree(dirs, f); val from = System.nanoTime(); val t = folderTree(dirs, f); val r = FolderRules(setOf("$s0/Music/Artist 3"), emptySet()); val u = t.sumOf { it.unlike(r) }; val ms = (System.nanoTime() - from) / 1_000_000
        println("the tree of 10,000 songs: $ms ms"); assertEquals(10_000, t.sumOf { it.songs }); assertEquals(1, u); assertTrue(ms < 400, "$ms ms")
    }

    @Test fun tongues() {
        for ((lang, words) in mapOf(
            "English" to "The streetlights hum a tune we knew\nand every window keeps the blue\nI don't know what you mean to me", "Korean" to "너를 기다리는 밤\nBaby I love you so\n다시 만날 수 있을까", "Japanese" to "君を待つ夜は長い\n雨の音だけが聞こえる", "Chinese" to "作词 : 某某\n夜色温柔我在等你\n风吹过旧的街道灯火",
            "Spanish" to "No sé por qué te fuiste de mi vida\ny todo lo que queda es tu voz en la noche", "Portuguese" to "Eu não sei por que você foi embora\ne tudo que ficou é a sua voz em mim", "French" to "Je ne sais pas pourquoi tu es parti\net tout ce qui reste est ta voix dans la nuit",
            "German" to "Ich weiß nicht warum du gegangen bist\nund alles was bleibt ist deine Stimme in der Nacht", "Italian" to "Non so perché sei andato via da me\ne tutto quello che resta è la tua voce", "Indonesian" to "Aku tidak bisa hidup tanpa kamu\nkarena hanya kamu yang ada di hati", "Malay" to "Awak pergi kerana aku\nhanya engkau yang ada di hati ini sahaja",
            "Filipino" to "Hindi ko alam kung bakit ka umalis\nang puso ko ay sa iyo lang", "Turkish" to "Bilmiyorum neden gittin sen\nbenim için bir tek sen var bu gece", "Vietnamese" to "Anh không biết vì sao em ra đi\nvà tình yêu trong lòng anh vẫn còn", "Thai" to "ฉันไม่รู้ว่าทำไมเธอจึงจากไป", "Hindi" to "मुझे नहीं पता तुम क्यों चले गए", "Tamil" to "நீ ஏன் போனாய் என்று தெரியவில்லை",
            "Russian" to "Я не знаю почему ты ушёл\nи только голос твой остался", "Ukrainian" to "Я не знаю чому ти пішов\nі тільки голос твій лишився", "Arabic" to "لا أعرف لماذا رحلت عني", "Burmese" to "မင်းဘာလို့ထွက်သွားလဲမသိဘူး",
        )) assertEquals(lang, tongueOf(parseLyrics(words)!!), words)
        // Another language in Latin letters, and a few words: nothing is said.
        for (w in listOf("Kimi wo matsu yoru wa nagai\name no oto dake ga kikoeru\nboku wa mada koko ni iru", "Neoreul gidarineun bam\ndasi mannal su isseulkka\nnaege dorawa jwo", "La la la", "Aku cinta padamu\nhati ini untukmu sayang selalu ada")) assertNull(tongueOf(parseLyrics(w)!!), w)
        assertEquals("夜色温柔我在等你", firstSung(parseLyrics("作词 : 某某\n作曲：某某\n♪\n夜色温柔我在等你")!!))
    }
    /** Every language that can be said has its word in each of the app's. */
    @Test fun tongueWords() { val known = java.io.File("src/commonMain/composeResources/files/lang/ms.json").readText()
        for (l in listOf("English", "Chinese", "Japanese", "Korean", "Thai", "Burmese", "Tamil", "Telugu", "Kannada", "Malayalam", "Bengali", "Gujarati", "Punjabi", "Hindi", "Marathi", "Hebrew", "Greek", "Arabic", "Persian", "Urdu", "Russian", "Ukrainian", "Spanish", "Portuguese", "French", "German", "Italian", "Malay", "Indonesian", "Filipino", "Turkish", "Dutch", "Polish", "Vietnamese")) assertTrue("\"$l\":" in known, l) }
}
