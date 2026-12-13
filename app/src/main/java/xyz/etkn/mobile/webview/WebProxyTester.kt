package xyz.etkn.mobile.webview

import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 2026-12-14 用户口径：**「测试代理」真实连通性探测**（设置 → 关于 → 内置浏览器代理）。
 *
 * ## 为什么要单独做一次探测
 *
 * 内置浏览器走的是 `ProxyController`，配置错了只会表现为「页面打不开」，
 * 分不清是代理没通、认证失败、还是目标站把出口 IP 拦了。
 * 这里用**同一个代理配置**跑两条真实请求，把结论直接摊给用户看。
 *
 * ## 探测内容
 *
 * ```text
 * ① https://api.ipify.org?format=json   拿出口 IP 与耗时
 * ② https://m.dian115.com/              看目标站状态码（200/301/302 正常，403 = 被 WAF 拦）
 * ```
 *
 * ## SOCKS5 认证
 *
 * Java/OkHttp 的 `Proxy(Type.SOCKS)` **不支持**用户名密码认证。
 * 所以带认证的 SOCKS5 复用内置浏览器的 [LocalForwardProxy]：
 * 起本地 HTTP 代理 → OkHttp 走 `Proxy(Type.HTTP, 127.0.0.1:port)`。
 * 与页面走的是同一套代码，测出来就是页面实际会遇到的结论。
 */
object WebProxyTester {

    /** 探测结果。[level] 决定设置页提示的颜色。 */
    data class Result(
        val level: Level,
        val message: String,
    ) {
        enum class Level { Ok, Warn, Error }
    }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    /**
     * 跑一次探测。**必须在 IO 线程调用**（调用方负责，settings 页用 Dispatchers.IO）。
     *
     * 任何一步失败都返回带原因的 [Result.Level.Error]，不会抛异常给 UI。
     */
    fun test(raw: String, user: String, pass: String): Result {
        val spec = WebProxySpec.parse(raw = raw, user = user, pass = pass, enabled = true)
            ?: return Result(Result.Level.Error, "代理地址格式无效（示例：http://127.0.0.1:7890 或 socks5://user:pass@host:port）")

        var forwarder: LocalForwardProxy? = null
        return try {
            val proxy = when {
                spec.needsLocalForwarder -> {
                    forwarder = runCatching { LocalForwardProxy.start(spec) }.getOrNull()
                        ?: return Result(Result.Level.Error, "本地代理转发启动失败")
                    Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", forwarder.port))
                }
                spec.isSocks -> Proxy(Proxy.Type.SOCKS, InetSocketAddress(spec.host, spec.port))
                else -> Proxy(Proxy.Type.HTTP, InetSocketAddress(spec.host, spec.port))
            }
            val builder = OkHttpClient.Builder()
                .proxy(proxy)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS)
            /**
             * 纯 HTTP 代理带账号密码时 OkHttp 会自动回 407 并重试一次；
             * SOCKS5 认证已经由本地转发做完，这里不重复加。
             */
            if (!spec.needsLocalForwarder && !spec.isSocks && spec.user.isNotEmpty()) {
                builder.proxyAuthenticator { _, response ->
                    response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(spec.user, spec.pass))
                        .build()
                }
            }
            val client = builder.build()

            // ① 出口 IP
            val t0 = System.currentTimeMillis()
            val ipResp = runCatching {
                client.newCall(
                    Request.Builder().url("https://api.ipify.org?format=json")
                        .header("User-Agent", UA).build(),
                ).execute().use { it.body?.string().orEmpty() }
            }.getOrElse { return failOf(it, spec) }
            val cost = System.currentTimeMillis() - t0
            val ip = Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"").find(ipResp)?.groupValues?.get(1)
                ?: ipResp.trim().takeIf { it.isNotBlank() && !it.contains('<') }
                ?: "未知"

            // ② 目标站
            val site = runCatching {
                client.newCall(
                    Request.Builder().url("https://m.dian115.com/")
                        .header("User-Agent", UA).build(),
                ).execute().use { it.code }
            }.getOrNull()

            when {
                site == null -> Result(
                    Result.Level.Warn,
                    "代理已通 · 出口 IP: $ip · 耗时 ${cost}ms · 但目标站未能访问（可能站点暂时不可用）",
                )
                site == 403 -> Result(
                    Result.Level.Warn,
                    "代理已通(出口 IP: $ip · ${cost}ms)，但当前节点 IP 被目标站 Cloudflare 拦截，请更换代理节点",
                )
                site in 200..399 -> Result(
                    Result.Level.Ok,
                    "代理可用 · 出口 IP: $ip · 耗时 ${cost}ms · 目标站正常($site)",
                )
                else -> Result(
                    Result.Level.Warn,
                    "代理已通 · 出口 IP: $ip · ${cost}ms · 目标站返回 HTTP $site",
                )
            }
        } catch (t: Throwable) {
            Result(Result.Level.Error, "代理连接失败：${describe(t)}")
        } finally {
            runCatching { forwarder?.stop() }
        }
    }

    /** 把异常翻译成用户能读懂的一句话。 */
    private fun describe(t: Throwable): String {
        val text = (t.message ?: t.javaClass.simpleName)
        return when {
            text.contains("407") || text.contains("Unauthorized", true) -> "认证失败(407)，请检查账号密码"
            text.contains("SOCKS", true) && text.contains("auth", true) -> "SOCKS5 认证失败"
            t is java.net.SocketTimeoutException || text.contains("timeout", true) -> "连接超时"
            t is java.net.UnknownHostException -> "域名解析失败（代理地址写错？）"
            t is java.net.ConnectException -> "无法连接到代理服务器（地址/端口不对，或没开机）"
            else -> text
        }
    }

    private fun failOf(t: Throwable, spec: WebProxySpec): Result =
        Result(
            Result.Level.Error,
            if (spec.isSocks && (spec.user.isNotEmpty() || spec.pass.isNotEmpty())) {
                "SOCKS5 认证失败或节点不可用：${describe(t)}"
            } else {
                "代理连接失败：${describe(t)}"
            },
        )
}
