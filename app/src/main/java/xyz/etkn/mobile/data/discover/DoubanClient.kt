package xyz.etkn.mobile.data.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.net.EtknJson
import xyz.etkn.mobile.data.net.double
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.objects
import xyz.etkn.mobile.data.net.str
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * 直连豆瓣公开只读接口，不需要任何服务端配置。
 *
 * 避坑要点：
 * 1. 请求 m.douban.com/rexxar/api/v2/... 必须带移动端 User-Agent、Referer 和 Accept，否则易 403/418。
 * 2. rexxar 分页参数是 start（0 起步偏移量），不是 page（1 起步页码）。
 * 3. 海报图 doubanio.com 的 Referer: https://movie.douban.com/ 已在 HttpClients.images 中统一注入。
 * 4. 5 分钟内存缓存（仅缓存非空结果），避免切 Tab/榜单重复请求触发豆瓣限流。
 */
class DoubanClient(private val http: OkHttpClient) {

    private data class CachedPage(val page: DiscoverPage, val atMs: Long)

    private val pageCache = ConcurrentHashMap<String, CachedPage>()
    private val tmdbCache = ConcurrentHashMap<String, String>()

    suspend fun fetchDouban(
        kind: DiscoverKind,
        sort: String,
        tags: List<String>,
        page: Int,
    ): DiscoverPage = withContext(Dispatchers.IO) {
        val sortCode = sort.ifEmpty { "U" }
        val tagsText = tags.joinToString(",")
        val cacheKey = "rec:${kind.wire}:$sortCode:$tagsText:$page"
        cachedPage(cacheKey)?.let { return@withContext it }

        val start = (page - 1).coerceAtLeast(0) * PAGE_SIZE
        val endpoint = if (kind == DiscoverKind.Movie) "movie/recommend" else "tv/recommend"
        val path = buildString {
            append("/rexxar/api/v2/").append(endpoint)
            append("?refresh=0&start=").append(start)
            append("&count=").append(PAGE_SIZE)
            append("&selected_categories=%7B%7D&uncollect=false")
            append("&sort=").append(enc(sortCode))
            if (tagsText.isNotEmpty()) append("&tags=").append(enc(tagsText))
        }
        val root = request(path)
        val rows = (root["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: root.objects("items")
        val items = rows.mapNotNull { raw -> doubanItem(raw, kind) }
        val total = root.int("total", 0)
        val totalPages = if (items.size < PAGE_SIZE || (total > 0 && start + items.size >= total)) page else page + 1
        val result = DiscoverPage(items, totalPages)
        if (items.isNotEmpty()) pageCache[cacheKey] = CachedPage(result, System.currentTimeMillis())
        result
    }

    suspend fun fetchDoubanChart(
        chart: DoubanChart,
        page: Int,
    ): DiscoverPage = withContext(Dispatchers.IO) {
        val cacheKey = "chart:${chart.collectionId}:$page"
        cachedPage(cacheKey)?.let { return@withContext it }

        val start = (page - 1).coerceAtLeast(0) * PAGE_SIZE
        val path = "/rexxar/api/v2/subject_collection/${chart.collectionId}/items" +
            "?os=ios&for_mobile=1&start=$start&count=$PAGE_SIZE"
        val root = request(path)
        val rows = (root["subject_collection_items"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: (root["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: root.objects("subject_collection_items").ifEmpty { root.objects("items") }
        val items = rows.mapNotNull { raw -> doubanItem(raw, chart.kind) }
        val total = root.int("total", 0)
        val totalPages = if (items.size < PAGE_SIZE || (total > 0 && start + items.size >= total)) page else page + 1
        val result = DiscoverPage(items, totalPages)
        if (items.isNotEmpty()) pageCache[cacheKey] = CachedPage(result, System.currentTimeMillis())
        result
    }

    private fun cachedPage(key: String): DiscoverPage? {
        val hit = pageCache[key] ?: return null
        if (System.currentTimeMillis() - hit.atMs > CACHE_TTL_MS) {
            pageCache.remove(key)
            return null
        }
        return hit.page
    }

    private fun doubanItem(raw: JsonObject, kind: DiscoverKind): DiscoverItem? {
        val doubanId = raw.str("id").ifEmpty { raw.str("douban_id") }
        if (doubanId.isEmpty()) return null
        val poster = listOf(
            raw.obj("pic")?.str("normal"),
            raw.obj("pic")?.str("large"),
            raw.obj("cover")?.str("url"),
            raw.str("cover_url"),
            raw.str("poster_path"),
        ).firstOrNull { !it.isNullOrBlank() }.orEmpty()
        val vote = raw.obj("rating")?.double("value") ?: raw.double("vote_average") ?: 0.0
        val year = raw.str("year").ifEmpty {
            YEAR_RE.find(raw.str("card_subtitle"))?.value.orEmpty()
        }
        val normalized = JsonObject(
            LinkedHashMap(raw).apply {
                put("id", JsonPrimitive(doubanId))
                put("douban_id", JsonPrimitive(doubanId))
                put("media_type", JsonPrimitive(kind.mediaType))
                if (poster.isNotEmpty()) put("poster_path", JsonPrimitive(poster))
                if (vote > 0.0) put("vote_average", JsonPrimitive(vote))
                if (year.isNotEmpty()) put("year", JsonPrimitive(year))
                put("overview", JsonPrimitive(""))
            },
        )
        return DiscoverItem(normalized, kind)
    }

    fun cachedTmdbId(item: DiscoverItem): String? {
        val doubanId = item.raw.str("douban_id").ifEmpty { item.id }.removePrefix("douban:")
        if (doubanId.isEmpty()) return null
        return tmdbCache["${item.kind.mediaType}:$doubanId"]
    }

    /**
     * 豆瓣 id → TMDb id（纯客户端解析，不依赖 MP）：
     * 0. 内存缓存（0ms）
     * 1. 用中文片名 + 年份调 ETKN TMDb 搜索
     * 2. 若未精准命中，请求豆瓣条目详情取 original_title / aka 再搜 ETKN TMDb
     */
    suspend fun resolveTmdbId(item: DiscoverItem, fallbackApi: EtknApi): String? =
        withContext(Dispatchers.IO) {
            val doubanId = item.raw.str("douban_id").ifEmpty { item.id }.removePrefix("douban:")
            val type = item.kind.mediaType
            if (doubanId.isEmpty()) return@withContext null

            val cacheKey = "$type:$doubanId"
            tmdbCache[cacheKey]?.let { return@withContext it }

            searchTmdb(fallbackApi, item.kind, item.title, item.year)?.let {
                tmdbCache[cacheKey] = it
                return@withContext it
            }

            // 中文名未命中时，补充查询豆瓣详情取原名/别名再搜一次
            val altNames = runCatching { fetchAltTitles(item.kind, doubanId) }.getOrDefault(emptyList())
            for (alt in altNames) {
                if (alt == item.title) continue
                searchTmdb(fallbackApi, item.kind, alt, item.year)?.let {
                    tmdbCache[cacheKey] = it
                    return@withContext it
                }
            }
            null
        }

    private suspend fun searchTmdb(
        api: EtknApi,
        kind: DiscoverKind,
        query: String,
        year: String,
    ): String? {
        if (query.isBlank()) return null
        val page = runCatching {
            api.discoverQuery(kind, DiscoverFilter(query = query).body(kind, 1))
        }.getOrNull() ?: return null
        if (page.items.isEmpty()) return null
        val exact = page.items.firstOrNull { it.year == year && it.title == query }
            ?: page.items.firstOrNull { year.isNotEmpty() && it.year == year }
            ?: page.items.firstOrNull { it.title == query }
            ?: page.items.firstOrNull()
        return exact?.id?.takeIf { it.isNotEmpty() }
    }

    private fun fetchAltTitles(kind: DiscoverKind, doubanId: String): List<String> {
        val segment = if (kind == DiscoverKind.Movie) "movie" else "tv"
        val detail = request("/rexxar/api/v2/$segment/$doubanId")
        val out = LinkedHashSet<String>()
        detail.str("original_title").trim().takeIf { it.isNotEmpty() }?.let(out::add)
        (detail["aka"] as? JsonArray)?.forEach { el ->
            (el as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
        }
        return out.toList()
    }

    private fun request(path: String): JsonObject {
        val req = Request.Builder()
            .url("https://m.douban.com$path")
            .header("User-Agent", DOUBAN_UA)
            .header("Referer", "https://m.douban.com/")
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("豆瓣请求失败（HTTP ${resp.code}）")
            }
            return EtknJson.parseToJsonElement(raw) as? JsonObject
                ?: throw IOException("豆瓣返回格式异常")
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val PAGE_SIZE = 30
        private const val CACHE_TTL_MS = 5 * 60_000L
        private val YEAR_RE = Regex("(19|20)\\d{2}")
        private const val DOUBAN_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    }
}
