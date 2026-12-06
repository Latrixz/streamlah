package com.streamlah

import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleCountryCode

actual fun countryName(code: String, lang: String): String? = NSLocale(localeIdentifier = lang).displayNameForKey(NSLocaleCountryCode, code)
