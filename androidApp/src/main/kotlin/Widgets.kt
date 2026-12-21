package com.streamlah.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import com.streamlah.HomeWidgets
import com.streamlah.showWidgetSetup
import com.streamlah.WidgetShelf
import com.streamlah.WidgetShows
import com.streamlah.WidgetTitle

/** The person's accent where the app never said one: Lime. */
private const val LIME = 0xFFC7F24A.toInt()

/** A widget's own choices, kept with its id on this device ([WidgetSetupActivity]). */
private class Chosen(val shows: WidgetShows, val posters: Boolean, val clear: Boolean)
private fun chosen(c: Context, id: Int) = c.getSharedPreferences("widgets", Context.MODE_PRIVATE).let { p ->
    Chosen(WidgetShows.entries.getOrNull(p.getInt("shows$id", 0)) ?: WidgetShows.All, p.getBoolean("posters$id", true), p.getBoolean("clear$id", false))
}

private fun opening(c: Context, code: Int, fill: Intent.() -> Unit = {}): PendingIntent =
    PendingIntent.getActivity(c, code, Intent(c, HomeActivity::class.java).apply { action = Intent.ACTION_MAIN; addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP); fill() },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

/** How far, as a thin bar: the track, and the accent as far as it has come. */
private fun bar(part: Float, accent: Int, w: Int = 240, h: Int = 8): Bitmap {
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0x55808080; c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, p)
    if (part > 0f) { p.color = accent; c.drawRoundRect(RectF(0f, 0f, maxOf(h.toFloat(), w * part), h.toFloat()), h / 2f, h / 2f, p) }
    return b
}

/** [pic] with how far drawn over its foot, as Home's cards have it. */
private fun barred(pic: Bitmap, part: Float, accent: Int): Bitmap {
    val out = pic.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out); val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val h = out.height * .035f; val m = out.width * .05f; val y = out.height - m - h
    p.color = 0x66FFFFFF; c.drawRoundRect(RectF(m, y, out.width - m, y + h), h, h, p)
    if (part > 0f) { p.color = accent; c.drawRoundRect(RectF(m, y, m + maxOf(h, (out.width - 2 * m) * part), y + h), h, h, p) }
    return out
}

/**
 * The home screen's Continue widget: what is being watched and read, newest first, a tap going on where it was left. Small
 * (one title), wide (a row of three or four) and tall (a list of four), as it is sized. What it shows comes from the app
 * ([HomeWidgets.shelf]), kept for it: never a private space's, nor anything NSFW.
 */
class ContinueWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) } }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, options: Bundle) { draw(c, m, id) }
    override fun onDeleted(c: Context, ids: IntArray) {
        c.getSharedPreferences("widgets", Context.MODE_PRIVATE).edit().apply { ids.forEach { remove("shows$it"); remove("posters$it"); remove("clear$it") } }.apply()
    }

    private enum class Kind(val layout: Int, val slots: Int, val tall: Boolean, val head: Boolean) {
        Small(R.layout.widget_continue_small, 1, false, false), Wide(R.layout.widget_continue_wide, 3, false, true),
        Wider(R.layout.widget_continue_wider, 4, false, true), Tall(R.layout.widget_continue_tall, 4, true, true)
    }

    companion object {
        private val cards = intArrayOf(R.id.w_c0, R.id.w_c1, R.id.w_c2, R.id.w_c3)
        private val pics = intArrayOf(R.id.w_p0, R.id.w_p1, R.id.w_p2, R.id.w_p3)
        private val names = intArrayOf(R.id.w_n0, R.id.w_n1, R.id.w_n2, R.id.w_n3)
        private val lines = intArrayOf(R.id.w_l0, R.id.w_l1, R.id.w_l2, R.id.w_l3)
        private val bars = intArrayOf(R.id.w_b0, R.id.w_b1, R.id.w_b2, R.id.w_b3)

        /** Every Continue widget drawn again: what the app keeps for them changed. */
        fun all(c: Context) = runCatching {
            val m = AppWidgetManager.getInstance(c) ?: return@runCatching
            m.getAppWidgetIds(ComponentName(c, ContinueWidget::class.java)).forEach { draw(c, m, it) }
        }

        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val shelf = HomeWidgets.shelf(c); val o = chosen(c, id)
            val shown = shelf?.titles.orEmpty().filter { o.shows == WidgetShows.All || it.reading == (o.shows == WidgetShows.Reading) }
            // Each picture made once, and the same one in each size's layout (Android sends one of each).
            val made = HashMap<String, Bitmap?>()
            fun views(k: Kind, pictures: Boolean) = build(c, id, k, shelf, shown, o, if (pictures && o.posters) made else null)
            fun all(pictures: Boolean) = if (Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(
                SizeF(100f, 100f) to views(Kind.Small, pictures), SizeF(180f, 100f) to views(Kind.Wide, pictures),
                SizeF(300f, 100f) to views(Kind.Wider, pictures), SizeF(180f, 230f) to views(Kind.Tall, pictures)))
            else m.getAppWidgetOptions(id).let { b ->
                val w = b.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH); val h = b.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                views(if (w in 1..179) Kind.Small else if (h >= 230) Kind.Tall else if (w >= 300) Kind.Wider else Kind.Wide, pictures)
            }
            // Too much for the home screen to be sent at once: the words alone.
            runCatching { m.updateAppWidget(id, all(true)) }.onFailure { runCatching { m.updateAppWidget(id, all(false)) } }
        }

        private fun build(c: Context, id: Int, k: Kind, shelf: WidgetShelf?, shown: List<WidgetTitle>, o: Chosen, made: HashMap<String, Bitmap?>?): RemoteViews {
            val v = RemoteViews(c.packageName, k.layout)
            val words = shelf?.words.orEmpty(); val accent = shelf?.accent ?: LIME
            v.setInt(R.id.w_root, "setBackgroundResource", if (o.clear) R.drawable.widget_ground_clear else R.drawable.widget_ground)
            val open = opening(c, id * 16 + 15)
            if (k.head) {
                v.setTextViewText(R.id.w_heading, when (o.shows) { WidgetShows.All -> words["continue"] ?: "Watching and reading"; WidgetShows.Watching -> words["watching"] ?: "Keep watching"; WidgetShows.Reading -> words["reading"] ?: "Keep reading" })
                v.setTextViewText(R.id.w_open, (words["open"] ?: "Open") + if (shelf?.rtl == true) " ‹" else " ›")
                v.setOnClickPendingIntent(R.id.w_head, open)
            }
            v.setViewVisibility(R.id.w_empty, if (shown.isEmpty()) View.VISIBLE else View.GONE)
            v.setViewVisibility(R.id.w_cards, if (shown.isEmpty()) View.GONE else View.VISIBLE)
            if (shown.isEmpty()) { v.setTextViewText(R.id.w_empty, words["none"] ?: "Nothing to continue"); v.setOnClickPendingIntent(R.id.w_empty, open) }
            for (i in 0 until k.slots) {
                val t = shown.getOrNull(i)
                // An empty place in a row keeps its room, so the cards stay the same size; in a list it goes.
                v.setViewVisibility(cards[i], if (t != null) View.VISIBLE else if (k.tall) View.GONE else View.INVISIBLE)
                if (t == null) continue
                v.setTextViewText(names[i], t.name)
                v.setTextViewText(lines[i], t.lines.joinToString("  ·  "))
                val pic = made?.let { mm -> val key = "${t.key}|${k.tall}"; if (key in mm) mm[key] else HomeWidgets.picture(c, t, k.tall)?.let { if (k.tall) it else barred(it, t.part, accent) }.also { mm[key] = it } }
                if (pic != null) v.setImageViewBitmap(pics[i], pic)
                v.setViewVisibility(pics[i], if (pic != null) View.VISIBLE else View.GONE)
                // How far: over the picture's foot, else beneath the words.
                val under = k.tall || pic == null
                v.setViewVisibility(bars[i], if (under) View.VISIBLE else View.GONE)
                if (under) v.setImageViewBitmap(bars[i], bar(t.part, accent))
                v.setOnClickPendingIntent(cards[i], opening(c, id * 16 + i) { putExtra(HomeWidgets.RESUME, t.key) })
            }
            return v
        }
    }
}

/**
 * The home screen's Music widget: the song playing (or last played), its picture, and Previous, Play or Pause, and Next,
 * pressed as the notification's are. With nothing in the player a tap opens the app on Music.
 */
class MusicWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) } }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, options: Bundle) { draw(c, m, id) }
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == PRESS) { if (!HomeWidgets.press(intent.getStringExtra("what").orEmpty())) all(c); return }
        super.onReceive(c, intent)
    }

    companion object {
        private const val PRESS = "com.streamlah.widget.PRESS"
        fun all(c: Context) = runCatching {
            val m = AppWidgetManager.getInstance(c) ?: return@runCatching
            m.getAppWidgetIds(ComponentName(c, MusicWidget::class.java)).forEach { draw(c, m, it) }
        }

        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val now = HomeWidgets.music(c); val shelf = HomeWidgets.shelf(c)
            fun views(wide: Boolean) = build(c, id, wide, now, shelf)
            val v = if (Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(SizeF(100f, 100f) to views(false), SizeF(200f, 40f) to views(true), SizeF(250f, 110f) to views(true)))
                else views(m.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).let { it == 0 || it >= 200 })
            runCatching { m.updateAppWidget(id, v) }
        }

        private fun press(c: Context, id: Int, what: String, code: Int) = PendingIntent.getBroadcast(c, id * 8 + code,
            Intent(c, MusicWidget::class.java).setAction(PRESS).putExtra("what", what).setData(android.net.Uri.parse("streamlah-widget://music/$id/$what")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun build(c: Context, id: Int, wide: Boolean, now: HomeWidgets.Music?, shelf: WidgetShelf?): RemoteViews {
            val v = RemoteViews(c.packageName, if (wide) R.layout.widget_music_wide else R.layout.widget_music_small)
            val words = shelf?.words.orEmpty()
            val music = opening(c, id * 8 + 7) { putExtra(HomeWidgets.MUSIC, true) }
            v.setTextViewText(R.id.m_title, now?.title ?: words["silent"] ?: "Nothing playing")
            v.setTextViewText(R.id.m_artist, now?.artist ?: words["music"] ?: "Music")
            if (now?.art != null) v.setImageViewBitmap(R.id.m_art, now.art) else v.setImageViewResource(R.id.m_art, R.mipmap.ic_launcher)
            v.setInt(R.id.m_disc, "setColorFilter", shelf?.accent ?: LIME)
            val playing = now?.playing == true
            v.setImageViewResource(R.id.m_icon, if (playing) R.drawable.widget_pause else R.drawable.widget_play)
            v.setContentDescription(R.id.m_icon, if (playing) words["pause"] ?: "Pause" else words["play"] ?: "Play")
            v.setContentDescription(R.id.m_prev, words["previous"] ?: "Previous song"); v.setContentDescription(R.id.m_next, words["next"] ?: "Next song")
            v.setOnClickPendingIntent(R.id.m_root, music)
            // In the player: its buttons. Else Play opens the app on Music, and there is nothing to go back or on to.
            val here = now?.here == true
            v.setOnClickPendingIntent(R.id.m_play, if (here) press(c, id, "toggle", 0) else music)
            val steps = here && now?.live != true
            v.setViewVisibility(R.id.m_prev, if (steps) View.VISIBLE else View.GONE); v.setViewVisibility(R.id.m_next, if (steps) View.VISIBLE else View.GONE)
            if (steps) { v.setOnClickPendingIntent(R.id.m_prev, press(c, id, "previous", 1)); v.setOnClickPendingIntent(R.id.m_next, press(c, id, "next", 2)) }
            return v
        }
    }
}

/**
 * A Continue widget's choices (what it shows, posters, a see-through ground), as it is put on the home screen and, from
 * Android 12, when it is changed: the app's own page ([WidgetSetup]), in its looks and language.
 */
class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Left without Done: a new widget isn't put on the home screen.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val was = chosen(this, id)
        enableEdgeToEdge()
        showWidgetSetup(was.shows, was.posters, was.clear) { shows, posters, clear ->
            getSharedPreferences("widgets", MODE_PRIVATE).edit().putInt("shows$id", shows.ordinal).putBoolean("posters$id", posters).putBoolean("clear$id", clear).apply()
            ContinueWidget.draw(this, AppWidgetManager.getInstance(this), id)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }
    }
}
