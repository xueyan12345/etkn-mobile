package xyz.etkn.mobile.music

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * 2026-12-03（#345）**给系统 MediaSession 用的本地封面缓存**。
 *
 * ## 为什么需要它
 *
 * 系统（ColorOS 状态栏 / 控制中心 / 锁屏 / MediaDataManager）拿到
 * `MediaMetadata.artworkUri` 后会**自己去下载**这张图。
 *
 * 实测日志（一次冷启动，40 秒）：
 * ```
 * 87 次  GET /api/tv/Items/item-25517/Images/Primary?maxWidth=640
 * 进程   4911(SystemUI) + 13328(MediaDataManager)
 * 流量   启动瞬间 8818~9100 KB/s
 * ```
 *
 * 更糟的是：歌词每换一行都会 `replaceMediaItem` 重发 metadata，
 * 系统每收到一次就**重新下载一遍封面** —— 一首歌能拉上百次。
 *
 * ## 做法
 *
 * ```
 * 第一次：把远程封面下载到 filesDir/sessionart/<itemId>.jpg
 * 之后  ：artworkUri 给 file:// 路径
 * ```
 * 系统读本地文件，零网络请求；即使 metadata 刷一百次也不耗流量。
 *
 * 注意这只是给**系统会话**用的副本，App 内的封面仍走 Coil（有自己的磁盘缓存
 * `cacheDir/artwork`），两套互不干扰。
 */
object SessionArtwork {

    /** 单张上限：超过就不缓存（避免把超大原图塞进会话）。 */
    private const val MAX_BYTES = 2L * 1024 * 1024

    /** 只保留最近 N 张，防止无限增长（一首歌一个文件，正常几十 KB）。 */
    private const val KEEP = 40

    /** 单线程足够（一次只存一张，几十 KB）；复用避免每次调用都新建线程池。 */
    private val worker = java.util.concurrent.ThreadPoolExecutor(
        1,
        1,
        30L,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue(),
    )

    private fun dir(context: Context): File =
        File(context.filesDir, "sessionart").apply { if (!exists()) mkdirs() }

    private fun fileOf(context: Context, itemId: String): File =
        File(dir(context), itemId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")

    /** 已经有本地文件就直接给 file://，没有返回 null（调用方退回远程 URI）。 */
    fun local(context: Context, itemId: String): Uri? {
        if (itemId.isBlank()) return null
        val f = fileOf(context, itemId)
        val hit = f.exists() && f.length() > 0
        android.util.Log.i("ETKN-Artwork", "local item=$itemId hit=$hit file=${f.absolutePath} len=${if (hit) f.length() else 0}")
        return if (hit) Uri.fromFile(f) else null
    }

    /**
     * 后台把远程封面存成本地文件；失败静默（不影响播放）。
     *
     * 用独立线程：调用点在主线程（构建 MediaItem 时），
     * `execute()` 是阻塞的，直接跑会卡 UI。
     *
     * 参数用完整包名 `okhttp3.OkHttpClient`，不在文件头 import ——
     * 上一版就是漏了 import 导致整模块编译失败。
     */
    fun prefetch(context: Context, itemId: String, url: String?, client: okhttp3.OkHttpClient) {
        if (itemId.isBlank() || url.isNullOrBlank()) return
        if (local(context, itemId) != null) return
        val app = context.applicationContext
        worker.execute { doPrefetch(app, itemId, url, client) }
    }

    private fun doPrefetch(context: Context, itemId: String, url: String, client: okhttp3.OkHttpClient) {
        val f = fileOf(context, itemId)
        if (f.exists() && f.length() > 0) return
        runCatching {
            val req = okhttp3.Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                android.util.Log.i("ETKN-Artwork", "prefetch item=$itemId code=${resp.code} len=${resp.body?.contentLength()}")
                if (!resp.isSuccessful) return@use
                val body = resp.body ?: return@use
                if (body.contentLength() > MAX_BYTES) return@use
                val bytes = body.bytes()
                if (bytes.size > MAX_BYTES) return@use
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeBytes(bytes)
                val ok = tmp.renameTo(f)
                android.util.Log.i("ETKN-Artwork", "saved item=$itemId bytes=${bytes.size} ok=$ok path=${f.absolutePath}")
                trim(context)
            }
        }
    }

    /** 只留最近 KEEP 张，按修改时间淘汰最旧的。 */
    private fun trim(context: Context) {
        runCatching {
            val files = dir(context).listFiles()?.filter { it.isFile } ?: return
            if (files.size <= KEEP) return
            files.sortedByDescending { it.lastModified() }
                .drop(KEEP)
                .forEach { it.delete() }
        }
    }
}
