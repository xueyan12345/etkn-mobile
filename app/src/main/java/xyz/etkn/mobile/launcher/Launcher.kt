package xyz.etkn.mobile.launcher

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import xyz.etkn.mobile.MainActivity
import xyz.etkn.mobile.R
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.player.PlayerActivity
import xyz.etkn.mobile.player.PlayerLauncher
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/** One row persisted for the home-screen widgets. */
internal data class WidgetEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val progress: Int,
    val type: String,
    val seriesId: String,
    val seasonId: String,
    val positionMs: Long,
    val imageUrl: String,
)

/**
 * Launcher entries outside the app: the 继续观看 widgets (双卡 / 单卡) and long-press shortcuts for
 * the most recent titles (search and downloads are static, `res/xml/shortcuts.xml`). Both are
 * refreshed from the home screen's 继续观看 shelf; private accounts and signing out leave nothing
 * behind.
 */
object LauncherEntries {
    private const val PREFS = "launcher"
    private const val KEY_ITEMS = "items_json"
    internal const val KEY_DUO_PAGE = "duo_page"
    internal const val KEY_SINGLE_INDEX = "single_index"
    private const val MAX_WIDGET_ITEMS = 12
    private const val THUMB_W = 320
    private const val THUMB_H = 180
    private const val THUMB_DIR = "widget_thumbs"

    const val ACTION_WIDGET_SINGLE_PREV = "xyz.etkn.mobile.WIDGET_SINGLE_PREV"
    const val ACTION_WIDGET_SINGLE_NEXT = "xyz.etkn.mobile.WIDGET_SINGLE_NEXT"

    fun publishResume(context: Context, items: List<Item>, keep: Boolean) {
        /**
         * **长按图标的动态快捷方式已关闭**（2026-11-30）。
         *
         * 原来每次刷新首页都会 `setDynamicShortcuts`，把最近两部在看的剧推给桌面长按菜单。
         * 现在完全不推送 —— 每次刷新都主动 `removeAllDynamicShortcuts()`，把系统里残留的
         * 动态快捷方式删干净。**继续观看小组件保留** —— 它不属于长按快捷方式。
         */
        runCatching {
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        }.onFailure {
            runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, emptyList()) }
        }

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!keep) {
            prefs.edit().clear().apply()
            val dir = File(context.cacheDir, THUMB_DIR)
            runCatching { dir.listFiles()?.forEach { it.delete() } }
            ContinueDuoWidget.refresh(context)
            ContinueSingleWidget.refresh(context)
            return
        }

        val entries = items.take(MAX_WIDGET_ITEMS).map { item -> toEntry(context, item) }
        val json = JSONArray()
        entries.forEach { e ->
            json.put(
                JSONObject()
                    .put("id", e.id)
                    .put("title", e.title)
                    .put("subtitle", e.subtitle)
                    .put("progress", e.progress)
                    .put("type", e.type)
                    .put("seriesId", e.seriesId)
                    .put("seasonId", e.seasonId)
                    .put("positionMs", e.positionMs)
                    .put("imageUrl", e.imageUrl),
            )
        }
        prefs.edit().putString(KEY_ITEMS, json.toString()).apply()

        // Show text/progress + placeholders immediately, then fetch missing thumbnails.
        ContinueDuoWidget.refresh(context)
        ContinueSingleWidget.refresh(context)
        downloadThumbs(context, entries)
    }

    fun clear(context: Context) = publishResume(context, emptyList(), keep = false)

    internal fun open(context: Context, itemId: String?): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply { if (itemId != null) putExtra(MainActivity.EXTRA_ITEM, itemId) }

    internal fun snapshot(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun playIntent(context: Context, entry: WidgetEntry): Intent =
        Intent(context, PlayerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(PlayerLauncher.EXTRA_ITEM, entry.id)
            .putExtra(PlayerLauncher.EXTRA_TYPE, entry.type)
            .putExtra(PlayerLauncher.EXTRA_SERIES, entry.seriesId.ifEmpty { null })
            .putExtra(PlayerLauncher.EXTRA_SEASON, entry.seasonId.ifEmpty { null })
            .putExtra(PlayerLauncher.EXTRA_RESUME, true)
            .putExtra(PlayerLauncher.EXTRA_START_MS, entry.positionMs)
            .putExtra(PlayerLauncher.EXTRA_FROM_WIDGET, true)

    internal fun loadEntries(context: Context): List<WidgetEntry> {
        val raw = snapshot(context).getString(KEY_ITEMS, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<WidgetEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                WidgetEntry(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle"),
                    progress = o.optInt("progress"),
                    type = o.optString("type"),
                    seriesId = o.optString("seriesId"),
                    seasonId = o.optString("seasonId"),
                    positionMs = o.optLong("positionMs"),
                    imageUrl = o.optString("imageUrl"),
                ),
            )
        }
        return out
    }

    internal fun thumbFile(context: Context, id: String): File = File(File(context.cacheDir, THUMB_DIR), "$id.png")

    internal fun decodeThumb(context: Context, id: String): Bitmap? {
        val f = thumbFile(context, id)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    private fun toEntry(context: Context, item: Item): WidgetEntry {
        val session = context.graph.sessions.current
        val images = session?.let { context.graph.images(it) }
        val url = images?.let { img ->
            runCatching { img.landscape(item, 480) ?: img.poster(item, 480) }.getOrNull()
        }.orEmpty()
        val pct = "${(item.progress * 100f).roundToInt()}%"
        val subtitle = if (item.isEpisode) {
            listOfNotNull(item.episodeLabel, pct).joinToString("  ")
        } else {
            listOfNotNull(item.productionYear?.toString(), pct).joinToString("  ")
        }
        return WidgetEntry(
            id = item.id,
            title = label(item),
            subtitle = subtitle,
            progress = (item.progress * 1000).toInt().coerceIn(0, 1000),
            type = item.type,
            seriesId = item.seriesId ?: if (item.isSeries) item.id else "",
            seasonId = item.seasonId ?: if (item.isSeason) item.id else "",
            positionMs = item.positionMs,
            imageUrl = url,
        )
    }

    private fun label(item: Item) = if (item.isEpisode) item.seriesName ?: item.name else item.name

    private fun downloadThumbs(context: Context, entries: List<WidgetEntry>) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val dir = File(app.cacheDir, THUMB_DIR).apply { mkdirs() }
                val http = app.graph.http.images
                for (e in entries) {
                    val f = File(dir, "${e.id}.png")
                    if (f.exists() && f.length() > 0) continue
                    if (e.imageUrl.isEmpty()) continue
                    runCatching {
                        val req = Request.Builder().url(e.imageUrl).build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val stream = resp.body?.byteStream() ?: return@use
                            val bmp = BitmapFactory.decodeStream(stream) ?: return@use
                            val out = cropRound(bmp, THUMB_W, THUMB_H, 24f)
                            FileOutputStream(f).use { os ->
                                out.compress(Bitmap.CompressFormat.PNG, 100, os)
                            }
                        }
                    }
                }
                val keep = entries.map { it.id }.toSet()
                dir.listFiles()?.forEach { file ->
                    if (file.nameWithoutExtension !in keep) file.delete()
                }
            }
            ContinueDuoWidget.refresh(app)
            ContinueSingleWidget.refresh(app)
        }
    }

    private fun cropRound(src: Bitmap, w: Int, h: Int, radius: Float): Bitmap {
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (src.width * scale).roundToInt().coerceAtLeast(w)
        val sh = (src.height * scale).roundToInt().coerceAtLeast(h)
        val scaled = Bitmap.createScaledBitmap(src, sw, sh, true)
        val x = ((sw - w) / 2).coerceAtLeast(0)
        val y = ((sh - h) / 2).coerceAtLeast(0)
        val crop = Bitmap.createBitmap(scaled, x, y, w, h)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(crop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, paint)
        return out
    }
}

/** 继续观看（双卡）4×1 widget: two 16:9 cards side by side + a › pager. */
class ContinueDuoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val entries = LauncherEntries.loadEntries(context)
        val prefs = LauncherEntries.snapshot(context)
        val pages = (entries.size + 2) / 3
        val page = if (pages > 0) prefs.getInt(LauncherEntries.KEY_DUO_PAGE, 0).coerceIn(0, pages - 1) else 0
        val views = build(context, entries, page, pages)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_PREV_PAGE || intent.action == ACTION_NEXT_PAGE) {
            val entries = LauncherEntries.loadEntries(context)
            val pages = (entries.size + 2) / 3
            if (pages > 0) {
                val prefs = LauncherEntries.snapshot(context)
                val cur = prefs.getInt(LauncherEntries.KEY_DUO_PAGE, 0).coerceIn(0, pages - 1)
                val page = if (intent.action == ACTION_PREV_PAGE) {
                    (cur - 1).coerceAtLeast(0)
                } else {
                    (cur + 1).coerceAtMost((pages - 1).coerceAtLeast(0))
                }
                prefs.edit().putInt(LauncherEntries.KEY_DUO_PAGE, page).apply()
                refresh(context)
            }
            return
        }
        super.onReceive(context, intent)
    }

    private fun build(context: Context, entries: List<WidgetEntry>, page: Int, pages: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_continue_duo)
        val first = entries.getOrNull(page * 3)
        val second = entries.getOrNull(page * 3 + 1)
        val third = entries.getOrNull(page * 3 + 2)

        fun bindSlot(slot: Int, imgId: Int, titleId: Int, progressId: Int, entry: WidgetEntry?, requestOffset: Int) {
            if (entry == null) {
                views.setViewVisibility(slot, android.view.View.INVISIBLE)
                return
            }
            views.setViewVisibility(slot, android.view.View.VISIBLE)
            views.setTextViewText(titleId, entry.title)
            views.setProgressBar(progressId, 1000, entry.progress, false)
            val bmp = LauncherEntries.decodeThumb(context, entry.id)
            if (bmp != null) {
                views.setImageViewBitmap(imgId, bmp)
            } else {
                views.setImageViewResource(imgId, R.drawable.widget_poster_placeholder)
            }
            val pi = PendingIntent.getActivity(
                context,
                entry.id.hashCode() + requestOffset,
                LauncherEntries.playIntent(context, entry),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(slot, pi)
        }

        if (entries.isEmpty()) {
            // Empty state: title on slot 0, hide slot 1 & pager; tap opens the app.
            views.setViewVisibility(R.id.duo_slot_0, android.view.View.VISIBLE)
            views.setTextViewText(R.id.duo_title_0, context.getString(R.string.widget_resume))
            views.setProgressBar(R.id.duo_progress_0, 1000, 0, false)
            views.setImageViewResource(R.id.duo_img_0, R.drawable.widget_poster_placeholder)
            views.setOnClickPendingIntent(
                R.id.widget_duo_root,
                PendingIntent.getActivity(
                    context,
                    4100,
                    LauncherEntries.open(context, null),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            views.setViewVisibility(R.id.duo_slot_1, android.view.View.GONE)
            views.setViewVisibility(R.id.duo_slot_2, android.view.View.GONE)
            views.setViewVisibility(R.id.duo_next_btn, android.view.View.GONE)
            views.setViewVisibility(R.id.duo_prev_btn, android.view.View.GONE)
            return views
        }

        bindSlot(R.id.duo_slot_0, R.id.duo_img_0, R.id.duo_title_0, R.id.duo_progress_0, first, 0)
        bindSlot(R.id.duo_slot_1, R.id.duo_img_1, R.id.duo_title_1, R.id.duo_progress_1, second, 1)
        bindSlot(R.id.duo_slot_2, R.id.duo_img_2, R.id.duo_title_2, R.id.duo_progress_2, third, 2)

        if (pages <= 1) {
            views.setViewVisibility(R.id.duo_next_btn, android.view.View.GONE)
        } else if (page < pages - 1) {
            views.setViewVisibility(R.id.duo_next_btn, android.view.View.VISIBLE)
            val next = PendingIntent.getBroadcast(
                context,
                4201,
                Intent(context, ContinueDuoWidget::class.java)
                    .setAction(ACTION_NEXT_PAGE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.duo_next_btn, next)
        } else {
            views.setViewVisibility(R.id.duo_next_btn, android.view.View.GONE)
        }

        if (page > 0) {
            views.setViewVisibility(R.id.duo_prev_btn, android.view.View.VISIBLE)
            val prev = PendingIntent.getBroadcast(
                context,
                4202,
                Intent(context, ContinueDuoWidget::class.java)
                    .setAction(ACTION_PREV_PAGE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.duo_prev_btn, prev)
        } else {
            views.setViewVisibility(R.id.duo_prev_btn, android.view.View.GONE)
        }
        return views
    }

    companion object {
        const val ACTION_PREV_PAGE = "xyz.etkn.mobile.WIDGET_DUO_PREV"
        const val ACTION_NEXT_PAGE = "xyz.etkn.mobile.WIDGET_DUO_NEXT"

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, ContinueDuoWidget::class.java)) }.getOrNull() ?: return
            if (ids.isNotEmpty()) ContinueDuoWidget().onUpdate(context, manager, ids)
        }
    }
}

/** 继续观看（单卡）4×1 widget: one 16:9 cover + title/subtitle/progress + ‹ play ›. */
class ContinueSingleWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val entries = LauncherEntries.loadEntries(context)
        val index = if (entries.isEmpty()) 0 else LauncherEntries.snapshot(context).getInt(LauncherEntries.KEY_SINGLE_INDEX, 0).coerceIn(0, entries.lastIndex)
        val views = build(context, entries, index)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == LauncherEntries.ACTION_WIDGET_SINGLE_PREV || action == LauncherEntries.ACTION_WIDGET_SINGLE_NEXT) {
            val entries = LauncherEntries.loadEntries(context)
            if (entries.isNotEmpty()) {
                val prefs = LauncherEntries.snapshot(context)
                val cur = prefs.getInt(LauncherEntries.KEY_SINGLE_INDEX, 0).coerceIn(0, entries.lastIndex)
                val next = if (action == LauncherEntries.ACTION_WIDGET_SINGLE_PREV) {
                    (cur - 1 + entries.size) % entries.size
                } else {
                    (cur + 1) % entries.size
                }
                prefs.edit().putInt(LauncherEntries.KEY_SINGLE_INDEX, next).apply()
                refresh(context)
            }
            return
        }
        super.onReceive(context, intent)
    }

    private fun build(context: Context, entries: List<WidgetEntry>, index: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_continue_single)
        if (entries.isEmpty()) {
            views.setTextViewText(R.id.single_title, context.getString(R.string.widget_resume))
            views.setTextViewText(R.id.single_subtitle, "打开 OSM 开始追剧")
            views.setProgressBar(R.id.single_progress, 1000, 0, false)
            views.setImageViewResource(R.id.single_img, R.drawable.widget_poster_placeholder)
            views.setViewVisibility(R.id.single_prev_btn, android.view.View.GONE)
            views.setViewVisibility(R.id.single_next_btn, android.view.View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_single_root,
                PendingIntent.getActivity(
                    context,
                    5100,
                    LauncherEntries.open(context, null),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            return views
        }

        val e = entries[index]
        views.setTextViewText(R.id.single_title, e.title)
        views.setTextViewText(R.id.single_subtitle, e.subtitle)
        views.setProgressBar(R.id.single_progress, 1000, e.progress, false)
        val bmp = LauncherEntries.decodeThumb(context, e.id)
        if (bmp != null) {
            views.setImageViewBitmap(R.id.single_img, bmp)
        } else {
            views.setImageViewResource(R.id.single_img, R.drawable.widget_poster_placeholder)
        }

        val play = PendingIntent.getActivity(
            context,
            e.id.hashCode() + 0x2000,
            LauncherEntries.playIntent(context, e),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        views.setOnClickPendingIntent(R.id.single_img, play)
        views.setOnClickPendingIntent(R.id.single_info, play)
        views.setOnClickPendingIntent(R.id.single_play_btn, play)

        if (entries.size <= 1) {
            views.setViewVisibility(R.id.single_prev_btn, android.view.View.GONE)
            views.setViewVisibility(R.id.single_next_btn, android.view.View.GONE)
        } else {
            views.setViewVisibility(R.id.single_prev_btn, android.view.View.VISIBLE)
            views.setViewVisibility(R.id.single_next_btn, android.view.View.VISIBLE)
            views.setOnClickPendingIntent(
                R.id.single_prev_btn,
                PendingIntent.getBroadcast(
                    context,
                    5201,
                    Intent(context, ContinueSingleWidget::class.java)
                        .setAction(LauncherEntries.ACTION_WIDGET_SINGLE_PREV),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            views.setOnClickPendingIntent(
                R.id.single_next_btn,
                PendingIntent.getBroadcast(
                    context,
                    5202,
                    Intent(context, ContinueSingleWidget::class.java)
                        .setAction(LauncherEntries.ACTION_WIDGET_SINGLE_NEXT),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        return views
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, ContinueSingleWidget::class.java)) }.getOrNull() ?: return
            if (ids.isNotEmpty()) ContinueSingleWidget().onUpdate(context, manager, ids)
        }
    }
}
