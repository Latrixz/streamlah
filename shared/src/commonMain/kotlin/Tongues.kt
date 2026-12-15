package com.streamlah

/*
 * Every language Google Translate translates into, for Subtitle 2 (and any translation that asks): the app's own languages by
 * their codes as [translateLanguages] has them ("zh", "zh-Hant", "fil"), the rest by Google's. A few at hand, the rest found by
 * typing ([tonguesFound]).
 */

/** A language to translate into: its [code], its name in English (said in the app's language, [spokenData]) and its [own] name. */
class Tongue(val code: String, val english: String, val own: String) {
    val label get() = tr(english)
}

val googleLanguages: List<Tongue> = listOf(
    Tongue("af", "Afrikaans", "Afrikaans"),
    Tongue("sq", "Albanian", "Shqip"),
    Tongue("am", "Amharic", "አማርኛ"),
    Tongue("ar", "Arabic", "العربية"),
    Tongue("hy", "Armenian", "Հայերեն"),
    Tongue("as", "Assamese", "অসমীয়া"),
    Tongue("ay", "Aymara", "Aymara"),
    Tongue("az", "Azerbaijani", "Azərbaycan"),
    Tongue("bm", "Bambara", "Bamanakan"),
    Tongue("eu", "Basque", "Euskara"),
    Tongue("be", "Belarusian", "Беларуская"),
    Tongue("bn", "Bengali", "বাংলা"),
    Tongue("bho", "Bhojpuri", "भोजपुरी"),
    Tongue("bs", "Bosnian", "Bosanski"),
    Tongue("bg", "Bulgarian", "Български"),
    Tongue("ca", "Catalan", "Català"),
    Tongue("ceb", "Cebuano", "Cebuano"),
    Tongue("ny", "Chichewa", "Nyanja"),
    Tongue("zh", "Chinese (Simplified)", "简体中文"),
    Tongue("zh-Hant", "Chinese (Traditional)", "繁體中文"),
    Tongue("co", "Corsican", "Corsican"),
    Tongue("hr", "Croatian", "Hrvatski"),
    Tongue("cs", "Czech", "Čeština"),
    Tongue("da", "Danish", "Dansk"),
    Tongue("dv", "Dhivehi", "Divehi"),
    Tongue("doi", "Dogri", "डोगरी"),
    Tongue("nl", "Dutch", "Nederlands"),
    Tongue("en", "English", "English"),
    Tongue("eo", "Esperanto", "Esperanto"),
    Tongue("et", "Estonian", "Eesti"),
    Tongue("ee", "Ewe", "Eʋegbe"),
    Tongue("fil", "Filipino", "Filipino"),
    Tongue("fi", "Finnish", "Suomi"),
    Tongue("fr", "French", "Français"),
    Tongue("fy", "Frisian", "Frysk"),
    Tongue("gl", "Galician", "Galego"),
    Tongue("ka", "Georgian", "Ქართული"),
    Tongue("de", "German", "Deutsch"),
    Tongue("el", "Greek", "Ελληνικά"),
    Tongue("gn", "Guarani", "Guarani"),
    Tongue("gu", "Gujarati", "ગુજરાતી"),
    Tongue("ht", "Haitian Creole", "Créole haïtien"),
    Tongue("ha", "Hausa", "Hausa"),
    Tongue("haw", "Hawaiian", "ʻŌlelo Hawaiʻi"),
    Tongue("he", "Hebrew", "עברית"),
    Tongue("hi", "Hindi", "हिन्दी"),
    Tongue("hmn", "Hmong", "Hmong"),
    Tongue("hu", "Hungarian", "Magyar"),
    Tongue("is", "Icelandic", "Íslenska"),
    Tongue("ig", "Igbo", "Igbo"),
    Tongue("ilo", "Ilocano", "Iloko"),
    Tongue("id", "Indonesian", "Bahasa Indonesia"),
    Tongue("ga", "Irish", "Gaeilge"),
    Tongue("it", "Italian", "Italiano"),
    Tongue("ja", "Japanese", "日本語"),
    Tongue("jv", "Javanese", "Jawa"),
    Tongue("kn", "Kannada", "ಕನ್ನಡ"),
    Tongue("kk", "Kazakh", "Қазақ тілі"),
    Tongue("km", "Khmer", "ខ្មែរ"),
    Tongue("rw", "Kinyarwanda", "Kinyarwanda"),
    Tongue("ko", "Korean", "한국어"),
    Tongue("ku", "Kurdish", "Kurdî"),
    Tongue("ckb", "Central Kurdish", "کوردیی ناوەندی"),
    Tongue("ky", "Kyrgyz", "Кыргызча"),
    Tongue("lo", "Lao", "ລາວ"),
    Tongue("la", "Latin", "Latin"),
    Tongue("lv", "Latvian", "Latviešu"),
    Tongue("ln", "Lingala", "Lingála"),
    Tongue("lt", "Lithuanian", "Lietuvių"),
    Tongue("lg", "Luganda", "Luganda"),
    Tongue("lb", "Luxembourgish", "Lëtzebuergesch"),
    Tongue("mk", "Macedonian", "Македонски"),
    Tongue("mai", "Maithili", "मैथिली"),
    Tongue("mg", "Malagasy", "Malagasy"),
    Tongue("ms", "Malay", "Bahasa Melayu"),
    Tongue("ml", "Malayalam", "മലയാളം"),
    Tongue("mt", "Maltese", "Malti"),
    Tongue("mi", "Māori", "Māori"),
    Tongue("mr", "Marathi", "मराठी"),
    Tongue("mni-Mtei", "Manipuri", "মৈতৈলোন্"),
    Tongue("lus", "Mizo", "Mizo"),
    Tongue("mn", "Mongolian", "Монгол"),
    Tongue("my", "Burmese", "မြန်မာ"),
    Tongue("ne", "Nepali", "नेपाली"),
    Tongue("no", "Norwegian", "Norsk"),
    Tongue("or", "Odia", "ଓଡ଼ିଆ"),
    Tongue("om", "Oromo", "Oromoo"),
    Tongue("ps", "Pashto", "پښتو"),
    Tongue("fa", "Persian", "فارسی"),
    Tongue("pl", "Polish", "Polski"),
    Tongue("pt", "Portuguese", "Português (Brasil)"),
    Tongue("pa", "Punjabi", "ਪੰਜਾਬੀ"),
    Tongue("qu", "Quechua", "Runasimi"),
    Tongue("ro", "Romanian", "Română"),
    Tongue("ru", "Russian", "Русский"),
    Tongue("sm", "Samoan", "Samoan"),
    Tongue("sa", "Sanskrit", "संस्कृत भाषा"),
    Tongue("gd", "Scottish Gaelic", "Gàidhlig"),
    Tongue("nso", "Northern Sotho", "Northern Sotho"),
    Tongue("sr", "Serbian", "Српски"),
    Tongue("st", "Southern Sotho", "Southern Sotho"),
    Tongue("sn", "Shona", "ChiShona"),
    Tongue("sd", "Sindhi", "سنڌي"),
    Tongue("si", "Sinhala", "සිංහල"),
    Tongue("sk", "Slovak", "Slovenčina"),
    Tongue("sl", "Slovenian", "Slovenščina"),
    Tongue("so", "Somali", "Soomaali"),
    Tongue("es", "Spanish", "Español"),
    Tongue("su", "Sundanese", "Basa Sunda"),
    Tongue("sw", "Swahili", "Kiswahili"),
    Tongue("sv", "Swedish", "Svenska"),
    Tongue("tg", "Tajik", "Тоҷикӣ"),
    Tongue("ta", "Tamil", "தமிழ்"),
    Tongue("tt", "Tatar", "Татар"),
    Tongue("te", "Telugu", "తెలుగు"),
    Tongue("th", "Thai", "ไทย"),
    Tongue("ti", "Tigrinya", "ትግርኛ"),
    Tongue("ts", "Tsonga", "Tsonga"),
    Tongue("tr", "Turkish", "Türkçe"),
    Tongue("tk", "Turkmen", "Türkmen dili"),
    Tongue("ak", "Akan", "Akan"),
    Tongue("uk", "Ukrainian", "Українська"),
    Tongue("ur", "Urdu", "اردو"),
    Tongue("ug", "Uyghur", "ئۇيغۇرچە"),
    Tongue("uz", "Uzbek", "O‘zbek"),
    Tongue("vi", "Vietnamese", "Tiếng Việt"),
    Tongue("cy", "Welsh", "Cymraeg"),
    Tongue("xh", "Xhosa", "IsiXhosa"),
    Tongue("yi", "Yiddish", "ייִדיש"),
    Tongue("yo", "Yoruba", "Èdè Yorùbá"),
    Tongue("zu", "Zulu", "IsiZulu"),
)

fun tongueOf(code: String?): Tongue? = if (code == null) null else googleLanguages.firstOrNull { it.code.equals(code, true) }

/** How a language translated into is shown: its own name ("简体中文", "Kiswahili"). */
fun tongueName(code: String): String = tongueOf(code)?.own ?: translateLanguages[code] ?: code

/** [languagesOf]'s name ("Chinese") as a language to translate into, where it is one. */
fun tongueFor(lang: String?): String? = lang?.let(::translateCode) ?: lang?.let { l -> googleLanguages.firstOrNull { it.english.equals(l, true) }?.code }

/** Those whose name, in the app's language, in English or its own, or whose code begins as [q]: the start of a name first. */
fun tonguesFound(q: String): List<Tongue> {
    val s = q.trim().lowercase()
    if (s.isEmpty()) return googleLanguages.sortedBy { it.label.lowercase() }
    fun names(t: Tongue) = listOf(t.label, t.english, t.own).map { it.lowercase() }
    val hits = googleLanguages.filter { t -> t.code.lowercase() == s || names(t).any { s in it } }
    return hits.sortedWith(compareBy({ t -> if (names(t).any { it.startsWith(s) } || t.code.lowercase() == s) 0 else 1 }, { it.label.lowercase() }))
}

/** The few offered at once: Subtitle 2's language, the last translated into, the app's, then those most watched in; not [not] (Subtitle 1's). */
fun tonguesAtHand(p: Prefs, not: String?, most: Int = 8): List<String> =
    (listOfNotNull(tongueFor(p.subtitleToo), p.translateTo.takeIf { tongueOf(it) != null }, Lang.code.takeIf { it != "en" }) +
        listOf("zh", "ms", "ta", "en", "ja", "ko", "zh-Hant", "th", "vi", "id", "hi", "es"))
        .distinct().filter { tongueOf(it) != null && !it.equals(not, true) }.take(most)
