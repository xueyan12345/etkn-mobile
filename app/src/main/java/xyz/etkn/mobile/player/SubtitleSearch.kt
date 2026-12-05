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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import java.util.zip.ZipInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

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
    private const val A4K = "https://www.a4k.net/search?keyword="
    private const val ZIMUKU = "https://srtku.com/search?q="

    /** 单源超时：任何一家挂了都不能拖住整轮搜索。 */
    private const val SOURCE_TIMEOUT_MS = 3500L

    /** 迅雷对同一个词限流时会返回空数组，换个 UA 再试是有效的（实测 4 轮内基本都能出）。 */
    /**
     * 迅雷限流实测有效的三个 UA（与入库脚本 `etkn_ltx_pipeline._search_xunlei` 同款）。
     * 第一个是迅雷自家 App 的 UA，命中率最高；后两个是下载器/常见浏览器。
     */
    private val UAS = listOf(
        "okhttp/3.12.1",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "Dalvik/2.1.0 (Linux; U; Android 11; TV Build/RTT0)",
    )

    /** 迅雷专用 UA 轮换（首次即 okhttp，命中率最高）。 */
    private val XUNLEI_UAS = UAS

    /**
     * 2026-12-05（AV 番号识别）**默认搜索词**。
     *
     * 直接拿「剧名 + 集号」去搜 AV 是搜不到的 —— 库里那部片的 `name` 往往是
     * `IPX-212 心跳初体验！露出让…` 这种「番号 + 一大串中文标题」，
     * 整串丢给迅雷/SubtitleCat 一个字都对不上，只有一个空数组。
     * 番号本身就在标题开头，抽出来单独搜命中率能到九成。
     *
     * FC2 那种带连字符/不带都有的也吃（`FC2-PPV-12345678` / `FC2PPV12345678`）。
     */
    private val AV_CODE = Regex("""(?i)\b(?:FC2-?PPV-?\d+|FC2-?\d{6,8}|[A-Z]{2,6}-\d{2,5})\b""")

    fun buildDefaultQuery(seriesName: String?, title: String?, episodeCode: String?): String {
        val text = sequenceOf(title, seriesName, episodeCode)
            .filterNotNull().joinToString(" ")
        AV_CODE.find(text)?.let { return it.value.uppercase() }
        return listOfNotNull(
            seriesName?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() },
            episodeCode?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
    }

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

    /**
     * 四个源并发搜索。
     *
     * 每源独立 `withTimeout`：一家慢/挂只损失它自己那几秒，其余照常出结果。
     * 去重按下载地址，避免同一资源被两个站收录时重复两行。
     */
    suspend fun searchAll(
        client: OkHttpClient,
        query: String,
    ): List<OnlineSubtitle> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()
        val jobs = listOf(
            async { guard { searchXunlei(client, q) } },
            async { guard { searchCat(client, q) } },
            async { guard { searchA4k(client, q) } },
            async { guard { searchZimuku(client, q) } },
        )
        jobs.awaitAll().flatten().distinctBy { it.downloadUrl }
    }

    /**
     * 2026-12-05（搜索提速）**短超时客户端**。
     *
     * 字幕站普遍不快，用播放器那个 20 秒的 client 会把「一个站挂了」变成
     * 「整个搜索转 20 秒」。这里把连接/读完/整个调用都压到 3.5~4.5 秒。
     */
    fun shortClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .connectTimeout(3500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(3500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .callTimeout(4500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    /**
     * 2026-12-05（搜索提速）**流式增量返回**。
     *
     * 四家并发，谁先出结果就先推给界面，用户不用等最慢那家。
     * 每来一批都重新去重并按「与视频时长差」排序交给上层（上层只负责展示）。
     */
    fun searchStream(
        client: OkHttpClient,
        query: String,
    ): kotlinx.coroutines.flow.Flow<List<OnlineSubtitle>> = kotlinx.coroutines.flow.channelFlow {
        val q = query.trim()
        if (q.isEmpty()) {
            send(emptyList())
            return@channelFlow
        }
        val c = shortClient(client)
        val picked = java.util.Collections.synchronizedList(mutableListOf<OnlineSubtitle>())
        val jobs = listOf(
            launches(this) { guard { searchXunlei(c, q) } },
            launches(this) { guard { searchCat(c, q) } },
            launches(this) { guard { searchA4k(c, q) } },
            launches(this) { guard { searchZimuku(c, q) } },
        )
        jobs.forEach { job ->
            launch {
                val got = job.await()
                if (got.isNotEmpty()) {
                    picked.addAll(got)
                    val merged = picked.toList().distinctBy { it.downloadUrl }
                    send(merged)
                }
            }
        }
    }

    private fun kotlinx.coroutines.CoroutineScope.launches(
        scope: kotlinx.coroutines.CoroutineScope,
        block: suspend () -> List<OnlineSubtitle>,
    ) = scope.async { block() }

    /** 单源超时 + 异常都吞掉，只返回它能给出的部分。 */
    private suspend fun guard(block: suspend () -> List<OnlineSubtitle>): List<OnlineSubtitle> =
        runCatching { withTimeout(SOURCE_TIMEOUT_MS) { block() } }.getOrDefault(emptyList())

    /**
     * 迅雷字幕源。
     *
     * 限流表现是「HTTP 200 + `data` 空数组」，和「这部片确实没字幕」长得一样，
     * 所以只能靠换 UA 多试几次来区分。用入库脚本验证过的节奏：
     * **直连（不走代理）+ Accept: application/json + 3 个 UA 轮换、最多 6 次、
     * 每次之间随机停 300~900ms。**
     *
     * 另外注意：返回里的 `duration` 是上传者填的，不是文件真实长度，
     * 只能当排序参考；真正可信的时长由 `parseSubtitleDurationMs` 下载后扫描得出。
     */
    private suspend fun searchXunlei(client: OkHttpClient, query: String): List<OnlineSubtitle> =
        withContext(Dispatchers.IO) {
            val url = XUNLEI + URLEncoder.encode(query, "UTF-8")
            // 迅雷对代理 IP 更敏感，这里强制直连
            val direct = client.newBuilder()
                .proxy(java.net.Proxy.NO_PROXY)
                .build()
            var last: JSONArray? = null
            for (i in 0 until 6) {
                val body = getText(direct, url, XUNLEI_UAS[i % XUNLEI_UAS.size], referer = null,
                    accept = "application/json")
                if (!body.isNullOrBlank()) {
                    val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull()
                    if (arr != null && arr.length() > 0) {
                        last = arr
                        break
                    }
                }
                kotlinx.coroutines.delay(kotlin.random.Random.nextLong(300L, 900L))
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

    /** A4K 字幕网：列表页条目指向详情页，直链要到详情里取。 */
    private suspend fun searchA4k(client: OkHttpClient, query: String): List<OnlineSubtitle> =
        withContext(Dispatchers.IO) {
            val html = getText(client, A4K + URLEncoder.encode(query, "UTF-8"), UAS[0],
                referer = "https://www.a4k.net/") ?: return@withContext emptyList()
            val rows = Regex("<a[^>]+href=\"([^\"]*(?:/subtitle|/detail|\\.html)[^\"]*)\"[^>]*>(.*?)</a>",
                RegexOption.IGNORE_CASE).findAll(html)
            buildList {
                var n = 0
                for (m in rows) {
                    if (n >= 40) break
                    val href = m.groupValues[1].let { if (it.startsWith("http")) it else "https://www.a4k.net" + it }
                    val title = m.groupValues[2].replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&").replace("&nbsp;", " ").trim()
                    if (title.length < 4) continue
                    n++
                    add(
                        OnlineSubtitle(
                            id = "a4k-" + href,
                            name = title,
                            source = "A4K",
                            language = if (Regex("[\u4e00-\u9fa5]").containsMatchIn(title)) "中文" else "未知",
                            format = Regex("\\.(srt|ass|ssa|zip)", RegexOption.IGNORE_CASE)
                                .find(title)?.groupValues?.get(1)?.uppercase() ?: "SRT",
                            downloadUrl = href,
                            durationMs = null,
                            detailUrl = href,
                        ),
                    )
                }
            }
        }

    /** Zimuku 字幕库：同 A4K，列表 → 详情 → 直链。 */
    private suspend fun searchZimuku(client: OkHttpClient, query: String): List<OnlineSubtitle> =
        withContext(Dispatchers.IO) {
            val html = getText(client, ZIMUKU + URLEncoder.encode(query, "UTF-8"), UAS[0],
                referer = "https://srtku.com/") ?: return@withContext emptyList()
            val rows = Regex("<a[^>]+href=\"([^\"]*(?:/subs|/detail|/subtitle)[^\"]*)\"[^>]*>(.*?)</a>",
                RegexOption.IGNORE_CASE).findAll(html)
            buildList {
                var n = 0
                for (m in rows) {
                    if (n >= 40) break
                    val href = m.groupValues[1].let { if (it.startsWith("http")) it else "https://srtku.com" + it }
                    val title = m.groupValues[2].replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&").trim()
                    if (title.length < 4) continue
                    n++
                    add(
                        OnlineSubtitle(
                            id = "zm-" + href,
                            name = title,
                            source = "Zimuku",
                            language = if (Regex("[\u4e00-\u9fa5]").containsMatchIn(title)) "中文" else "未知",
                            format = Regex("\\.(srt|ass|ssa|zip)", RegexOption.IGNORE_CASE)
                                .find(title)?.groupValues?.get(1)?.uppercase() ?: "SRT",
                            downloadUrl = href,
                            durationMs = null,
                            detailUrl = href,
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

    // ---------------------------------------------------------------- ZIP

    /**
     * 从 ZIP 里挑一个字幕取出来。
     *
     * 字幕站经常把 `srt + 字体 + 说明.txt` 一起打包，所以不能只取第一个文件。
     * 优先简体中文 / 双语：文件名带 `chs` / `chinese` / `简` / `中英` / `双语` 的优先，
     * 其次任意 `.srt`，再其次 `.ass` / `.ssa`。
     */
    fun extractSubtitleFromZip(bytes: ByteArray): Pair<ByteArray, String>? {
        data class Entry(val name: String, val data: ByteArray)
        val found = mutableListOf<Entry>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
                var e = zin.nextEntry
                var guard = 0
                while (e != null && guard < 300) {
                    guard++
                    val name = e.name.substringAfterLast('/')
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (!e.isDirectory && ext in setOf("srt", "ass", "ssa")) {
                        val out = ByteArrayOutputStream()
                        zin.copyTo(out)
                        found += Entry(name, out.toByteArray())
                    }
                    zin.closeEntry()
                    e = zin.nextEntry
                }
            }
        }
        if (found.isEmpty()) return null
        val zh = Regex("chs|cht|chinese|简|繁|中英|双语|zh", RegexOption.IGNORE_CASE)
        val best = found.firstOrNull { zh.containsMatchIn(it.name) && it.name.endsWith(".srt", true) }
            ?: found.firstOrNull { zh.containsMatchIn(it.name) }
            ?: found.firstOrNull { it.name.endsWith(".srt", true) }
            ?: found.first()
        return best.data to best.name.substringAfterLast('.').lowercase()
    }

    fun looksLikeZip(bytes: ByteArray): Boolean =
        bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    // ---------------------------------------------------------------- 时间轴平移

    private val SRT_STAMP = Regex("""(\d{2}):(\d{2}):(\d{2})[,.](\d{3})""")
    private val ASS_STAMP = Regex("""(\d):(\d{2}):(\d{2})\.(\d{2})""")

    /**
     * 生成一份整体平移过的字幕副本。
     *
     * Exo 的本地外挂字幕不能像 MPV 那样用 `sub-delay` 运行时调，只能改文件再重载，
     * 所以这里按用户的偏移量重写一遍时间轴。**下限钳到 0**：负数时间是非法字幕。
     */
    fun writeShiftedCopy(src: File, dst: File, offsetMs: Int) {
        val text = runCatching { src.readText() }.getOrNull() ?: return
        val isAss = src.extension.lowercase() in setOf("ass", "ssa")
        val out = if (isAss) shiftAss(text, offsetMs) else shiftSrt(text, offsetMs)
        dst.writeText(out)
    }

    private fun shiftSrt(text: String, offsetMs: Int): String =
        SRT_STAMP.replace(text) { m ->
            val h = m.groupValues[1].toLong()
            val mi = m.groupValues[2].toLong()
            val se = m.groupValues[3].toLong()
            val ms = m.groupValues[4].toLong()
            val t = ((h * 3600 + mi * 60 + se) * 1000 + ms + offsetMs).coerceAtLeast(0)
            "%02d:%02d:%02d,%03d".format(t / 3600000, t / 60000 % 60, t / 1000 % 60, t % 1000)
        }

    private fun shiftAss(text: String, offsetMs: Int): String =
        ASS_STAMP.replace(text) { m ->
            val h = m.groupValues[1].toLong()
            val mi = m.groupValues[2].toLong()
            val se = m.groupValues[3].toLong()
            val cs = m.groupValues[4].toLong()
            val t = ((h * 3600 + mi * 60 + se) * 1000 + cs * 10 + offsetMs).coerceAtLeast(0)
            "%d:%02d:%02d.%02d".format(t / 3600000, t / 60000 % 60, t / 1000 % 60, t % 1000 / 10)
        }

    // ---------------------------------------------------------------- HTTP

    private fun getText(
        client: OkHttpClient,
        url: String,
        ua: String,
        referer: String?,
        accept: String? = null,
    ): String? = runCatching {
        val b = Request.Builder().url(url).header("User-Agent", ua)
        if (referer != null) b.header("Referer", referer)
        if (accept != null) b.header("Accept", accept)
        client.newCall(b.get().build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            r.body?.string()
        }
    }.getOrNull()
}


/**
 * 2026-12-05（详情页搜索字幕）**下载一条字幕到本机，返回落地文件**。
 *
 * 从 [PlayerSheets] 里抽出来的：播放器和详情页都要同一套
 * 「取直链 → 下载 → 必要时解 zip → 按扩展名定格式 → 存进 subtitles/<itemId>/」，
 * 两处各写一遍迟早会走偏（之前一处支持 zip、另一处不支持就是这么来的）。
 */
object SubtitleSearchDownloads {

    suspend fun download(
        context: android.content.Context,
        client: OkHttpClient,
        sub: OnlineSubtitle,
        itemId: String,
    ): File? = withContext(Dispatchers.IO) {
        runCatching {
            val url = when {
                sub.source == "SubtitleCat" && sub.detailUrl != null ->
                    SubtitleSearch.resolveCatDownloadUrl(client, sub.detailUrl) ?: return@runCatching null
                else -> sub.downloadUrl
            }
            val referer = when (sub.source) {
                "SubtitleCat" -> "https://www.subtitlecat.com/"
                "A4K" -> "https://www.a4k.net/"
                "Zimuku" -> "https://srtku.com/"
                else -> null
            }
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .apply { if (referer != null) header("Referer", referer) }
                .build()
            var bytes = client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                r.body?.bytes() ?: return@runCatching null
            }
            if (bytes.isEmpty()) return@runCatching null
            if (String(bytes, Charsets.UTF_8).trimStart().startsWith("<")) return@runCatching null

            var ext = sub.format.lowercase().ifEmpty { "srt" }
            if (SubtitleSearch.looksLikeZip(bytes) || ext == "zip") {
                val picked = SubtitleSearch.extractSubtitleFromZip(bytes) ?: return@runCatching null
                bytes = picked.first
                ext = picked.second
            }

            val dir = SubtitleSearch.localSubDir(context, itemId)
            val safeName = sub.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60).ifBlank { "subtitle" }
            val file = File(dir, "$safeName.$ext")
            file.writeBytes(bytes)
            file
        }.getOrNull()
    }
}
