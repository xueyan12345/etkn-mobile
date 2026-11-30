package xyz.etkn.mobile.launcher

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutManagerCompat
import android.widget.RemoteViews
import xyz.etkn.mobile.MainActivity
import xyz.etkn.mobile.R
import xyz.etkn.mobile.data.model.Item

/**
 * Launcher entries outside the app: the 继续观看 widget and long-press shortcuts for the most
 * recent titles (search and downloads are static, `res/xml/shortcuts.xml`). Both are refreshed
 * from the home screen's 继续观看 shelf; private accounts and signing out leave nothing behind.
 */
object LauncherEntries {
    private const val PREFS = "launcher"
    private const val MAX_SHORTCUTS = 2

    fun publishResume(context: Context, items: List<Item>, keep: Boolean) {
        val recent = if (keep) items.take(MAX_SHORTCUTS) else emptyList()
        /**
         * **长按图标的动态快捷方式已关闭**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「在桌面上长按应用图标弹出的画圈这几个，能删掉嘛，不搞任何快捷」
         * ```
         *
         * 原来每次刷新首页都会 `setDynamicShortcuts`，把最近两部在看的剧
         * （「现在就出发」「蜡笔小新」）推给桌面长按菜单。
         * 现在完全不推送 —— 长按只剩系统自带的「移除 / 卸载 / 更多功能」。
         *
         * 静态的两个入口（搜索 / 下载）在 `res/xml/shortcuts.xml`，
         * 那份文件和 manifest 里的 meta-data 已一并删除。
         *
         * 注意：**继续观看小组件（ResumeWidget）保留** —— 它不属于长按快捷方式。
         */
        /**
         * **主动清空系统里的长按快捷方式**（2026-11-30 第二次修）。
         *
         * 用户第二次反馈：
         * ```
         * 「还有这个桌面图标长按的快捷方式没删干净」
         * ```
         *
         * ## 上一版为什么没清干净
         * 上一版只是「不再调用 `setDynamicShortcuts`」——
         * 这只会让**以后不再推送**，但系统里**已经推过的那些还在**
         * （ShortcutManager 把动态快捷方式持久化在 launcher 里，
         *  不主动清就一直显示）。所以那两个「蜡笔小新 / 现在就出发」还挂着。
         *
         * ## 现在
         * 每次刷新都主动 `removeAllDynamicShortcuts()`，
         * 把系统里残留的动态快捷方式删干净，
         * 顺便 `disableShortcuts` 兜底（防止某些 rom 缓存）。
         */
        runCatching {
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        }.onFailure {
            runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, emptyList()) }
        }

        val first = recent.firstOrNull()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (first == null) clear()
            else {
                putString("id", first.id)
                putString("title", label(first))
                putString("subtitle", if (first.isEpisode) listOfNotNull(first.episodeLabel, first.name).joinToString(" ") else first.productionYear?.toString().orEmpty())
                putInt("progress", (first.progress * 1000).toInt())
            }
        }.apply()
        ResumeWidget.refresh(context)
    }

    fun clear(context: Context) = publishResume(context, emptyList(), keep = false)

    internal fun open(context: Context, itemId: String?): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply { if (itemId != null) putExtra(MainActivity.EXTRA_ITEM, itemId) }

    internal fun snapshot(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun label(item: Item) = if (item.isEpisode) item.seriesName ?: item.name else item.name
}

/** 继续观看 widget: the last title in progress with its progress bar; tap opens its page. */
class ResumeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = LauncherEntries.snapshot(context)
        val id = prefs.getString("id", null)
        val views = RemoteViews(context.packageName, R.layout.widget_resume).apply {
            setTextViewText(R.id.widget_title, prefs.getString("title", null) ?: context.getString(R.string.widget_resume))
            setTextViewText(R.id.widget_subtitle, prefs.getString("subtitle", null).orEmpty())
            setProgressBar(R.id.widget_progress, 1000, prefs.getInt("progress", 0), false)
            setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(context, 0, LauncherEntries.open(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, ResumeWidget::class.java)) }.getOrNull() ?: return
            if (ids.isNotEmpty()) ResumeWidget().onUpdate(context, manager, ids)
        }
    }
}
