package com.streamlah

/*
 * Which language a song's words are in, worked out from the words themselves (no service says it): by their letters where those are one
 * language's, else by the small words every song in a language has. Nothing where it isn't sure: words written in Latin letters for
 * another language (romaji, pinyin), a few words, two languages alike.
 */

/** The language of [words], by its English name (Settings' own, for [tr]); null where it isn't sure. */
fun tongueOf(words: Lyrics): String? = tongueOf(words.lines.map { it.second }.filterNot(::credit))

/** A line of who wrote and made it, as some lyrics begin ("作词 : …", "Written by: …"). */
private fun credit(line: String): Boolean { val at = line.indexOfFirst { it == ':' || it == '：' }; return at in 1..24 && line.length < 120 }
/** The first line sung: not who wrote it, nor a sign for music alone. */
fun firstSung(words: Lyrics): String? = words.lines.map { it.second.trim() }.let { all -> all.firstOrNull { l -> !credit(l) && l.any { it.isLetter() } } ?: all.firstOrNull { l -> l.any { it.isLetter() } } }

internal fun tongueOf(lines: List<String>): String? {
    val n = HashMap<String, Int>(); var letters = 0
    for (l in lines) for (c in l) { val k = script(c) ?: continue; letters++; n[k] = (n[k] ?: 0) + 1 }
    if (letters < 12) return null
    fun of(k: String) = n[k] ?: 0
    // One sign of these says what several Latin letters do, so fewer of them among a song's English lines are enough.
    val kana = of("kana"); val han = of("han")
    val east = listOf("Korean" to of("hangul"), (if (kana * 8 >= kana + han) "Japanese" else "Chinese") to kana + han).maxBy { it.second }
    if (east.second * 8 >= letters) return east.first
    val other = n.filterKeys { it !in setOf("latin", "kana", "han", "hangul") }.maxByOrNull { it.value }
    if (other != null && other.value * 4 >= letters) return when (other.key) {
        "arabic" -> arabic(lines); "cyrillic" -> cyrillic(lines)
        // Marathi's own letter and small words; Hindi else.
        "devanagari" -> if (share(lines, marathi) >= .05f || lines.any { 'ळ' in it }) "Marathi" else "Hindi"
        else -> other.key
    }
    return latin(lines)
}

private fun script(c: Char): String? = when (c) {
    in 'a'..'z', in 'A'..'Z', in '\u00C0'..'\u024F', in '\u1E00'..'\u1EFF' -> "latin"
    in '\uAC00'..'\uD7A3', in '\u1100'..'\u11FF', in '\u3130'..'\u318F' -> "hangul"
    in '\u3041'..'\u3096', in '\u30A1'..'\u30FA' -> "kana"
    in '\u4E00'..'\u9FFF', in '\u3400'..'\u4DBF' -> "han"
    in '\u0E01'..'\u0E4E' -> "Thai"; in '\u1000'..'\u109F' -> "Burmese"; in '\u0B80'..'\u0BFF' -> "Tamil"; in '\u0C00'..'\u0C7F' -> "Telugu"
    in '\u0C80'..'\u0CFF' -> "Kannada"; in '\u0D00'..'\u0D7F' -> "Malayalam"; in '\u0980'..'\u09FF' -> "Bengali"; in '\u0A80'..'\u0AFF' -> "Gujarati"
    in '\u0A00'..'\u0A7F' -> "Punjabi"; in '\u0900'..'\u097F' -> "devanagari"; in '\u0590'..'\u05FF' -> "Hebrew"; in '\u0370'..'\u03FF' -> "Greek"
    in '\u0600'..'\u06FF' -> "arabic"; in '\u0400'..'\u04FF' -> "cyrillic"
    else -> null
}

/** What [line] is written in, but for Latin letters beside it: "" where it has those alone, "east" for Chinese or Japanese; null where it has no letters. */
internal fun scriptOf(line: String): String? {
    val n = HashMap<String, Int>(); for (c in line) script(c)?.let { k -> (if (k == "kana" || k == "han") "east" else k).let { n[it] = (n[it] ?: 0) + 1 } }
    return if (n.isEmpty()) null else n.filterKeys { it != "latin" }.maxByOrNull { it.value }?.key ?: ""
}
/** Google's code for lines all written in [script] ([scriptOf]). */
internal fun codeOf(script: String, lines: List<String>): String = when (script) {
    "east" -> { var kana = 0; var all = 0; for (l in lines) for (c in l) when (script(c)) { "kana" -> { kana++; all++ }; "han" -> all++; else -> {} }; if (kana * 8 >= all) "ja" else "zh-CN" }
    "hangul" -> "ko"; "devanagari" -> if (share(lines, marathi) >= .05f || lines.any { 'ळ' in it }) "mr" else "hi"
    "arabic" -> when (arabic(lines)) { "Urdu" -> "ur"; "Persian" -> "fa"; else -> "ar" }
    "cyrillic" -> if (cyrillic(lines) == "Ukrainian") "uk" else if (lines.any { l -> l.any { it in "јљњџђћЈЉЊЏЂЋ" } }) "sr" else "ru"
    "Thai" -> "th"; "Burmese" -> "my"; "Tamil" -> "ta"; "Telugu" -> "te"; "Kannada" -> "kn"; "Malayalam" -> "ml"; "Bengali" -> "bn"; "Gujarati" -> "gu"; "Punjabi" -> "pa"; "Hebrew" -> "iw"; "Greek" -> "el"
    else -> ""
}
/** The code of a language written in Latin letters, by the name [tongueOf] gives it. */
internal fun latinCode(name: String): String? = when (name) { "English" -> "en"; "Spanish" -> "es"; "Portuguese" -> "pt"; "French" -> "fr"; "German" -> "de"; "Italian" -> "it"; "Malay" -> "ms"; "Indonesian" -> "id"; "Filipino" -> "tl"
    "Turkish" -> "tr"; "Dutch" -> "nl"; "Polish" -> "pl"; "Vietnamese" -> "vi"; else -> null }
/** A line of a few words with none of the small ones [name]'s songs are full of: in another language, maybe. */
internal fun strange(line: String, name: String): Boolean { val w = wordsOf(listOf(line)); val its = small[if (name == "Indonesian") "Malay" else name] ?: return false; return w.size >= 3 && w.none { it in its } }

private fun arabic(lines: List<String>): String { val s = lines.joinToString(" "); return when { s.any { it in "ٹڈڑےںھہ" } -> "Urdu"; s.any { it in "پچژگی" } && s.any { it in "پچژگ" } -> "Persian"; else -> "Arabic" } }
/** Russian or Ukrainian by the letters only each has; nothing for the others written so. */
private fun cyrillic(lines: List<String>): String? { val s = lines.joinToString(" ").lowercase()
    return when { s.any { it in "ўјљњџђћѓќ" } -> null; s.any { it in "іїєґ" } -> "Ukrainian"; s.any { it in "ыэё" } -> "Russian"; else -> null } }

private fun wordsOf(lines: List<String>) = lines.flatMap { l -> l.lowercase().replace('’', '\'').split(' ', ',', '.', '!', '?', '(', ')', '"', '-', ';', ':', '…', '¿', '¡', '“', '”', '/', '।') }.filter { w -> w.any { it.isLetter() } }
private fun share(lines: List<String>, of: Set<String>): Float { val w = wordsOf(lines); return if (w.isEmpty()) 0f else w.count { it in of }.toFloat() / w.size }
private fun set(words: String) = words.split(' ').toSet()

private val marathi = set("आहे आणि मी तू माझ्या तुझ्या माझी तुझी माझा तुझा नाही आला गेला मला तुला")
/** The small words of each, as songs have them. A word two share counts for both; what tells them apart is the rest. */
private val small = linkedMapOf(
    "English" to set("the and you i to a my me it in of your that is on i'm we don't all be for this know so but just like when can it's what are with no oh if love now never was do you're i'll got out up have her she he they from there time let one i've can't"),
    "Spanish" to set("que de no la el y en te me tu yo mi un es lo se por con una los para si como más quiero las pero amor sin ti cuando mí eres al sé hay porque nada soy todo está del ya esta tú vida corazón"),
    "Portuguese" to set("que não eu de o a e você é me um do da em pra no na te meu se com mais por minha uma seu os vai tudo tá quando amor mas só como foi ela ele sem bem sou está nem até já são"),
    "French" to set("je de la le et les tu pas à un des que est en mon dans qui on ne ma moi me pour c'est une j'ai sur plus toi il te du mais elle comme se nous tout ce sans au mes si suis rien quand ça"),
    "German" to set("ich du und die der nicht das ist in es ein zu mir wir mich so auf den dich mit was wie ja doch dir bin sie hab nur kein wenn noch für mein von bist alles will eine auch dann nie mehr uns"),
    "Italian" to set("che non di e la un il mi è per ti sono una se in io più ma lo come tu con le si mio ho del cosa te perché sei amore quando così mia ci della solo tutto senza questo ancora poi al da"),
    "Malay" to set("aku kau yang dan di ku ini tak kita cinta hati dalam dengan untuk itu ada tuk mu akan jangan bila dia pergi hanya lagi sayang bukan semua selalu telah pernah walau saat tiada tidak kamu pada hidup"),
    "Filipino" to set("ang ng sa na ko mo ako ikaw ka at ay di ba kung hindi pa lang para mga nang sayo sa'yo kang akin iyong nga aking puso naman wala ito pag 'di may siya tayo lamang bakit"),
    "Turkish" to set("bir ben bu sen ne de da ve beni seni var yok gibi o benim çok bana sana kadar için her aşk ama senin değil artık mi içinde olsun kalbim böyle hiç yine gel"),
    "Dutch" to set("ik je de het en een dat niet van in is me jij maar mijn op wat te met zijn voor die er ben heb als we nog zo aan wil naar geen jou weet kan om dan"),
    "Polish" to set("nie się i w na to że z jest mi jak ja ty co mnie do tak cię już za gdy mam tylko o ze po ale a być by czy kiedy dla sie życie bez tego jestem"),
    "Vietnamese" to set("anh em là không có và một trong người yêu ta cho đã khi những với này lòng nhau như mình thì tình còn mà đi về bao đến được sẽ đời"),
)
private val onlyIndonesian = set("kamu bisa karena nggak gak enggak tidak cuma kalau saja aja sih dong banget kamulah bagaimana gimana mau ingin kenapa tanpa telah bahwa")
private val onlyMalay = set("kerana awak sahaja boleh takkan tetapi engkau mahu kau'kan macam je nak tiada hendak cuba kasihku dikau jua seorang mengapa berbeza")

private fun latin(lines: List<String>): String? {
    val words = wordsOf(lines); if (words.size < 8) return null
    val said = small.mapValues { (_, s) -> words.count { it in s }.toFloat() / words.size }.entries.sortedByDescending { it.value }
    val (best, next) = said
    if (best.value < .17f || best.value < next.value * 1.25f) return null
    if (best.key != "Malay") return best.key
    // Two that share most of their small words: told apart by those only one has, and where there are none nothing is said.
    val id = words.count { it in onlyIndonesian }; val ms = words.count { it in onlyMalay }
    return if (id > ms * 1.5f) "Indonesian" else if (ms > id * 1.5f) "Malay" else null
}
