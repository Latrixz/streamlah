@file:OptIn(ExperimentalForeignApi::class)
package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.Foundation.NSError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.writeToFile
import platform.ImageIO.CGImageSourceCreateImageAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNRecognizeTextRequest
import platform.Vision.VNRecognizedText
import platform.Vision.VNRecognizedTextObservation
import platform.Vision.VNRequestTextRecognitionLevelAccurate

/**
 * A manga page's words read with Apple's Vision, on the iPhone itself (nothing is sent), as the Mac reads them (pagewords): a tall
 * slice in overlapping pieces, lines close together one balloon.
 */
internal object IosPageWords {
    private fun languages(lang: String?): List<String> {
        val l = lang?.lowercase().orEmpty()
        return when (l.substringBefore('-')) {
            "ko" -> listOf("ko-KR", "en-US")
            "ja" -> listOf("ja-JP", "en-US")
            "zh" -> if ("hant" in l || "tw" in l || "hk" in l) listOf("zh-Hant", "en-US") else listOf("zh-Hans", "en-US")
            "", "-", "all", "multi", "other", "en" -> listOf("en-US")
            else -> listOf(l)
        }
    }

    /** [rows] only where given: a band of a long page ([readBands]). */
    suspend fun words(path: String, lang: String?, rows: IntRange? = null): List<PageWords>? = withContext(Dispatchers.Default) {
        val bytes = fileBytes(path) ?: return@withContext null
        val data = CFBridgingRetain(bytes.data()) ?: return@withContext null
        @Suppress("UNCHECKED_CAST") val from = CGImageSourceCreateWithData(data as CFDataRef, null)
        CFRelease(data); if (from == null) return@withContext null
        val image = CGImageSourceCreateImageAtIndex(from, 0u, null); CFRelease(from)
        if (image == null) return@withContext null
        try {
            val w = CGImageGetWidth(image).toInt(); val h = CGImageGetHeight(image).toInt()
            val read = ArrayList<PageLine>()
            for ((top, bottom) in pagePieces(w, h, rows)) {
                val piece = CGImageCreateWithImageInRect(image, CGRectMake(0.0, top.toDouble(), w.toDouble(), (bottom - top).toDouble())) ?: break
                try {
                    val request = VNRecognizeTextRequest()
                    request.recognitionLevel = VNRequestTextRecognitionLevelAccurate
                    request.usesLanguageCorrection = true
                    request.recognitionLanguages = languages(lang)
                    memScoped {
                        val err = alloc<ObjCObjectVar<NSError?>>()
                        VNImageRequestHandler(cGImage = piece, options = emptyMap<Any?, Any?>()).performRequests(listOf(request), err.ptr)
                        err.value?.let { println("pagewords: ${it.localizedDescription}") }
                    }
                    val ph = (bottom - top).toDouble()
                    for (o in request.results.orEmpty()) {
                        val seen = o as? VNRecognizedTextObservation ?: continue
                        val t = (seen.topCandidates(1u).firstOrNull() as? VNRecognizedText)?.string?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                        // 0 to 1, from the bottom left.
                        val l = seen.boundingBox.useContents { PageLine(origin.x * w, top + (1 - origin.y - size.height) * ph, size.width * w, size.height * ph, t) }
                        if (!readTwice(l, read)) read += l
                    }
                } finally { CGImageRelease(piece) }
            }
            val spaced = !(lang.orEmpty().startsWith("ja") || lang.orEmpty().startsWith("zh"))
            pageBlocks(read, spaced)
        } catch (_: Throwable) { null } finally { CGImageRelease(image) }
    }

    /** The colour around each of [words]: what the translation is drawn over in. What Skia can't read (AVIF, HEIC), the system does. */
    suspend fun grounds(path: String, words: List<PageWords>): List<Int>? = withContext(Dispatchers.Default) {
        groundsSkia(path, words) { raw -> pagePixels(raw) ?: readPicture(raw, null, null) }
    }
}
