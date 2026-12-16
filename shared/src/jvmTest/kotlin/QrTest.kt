package com.streamlah

import kotlin.test.*

class QrTest {
    /** Read back by another's reader, at every size. */
    @Test fun read() {
        // Up to the largest (a report of a start that failed, StartTrouble): each size of code its own length.
        for (n in listOf(1, 14, 15, 26, 42, 60, 80, 84, 100, 122, 150, 152, 180, 200, 210, 230, 300, 400, 520, 666, 800, 1000, 1200, 1500, 1800, 2100, QR_MOST)) {
            val text = ("https://t.me/csasian/" + "Ab9-\n at com.streamlah.Ünï ".repeat(120)).encodeToByteArray().copyOf(n).decodeToString().trimEnd('\uFFFD')
            val m = qr(text); val cell = 4; val quiet = 4; val w = (m.size + quiet * 2) * cell
            val px = IntArray(w * w) { i -> val x = i % w / cell - quiet; val y = i / w / cell - quiet; if (x in m.indices && y in m.indices && m[y][x]) 0xFF000000.toInt() else -1 }
            val got = com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(w, w, px))), mapOf(com.google.zxing.DecodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.DecodeHintType.PURE_BARCODE to true))
            assertEquals(text, got.text)
        }
    }
}
