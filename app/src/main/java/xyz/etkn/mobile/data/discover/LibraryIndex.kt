package xyz.etkn.mobile.data.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.api.LibraryQuery
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.net.str

/**
 * 2026-12-23 **豆瓣列表「已入库」状态索引**（轻量、内存、只读）。
 *
 * 豆瓣条目来自公开接口，没有服务端的 `in_library` / `media_item_id` 字段；
 * 这里从当前账号的媒体库拉一份**极简索引**（只存 id / 豆瓣 id / 归一化片名 / 年份 / 类型），
 * 在内存里按「豆瓣 id 精确 → 类型 + 归一化片名 + 年份(±1)」匹配后，
 * 给 [DiscoverItem] 补上 `in_library` 与 `media_item_id`，让探索页与详情页复用
 * 既有的「已入库」角标 / 「在片库观看」按钮。
 *
 * 约定：
 * - 只存短字符串，不存简介海报；几千部片库只占数百 KB ~ 1MB。
 * - 30 分钟 TTL + 按账号 key 隔离（切账号会重建，不串号）。
 * - 用 [Mutex] 防并发重复拉取；构建完成前 [annotate] 是 O(1) 的内存查表，未命中返回原对象。
 */
class LibraryIndex(private val apiProvider: () -> EtknApi, private val accountKeyProvider: () -> String?) {

    private data class Row(val id: String, val kind: DiscoverKind, val normTitle: String, val year: Int?)

    private val mutex = Mutex()

    @Volatile private var builtAtMs: Long = 0L
    @Volatile private var ownerKey: String = ""
    @Volatile private var byDoubanId: Map<String, String> = emptyMap()
    @Volatile private var byTitle: Map<String, List<Row>> = emptyMap()
    @Volatile private var generation: Int = 0

    /** 当前索引版本号（每次重建 +1），供页面判断是否需要重新 annotate。 */
    fun generation(): Int = generation

    private fun fresh(accountKey: String): Boolean =
        builtAtMs > 0L && ownerKey == accountKey && System.currentTimeMillis() - builtAtMs < TTL_MS

    /**
     * 确保索引与当前账号一致；[force] 为 true 时强制重建（下拉刷新用）。
     * 失败时保留旧索引（不把已点亮的角标清掉）。
     */
    suspend fun ensureLoaded(force: Boolean = false) {
        val accountKey = accountKeyProvider() ?: return
        if (!force && fresh(accountKey)) return
        mutex.withLock {
            if (!force && fresh(accountKey)) return@withLock
            val built = withContext(Dispatchers.IO) { build(accountKey) } ?: return@withLock
            byDoubanId = built.first
            byTitle = built.second
            ownerKey = accountKey
            builtAtMs = System.currentTimeMillis()
            generation++
        }
    }

    /** 无网络调用前的兜底：如果从未建过且正在别处等待，直接返回。 */
    private suspend fun build(accountKey: String): Pair<Map<String, String>, Map<String, List<Row>>>? {
        val api = apiProvider()
        val doubanMap = HashMap<String, String>()
        val titleMap = HashMap<String, MutableList<Row>>()
        var start = 0
        var pages = 0
        val seenLibs = HashSet<String>()
        try {
            val libraries = runCatching { api.libraries() }.getOrDefault(emptyList())
            for (lib in libraries) {
                if (lib.id.isBlank()) continue
                if (!seenLibs.add(lib.id)) continue
                start = 0
                while (pages < MAX_PAGES) {
                    val page = api.libraryItems(
                        LibraryQuery(parentId = lib.id, includeTypes = TYPES, sort = SortKeyForIndex),
                        start = start,
                        limit = PAGE_SIZE,
                    )
                    if (page.items.isEmpty()) break
                    for (item in page.items) addRow(item, doubanMap, titleMap)
                    pages++
                    start += page.items.size
                    if (page.items.size < PAGE_SIZE || page.total in 1..start) break
                }
            }
        } catch (_: Exception) {
            /** 拉取失败 → 返回 null，保留旧索引。 */
            return null
        }
        if (titleMap.isEmpty() && doubanMap.isEmpty()) return null
        /** 同一片名可能有多个条目：按年份排序，匹配时取最接近的。 */
        val frozen = titleMap.mapValues { (_, rows) -> rows.sortedBy { it.year ?: Int.MAX_VALUE } }
        return doubanMap to frozen
    }

    private fun addRow(item: Item, doubanMap: HashMap<String, String>, titleMap: HashMap<String, MutableList<Row>>) {
        val kind = when {
            item.type == "Series" || item.isSeries -> DiscoverKind.Series
            item.type == "Movie" -> DiscoverKind.Movie
            else -> return
        }
        val title = item.name.trim()
        if (title.isEmpty()) return
        val norm = normalizeTitle(title)
        if (norm.isEmpty()) return
        val year = item.productionYear ?: regexYear(item.premiereDate)
        val row = Row(item.id, kind, norm, year)
        titleMap.getOrPut("${kind.wire}|$norm") { ArrayList() }.add(row)
        item.providerIds["Douban"]?.trim()?.takeIf { it.isNotEmpty() }?.let { doubanMap[it] = item.id }
        item.providerIds["douban"]?.trim()?.takeIf { it.isNotEmpty() }?.let { doubanMap[it] = item.id }
    }

    /** 查表：优先直连字段；再按豆瓣 id；最后按「类型 + 归一化片名 + 年份 ±1」。 */
    fun findItemId(item: DiscoverItem): String? {
        if (item.inLibrary && item.mediaItemId.isNotEmpty()) return item.mediaItemId
        val rawDouban = item.raw.str("douban_id").ifEmpty { item.id.removePrefix("douban:") }
        if (rawDouban.isNotEmpty() && rawDouban.all { it.isDigit() }) {
            byDoubanId[rawDouban]?.let { return it }
        }
        val norm = normalizeTitle(item.title)
        if (norm.isEmpty()) return null
        val rows = byTitle["${item.kind.wire}|$norm"] ?: return null
        val year = parseYear(item.year)
        if (year == null) return null
        return rows.firstOrNull { r -> r.year != null && kotlin.math.abs(r.year - year) <= 1 }?.id
    }

    /** 给单条结果补 `in_library` / `media_item_id`；未命中返回原对象。 */
    fun annotate(item: DiscoverItem): DiscoverItem {
        if (item.inLibrary) return item
        val matched = findItemId(item) ?: return item
        return item.copyWith(
            "in_library" to JsonPrimitive(true),
            "media_item_id" to JsonPrimitive(matched),
        )
    }

    /** 批量 annotate（列表页用）。 */
    fun annotateAll(items: List<DiscoverItem>): List<DiscoverItem> {
        var changed = false
        val mapped = items.map { item ->
            val next = annotate(item)
            if (next !== item) changed = true
            next
        }
        return if (changed) mapped else items
    }

    companion object {
        private const val TTL_MS = 30 * 60 * 1000L
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 50
        private const val TYPES = "Movie,Series"

        /**
         * 排序用 Name（客户端真正关心的是条目集合，不需要按时间倒序）。
         * 复用已有枚举避免新增常量。
         */
        private val SortKeyForIndex = xyz.etkn.mobile.data.api.SortKey.SortName

        private val YEAR_RE = Regex("(19|20)\\d{2}")
        private val PUNCT = Regex("[\\s:：·・\\-—_.，。!！?？()（）《》\\[\\]【】「」『』、'\"]")

        /** 归一化：统一全半角、转小写、去掉空白与常见标点。 */
        fun normalizeTitle(raw: String): String {
            val unified = StringBuilder(raw.length)
            for (ch in raw) {
                when {
                    ch in '！'..'～' -> unified.append((ch.code - 0xFEE0).toChar())
                    ch == '\u3000' -> unified.append(' ')
                    else -> unified.append(ch)
                }
            }
            return PUNCT.replace(unified.toString().trim().lowercase(), "")
        }

        private fun parseYear(text: String): Int? = YEAR_RE.find(text)?.value?.toIntOrNull()

        private fun regexYear(text: String?): Int? = text?.let { YEAR_RE.find(it)?.value?.toIntOrNull() }
    }
}
