package xyz.etkn.mobile.webview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 2026-12-14 模块三「通道 B」：**把磁力 / ED2K 发进 ETKN 监听的 Telegram 频道**。
 *
 * ## 为什么不能直接调服务端接口
 *
 * 实测结论（curl 打到 ETKN）：
 * ```text
 * POST /api/share-imports  {"links":"magnet:?xt=..."}  → 未找到有效的 115 分享链接
 * POST /api/share-imports  {"links":"ed2k://|file|..."} → 未找到有效的 115 分享链接
 * ```
 * 服务端只把 `links` 当 115 分享链接解析。磁力 / ED2K 的唯一入口是频道监听
 * （`ListenTelethonChannel → RouteChannelMessage → ParseShareLinks`），
 * 所以 App 侧就把链接发进那个频道，由服务端自己接走。
 *
 * ## 代理
 *
 * 复用「内置浏览器代理」的配置（HTTP / SOCKS5 + 账号密码），
 * 与 [WebProxySpec] / [LocalForwardProxy] 完全同一套，
 * 保证用户在设置里填一次，两个通道行为一致。
 */
object TgChannelPusher {

    private const val API = "https://api.telegram.org"

    /** 推送结果：成功与否 + 给人看的一句话。 */
    data class Result(val ok: Boolean, val message: String)

    /**
     * 往配置的频道发一条消息。
     *
     * 必须在 IO 线程调用。`token` / `channel` 空则直接返回失败（调用方负责兜底提示）。
     */
    suspend fun send(
        token: String,
        channel: String,
        text: String,
        proxyEnabled: Boolean = false,
        proxyRaw: String = "",
        proxyUser: String = "",
        proxyPass: String = "",
    ): Result = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result(false, "未配置 Bot Token")
        if (channel.isBlank()) return@withContext Result(false, "未配置监听频道")
        var forwarder: LocalForwardProxy? = null
        try {
            val client = buildClient(proxyEnabled, proxyRaw, proxyUser, proxyPass) { forwarder = it }
            val body = buildString {
                append("{\"chat_id\":\"")
                append(channel.trim().replace("\\", "\\\\").replace("\"", "\\\""))
                append("\",\"text\":\"")
                append(text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n"))
                append("\",\"disable_web_page_preview\":true}")
            }
            val req = Request.Builder()
                .url("$API/bot${token.trim()}/sendMessage")
                .header("Content-Type", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful && raw.contains("\"ok\":true")) {
                    Result(true, "已发送到频道")
                } else {
                    Result(false, "发送失败：${describeError(raw, resp.code)}")
                }
            }
        } catch (t: Throwable) {
            Result(false, "发送失败：${describe(t)}")
        } finally {
            runCatching { forwarder?.stop() }
        }
    }

    /** 设置页「测试发送」用的一条固定短文本。 */
    suspend fun sendTest(
        token: String,
        channel: String,
        proxyEnabled: Boolean,
        proxyRaw: String,
        proxyUser: String,
        proxyPass: String,
    ): Pair<Boolean, String> {
        val r = send(
            token = token,
            channel = channel,
            text = "ETKN 测试消息 · 频道推送通道正常",
            proxyEnabled = proxyEnabled,
            proxyRaw = proxyRaw,
            proxyUser = proxyUser,
            proxyPass = proxyPass,
        )
        return r.ok to r.message
    }

    private inline fun buildClient(
        enabled: Boolean,
        raw: String,
        user: String,
        pass: String,
        onForwarder: (LocalForwardProxy) -> Unit,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
        val spec = WebProxySpec.parse(raw = raw, user = user, pass = pass, enabled = enabled)
        if (spec != null) {
            when {
                /**
                 * 带认证 → 统一走本地转发（HTTP 与 SOCKS5 都是）。
                 * Chromium 那条路的教训（CONNECT 隧道里 407 拿不到回调）在这里同样适用：
                 * Java 的 `Proxy(Type.SOCKS)` 根本不支持用户名密码。
                 */
                spec.needsLocalForwarder -> {
                    val f = LocalForwardProxy.start(spec)
                    onForwarder(f)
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
        return builder.build()
    }

    /** Telegram 的报错在 `description` 字段里，直接翻出来给用户看。 */
    private fun describeError(raw: String, code: Int): String {
        val d = Regex("\"description\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        return when {
            d != null -> d
            code == 401 -> "Bot Token 无效(401)"
            code == 403 -> "Bot 不在该频道或没有发言权限(403)"
            code == 400 -> "频道 ID 格式不对(400)"
            else -> "HTTP $code"
        }
    }

    private fun describe(t: Throwable): String {
        val text = t.message ?: t.javaClass.simpleName
        return when {
            t is java.net.UnknownHostException -> "无法解析 api.telegram.org（网络或代理不可用）"
            t is java.net.SocketTimeoutException || text.contains("timeout", true) -> "请求超时（代理可能不通）"
            t is java.net.ConnectException -> "连不上 api.telegram.org（检查代理）"
            else -> text
        }
    }
}
