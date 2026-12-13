package xyz.etkn.mobile.webview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import xyz.etkn.mobile.data.net.Credentials
import java.util.concurrent.TimeUnit

/**
 * 2026-12-14 模块三：**双通道推送入库**。
 *
 * ```text
 * 通道 A  115 分享链接  → POST {server}/api/share-imports   {"links":"<一条或多条!换行拼接>"}
 * 通道 B  磁力 / ED2K   → 发进 ETKN 监听的 Telegram 频道（见 TgChannelPusher）
 * ```
 *
 * ## 通道 A 的契约（curl 实测，不是猜的）
 *
 * | 请求体 | 服务端返回 |
 * |---|---|
 * | `{"links": ["https://115.com/s/x"]}` | `请求 JSON 无效` |
 * | `{"url": "https://115.com/s/x"}` | `links 长度必须在 1 到 50000 之间` |
 * | `{"links": "https://115.com/s/x"}` | **202** + `imports[].import_id` / `workflow_run_id` |
 * | `{"links": "magnet:?xt=..."}` | `未找到有效的 115 分享链接` |
 *
 * 所以：`links` 必须是**字符串**，多条用 `\n` 拼接，长度 1–50000。
 */
object LinkPusher {

    data class Result(val ok: Boolean, val message: String)

    /** 通道 A：115 分享链接。`credentials` 复用 App 已登录的服务器地址与 token。 */
    suspend fun pushShares(
        credentials: Credentials,
        urls: List<String>,
    ): Result = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext Result(false, "没有可推送的 115 链接")
        val joined = urls.joinToString("\n")
        if (joined.length > 50_000) return@withContext Result(false, "链接总长度超过服务端上限(50000)")
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build()
            val body = buildString {
                append("{\"links\":\"")
                append(joined.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n"))
                append("\"}")
            }
            val req = Request.Builder()
                .url(credentials.origin.trimEnd('/') + "/api/share-imports")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                /** 服务端同时认这两个（ApiClient 里也是这么发的）。 */
                .header("X-Emby-Token", credentials.token)
                .header("Cookie", "etkn_session=${credentials.token}")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 202 || resp.isSuccessful) {
                    val msg = Regex("\"message\"\\s*:\\s*\"([^\"]*)\"").find(raw)?.groupValues?.get(1)
                    val runId = Regex("\"workflow_run_id\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)
                    Result(
                        true,
                        buildString {
                            append(msg?.ifBlank { "已提交入库" } ?: "已提交入库")
                            if (runId != null) append(" · 任务 $runId")
                        },
                    )
                } else {
                    val detail = Regex("\"detail\"\\s*:\\s*\"([^\"]*)\"").find(raw)?.groupValues?.get(1)
                    Result(false, detail ?: "提交失败(HTTP ${resp.code})")
                }
            }
        } catch (t: Throwable) {
            Result(false, "提交失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * 一键推送：按类型自动分派到两个通道。
     *
     * 115 走接口，磁力/ED2K 走 TG 频道；两类都有时**两个通道都发**，
     * 各自结果拼成一句话返回，避免用户点两次。
     */
    suspend fun pushAll(
        credentials: Credentials,
        found: List<LinkSniffer.Found>,
        tgToken: String,
        tgChannel: String,
        proxyEnabled: Boolean = false,
        proxyRaw: String = "",
        proxyUser: String = "",
        proxyPass: String = "",
    ): Result = withContext(Dispatchers.IO) {
        val shares = found.filter { it.kind == LinkSniffer.Kind.Share115 }.map { it.url }
        val magnets = found.filter { it.kind != LinkSniffer.Kind.Share115 }.map { it.url }
        val parts = mutableListOf<String>()
        var anyFail = false

        if (shares.isNotEmpty()) {
            val r = pushShares(credentials, shares)
            if (!r.ok) anyFail = true
            parts += "115×${shares.size} ${if (r.ok) "已提交" else "失败：${r.message}"}"
        }
        if (magnets.isNotEmpty()) {
            if (tgToken.isBlank() || tgChannel.isBlank()) {
                anyFail = true
                parts += "磁力/ED2K×${magnets.size} 未配置 Bot Token 或频道（已在「媒体库配置」中填写）"
            } else {
                /**
                 * 一次性把多条链接发成一条消息：服务端日志里就是一条消息，
                 * `ParseShareLinks` 会把它里面的多条链接全部解析出来。
                 */
                val r = TgChannelPusher.send(
                    token = tgToken,
                    channel = tgChannel,
                    text = magnets.joinToString("\n"),
                    proxyEnabled = proxyEnabled,
                    proxyRaw = proxyRaw,
                    proxyUser = proxyUser,
                    proxyPass = proxyPass,
                )
                if (!r.ok) anyFail = true
                parts += "磁力/ED2K×${magnets.size} ${r.message}"
            }
        }
        if (parts.isEmpty()) Result(false, "没有可推送的链接")
        else Result(!anyFail, parts.joinToString(" · "))
    }
}
