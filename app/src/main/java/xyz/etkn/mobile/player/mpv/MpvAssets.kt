package xyz.etkn.mobile.player.mpv

import `is`.xyz.mpv.Utils
import android.content.Context
import android.system.Os

import java.io.File
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * Files libmpv reads from its config directory: the CA bundle for HTTPS and a CJK subtitle font.
 * libass on Android has no system font lookup, so the system's CJK font is linked (not copied)
 * into a private fonts directory that holds nothing else. Idempotent; call off the main thread
 * when possible (the first call copies the AAR's assets).
 */
internal object MpvAssets {
    @Volatile private var ready = false
    var fontsDir: String? = null
        private set
    var fontFamily: String? = null
        private set

    /**
     * 2026-12-05（字幕字体统一）**实际链接进来的字体文件**。
     *
     * MPV 用 libass 读 fontsDir 里的字体；ExoPlayer 的字幕渲染是另一套，
     * 默认走系统 Sans。两端字体不一致时同一个字幕在两个内核下字宽不同、
     * 换行位置也不同。这里把同一个文件暴露出去，给 Exo 用
     * `Typeface.createFromFile` 直接加载，保证「同一款字」。
     */
    var fontFile: File? = null
        private set

    private val CANDIDATES = listOf(
        "/system/fonts/NotoSansCJK-Regular.ttc" to "Noto Sans CJK SC",
        "/system/fonts/NotoSansSC-Regular.otf" to "Noto Sans SC",
        "/system/fonts/DroidSansFallbackFull.ttf" to "Droid Sans Fallback",
        "/system/fonts/DroidSansFallback.ttf" to "Droid Sans Fallback",
    )

    fun prepare(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            val app = context.applicationContext
            runCatching { Utils.copyAssets(app) }.onFailure { AppLog.e(TAG, "mpv assets", it) }
            runCatching { linkFont(File(app.filesDir, "mpv-fonts")) }.onFailure { AppLog.e(TAG, "subtitle font", it) }
            ready = true
        }
    }

    private fun linkFont(dir: File) {
        val (path, family) = CANDIDATES.firstOrNull { File(it.first).canRead() }
            ?: File("/system/fonts").listFiles()?.firstOrNull { it.name.contains("CJK", ignoreCase = true) }?.let { it.path to null }
            ?: return
        dir.mkdirs()
        val source = File(path)
        val link = File(dir, source.name)
        dir.listFiles()?.filter { it.name != link.name }?.forEach { it.delete() }
        if (!link.exists()) Os.symlink(source.path, link.path)
        fontsDir = dir.path
        fontFamily = family
        fontFile = link
    }

    /** ExoPlayer 侧的字幕字体（与 MPV 同一个文件；读不到返回 null 走系统默认）。 */
    fun subtitleTypeface(): android.graphics.Typeface? =
        fontFile?.takeIf { it.canRead() }
            ?.let { runCatching { android.graphics.Typeface.createFromFile(it) }.getOrNull() }

    private const val TAG = "ETKN-Mpv"
}
