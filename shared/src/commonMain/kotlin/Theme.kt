package com.streamlah

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamlah.res.*
import org.jetbrains.compose.resources.Font

object Ink {
    private var room by mutableStateOf(Room.Ink)
    private var accent by mutableStateOf(Accent.Lime)
    /** [night]: over a video it is dark, whatever is set. */
    fun use(p: Prefs, dark: Boolean = true, night: Boolean = false) { room = p.room.resolved(dark).let { if (night && it.light) Room.Ink else it }; accent = p.accent }
    val light get() = room.light
    val base get() = Color(room.base)
    val raised get() = Color(room.raised)
    /** Over a page: never see-through. */
    val panel get() = Color(room.panel)
    val glass get() = room.glass
    val line get() = Color(room.line)
    val ivory get() = Color(room.text)
    val mute get() = Color(room.mute)
    val pandan get() = Color(if (room.light) accent.deep else accent.argb)
    /** What is written on [pandan]. */
    val on get() = if (room.light) Color.White else Color(0xFF0B0C0F)
    val chili get() = if (room.light) Color(0xFFC0392B) else Color(0xFFFF6A4D)
}

/** What a page lies on: its colour, or in [Room.Glass] soft lights of colour for the glass to be over. Opaque either way. */
fun Modifier.ground(): Modifier = if (!Ink.glass) background(Ink.base) else drawBehind { glassLight() }

fun DrawScope.glassLight() {
    drawRect(Ink.base)
    val w = size.width; val h = size.height; val r = maxOf(w, h)
    fun glow(c: Color, x: Float, y: Float, k: Float) = drawRect(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), Offset(x, y), r * k))
    glow(Ink.pandan.copy(alpha = .26f), w * .1f, h * .04f, .62f)
    glow(Color(0x5C7B5CFF), w * .96f, h * .32f, .72f)
    glow(Color(0x4200A6C8), w * .28f, h * 1.02f, .7f)
}

/** Frosted glass: the colour of the room, thick enough that words beneath don't read through (nothing is blurred), lit along its top edge. */
fun Modifier.glassy(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val l = Ink.light
    return background(Ink.base.copy(alpha = if (l) .8f else .78f), shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (l) .5f else .14f), Color.White.copy(alpha = if (l) .2f else .04f))), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (l) .95f else .34f), Color.White.copy(alpha = if (l) .35f else .06f))), shape)
}

@Immutable
class Type(display: FontFamily, body: FontFamily, ivory: Color, mute: Color, at: androidx.compose.ui.text.intl.LocaleList?, big: Boolean = false) {
    val hero = TextStyle(ivory, (if (big) 46 else 38).sp, FontWeight.Bold, fontFamily = display, lineHeight = (if (big) 49 else 40).sp, letterSpacing = (-0.8).sp, localeList = at)
    val title = TextStyle(ivory, 26.sp, FontWeight.Bold, fontFamily = display, lineHeight = 29.sp, letterSpacing = (-0.4).sp, localeList = at)
    val row = TextStyle(ivory, (if (big) 20 else 17).sp, FontWeight.Bold, fontFamily = display, letterSpacing = (-0.1).sp, localeList = at)
    val body = TextStyle(mute, 14.sp, FontWeight.Normal, fontFamily = body, lineHeight = 20.sp, localeList = at)
    val label = TextStyle(ivory, 14.sp, FontWeight.SemiBold, fontFamily = body, localeList = at)
    val small = TextStyle(mute, (if (big) 12.5 else 12.0).sp, FontWeight.SemiBold, fontFamily = body, localeList = at)
}

val LocalType = staticCompositionLocalOf<Type> { error("no type") }
val LocalStore = staticCompositionLocalOf<Store> { error("no store") }
/** TV and desktop: rail and stage. Phones: bottom bar. */
val LocalWide = staticCompositionLocalOf { false }

@Composable
fun rememberType(big: Boolean = false): Type {
    val display = FontFamily(Font(Res.font.display_bold, FontWeight.Bold))
    val body = FontFamily(Font(Res.font.body_400, FontWeight.Normal), Font(Res.font.body_600, FontWeight.SemiBold))
    val ivory = Ink.ivory; val mute = Ink.mute
    // Chinese, Japanese and Korean share characters that each draws its own way.
    val code = Lang.code
    return remember(display, body, ivory, mute, code, big) { Type(display, body, ivory, mute, if (code == "en") null else androidx.compose.ui.text.intl.LocaleList(when (code) { "zh" -> "zh-Hans"; else -> code }), big) }
}

@Composable
fun Txt(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1) =
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = maxLines)

object Icons {
    private fun of(d: String) = ImageVector.Builder("i", 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.White)).build()
    /** Drawn as a line of its own width rather than filled. */
    private fun line(d: String) = ImageVector.Builder("i", 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(d).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round).build()
    /** A heartbeat: whether things are alive (Check sources). */
    /** An open book: manga, read. */
    val book = line("M12 6.6C10 5 7 4.5 3.5 5v13c3.5-.5 6.5 0 8.5 1.5 2-1.5 5-2 8.5-1.5V5C17 4.5 14 5 12 6.6zm0 0v12.9")
    val pulse = line("M2.5 12.5h4.2l2.4-6.2 4.6 11.6 2.6-5.4h5.2")
    val home = of("M4 10.6 12 4l8 6.6V20h-5.6v-5.4H9.6V20H4z")
    val search = of("M10.5 3.5a7 7 0 1 0 4.2 12.6l4.1 4.1 1.6-1.6-4.1-4.1A7 7 0 0 0 10.5 3.5zm0 2.3a4.7 4.7 0 1 1 0 9.4 4.7 4.7 0 0 1 0-9.4z")
    val library = of("M6 3h12v18l-6-4.4L6 21z")
    val sources = of("M3.5 3.5h7.3v7.3H3.5zM13.2 3.5h7.3v7.3h-7.3zM3.5 13.2h7.3v7.3H3.5zM15.6 13.2h2.5v2.4h2.4v2.5h-2.4v2.4h-2.5v-2.4h-2.4v-2.5h2.4z")
    val refresh = of("M17.65 6.35A7.96 7.96 0 0 0 12 4a8 8 0 1 0 7.73 10h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4z")
    val play = of("M7 4.2v15.6L20 12z")
    val pause = of("M6 4.5h4.2v15H6zM13.8 4.5H18v15h-4.2z")
    val back = of("M14.8 5 7.8 12l7 7 1.7-1.7L11.2 12l5.3-5.3z")
    val check = of("M9.4 18.2 3.8 12.6l1.7-1.7 3.9 3.9 9.1-9.1 1.7 1.7z")
    val plus = of("M10.8 4h2.4v6.8H20v2.4h-6.8V20h-2.4v-6.8H4v-2.4h6.8z")
    val less = of("M4 10.8h16v2.4H4z")
    val speed = of("M20.38 8.57l-1.23 1.85a8 8 0 0 1-.22 7.58H5.07A8 8 0 0 1 15.58 6.85l1.85-1.23A10 10 0 0 0 3.35 19a2 2 0 0 0 1.72 1h13.85a2 2 0 0 0 1.74-1 10 10 0 0 0-.27-10.44zM10.59 15.41a2 2 0 0 0 2.83 0l5.66-8.49-8.49 5.66a2 2 0 0 0 0 2.83z")
    val info = of("M11 7h2v2h-2zM11 11h2v6h-2zM12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zM12 20a8 8 0 1 1 0-16 8 8 0 0 1 0 16z")
    val fit = of("M19 12h-2v3h-3v2h5zM7 9h3V7H5v5h2zM21 3H3a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h18a2 2 0 0 0 2-2V5a2 2 0 0 0-2-2zm0 16.01H3V4.99h18z")
    val ahead = of("M4 5.5v13l8-6.5zM12.5 5.5v13l8-6.5z")
    val rewind = of("M20 5.5v13l-8-6.5zM11.5 5.5v13l-8-6.5z")
    val forward = of("M9.2 5 16.2 12l-7 7-1.7-1.7L12.8 12 7.5 6.7z")
    val next = of("M5 5v14l10-7zM16.5 5H19v14h-2.5z")
    val previous = of("M19 5v14L9 12zM5 5h2.5v14H5z")
    val settings = of("M10.2 2.5h3.6l.5 2.6 1.6.9 2.5-.9 1.8 3.1-2 1.7v2.2l2 1.7-1.8 3.1-2.5-.9-1.6.9-.5 2.6h-3.6l-.5-2.6-1.6-.9-2.5.9-1.8-3.1 2-1.7V9.9l-2-1.7 1.8-3.1 2.5.9 1.6-.9zM12 8.2a2.8 2.8 0 1 0 0 5.6 2.8 2.8 0 0 0 0-5.6z")
    val options = of("M3 6h9v2H3zM16 6h5v2h-5zM12.5 4h2v6h-2zM3 11h3v2H3zM10 11h11v2H10zM6.5 9h2v6h-2zM3 16h11v2H3zM18 16h3v2h-3zM14.5 14h2v6h-2z")
    val captions = of("M3 5h18v14H3zm3.2 5.2v3.6c0 1 .6 1.6 1.6 1.6h1.7c1 0 1.6-.6 1.6-1.6v-.6H9.4v.6H7.9v-3.6h1.5v.6h1.7v-.6c0-1-.6-1.6-1.6-1.6H7.8c-1 0-1.6.6-1.6 1.6zm6.8 0v3.6c0 1 .6 1.6 1.6 1.6h1.7c1 0 1.6-.6 1.6-1.6v-.6h-1.7v.6h-1.5v-3.6h1.5v.6h1.7v-.6c0-1-.6-1.6-1.6-1.6h-1.7c-1 0-1.6.6-1.6 1.6z")
    val sound = of("M4 9.3h3.5L12.5 5v14l-5-4.3H4zM15 8.6l1.4-1.5a6.8 6.8 0 0 1 0 9.8L15 15.4a4.7 4.7 0 0 0 0-6.8z")
    val clock = of("M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17zm0 2.2a6.3 6.3 0 1 1 0 12.6 6.3 6.3 0 0 1 0-12.6zM11 7.6h2v4l2.9 1.7-1 1.7-3.9-2.3z")
    val close = of("M6.7 5.2 12 10.5l5.3-5.3 1.5 1.5-5.3 5.3 5.3 5.3-1.5 1.5-5.3-5.3-5.3 5.3-1.5-1.5 5.3-5.3-5.3-5.3z")
    val fill = of("M6 6h9.5v2.2H9.8l8.5 8.5-1.6 1.6-8.5-8.5v5.7H6z")
    // The three from Simple Icons (CC0).
    val telegram = of("M11.944 0A12 12 0 0 0 0 12a12 12 0 0 0 12 12 12 12 0 0 0 12 -12A12 12 0 0 0 12 0a12 12 0 0 0 -.056 0zm4.962 7.224c.1-.002.321.023.465.14a.506 .506 0 0 1 .171 .325c.016.093.036.306.02.472-.18 1.898-.962 6.502-1.36 8.627-.168.9-.499 1.201-.82 1.23-.696.065-1.225-.46-1.9-.902-1.056-.693-1.653-1.124-2.678-1.8-1.185-.78-.417-1.21.258-1.91.177-.184 3.247-2.977 3.307-3.23.007-.032.014-.15-.056-.212s-.174-.041-.249-.024c-.106.024-1.793 1.14-5.061 3.345-.48.33-.913.49-1.302.48-.428-.008-1.252-.241-1.865-.44-.752-.245-1.349-.374-1.297-.789.027-.216.325-.437.893-.663 3.498-1.524 5.83-2.529 6.998-3.014 3.332-1.386 4.025-1.627 4.476-1.635z")
    val discord = of("M20.317 4.3698a19.7913 19.7913 0 0 0 -4.8851 -1.5152 .0741 .0741 0 0 0 -.0785 .0371c-.211.3753-.4447.8648-.6083 1.2495-1.8447-.2762-3.68-.2762-5.4868 0-.1636-.3933-.4058-.8742-.6177-1.2495a.077 .077 0 0 0 -.0785 -.037 19.7363 19.7363 0 0 0 -4.8852 1.515 .0699 .0699 0 0 0 -.0321 .0277C.5334 9.0458-.319 13.5799.0992 18.0578a.0824 .0824 0 0 0 .0312 .0561c2.0528 1.5076 4.0413 2.4228 5.9929 3.0294a.0777 .0777 0 0 0 .0842 -.0276c.4616-.6304.8731-1.2952 1.226-1.9942a.076 .076 0 0 0 -.0416 -.1057c-.6528-.2476-1.2743-.5495-1.8722-.8923a.077 .077 0 0 1 -.0076 -.1277c.1258-.0943.2517-.1923.3718-.2914a.0743 .0743 0 0 1 .0776 -.0105c3.9278 1.7933 8.18 1.7933 12.0614 0a.0739 .0739 0 0 1 .0785 .0095c.1202.099.246.1981.3728.2924a.077 .077 0 0 1 -.0066 .1276 12.2986 12.2986 0 0 1 -1.873 .8914 .0766 .0766 0 0 0 -.0407 .1067c.3604.698.7719 1.3628 1.225 1.9932a.076 .076 0 0 0 .0842 .0286c1.961-.6067 3.9495-1.5219 6.0023-3.0294a.077 .077 0 0 0 .0313 -.0552c.5004-5.177-.8382-9.6739-3.5485-13.6604a.061 .061 0 0 0 -.0312 -.0286zM8.02 15.3312c-1.1825 0-2.1569-1.0857-2.1569-2.419 0-1.3332.9555-2.4189 2.157-2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332-.9555 2.4189-2.1569 2.4189zm7.9748 0c-1.1825 0-2.1569-1.0857-2.1569-2.419 0-1.3332.9554-2.4189 2.1569-2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332-.946 2.4189-2.1568 2.4189Z")
    val github = of("M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12")
    val coffee = of("M4 9h12.5v1.5H18a3 3 0 0 1 0 6h-1.9A5 5 0 0 1 11.5 20H9a5 5 0 0 1-5-5zM16.5 12.3v2.4H18a1.2 1.2 0 0 0 0-2.4zM7 3.2h1.8v3.6H7zM11.2 3.2H13v3.6h-1.8z")
    val compass = of("M12 2.5a9.5 9.5 0 1 0 0 19 9.5 9.5 0 0 0 0-19zm0 2.3a7.2 7.2 0 1 1 0 14.4 7.2 7.2 0 0 1 0-14.4zM16.6 7.4l-6.5 2.7-2.7 6.5 6.5-2.7zM12 10.8a1.2 1.2 0 1 1 0 2.4 1.2 1.2 0 0 1 0-2.4z")
    val download = of("M10.8 3.5h2.4v8.2l3.3-3.3 1.7 1.7-6.2 6.2-6.2-6.2 1.7-1.7 3.3 3.3zM4.5 18.2h15v2.3h-15z")
    val full = of("M4 4h6v2.2H6.2V10H4zM14 4h6v6h-2.2V6.2H14zM4 14h2.2v3.8H10V20H4zM17.8 14H20v6h-6v-2.2h3.8z")
    val unfull = of("M7.8 4H10v6H4V7.8h3.8zM14 4h2.2v3.8H20V10h-6zM4 14h6v6H7.8v-3.8H4zM14 14h6v2.2h-3.8V20H14z")
    val mute = of("M4 9.3h3.5L12.5 5v14l-5-4.3H4zM15.2 8.4l2.3 2.2 2.3-2.2 1.4 1.4-2.2 2.2 2.2 2.2-1.4 1.4-2.3-2.2-2.3 2.2-1.4-1.4 2.2-2.2-2.2-2.2z")
    val people = of("M8 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM16.4 11a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM1.5 19.5c0-3.6 3-6 6.5-6s6.5 2.4 6.5 6zM16 19.5h6.5c0-3.2-2.7-5.4-6.1-5.4-.7 0-1.3.1-1.9.2 1 1.3 1.5 3 1.5 5.2z")
    val chat = of("M4 4h16v12H9.5L5 20v-4H4z")
    val turn = of("M4 8h9v12H4zM5.8 9.8v8.4h5.4V9.8zM12 3.5a7.6 7.6 0 0 1 8 8h1.8l-2.7 3.4-2.7-3.4h1.8a5.8 5.8 0 0 0-6.2-6.2z")
    val unlock = of("M7 10V8a5 5 0 0 1 9.6-2l-2.1.9A2.7 2.7 0 0 0 9.3 8v2h9.2v10.5h-13V10z")
    val float = of("M3 5h18v14H3zm1.9 1.9v10.2h14.2V6.9zM11.5 11.5h6v4.2h-6z")
    val bin = of("M9 3h6l.8 1.8H20V7H4V4.8h4.2zM5.5 8.5h13L17.6 21H6.4zm3.8 2.3.4 7.9h1.6l-.3-7.9zm3.9 0-.3 7.9h1.6l.4-7.9z")
    val lock = of("M7 10V8a5 5 0 0 1 10 0v2h1.5v10.5h-13V10zm2.3 0h5.4V8a2.7 2.7 0 0 0-5.4 0z")
    val edit = of("M4 16.6V20h3.4L17.6 9.8l-3.4-3.4zM15.6 5l3.4 3.4 1.5-1.5c.4-.4.4-1 0-1.4l-2-2c-.4-.4-1-.4-1.4 0z")
    val down = of("M6.7 8.6 12 13.9l5.3-5.3 1.7 1.7-7 7-7-7z")
    /** Three dots, one above another: what else one thing can do. */
    val dots = of("M12 3.6a2.1 2.1 0 1 0 0 4.2 2.1 2.1 0 1 0 0-4.2zm0 6.3a2.1 2.1 0 1 0 0 4.2 2.1 2.1 0 1 0 0-4.2zm0 6.3a2.1 2.1 0 1 0 0 4.2 2.1 2.1 0 1 0 0-4.2z")
    val more = of("M4 6h16v2.3H4zM4 10.9h16v2.3H4zM4 15.8h10v2.3H4z")
    // Settings' lines.
    val puzzle = line("M9 6V5a2 2 0 0 1 4 0v1h4.5v4.5h1a2 2 0 0 1 0 4h-1V19H5v-4.5h1a2 2 0 0 0 0-4H5V6z")
    val cloud = line("M7.2 18.5h10.3a4 4 0 0 0 .5-7.97A6 6 0 0 0 6.5 9.2a4.7 4.7 0 0 0 .7 9.3z")
    val server = line("M5 4.5h14a.5.5 0 0 1 .5.5v5a.5.5 0 0 1-.5.5H5a.5.5 0 0 1-.5-.5V5a.5.5 0 0 1 .5-.5zM5 13.5h14a.5.5 0 0 1 .5.5v5a.5.5 0 0 1-.5.5H5a.5.5 0 0 1-.5-.5v-5a.5.5 0 0 1 .5-.5zM8 7.5h.01M8 16.5h.01")
    val key = line("M4.5 15a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0zM10.5 12.5 19 4M15.5 7.5l2.5 2.5M13.2 9.8l1.8 1.8")
    val palette = line("M12 3.5a8.5 8.5 0 0 0 0 17c1.3 0 1.9-.9 1.6-2-.4-1.3.4-2.5 1.8-2.5h1.9a3.2 3.2 0 0 0 3.2-3.2C20.5 7.3 16.7 3.5 12 3.5zM7.6 11.5h.01M9.8 7.6h.01M14.3 7.6h.01")
    val globe = line("M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0zM3.5 12h17M12 3.5c2.3 2.4 3.4 5.2 3.4 8.5s-1.1 6.1-3.4 8.5c-2.3-2.4-3.4-5.2-3.4-8.5S9.7 5.9 12 3.5z")
    val picture = line("M5 4.5h14a.5.5 0 0 1 .5.5v14a.5.5 0 0 1-.5.5H5a.5.5 0 0 1-.5-.5V5a.5.5 0 0 1 .5-.5zM4.5 16l4.5-4.5 3.5 3.5 2.5-2.5 4.5 4.5M15.5 8.5h.01")
    val box = line("M4 4.5h16v4H4zM5.5 8.5v11h13v-11M12 11v6M9.5 14.5 12 17l2.5-2.5")
    val tv = line("M4.5 7.5h15a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1h-15a1 1 0 0 1-1-1v-10a1 1 0 0 1 1-1zM8.5 3.5 12 7.5l3.5-4M10.5 11v5l4-2.5z")
    val paper = line("M6 3.5h8l4 4v13H6zM14 3.5v4h4M9 12h6M9 15.5h6")
}
