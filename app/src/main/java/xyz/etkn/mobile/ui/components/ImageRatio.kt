package xyz.etkn.mobile.ui.components

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 探测图片的**真实宽高比**（宽 ÷ 高）。
 *
 * 2026-11-29（#373f）**这是第 5 版方案，前面 4 版全不可靠**：
 * ```
 * ① painter.intrinsicSize     → onSuccess 时 painter 未测量，返回 Unspecified
 * ② result.image.width/height → Coil 返回的是按容器降采样后的位图，
 *                               比例已被改变（实测拿到 2.93，真实是 1.78）
 * ③ Size.ORIGINAL             → 同上，Coil 内部仍会按请求尺寸处理
 * ④ 定死 16:9                 → 不同剧素材比例不同（竖版/4:3），用户明确要动态
 * ```
 *
 * ## 现在的做法：绕开一切图片加载库
 * ```
 * 1. 用 OkHttp 拉图片（只读前 64KB，够 BitmapFactory 解析尺寸了）
 * 2. BitmapFactory.Options.inJustDecodeBounds = true
 *    —— 只解析文件头拿尺寸，**不解码像素**，几毫秒完成
 * 3. 得到 width/height 就是素材原始像素，比例必然准确
 * ```
 *
 * 结果按 URL 缓存在内存里，同一张图不会重复探测。
 */
@Composable
fun rememberImageAspectRatio(url: String?, client: OkHttpClient?): Float? {
    var ratio by remember(url) { mutableStateOf<Float?>(null) }

    LaunchedEffect(url, client) {
        if (url == null || client == null) return@LaunchedEffect
        val cached = ratioCache[url]
        if (cached != null) {
            ratio = cached
            return@LaunchedEffect
        }
        val r = withContext(Dispatchers.IO) { probeRatio(client, url) }
        if (r != null && r > 0.05f && r < 20f) {
            ratioCache[url] = r
            ratio = r
        }
    }
    return ratio
}

/** URL → 宽高比。图片 URL 带 `tag` 参数，同一张图 tag 不变，可安全缓存。 */
private val ratioCache = HashMap<String, Float>()

/**
 * 拉图片头部字节 → `inJustDecodeBounds` 解析尺寸。
 *
 * 只读最多 64KB：JPEG 的 SOF 段、PNG 的 IHDR、WebP 的 VP8X 都在文件很靠前的位置，
 * 64KB 足够。读不到就返回 null，调用方保持兜底比例。
 */
private fun probeRatio(client: OkHttpClient, url: String): Float? {
    return runCatching {
        val req = Request.Builder().url(url).header("Range", "bytes=0-65535").build()
        client.newCall(req).execute().use { resp ->
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.isEmpty()) return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w > 0 && h > 0) w.toFloat() / h.toFloat() else null
        }
    }.getOrNull()
}
