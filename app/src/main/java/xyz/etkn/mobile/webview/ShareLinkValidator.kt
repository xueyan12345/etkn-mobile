package xyz.etkn.mobile.webview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 2026-12-14 **115 分享链接实时有效性检测**。
 *
 * ## 为什么必须查
 *
 * 嗅探到的链接里很多是老帖子里已经取消/违规的分享，
 * 推进入库只会得到 `115 分享暂时无法读取（错误码 990002）` 这类失败。
 * 所以在嗅探到的那一刹那先问一次 115，失效的直接标红、禁止推送。
 *
 * ## 接口（站点公开校验，不需要登录）
 *
 * ```text
 * GET https://webapi.115.com/share/snap?share_code=<code>&receive_code=<pw>&offset=0&limit=1
 * ```
 *
 * ## 判定（宁可 Unknown，也不误判失效）
 *
 * ```text
 * state == true                          → Valid
 * state == false 且提示「分享不存在 / 已取消 / 违规 / 已过期 / 已失效」 → Invalid
 * state == false 但提示「请输入访问码 / 接收码」                     → Unknown（只是缺密码）
 * 网络异常 / 超时                                                     → Unknown
 * ```
 */
object ShareLinkValidator {

    enum class State { Checking, Valid, Invalid, Unknown }

    /** 结果。`reason` 只用于日志，不上屏。 */
    data class Result(val state: State, val reason: String = "")

    private const val SNAP = "https://webapi.115.com/share/snap"

    /**
     * 从 URL 里取 `share_code` 与 `password`。
     *
     * 支持 `https://115.com/s/<code>?password=xxxx` 与
     * `https://115cdn.com/s/<code>#xxxx`（锚点里带码的老格式）。
     */
    fun parse(url: String): Pair<String, String>? {
        val m = Regex("""/(?:s)/([A-Za-z0-9]+)""").find(url) ?: return null
        val code = m.groupValues[1]
        if (code.isEmpty()) return null
        val pw = Regex("""[?&#]password=([^&#\s]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""#([A-Za-z0-9]{4})""").find(url)?.groupValues?.get(1)
            ?: ""
        return code to pw
    }

    /**
     * 查一次。必须在 IO 线程调用（内部已 `withContext(IO)`）。
     */
    suspend fun check(
        url: String,
        proxyEnabled: Boolean = false,
        proxyRaw: String = "",
        proxyUser: String = "",
        proxyPass: String = "",
    ): Result = withContext(Dispatchers.IO) {
        val (code, pw) = parse(url) ?: return@withContext Result(State.Unknown, "无法解析 share_code")

        var forwarder: LocalForwardProxy? = null
        try {
            val builder = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
            /**
             * 复用「内置浏览器代理」的同一套配置。
             * 带认证的（HTTP / SOCKS5）统一走本地转发 —— 与 WebView 那边同一个理由：
             * Java 的 `Proxy(Type.SOCKS)` 不支持用户名密码。
             */
            val spec = WebProxySpec.parse(proxyRaw, proxyUser, proxyPass, proxyEnabled)
            if (spec != null) {
                when {
                    spec.needsLocalForwarder -> {
                        val f = LocalForwardProxy.start(spec)
                        forwarder = f
                        builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", f.port)))
                    }
                    spec.isSocks -> builder.proxy(
                        Proxy(Proxy.Type.SOCKS, InetSocketAddress(spec.host, spec.port)),
                    )
                    else -> builder.proxy(
                        Proxy(Proxy.Type.HTTP, InetSocketAddress(spec.host, spec.port)),
                    )
                }
            }
            val request = Request.Builder()
                .url("$SNAP?share_code=$code&receive_code=$pw&offset=0&limit=1")
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", "https://115.com/")
                .build()
            builder.build().newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@withContext Result(State.Unknown, "空响应 HTTP ${resp.code}")
                val state = Regex("\"state\"\\s*:\\s*(true|false)").find(body)?.groupValues?.get(1)
                if (state == "true") return@withContext Result(State.Valid)
                /** 失败时 115 把原因放在 error / msg / error_msg 里，全部拼起来判断。 */
                val text = body.lowercase()
                val expired = listOf(
                    "分享不存在", "不存在", "已取消", "取消分享", "违规", "已过期", "失效", "已删除",
                    "share not exist", "not found", "cancelled", "canceled", "expired", "violat",
                ).any { text.contains(it) }
                val needPassword = listOf("访问码", "接收码", "提取码", "password", "receive_code")
                    .any { text.contains(it) }
                when {
                    expired -> Result(State.Invalid, body.take(120))
                    needPassword -> Result(State.Unknown, "需要访问码：${body.take(100)}")
                    else -> Result(State.Unknown, body.take(120))
                }
            }
        } catch (t: Throwable) {
            Result(State.Unknown, t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { forwarder?.stop() }
        }
    }

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"
}
