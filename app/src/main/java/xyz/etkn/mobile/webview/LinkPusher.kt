package xyz.etkn.mobile.webview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 2026-12-14（第 2 版）**嗅探到的链接统一走 Telegram 频道**。
 *
 * ## 为什么砍掉 `/api/share-imports` 这条路
 *
 * 普通账号调用它直接返回 `需要管理员权限`：
 * ```text
 * POST /api/share-imports  {"links":"https://115.com/s/xxx"}
 * → 需要管理员权限
 * ```
 * 而服务端本来就开着频道监听
 * （`ListenTelethonChannel → RouteChannelMessage → ParseShareLinks`），
 * 115 分享 / `magnet:` / `ed2k://` **三类它都能识别**。
 *
 * 所以客户端不需要分两条通道，也不需要管理员权限：
 * 全部塞进那个监听频道即可，识别与入库都由服务端接管。
 *
 * ```text
 * 旧：115 → POST /api/share-imports（要管理员）   磁力/ED2K → TG
 * 新：三类 → TG 监听频道（一条通路，无权限要求）
 * ```
 */
object LinkPusher {

    data class Result(val ok: Boolean, val message: String)

    /** Telegram 单条消息上限 4096 字符，留出安全余量。 */
    private const val MAX_MESSAGE = 3800

    /**
     * 推送一组嗅探结果到监听频道。
     *
     * 多条合并成一条消息（换行分隔）能少发几次请求；
     * 超过 Telegram 长度限制时按行切成多条依次发送。
     */
    suspend fun pushAll(
        found: List<LinkSniffer.Found>,
        tgToken: String,
        tgChannel: String,
        proxyEnabled: Boolean = false,
        proxyRaw: String = "",
        proxyUser: String = "",
        proxyPass: String = "",
    ): Result = withContext(Dispatchers.IO) {
        if (found.isEmpty()) return@withContext Result(false, "没有可推送的链接")
        if (tgToken.isBlank() || tgChannel.isBlank()) {
            return@withContext Result(false, "未配置 Bot Token 或频道")
        }

        val chunks = chunk(found.map { it.url })
        var sent = 0
        for (c in chunks) {
            val r = TgChannelPusher.send(
                token = tgToken,
                channel = tgChannel,
                text = c,
                proxyEnabled = proxyEnabled,
                proxyRaw = proxyRaw,
                proxyUser = proxyUser,
                proxyPass = proxyPass,
            )
            if (!r.ok) {
                return@withContext Result(
                    false,
                    if (sent == 0) r.message else "已推送 $sent/${found.size} 条后失败：${r.message}",
                )
            }
            sent += c.lines().count { it.isNotBlank() }
        }
        Result(true, "已推送至 TG 频道（${found.size} 条）")
    }

    /** 按 4096 字符上限把链接切成若干条消息。 */
    private fun chunk(urls: List<String>): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (u in urls) {
            if (sb.isNotEmpty() && sb.length + u.length + 1 > MAX_MESSAGE) {
                out += sb.toString()
                sb.setLength(0)
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(u)
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }
}
