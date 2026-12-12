package com.streamlah

import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleCountryCode
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.countryCode

actual fun countryName(code: String, lang: String): String? = NSLocale(localeIdentifier = lang).displayNameForKey(NSLocaleCountryCode, code)

actual fun localeCountry(): String? = NSLocale.currentLocale.countryCode

actual fun deviceZone(): String? = NSTimeZone.localTimeZone.name
actual fun zoneOffsetMs(at: Long): Long = NSTimeZone.localTimeZone.secondsFromGMTForDate(platform.Foundation.NSDate(timeIntervalSinceReferenceDate = at / 1000.0 - 978_307_200.0)) * 1000L
