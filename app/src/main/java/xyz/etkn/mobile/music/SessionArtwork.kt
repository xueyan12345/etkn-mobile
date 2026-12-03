package xyz.etkn.mobile.music

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 2026-12-03（#346）**系统 MediaSession 的音乐封面：本地文件 + content://**
 *
 * ## 为什么
 *
 * 系统（状态栏/控制中心/锁屏/通知）拿到 `artworkUri` 后**自己去加载**。
 * 如果给的是 https 地址，它会走网络；实测冷启动一秒内并发拉同一张图 36 次。
 *
 * ## 为什么不能用 file://
 *
 * 系统是独立进程，Android 7.0+ 禁止它读本 App 私有目录。
 * 实测：`loadBitmapFromUri file://...` → `SecurityException`
 * → 系统回退去下载远程图（白改一轮）。
 *
 * `content://` 由本 App 的 FileProvider 提供字节，是官方认可的方式。
 *
 * ## 生命周期
 *
 * ```
 * 第一次（本地没有）：下载一张（约 90KB）→ 存盘 → 返回 content://
 * 之后（本地有）    ：直接返回 content://，零网络
 * ```
 *
 * FileProvider 声明见 `res/xml/update_paths.xml` 的 `files-path sessionart`。
 */
object SessionArtwork {

    private const val TAG = "ETKN-Artwork"

    /** 单张上限，超过不缓存。 */
    private const val MAX_BYTES = 2L * 1024 * 1024

    /** 保留上限：覆盖全库 600 首（每张约 90KB，合计约 54MB）。 */
    private const val KEEP = 800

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

    /** 本地有就返回 content://，没有返回 null。**
     *
     * 只查文件，不发网络 —— 供构建播放队列（几百首）时调用。
     */
    fun cachedUri(context: Context, itemId: String): Uri? {
        if (itemId.isBlank()) return null
        val f = fileOf(context, itemId)
        if (!f.exists() || f.length() <= 0) return null
        return runCatching {
            FileProvider.getUriForFile(context, context.packageName + ".updates", f)
        }.onFailure {
            android.util.Log.w(TAG, "FileProvider 失败 item=$itemId", it)
        }.getOrNull()
    }

    /**
     * 本地有就返回 content://；没有就**同步下载一次**再返回（只给「当前这一首」用）。
     *
     * 阻塞上限约 1~2 秒（一张 90KB）。启动恢复只涉及一首，代价可接受；
     * 换来的是系统一次都不走网络。
     */
    fun ensureUri(context: Context, itemId: String, remoteUrl: String?, client: okhttp3.OkHttpClient): Uri? {
        cachedUri(context, itemId)?.let { return it }
        if (remoteUrl.isNullOrBlank()) return null
        download(context.applicationContext, itemId, remoteUrl, client)
        return cachedUri(context, itemId)
    }

    /** 后台存一份（切歌时调用）。 */
    fun prefetch(context: Context, itemId: String, remoteUrl: String?, client: okhttp3.OkHttpClient) {
        if (itemId.isBlank() || remoteUrl.isNullOrBlank()) return
        if (cachedUri(context, itemId) != null) return
        val app = context.applicationContext
        worker.execute { download(app, itemId, remoteUrl, client) }
    }

    private fun download(context: Context, itemId: String, url: String, client: okhttp3.OkHttpClient) {
        val f = fileOf(context, itemId)
        if (f.exists() && f.length() > 0) return
        runCatching {
            val req = okhttp3.Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val bytes = resp.body?.bytes() ?: return@use
                if (bytes.isEmpty() || bytes.size > MAX_BYTES) return@use
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) {
                    tmp.delete()
                    return@use
                }
                android.util.Log.i(TAG, "saved item=$itemId bytes=${bytes.size}")
                trim(context)
            }
        }.onFailure { android.util.Log.w(TAG, "下载失败 item=$itemId", it) }
    }

    private fun trim(context: Context) {
        runCatching {
            val files = dir(context).listFiles()?.filter { it.isFile } ?: return
            if (files.size <= KEEP) return
            files.sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        }
    }
}
