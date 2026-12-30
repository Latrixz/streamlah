package dev.akash.cs3engine.stubs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Extensions draw their own pictures (Eclipsia's LiveSports its posters): a Canvas over a Bitmap, saved as JPEG. */
class GraphicsTest {
    private fun near(expected: Int, actual: Int, by: Int = 6) {
        for (shift in listOf(24, 16, 8, 0)) {
            val e = expected ushr shift and 0xFF
            val a = actual ushr shift and 0xFF
            assertTrue(abs(e - a) <= by, "expected #%08X, was #%08X".format(expected, actual))
        }
    }

    @Test
    fun `a canvas draws shapes, paths and bitmaps into its bitmap's pixels`() {
        val b = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        c.drawRect(10f, 10f, 30f, 30f, Paint().apply { color = Color.RED })
        c.drawCircle(70f, 30f, 15f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GREEN })
        c.drawRect(RectF(0f, 50f, 100f, 60f), Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f })
        assertEquals(Color.RED, b.getPixel(20, 20))
        assertEquals(Color.GREEN, b.getPixel(70, 30))
        assertEquals(Color.BLACK, b.getPixel(50, 30))
        assertEquals(Color.WHITE, b.getPixel(50, 50))
        // Saved and restored: what scale and translate do is undone.
        c.save(); c.translate(40f, 0f); c.scale(2f, 2f); c.drawRect(0f, 0f, 5f, 5f, Paint().apply { color = Color.BLUE }); c.restore()
        assertEquals(Color.BLUE, b.getPixel(49, 9))
        c.drawRect(0f, 0f, 2f, 2f, Paint().apply { color = Color.YELLOW })
        assertEquals(Color.YELLOW, b.getPixel(1, 1))
        val p = Path().apply { moveTo(0f, 40f); lineTo(10f, 40f); lineTo(0f, 50f); close() }
        c.drawPath(p, Paint().apply { color = Color.CYAN })
        assertEquals(Color.CYAN, b.getPixel(2, 42))
        // Another bitmap drawn in, scaled.
        val dot = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        c.drawBitmap(dot, null, RectF(90f, 0f, 100f, 10f), null)
        assertEquals(Color.MAGENTA, b.getPixel(95, 5))
    }

    @Test
    fun `gradients and a bitmap shader fill as Android's do`() {
        val b = Bitmap.createBitmap(100, 10, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawRect(0f, 0f, 100f, 10f, Paint().apply { shader = LinearGradient(0f, 0f, 100f, 0f, Color.BLACK, Color.WHITE, Shader.TileMode.CLAMP) })
        near(Color.BLACK, b.getPixel(0, 5), 8)
        near(Color.WHITE, b.getPixel(99, 5), 8)
        near(0xFF808080.toInt(), b.getPixel(50, 5), 10)
        // A radial one with stops given, the paint's alpha over it.
        c.drawColor(Color.BLACK)
        c.drawRect(0f, 0f, 100f, 10f, Paint().apply {
            shader = RadialGradient(50f, 5f, 40f, intArrayOf(Color.WHITE, Color.WHITE, Color.BLACK), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            alpha = 128
        })
        near(0xFF808080.toInt(), b.getPixel(50, 5), 4)
        near(Color.BLACK, b.getPixel(0, 5), 4)
        // A bitmap in a circle, placed by the shader's matrix (a team's logo, LiveSports').
        val logo = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val shader = BitmapShader(logo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(5f, 5f); postTranslate(40f, -5f) }) }
        c.drawCircle(50f, 5f, 5f, Paint().apply { this.shader = shader })
        assertEquals(Color.RED, b.getPixel(50, 5))
    }

    @Test
    fun `text is measured and drawn, in an extension's own font`() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f; color = Color.WHITE }
        val wide = paint.measureText("WWWW")
        assertTrue(wide > 60f, "measured $wide")
        assertTrue(paint.measureText("iiii") < wide)
        paint.letterSpacing = .5f
        assertTrue(paint.measureText("WWWW") > wide + 40f)
        paint.letterSpacing = 0f
        val bounds = Rect().also { paint.getTextBounds("VS", 0, 2, it) }
        assertTrue(bounds.top < -20 && bounds.bottom <= 2 && bounds.width() > 30, "bounds $bounds")
        assertTrue(paint.fontMetrics.ascent < 0 && paint.fontMetrics.descent > 0)
        val b = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888)
        Canvas(b).drawText("VS", 60f, 45f, paint.apply { textAlign = Paint.Align.CENTER })
        val lit = (0 until 120).sumOf { x -> (0 until 60).count { y -> b.getPixel(x, y) ushr 24 > 128 } }
        assertTrue(lit > 100, "$lit pixels drawn")
        // A font file that can't be read draws in Java's own, never failing.
        val broken = java.io.File.createTempFile("broken", ".otf").apply { writeText("not a font"); deleteOnExit() }
        assertTrue(Paint().apply { typeface = Typeface.createFromFile(broken); textSize = 20f }.measureText("Hello") > 20f)
    }

    @Test
    fun `bitmaps are saved as JPEG and PNG, and read back, WebP too`() {
        val b = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }
        val jpeg = ByteArrayOutputStream().also { assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 90, it)) }.toByteArray()
        assertEquals(0xFF, jpeg[0].toInt() and 0xFF)
        val back = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)!!
        assertEquals(8, back.width); assertEquals(6, back.height)
        near(0xFF3366CC.toInt(), back.getPixel(4, 3), 6)
        // Half clear: over black, each colour where it belongs.
        val half = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0x80FF8000.toInt()) }
        val dark = ByteArrayOutputStream().also { assertTrue(half.compress(Bitmap.CompressFormat.JPEG, 95, it)) }.toByteArray()
        near(0xFF804000.toInt(), BitmapFactory.decodeByteArray(dark, 0, dark.size)!!.getPixel(4, 4), 6)
        val png = ByteArrayOutputStream().also { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        assertEquals(0xFF3366CC.toInt(), BitmapFactory.decodeByteArray(png, 0, png.size)!!.getPixel(0, 0))
        val webp = Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4TBYAAAAvB0ABAAdQs86Uuf8BgCD8b5uI6H8I")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        assertNull(BitmapFactory.decodeByteArray(webp, 0, webp.size, bounds))
        assertEquals(8, bounds.outWidth); assertEquals("image/webp", bounds.outMimeType)
        assertEquals(0xFF3366CC.toInt(), BitmapFactory.decodeByteArray(webp, 0, webp.size)!!.getPixel(7, 5))
        assertNull(BitmapFactory.decodeByteArray(byteArrayOf(1, 2, 3), 0, 3))
        // Scaled, as a poster's flag is.
        val big = Bitmap.createScaledBitmap(back, 16, 12, true)
        assertEquals(16, big.width)
        near(0xFF3366CC.toInt(), big.getPixel(8, 6), 8)
    }
}
