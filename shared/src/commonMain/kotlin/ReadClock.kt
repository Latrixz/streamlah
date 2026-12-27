package com.streamlah

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/**
 * The time and the battery at the bottom of a reader while its bars are hidden, so a long chapter needn't be left for them. Manga's
 * ([ReaderLook.clock]) and novels' ([Ambience.clock]) each their own, synced as the rest of their settings.
 * [clear]: over the page, its letters outlined in the page's colour; else in a strip of its own under the page, covering nothing.
 */
@Serializable @Immutable
data class ReadClock(val on: Boolean = false, val clear: Boolean = false)

private val STRIP = 26.dp

/** The system's keys and a camera's hole, at the sides and the bottom: kept clear of. */
@Composable
private fun feet() = WindowInsets.navigationBars.union(WindowInsets.displayCutout)

/** The room the page leaves at its bottom for the strip: none where the time is off, or over the page. */
@Composable
internal fun ReadClock.room(): Dp = if (on && !clear) STRIP + feet().asPaddingValues().calculateBottomPadding() else 0.dp

/** How full the battery is: read as the app is come back to and as the system tells of a change, never by asking again and again. */
@Composable
private fun rememberBattery(): Int? {
    val platform = LocalStore.current.platform
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val full by produceState(platform.battery, platform, life) {
        life.currentStateFlow.map { it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { seen ->
            if (seen) { value = platform.battery; platform.batteryChanges.collect { value = platform.battery } }
        }
    }
    return full
}

/** A colour over what is drawn, as a night light. */
internal fun Modifier.tinted(tint: PageTint, strength: Int) = drawWithContent { drawContent(); if (tint != PageTint.None) drawRect(Color(tint.colour), alpha = strength / 100f, blendMode = BlendMode.Multiply) }

/** [ground] as it looks under that colour: for what lies over the page beside it. */
internal fun PageTint.over(ground: Color, strength: Int) = if (this == PageTint.None) ground else Color(colour).let { c ->
    androidx.compose.ui.graphics.lerp(ground, Color(ground.red * c.red, ground.green * c.green, ground.blue * c.blue), strength / 100f) }

/**
 * The time at one end, the battery at the other, and [place] (which page, how much is read) between them. In [ink] on [ground], the
 * page's own; [said] is whether it is shown now (not under the bars), its strip staying so the page doesn't move. [strip] is on the
 * strip alone, for its taps: what is over the page leaves them to the page. [fade]: over words, not pictures, which are paled behind it. [high] and [above]: a book's page, which has room for it already, beside its number.
 */
@Composable
internal fun ReadingFoot(clock: ReadClock, ink: Color, ground: Color, said: Boolean, modifier: Modifier = Modifier, strip: Modifier = Modifier, fade: Boolean = false, sides: Dp = 24.dp, high: Dp = STRIP, above: Dp = 0.dp, plain: Boolean = false, place: () -> String?) {
    if (!clock.on) return
    val clear = clock.clear && !plain
    if (clear && !said) return
    val halo = ground.takeIf { clear }
    // Over the page as strong as its words; in its own strip, quieter than them.
    val color = if (clear) ink else ink.copy(alpha = .62f)
    val style = LocalType.current.small.copy(color = color, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = if (clear) FontWeight.Bold else FontWeight.Medium)
    Box(modifier.fillMaxWidth().then(when {
        plain || clear && !fade -> Modifier
        clear -> Modifier.background(Brush.verticalGradient(0f to ground.copy(alpha = 0f), .3f to ground.copy(alpha = .8f), 1f to ground.copy(alpha = .9f)))
        else -> strip.background(ground)
    })
        .windowInsetsPadding(feet().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(bottom = above).height(high).padding(horizontal = sides)) {
        if (said) Row(Modifier.fillMaxSize().testTag("reading-foot"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f), Alignment.CenterStart) { Edged(rememberClock(), style, halo) }
            place()?.let { Edged(it, style, halo) }
            Box(Modifier.weight(1f), Alignment.CenterEnd) { rememberBattery()?.let { Charge(it.coerceIn(0, 100), color, style, halo) } }
        }
    }
}

/** Words with a thin outline in [halo] round their letters, to be read over any picture. */
@Composable
private fun Edged(text: String, style: TextStyle, halo: Color?) = Box {
    if (halo != null) Txt(text, style.copy(color = halo, drawStyle = with(androidx.compose.ui.platform.LocalDensity.current) { Stroke(3.5.dp.toPx(), join = StrokeJoin.Round) }), Modifier.clearAndSetSemantics {})
    Txt(text, style)
}

/** The battery lying down, filled as far as it is, and its number; red at 15 or less, as the player's. */
@Composable
private fun Charge(full: Int, color: Color, style: TextStyle, halo: Color?) {
    val fill = if (full <= 15) Color(0xFFFF5A52) else color
    val said = tr("{1}%", full)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Edged(said, style, halo)
        Canvas(Modifier.size(23.dp, 11.dp)) {
            val line = 1.2.dp.toPx(); val nub = 2.dp.toPx(); val round = CornerRadius(3.dp.toPx())
            val body = Size(size.width - nub - line * 1.5f, size.height - line); val at = Offset(line / 2, line / 2)
            val tip = Offset(size.width - nub, size.height * .32f); val tipSize = Size(nub, size.height * .36f)
            if (halo != null) { drawRoundRect(halo, at, body, round, Stroke(line + 3.dp.toPx())); drawRoundRect(halo.copy(alpha = .5f), at, body, round); drawRect(halo, tip - Offset(1.dp.toPx(), 1.5.dp.toPx()), Size(nub + 2.5.dp.toPx(), tipSize.height + 3.dp.toPx())) }
            drawRoundRect(color, at, body, round, Stroke(line)); drawRoundRect(color, tip, tipSize, CornerRadius(1.dp.toPx()))
            val gap = line * 1.8f
            drawRoundRect(fill, Offset(gap, gap), Size(((body.width + line - gap * 2) * full / 100f).coerceAtLeast(2.5.dp.toPx()), size.height - gap * 2), CornerRadius(1.5.dp.toPx()))
        }
    }
}
