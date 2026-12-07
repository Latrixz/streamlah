package com.streamlah

import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleCountryCode
import platform.Foundation.currentLocale
import platform.Foundation.countryCode

actual fun countryName(code: String, lang: String): String? = NSLocale(localeIdentifier = lang).displayNameForKey(NSLocaleCountryCode, code)

actual fun deviceCountry(): String? = NSLocale.currentLocale.countryCode
