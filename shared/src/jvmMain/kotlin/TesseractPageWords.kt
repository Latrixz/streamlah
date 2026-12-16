package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.leptonica.global.leptonica
import org.bytedeco.tesseract.TessBaseAPI
import org.bytedeco.tesseract.global.tesseract
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/**
 * Words read off a manga page on Windows and Linux with Tesseract (open source, through Bytedeco's packages, which carry it built
 * for each), on the computer itself: the page isn't sent. What it knows of a language (tessdata_fast, a few MB) is fetched the
 * first time that language is read, and kept in [dir]. As on a Mac, a tall slice in overlapping pieces, lines close together one
 * balloon ([pageBlocks]); lines it is unsure of (a drawing taken for letters) left out.
 */
internal class TesseractPageWords(private val dir: File, private val fetch: suspend (String) -> ByteArray?) {
    /** Tesseract is here: its parts for this computer came with the app (not on a Mac, which has Vision). */
    val here: Boolean by lazy {
        runCatching { org.bytedeco.javacpp.Loader.load(tesseract::class.java); true }.getOrElse { false }
    }

    private val lock = Mutex()

    /** Tesseract's names for a language, read with English beside it (a balloon's "OK!", a sign). */
    internal fun codes(lang: String?): List<String> {
        val l = lang?.lowercase().orEmpty()
        val one = when (l.substringBefore('-')) {
            "ko" -> "kor"; "ja" -> "jpn"
            "zh" -> if ("hant" in l || "tw" in l || "hk" in l) "chi_tra" else "chi_sim"
            "es" -> "spa"; "fr" -> "fra"; "de" -> "deu"; "pt" -> "por"; "it" -> "ita"; "ru" -> "rus"; "id" -> "ind"; "ms" -> "msa"
            "vi" -> "vie"; "th" -> "tha"; "ar" -> "ara"; "tr" -> "tur"; "pl" -> "pol"; "uk" -> "ukr"; "fil", "tl" -> "tgl"; "hi" -> "hin"
            else -> null
        }
        return listOfNotNull(one, "eng").distinct()
    }

    /** Its data for [code], fetched once. */
    private suspend fun data(code: String): Boolean {
        val f = File(dir, "$code.traineddata")
        if (f.length() > 0) return true
        val bytes = fetch("https://github.com/tesseract-ocr/tessdata_fast/raw/main/$code.traineddata") ?: return false
        // Less than this is a page saying it isn't there.
        if (bytes.size < 100_000) return false
        dir.mkdirs(); val part = File(dir, "$code.traineddata.part"); part.writeBytes(bytes); return part.renameTo(f)
    }

    /** [rows] only where given: a band of a long page ([readBands]). */
    suspend fun words(path: String, lang: String?, rows: IntRange? = null, say: (String) -> Unit = {}): List<PageWords>? = lock.withLock {
        if (!here) { say("translate: Tesseract isn't here"); return@withLock null }
        val codes = codes(lang).filter { c -> data(c).also { if (!it) say("translate: Tesseract's data for $c couldn't be fetched") } }
        if (codes.isEmpty()) return@withLock null
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = File(path).readBytes()
                val pixels = pagePixels(raw) ?: ApplePictures.read(raw, null, null)
                    ?: run { say("translate: the page's picture couldn't be read: ${File(path).name}"); return@runCatching null }
                val png = Image.makeFromBitmap(pixels).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return@runCatching null
                // Grey, as Tesseract reads best (a colour page with its alpha read as nothing but marks).
                val colour = leptonica.pixReadMem(png, png.size.toLong()) ?: return@runCatching null
                val pix = leptonica.pixConvertTo8(colour, 0); leptonica.pixDestroy(colour)
                if (pix == null) return@runCatching null
                val api = TessBaseAPI()
                try {
                    if (api.Init(dir.path, codes.joinToString("+")) != 0) { say("translate: Tesseract couldn't start with ${codes.joinToString("+")}"); return@runCatching null }
                    // Its chatter ("Estimating resolution") not in the app's log.
                    api.SetVariable("debug_file", if (File.separatorChar == '\\') "NUL" else "/dev/null")
                    // Words anywhere, in no order: a page of balloons, not a column of text.
                    api.SetPageSegMode(tesseract.PSM_SPARSE_TEXT)
                    val w = pixels.width; val h = pixels.height
                    val read = ArrayList<PageLine>()
                    val level = tesseract.RIL_TEXTLINE
                    for ((top, bottom) in pagePieces(w, h, rows)) {
                        // Each piece a picture of its own (Tesseract's rectangle within one read the first piece's marks each time).
                        val box = leptonica.boxCreate(0, top, w, bottom - top)
                        val piece = leptonica.pixClipRectangle(pix, box, null as org.bytedeco.leptonica.BOX?); leptonica.boxDestroy(box)
                        if (piece == null) continue
                        try {
                            api.SetImage(piece)
                            if (api.Recognize(null) != 0) continue
                            val it = api.GetIterator() ?: continue
                            try {
                                do {
                                    val text = it.GetUTF8Text(level)?.let { p -> val t = p.string; tesseract.TessDeleteText(p); t }?.trim().orEmpty()
                                    // A speck read as a letter or two: only where it is sure (a balloon's "OK", "NO").
                                    val sure = it.Confidence(level)
                                    if (text.isEmpty() || sure < 55f || (text.count { c -> c.isLetter() } < 3 && sure < 85f)) continue
                                    val x0 = IntArray(1); val y0 = IntArray(1); val x1 = IntArray(1); val y1 = IntArray(1)
                                    if (!it.BoundingBox(level, x0, y0, x1, y1)) continue
                                    val l = PageLine(x0[0].toDouble(), (top + y0[0]).toDouble(), (x1[0] - x0[0]).toDouble(), (y1[0] - y0[0]).toDouble(), text)
                                    if (!readTwice(l, read)) read += l
                                } while (it.Next(level))
                            } finally { it.deallocate() }
                        } finally { leptonica.pixDestroy(piece) }
                    }
                    val spaced = !(lang.orEmpty().startsWith("ja") || lang.orEmpty().startsWith("zh"))
                    pageBlocks(read, spaced)
                } finally { api.End(); api.deallocate(); leptonica.pixDestroy(pix) }
            }.onFailure { say("translate: the page's words couldn't be read: $it") }.getOrNull()
        }
    }
}

private val BytePointer.string: String get() = getString(Charsets.UTF_8)
