package xyz.etkn.mobile.data.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 2026-12-03（#347）**网络流量记账：按 URL 分类累计字节数**。
 *
 * 用户反馈「打开 App 网速飙一下」，但 logcat 里只能看到系统侧的图片请求，
 * 看不到 App 自己发了多少、每个多大。之前靠猜（封面？首页图？接口？）猜错多次。
 *
 * 启动 20 秒后 `dump()` 一次，按字节数降序：
 * ```
 * [NetStat] 合计 15200KB / 63 次
 * [NetStat]  10240KB   4次  /api/tv/Items/<id>/Images/Primary
 * [NetStat]   2048KB   1次  /api/tv/Users/<id>/Items/Latest
 * ```
 */
object NetStats {

    private val bytes = ConcurrentHashMap<String, AtomicLong>()
    private val counts = ConcurrentHashMap<String, AtomicLong>()
    private val t0 = System.currentTimeMillis()

    private fun bucket(path: String): String =
        path.replace(Regex("(item|version|user|person|library)-[0-9a-fA-F]+"), "<id>")
            .replace(Regex("/[0-9]{3,}(/|$)"), "/<id>$1")

    fun record(url: String, size: Long) {
        if (size <= 0) return
        val key = runCatching {
            val u = url.toHttpUrlOrNull()
            bucket(u?.encodedPath ?: url)
        }.getOrDefault(url)
        bytes.computeIfAbsent(key) { AtomicLong() }.addAndGet(size)
        counts.computeIfAbsent(key) { AtomicLong() }.incrementAndGet()
    }

    fun dump(tag: String = "NetStat") {
        val total = bytes.values.sumOf { it.get() }
        val totalCount = counts.values.sumOf { it.get() }
        if (total <= 0) {
            android.util.Log.i(tag, "本次无网络流量")
            return
        }
        android.util.Log.i(
            tag,
            "合计 ${total / 1024}KB / $totalCount 次（启动后 ${(System.currentTimeMillis() - t0) / 1000}s）",
        )
        bytes.entries.sortedByDescending { it.value.get() }.take(15).forEach { (k, v) ->
            android.util.Log.i(tag, "  ${v.get() / 1024}KB  ${counts[k]?.get() ?: 0}次  $k")
        }
    }

    fun reset() {
        bytes.clear()
        counts.clear()
    }
}

/**
 * 统计每个响应的字节数。
 *
 * 用 `networkInterceptor`：看到的是线上真实传输量，与系统网速表口径一致。
 */
class NetStatInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val resp = chain.proceed(chain.request())
        val len = resp.body?.contentLength() ?: -1L
        if (len >= 0) NetStats.record(chain.request().url.toString(), len)
        return resp
    }
}
