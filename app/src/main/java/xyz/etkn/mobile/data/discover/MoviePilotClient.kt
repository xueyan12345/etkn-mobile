package xyz.etkn.mobile.data.discover

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.net.EtknJson
import xyz.etkn.mobile.data.net.bool
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.objects
import xyz.etkn.mobile.data.net.str
import java.io.IOException
import java.net.URLEncoder

/**
 * 用户口径（2026-12-05）**接入 MoviePilot 豆瓣探索数据源**。
 *
 * 只在「我的 → MoviePilot」配好地址 + API Token 之后才启用；
 * 未配置时探索页行为必须与接入前 100% 一致（不显示「豆瓣」入口）。
 *
 * 与 ETKN 无关：这是直连用户自建 MoviePilot（默认 :3000）的一组只读查询，
 * 鉴权统一是 `X-API-KEY: <API_TOKEN>`，token 取 MoviePilot `app.env` 里的 `API_TOKEN`。
 *
 * ## 实测过的接口契约（2026-12-05，curl 实测，非文档抄写）
 * ```
 * GET  /api/v1/discover/douban_movies?sort=S&tags=喜剧,2023&page=1&count=30
 * GET  /api/v1/discover/douban_tvs   （参数完全相同）
 *      → {"success":true,"data":[ {douban_id, media_id, title, title_year,
 *                                  poster_path(完整 URL), vote_average, year(字符串)} ]}
 * GET  /api/v1/media/mapping?media_source=douban&media_id=1292052&type=movie
 *      → {"success":true,"data":{...,"tmdb_id":278,"tmdb_type":"movie"}}
 * POST /api/v1/media/mapping/match  {"media_source":"douban","media_id":..,"type":"movie"}
 * GET  /api/v1/media/recognize?title=肖申克的救赎&subtitle=1994
 *      → {"success":true,"data":{"media_info":{"tmdb_id":278}}}
 * ```
 *
 * 注意两处实测坑：
 *  · `overview` 在豆瓣发现接口里是「年份 / 地区 / 类型 / 导演 / 主演」标签行，不是简介 →
 *    这里统一塞空串，避免详情页把标签行当简介显示。
 *  · `tmdb_id` 在发现接口里恒为 null，必须走 mapping 换。
 */
class MoviePilotClient(private val http: OkHttpClient, context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<MoviePilotConfig> = _config.asStateFlow()

    private fun read(): MoviePilotConfig = MoviePilotConfig(
        url = prefs.getString(KEY_URL, "").orEmpty(),
        token = prefs.getString(KEY_TOKEN, "").orEmpty(),
    )

    /** 保存前统一去空格与尾斜杠，后续拼路径不需要再处理。 */
    fun save(url: String, token: String) {
        val normalized = url.trim().trimEnd('/')
        prefs.edit().putString(KEY_URL, normalized).putString(KEY_TOKEN, token.trim()).apply()
        _config.value = MoviePilotConfig(normalized, token.trim())
    }

    fun clear() {
        prefs.edit().remove(KEY_URL).remove(KEY_TOKEN).apply()
        _config.value = MoviePilotConfig()
    }

    /** 设置页「测试并保存」：2xx 且 `success == true` 才算连通。 */
    suspend fun testConnection(url: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        val base = url.trim().trimEnd('/')
        if (base.isEmpty() || token.isBlank()) {
            return@withContext Result.failure(IOException("地址或 API Token 不能为空"))
        }
        runCatching {
            val json = request(base, "/api/v1/discover/douban_movies?sort=S&page=1&count=1", token)
            if (!json.bool("success", true)) throw IOException(json.str("message").ifEmpty { "服务端返回失败" })
        }
    }

    /**
     * 一页豆瓣探索结果。
     *
     * `count` 固定 30（与 MoviePilot Web 端一致）；返回不足 30 条即视为最后一页，
     * 这样不需要额外的 total 字段也能继续翻页。
     */
    suspend fun fetchDouban(
        config: MoviePilotConfig,
        kind: DiscoverKind,
        sort: String,
        tags: List<String>,
        page: Int,
    ): DiscoverPage = withContext(Dispatchers.IO) {
        if (!config.enabled) throw IOException("MoviePilot 未配置")
        val path = buildString {
            append(if (kind == DiscoverKind.Movie) "/api/v1/discover/douban_movies" else "/api/v1/discover/douban_tvs")
            append("?sort=").append(enc(sort.ifEmpty { "U" }))
            append("&page=").append(page)
            append("&count=").append(PAGE_SIZE)
            if (tags.isNotEmpty()) append("&tags=").append(enc(tags.joinToString(",")))
        }
        val root = request(config.url, path, config.token)
        val rows = (root["data"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: root.objects("data")
        val items = rows.mapNotNull { raw -> doubanItem(raw, kind) }
        DiscoverPage(items, if (items.size < PAGE_SIZE) page else page + 1)
    }

    /**
     * 2026-12-05（豆瓣榜单）**拉一个固定榜单的一页**。
     *
     * `/api/v1/recommend/` 下的接口只认 `page`/`count`（实测），没有排序/标签参数。
     * 其余（鉴权头、条目解析、分页判定）与 [fetchDouban] 完全一致，复用 [request] / [doubanItem]。
     */
    suspend fun fetchDoubanChart(
        config: MoviePilotConfig,
        chart: DoubanChart,
        page: Int,
    ): DiscoverPage = withContext(Dispatchers.IO) {
        if (!config.enabled) throw IOException("MoviePilot 未配置")
        val path = "${chart.path}?page=$page&count=$PAGE_SIZE"
        val root = request(config.url, path, config.token)
        val rows = (root["data"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: root.objects("data")
        val items = rows.mapNotNull { raw -> doubanItem(raw, chart.kind) }
        DiscoverPage(items, if (items.size < PAGE_SIZE) page else page + 1)
    }

    /**
     * 豆瓣条目 → 统一 [DiscoverItem]。字段名全部按实测：
     * `douban_id`（没有 `id` 这个键）、`title`、`poster_path`（完整 URL）、
     * `vote_average`（double）、`year`（字符串，如 `"1984"`）。
     */
    private fun doubanItem(raw: JsonObject, kind: DiscoverKind): DiscoverItem? {
        val doubanId = raw.str("douban_id").ifEmpty { raw.str("media_id") }
        if (doubanId.isEmpty()) return null
        val normalized = JsonObject(
            LinkedHashMap(raw).apply {
                put("id", JsonPrimitive(doubanId))
                put("douban_id", JsonPrimitive(doubanId))
                put("media_type", JsonPrimitive(kind.mediaType))
                put("overview", JsonPrimitive(""))
            },
        )
        return DiscoverItem(normalized, kind)
    }

    /**
     * 2026-12-06（豆瓣卡片点击卡 2 秒）**豆瓣 id → TMDb id 的内存缓存**。
     *
     * 同一部片退出来再点，原来要重新走一遍外网（mapping/match + recognize
     * 两三趟 RTT）。这里记下已经解析过的一对，命中就是 0ms。
     * 键带上 mediaType，避免「电影 1292052」与「剧集 1292052」互相污染。
     */
    private val tmdbCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** 命中缓存则立刻返回；未解析过返回 null（调用方据此决定是秒进还是先给临时 id）。 */
    fun cachedTmdbId(item: DiscoverItem): String? {
        val doubanId = item.raw.str("douban_id").ifEmpty { item.id }
        if (doubanId.isEmpty()) return null
        return tmdbCache["${item.kind.mediaType}:$doubanId"]
    }

    /**
     * 豆瓣 id → TMDb id。三级兜底 + 内存缓存，任一命中即返回：
     * ```
     * ⓪ 内存缓存                         （同一部片重复点击 0ms）
     * ① POST /api/v1/media/mapping/match  （按需查找并写回共享表）
     * ② GET  /api/v1/media/recognize      （标题 + 年份走识别）
     * ③ ETKN 侧的 TMDb 搜索兜底            （MoviePilot 有数据但换不出 id 时）
     * ```
     * 全部失败返回 null，由调用方提示「未匹配到 TMDb 条目」。
     */
    suspend fun resolveTmdbId(config: MoviePilotConfig, item: DiscoverItem, fallbackApi: EtknApi): String? =
        withContext(Dispatchers.IO) {
            if (!config.enabled) return@withContext null
            val doubanId = item.raw.str("douban_id").ifEmpty { item.id }
            val type = item.kind.mediaType
            if (doubanId.isEmpty()) return@withContext null

            // ⓪ 已解析过的直接返回（0ms）
            val cacheKey = "$type:$doubanId"
            tmdbCache[cacheKey]?.let { return@withContext it }

            /**
             * ① 按需查找（会写回共享表）。
             *
             * 2026-12-06：**去掉了原来单独那一趟 GET /api/v1/media/mapping**。
             * 服务端 mapping/match 本身就先查已有映射再实时匹配，一趟顶两趟，
             * 少一次外网 RTT 直接砍掉约 1/3 的等待时间。
             */
            runCatching {
                val body = buildJsonObject {
                    put("media_source", "douban")
                    put("media_id", doubanId)
                    put("type", type)
                }
                val root = request(
                    config.url,
                    "/api/v1/media/mapping/match",
                    config.token,
                    method = "POST",
                    json = body.toString(),
                )
                tmdbOf(root)
            }.getOrNull()?.let {
                tmdbCache[cacheKey] = it
                return@withContext it
            }

            // ② 标题 + 年份识别
            runCatching {
                val root = request(
                    config.url,
                    "/api/v1/media/recognize?title=${enc(item.title)}" +
                        (item.year.takeIf { it.isNotEmpty() }?.let { "&subtitle=${enc(it)}" } ?: ""),
                    config.token,
                )
                val data = root["data"] as? JsonObject ?: root.obj("data")
                val media = data?.obj("media_info")
                positive(media?.str("tmdb_id").orEmpty())
            }.getOrNull()?.let {
                tmdbCache[cacheKey] = it
                return@withContext it
            }

            // ③ ETKN TMDb 搜索兜底
            runCatching {
                val page = fallbackApi.discoverQuery(item.kind, DiscoverFilter(query = item.title).body(item.kind, 1))
                val exact = page.items.firstOrNull { it.year == item.year && it.title == item.title }
                (exact ?: page.items.firstOrNull())?.id?.takeIf { it.isNotEmpty() }
            }.getOrNull()?.also { tmdbCache[cacheKey] = it }
        }

    /** `{"success":true,"data":{"tmdb_id":278}}` 里的有效 id；无效返回 null。 */
    private fun tmdbOf(root: JsonObject): String? {
        if (!root.bool("success", true)) return null
        val data = root["data"] as? JsonObject ?: root.obj("data")
        return positive(data?.str("tmdb_id").orEmpty())
    }

    private fun positive(value: String): String? {
        val number = value.trim().toIntOrNull() ?: return null
        return number.takeIf { it > 0 }?.toString()
    }

    private fun request(
        base: String,
        path: String,
        token: String,
        method: String = "GET",
        json: String? = null,
    ): JsonObject {
        val builder = Request.Builder()
            .url(base.trimEnd('/') + path)
            .header("X-API-KEY", token)
            .header("Accept", "application/json")
        when (method) {
            "POST" -> builder.post((json ?: "{}").toRequestBody(JSON))
            else -> builder.get()
        }
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                val detail = runCatching { EtknJson.parseToJsonElement(text) as JsonObject }
                    .getOrNull()?.str("message")
                    .orEmpty()
                throw IOException(detail.ifEmpty { "请求失败（HTTP ${response.code}）" })
            }
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return JsonObject(emptyMap())
            return runCatching { EtknJson.parseToJsonElement(trimmed) as JsonObject }
                .getOrElse { throw IOException("返回内容不是 JSON") }
        }
    }

    companion object {
        private const val PREFS = "etkn_moviepilot"
        private const val KEY_URL = "url"
        private const val KEY_TOKEN = "token"

        /** 与 MoviePilot Web 端一致：一页 30 条。 */
        const val PAGE_SIZE = 30

        private val JSON = "application/json; charset=utf-8".toMediaType()

        private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    }
}

/** 用户自建 MoviePilot 的地址与 API Token；两者都非空才算启用。 */
data class MoviePilotConfig(val url: String = "", val token: String = "") {
    val enabled: Boolean get() = url.isNotBlank() && token.isNotBlank()
}
