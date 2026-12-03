package xyz.etkn.mobile.data.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 2026-12-03（#345）**网络流量记账：按 URL 分类累计字节数与次数**。
 *
 * ## 为什么需要它
 *
 * 用户反馈「一打开 App 网速就冲到 4~10 MB/s」，但 logcat 里只能零散看到
 * 系统侧的 `loadBitmapFromUri`，看不到**我们自己发了多少请求、每个多大**。
 * 之前靠猜（封面？首页图？接口？）猜错过两次，所以直接记账。
 *
 * ## 用法
 *
 * 挂在所有 client 上；启动 20 秒后 `dump()` 一次，按字节数降序打印：
 * ```
 * [NetStat] 合计 9120KB / 63 次
 * [NetStat]   6144KB  19次  /api/tv/Items/<id>/Images/Primary
 * [NetStat]   2048KB   1次  /api/tv/Users/<id>/Items/Latest
 * ```
 *
 * 路径里的 id 会被归一成 `<id>`，避免几十条各算一行。
 */
object NetStats {

    private val bytes = ConcurrentHashMap<String, AtomicLong>()
    private val counts = ConcurrentHashMap<String, AtomicLong>()
    private val t0 = System.currentTimeMillis()

    /** 把 `/api/tv/Items/item-12345/Images/Primary` 归一成 `/api/tv/Items/<id>/Images/Primary`。 */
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

    /** 打印排行并清空。 */
    fun dump(tag: String = "NetStat") {
        val total = bytes.values.sumOf { it.get() }
        val totalCount = counts.values.sumOf { it.get() }
        if (total <= 0) {
            android.util.Log.i(tag, "本次无网络流量")
            return
        }
        android.util.Log.i(
            tag,
            "合计 ${total / 1024}KB / $totalCount 次（统计自 ${(System.currentTimeMillis() - t0) / 1000}s 前启动）",
        )
        bytes.entries
            .sortedByDescending { it.value.get() }
            .take(15)
            .forEach { (k, v) ->
                val c = counts[k]?.get() ?: 0
                android.util.Log.i(tag, "  ${v.get() / 1024}KB  ${c}次  $k")
            }
    }

    fun reset() {
        bytes.clear()
        counts.clear()
    }
}

/**
 * 2026-12-03（#345）**统计每个响应的字节数**。
 *
 * 用 `networkInterceptor`：看到的是**线上真实传输量**（含重定向各跳），
 * 与系统网速表口径一致。
 *
 * 只统计带 `Content-Length` 的响应；分块（chunked）的跳过 ——
 * 视频流是分块的，本来也不该混进「启动瞬间流量」这笔账。
 */
class NetStatInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val resp = chain.proceed(chain.request())
        val len = resp.body?.contentLength() ?: -1L
        if (len >= 0) NetStats.record(chain.request().url.toString(), len)
        return resp
    }
}
