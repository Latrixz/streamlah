package com.streamlah

/** One of the system's voices: [quality] 0 as it comes, 1 enhanced, 2 premium; [female] null where the system doesn't say. */
data class VoiceChoice(val id: String, val name: String, val language: String, val female: Boolean?, val quality: Int)

/**
 * The system's own voices, reading text aloud: a novel's chapter, a sentence at a time. [say] returns once the sentence
 * is said, and stops it where it is cancelled. Where the system tells it, [onWord] is the word being said (its start and
 * end in the text) as it goes. [voice] is one of [voices] by its id; null is the best there is for the language.
 */
interface Voice {
    suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (start: Int, end: Int) -> Unit)
    fun stop()
    suspend fun voices(): List<VoiceChoice> = emptyList()
    /** Opens where the system adds voices (a Mac's Spoken Content, Windows' Speech, Android's text-to-speech); false where it can't. */
    fun more(): Boolean = false
    /** Microsoft's online voices can be had here, and whether they are in use (the person's choice: what is read is sent). */
    val canGoOnline: Boolean get() = false
    var online: Boolean
        get() = false
        set(_) {}
    /** The sentence after the one being said, asked for ahead where that takes time (an online voice). */
    suspend fun prepare(text: String, language: String?, rate: Float, voice: String?) {}
    /** [text] said by [voice] at its own pace, to keep ([Downloads.addSpoken]): an MP3's bytes (an online voice, Windows'), or AAC's ([isAdts]). */
    suspend fun record(text: String, voice: String): ByteArray = throw UnsupportedOperationException()
    /** How many pieces of a chapter the device's own voices say at once into files; 0 where they can't be kept ([record] is then for online ones alone). */
    val recordsAtOnce: Int get() = 0
    /** The most of a chapter in one of those pieces, in bytes: smaller (some half a minute) where the system says one thing at a time, as reading aloud waits for it. */
    val ownPiece: Int get() = 1000
    /** The system's usual voice for [language], where all it has are plain ones: some are jokes (Albert), and the first by name would be one. */
    suspend fun usual(language: String): String? = null
    /** How much sound a second of the device's own voices is, kept, in bytes. */
    val ownRate: Long get() = 4500L
    /** The system lets the app go on saying into files out of sight (not an iPhone's). */
    val recordsAsleep: Boolean get() = true
}

/**
 * The voices for [language] ("en"), the best first: premium, then the system's own region ("en-GB" here), then the
 * language's most widely heard (English as in the US, then Britain; French as in France), then by name. Singapore has no
 * voices of its own: its English is then read as American English, not by whichever accent comes first by name.
 */
fun voicesFor(all: List<VoiceChoice>, language: String?, region: String?): List<VoiceChoice> {
    val lang = language?.substringBefore('-')?.lowercase() ?: return emptyList()
    val here = region?.replace('_', '-')?.lowercase()
    val usual = listOf("$lang-us", "$lang-gb", "$lang-$lang", "$lang-cn", "$lang-br", "$lang-mx", "$lang-au")
    fun rank(v: VoiceChoice): Int { val l = v.language.replace('_', '-').lowercase(); return if (l == here) 0 else usual.indexOf(l).let { if (it < 0) 99 else 1 + it } }
    return all.filter { it.language.replace('_', '-').lowercase().substringBefore('-') == lang }
        .sortedWith(compareByDescending<VoiceChoice> { it.quality }.thenBy(::rank).thenBy { it.name })
}

/** The one to read [language] in: the person's choice where it is still there, else the best (null: the system's own). */
fun voiceFor(all: List<VoiceChoice>, chosen: String?, language: String?, region: String?): String? {
    val mine = voicesFor(all, language, region)
    chosen?.let { c -> if (mine.any { it.id == c }) return c }
    return mine.firstOrNull()?.takeIf { it.quality > 0 }?.id
}

/** Languages as an ebook may write them, in three letters, in the two that voices are known by. */
private val threeLetters = mapOf("eng" to "en", "chi" to "zh", "zho" to "zh", "cmn" to "zh", "jpn" to "ja", "kor" to "ko", "spa" to "es", "por" to "pt", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de",
    "ita" to "it", "rus" to "ru", "tur" to "tr", "ara" to "ar", "hin" to "hi", "tam" to "ta", "ben" to "bn", "tha" to "th", "vie" to "vi", "ind" to "id", "may" to "ms", "msa" to "ms", "bur" to "my", "mya" to "my", "tgl" to "fil", "tl" to "fil",
    "dut" to "nl", "nld" to "nl", "pol" to "pl", "ukr" to "uk", "heb" to "he", "gre" to "el", "ell" to "el")

/** [said] ("en-US", "eng") as voices know a language ("en"); null where it is none, or several ("all", "und"). */
internal fun oneLanguage(said: String?): String? {
    val l = said?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return null
    return threeLetters[l] ?: l.takeIf { it == "fil" || it.length == 2 && it.all { c -> c in 'a'..'z' } }
}

/**
 * The language a chapter is read aloud in, so that its voices can always be chosen: its source's ([source]), else what the book says
 * of itself ([book]), else the [device]'s or the app's ([app]), where [texts] are written as that is, else one that is written so. An
 * own book has no source, and an EPUB may say nothing or "und".
 */
fun languageRead(source: String?, book: String?, device: String?, app: String, texts: List<String>): String {
    if (oneLanguage(source) != null) return source!!
    val likely = listOf(book, device, app, "en").mapNotNull(::oneLanguage)
    return (likely + listOf("zh", "ja", "ko", "ru", "ar", "hi", "ta", "bn", "th", "my", "he", "el")).firstOrNull { fromAsWritten(it, texts) != null } ?: likely.first()
}

/** Where the word [said] is in [text], at or after [from]: a voice's own count of places may start over (a Mac's, at each line it draws). */
fun wordAt(text: String, said: String, from: Int): Int = said.trim().takeIf { it.isNotEmpty() }?.let { text.indexOf(it, from) } ?: -1

/** A paragraph's sentences, as ranges of it: each ends after its stop (and any quote or bracket that closes it). */
fun sentences(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    val end = Regex("""[.!?…。！？]+["'”’)\]」』]*(\s+|$)|[。！？]""")
    var from = 0
    for (m in end.findAll(text)) {
        val to = m.range.last + 1
        if (to <= from) continue
        // A few letters ("Mr.", "Dr.", "1.") don't end a sentence: they stay with the next.
        val said = text.substring(from, to)
        if (said.trim().length < 4 && said.none { it.code >= 0x2E80 } && to < text.length) continue
        // "Chapter 2. The road": a stop just after a number is a number's.
        if (to < text.length && m.value.startsWith(".") && m.range.first > 0 && text[m.range.first - 1].isDigit()) continue
        // “Run!” he said: what goes on in small letters is the same sentence.
        if (to < text.length && text[to].isLowerCase()) continue
        out += from until to
        from = to
    }
    if (from < text.length) out += from until text.length
    // Spaces alone are not sentences.
    return out.filter { r -> text.substring(r.first, r.last + 1).isNotBlank() }
}
