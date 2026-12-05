package xyz.etkn.mobile.player

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * 2026-12-05（在线字幕）**纯本地的多源字幕搜索**。
 *
 * 只做两件事：向两个免 Key 的公开源要字幕列表、把选中的字幕下到本机。
 * 不经过 ETKN、不经过任何自建服务，也没有账号/令牌参与。
 *
 * 两个源：
 *  · 迅雷（`api-shoulei-ssl.xunlei.com`）：返回项自带 `duration`（毫秒），能做时长匹配
 *  · SubtitleCat：中文/双语资源多，列表页解析，下载地址要再进详情页取
 */
data class OnlineSubtitle(
    val id: String,
    val name: String,
    val source: String,
    val language: String,
    val format: String,
    val downloadUrl: String,
    val durationMs: Long?,
    val detailUrl: String? = null,
)

object SubtitleSearch {

    private const val XUNLEI = "https://api-shoulei-ssl.xunlei.com/oracle/subtitle?name="
    private const val CAT = "https://www.subtitlecat.com/index.php?search="

    /** 迅雷对同一个词限流时会返回空数组，换个 UA 再试是有效的（实测 4 轮内基本都能出）。 */
    private val UAS = listOf(
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121 Safari/537.36",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17 Safari/605.1.15",
    )

    /**
     * 时长匹配打分。
     *
     * 返回 `优先级 to 文案`：数值越小越靠前。5 秒内是「精准」，30 秒内是「差 Ns」，
     * 再远就只有差值 —— 不替用户判断能不能用，只把事实摆出来。
     */
    fun matchScoreLabel(subDurationMs: Long?, videoDurationMs: Long): Pair<Int, String> {
        if (subDurationMs == null || subDurationMs <= 0 || videoDurationMs <= 0) {
            return 3 to "时长未知"
        }
        val diffSec = ((subDurationMs - videoDurationMs) / 1000L).toInt()
        val sign = if (diffSec >= 0) "+$diffSec" else "$diffSec"
        return when {
            kotlin.math.abs(diffSec) <= 5 -> 0 to "时长精准 ($sign" + "s)"
            kotlin.math.abs(diffSec) <= 30 -> 1 to "差 $sign" + "s"
            else -> 2 to "差 $sign" + "s"
        }
    }

    // ---------------------------------------------------------------- 搜索

    suspend fun searchAll(
        client: OkHttpClient,
        query: String,
    ): List<OnlineSubtitle> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()
        val a = async { runCatching { searchXunlei(client, q) }.getOrDefault(emptyList()) }
        val b = async { runCatching { searchCat(client, q) }.getOrDefault(emptyList()) }
        (a.await() + b.await()).distinctBy { it.downloadUrl }
    }

    private suspend fun searchXunlei(client: OkHttpClient, query: String): List<OnlineSubtitle> =
        withContext(Dispatchers.IO) {
            val url = XUNLEI + URLEncoder.encode(query, "UTF-8")
            var last: JSONArray? = null
            // 限流时返回空数组，换 UA 重试（最多 4 轮）
            for (i in 0 until 4) {
                val body = getText(client, url, UAS[i % UAS.size], referer = null)
                if (body.isNullOrBlank()) continue
                val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    last = arr
                    break
                }
            }
            val arr = last ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val dl = o.optString("url").takeIf { it.startsWith("http") } ?: continue
                    val ext = o.optString("ext").lowercase().ifEmpty { "srt" }
                    if (ext !in setOf("srt", "ass", "ssa", "vtt")) continue
                    val name = o.optString("extra_name").ifBlank { o.optString("name") }.ifBlank { query }
                    val langs = o.optString("languages").ifBlank { "未知" }
                    add(
                        OnlineSubtitle(
                            id = "xl-" + dl,
                            name = name,
                            source = "迅雷",
                            language = langs,
                            format = ext.uppercase(),
                            downloadUrl = dl,
                            durationMs = o.optLong("duration").takeIf { it > 0 },
                        ),
                    )
                }
            }
        }

    private suspend fun searchCat(client: OkHttpClient, query: String): List<OnlineSubtitle> =
        withContext(Dispatchers.IO) {
            val url = CAT + URLEncoder.encode(query, "UTF-8")
            val html = getText(client, url, UAS[0], referer = "https://www.subtitlecat.com/")
                ?: return@withContext emptyList()
            val rows = Regex(
                "<a[^>]+href=\"(/subs/[^\"]+\\.html)\"[^>]*>(.*?)</a>",
                RegexOption.IGNORE_CASE,
            ).findAll(html)
            buildList {
                var n = 0
                for (m in rows) {
                    if (n >= 40) break
                    val detail = "https://www.subtitlecat.com" + m.groupValues[1]
                    val title = m.groupValues[2]
                        .replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&").trim()
                    if (title.isEmpty()) continue
                    n++
                    add(
                        OnlineSubtitle(
                            id = "cat-$detail",
                            // SubtitleCat 的标题形如「IPX-660.srt - 中文」；格式从标题里读，读不到按 srt
                            name = title,
                            source = "SubtitleCat",
                            language = if (Regex("[\u4e00-\u9fa5]").containsMatchIn(title)) "中文" else "未知",
                            format = Regex("\\.(srt|ass|ssa)", RegexOption.IGNORE_CASE)
                                .find(title)?.groupValues?.get(1)?.uppercase() ?: "SRT",
                            downloadUrl = detail,
                            durationMs = null,
                            detailUrl = detail,
                        ),
                    )
                }
            }
        }

    /**
     * SubtitleCat 的下载直链要进详情页才拿得到；直接把详情页 HTML 当「下载地址」下下来会是一张网页。
     * 返回真正的文件地址（取不到返回 null）。
     */
    suspend fun resolveCatDownloadUrl(
        client: OkHttpClient,
        detailUrl: String,
    ): String? = withContext(Dispatchers.IO) {
        val html = getText(client, detailUrl, UAS[0], referer = "https://www.subtitlecat.com/")
            ?: return@withContext null
        Regex("href=\"([^\"]*subtitlecat\\.com/(?:subs/[^\"]*\\.(?:srt|ass|ssa)|[^\"]*\\.(?:srt|ass|ssa)))\"", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?: Regex("href=\"(/[^\"]*\\.(?:srt|ass|ssa))\"", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.let { "https://www.subtitlecat.com$it" }
    }

    // ---------------------------------------------------------------- 时长校验

    private val SRT_TIME = Regex("(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->", RegexOption.IGNORE_CASE)
    private val ASS_TIME = Regex("Dialogue:[^,]*,[^,]*,[^,]*,([^,]+),", RegexOption.IGNORE_CASE)

    /** 扫整段内容里最后一条时间轴，得到字幕真正结束的时间。 */
    fun parseSubtitleDurationMs(content: String): Long? {
        var best: Long? = null
        for (m in SRT_TIME.findAll(content)) {
            val ms = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].padStart(3, '0'))
            if (ms != null && (best == null || ms > best)) best = ms
        }
        if (best != null) return best
        for (m in ASS_TIME.findAll(content)) {
            val parts = m.groupValues[1].trim().split(":")
            if (parts.size == 3) {
                val h = parts[0].toLongOrNull() ?: continue
                val mi = parts[1].toLongOrNull() ?: continue
                val sec = parts[2].toDoubleOrNull() ?: continue
                val ms = (h * 3600 + mi * 60) * 1000 + (sec * 1000).toLong()
                if (best == null || ms > best) best = ms
            }
        }
        return best
    }

    private fun toMs(h: String, m: String, s: String, ms: String): Long? = runCatching {
        (h.toLong() * 3600 + m.toLong() * 60 + s.toLong()) * 1000 + ms.toLong()
    }.getOrNull()

    // ---------------------------------------------------------------- 本地存盘

    /** 每一集一个目录，避免同剧不同集互相覆盖。 */
    fun localSubDir(context: Context, itemId: String): File {
        val safe = itemId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val dir = File(File(context.filesDir, "subtitles"), safe)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listLocalSubtitles(context: Context, itemId: String): List<File> {
        val dir = localSubDir(context, itemId)
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("srt", "ass", "ssa", "vtt") }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    // ---------------------------------------------------------------- HTTP

    private fun getText(
        client: OkHttpClient,
        url: String,
        ua: String,
        referer: String?,
    ): String? = runCatching {
        val b = Request.Builder().url(url).header("User-Agent", ua)
        if (referer != null) b.header("Referer", referer)
        client.newCall(b.get().build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            r.body?.string()
        }
    }.getOrNull()
}
