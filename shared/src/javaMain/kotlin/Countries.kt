package com.streamlah

actual fun countryName(code: String, lang: String): String? =
    runCatching { java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.forLanguageTag(if (lang == "fil") "fil" else lang)) }.getOrNull()

actual fun deviceCountry(): String? = java.util.Locale.getDefault().country.takeIf { it.length == 2 }
