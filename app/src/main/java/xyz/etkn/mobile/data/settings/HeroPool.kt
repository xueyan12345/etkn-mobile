package xyz.etkn.mobile.data.settings

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.api.LibraryQuery
import xyz.etkn.mobile.data.model.Item

/**
 * **轮播图专用影片池**（2026-11-30 重构）。
 *
 * 用户原话：
 * ```
 * 「你直接在这个APP的后台做一个，把所有影片的名全缓冲到一个池子里，
 *   相当于这个池子就专门存它，然后你每次打开，你就直接在这池子里随机摇就完事了呗，
 *   摇出来名，然后再加载信息」
 * 「每次打开之后，你都重新刷新这个影片池，这个影片池后台也不影响前边的任何东西，
 *   有变化你就更新，没变化就不动」
 * ```
 *
 * ## 设计
 * ```
 * 池子内容：全库所有可轮播条目（完整 Item），按账号分开存
 * 重建时机：每次进首页时后台跑一次；内容没变就不写盘
 * 摇号方式：直接读本地池（毫秒级），不经过任何网络
 * ```
 *
 * ## 为什么存完整 Item
 * `Item` 有 30+ 个必填字段，只存 id/name 的话摇出来无法构造合法对象。
 * 存完整对象后，摇出来直接能显示标题 / 年份 / 评分 / 海报，零额外请求。
 *
 * 体积：1018 条 × 约 1KB ≈ 1MB（h 账号实测），可接受。
 * 对比 App 现有的其他缓存（接口响应几百 MB、图片 384MB、视频按 GB 计），可忽略。
 *
 * ## 与旧 HeroSnapshot 的区别
 * ```
 * HeroSnapshot：存「上一次抽中的 8 个 id」→ 导致每次都一样
 * HeroPool    ：存「全库所有条目」→ 每次从池子里重新摇，必然不同
 * ```
 */
object HeroPool {
    private const val FILE = "etkn_hero_pool"
    private const val KEY_JSON = "items_json"
    private const val KEY_SIG = "sig"
    private const val KEY_AT = "built_at"
    private const val KEY_COUNT = "pool_count"

    /** 上次重建的本地日期（yyyy-MM-dd）—— 用来实现「每天只拉一次」。 */
    private const val KEY_BUILT_DAY = "built_day"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 池子里的一条。 */
    data class Entry(val item: Item) {
        val id: String get() = item.id
    }

    private fun prefs(context: Context, accountKey: String) =
        context.getSharedPreferences("${FILE}_$accountKey", Context.MODE_PRIVATE)

    /** 池子是否可用（存在且有内容）。 */
    fun isFresh(context: Context, accountKey: String?): Boolean {
        if (accountKey.isNullOrBlank()) return false
        val raw = prefs(context, accountKey).getString(KEY_JSON, null) ?: return false
        return raw.length > 2
    }

    /** 读整个池子。解析失败返回空列表。 */
    fun read(context: Context, accountKey: String?): List<Entry> {
        if (accountKey.isNullOrBlank()) return emptyList()
        val raw = prefs(context, accountKey).getString(KEY_JSON, null) ?: return emptyList()
        if (raw.length <= 2) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { el ->
                runCatching { Entry(Item.from(el.jsonObject)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    /** 池子里有多少条（用于日志/调试）。 */
    fun size(context: Context, accountKey: String?): Int {
        if (accountKey.isNullOrBlank()) return 0
        return prefs(context, accountKey).getInt(KEY_COUNT, 0)
    }

    /**
     * 从所有库拉全量，重建池子。
     *
     * 在后台协程调用（IO + 网络）。每库翻页直到拿完（服务端单页上限 500）。
     */
    suspend fun rebuild(
        context: Context,
        accountKey: String?,
        api: EtknApi,
        libraries: List<Item>,
        skipTypes: Set<String>,
    ): Int {
        if (accountKey.isNullOrBlank()) return 0

        /**
         * **每个账号每天只重建一次**（2026-12-01 用户口径）。
         *
         * 用户原话：
         * ```
         * 「这个池子每天只拉取一次，就是一天之内如果多次切换账号，
         *   就只拉取第一次切换的那一次，今天内再次切换它就不拉取」
         * ```
         *
         * ## 为什么需要
         * 首页有两个入口（独立路由 + 底部导航 Tab），各自会 new 一个 HomeViewModel，
         * 每次切账号都会走到这里。实测一次切账号触发了 4 次 rebuild，
         * 同一份 1030 条数据被拉 4 遍，拼 4 份 List，浪费内存和 CPU。
         *
         * ## 判断方式
         * 看 `KEY_BUILT_DAY`（"yyyy-MM-dd" 本地日期）是否等于今天：
         *  · 相等 → 今天已经建过，直接返回现有条数，完全不碰网络
         *  · 不等 → 允许重建，成功后写入今天的日期
         *
         * 用「本地日期」而不是「距上次多少小时」——
         * 用户说的是「当天内」，跨零点就该重新拉一次。
         */
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        val p0 = prefs(context, accountKey)
        if (p0.getString(KEY_BUILT_DAY, null) == today) {
            val cached = p0.getInt(KEY_COUNT, 0)
            if (cached > 0) {
                android.util.Log.i(
                    "ETKN-Hero",
                    "池子今天($today)已建过，跳过重建（$cached 条）",
                )
                /* 诊断（临时）：池子里存下来的样本还有没有 backdrop / imageTags */
                run {
                    val sample = runCatching { read(context, accountKey).firstOrNull()?.item }.getOrNull()
                    android.util.Log.i(
                        "ETKN-Hero",
                        "HeroPool skip(today): cached=$cached sample=${sample?.id} " +
                            "bd=${sample?.backdropTags} img=${sample?.imageTags?.keys}",
                    )
                }
                return cached
            }
        }
        val collected = ArrayList<Item>(1500)

        for (lib in libraries) {
            if (lib.collectionType in skipTypes) continue
            val types = when (lib.collectionType) {
                "movies" -> "Movie"
                "tvshows" -> "Series"
                else -> null
            }
            var start = 0
            var failed = false
            try {
                while (true) {
                    val page = api.libraryItems(
                        LibraryQuery(parentId = lib.id, includeTypes = types),
                        start = start,
                        limit = 500,
                    )
                    if (page.items.isEmpty()) break
                    collected += page.items
                    if (collected.size >= page.total || page.items.size < 500) break
                    start += page.items.size
                }
            } catch (_: Exception) {
                failed = true
            }
            /**
             * **某个库请求失败就不能整批覆盖池子**（2026-11-30）。
             *
             * 用户提醒：
             * ```
             * 「万一以后影片删掉了，对应的那个池子影片也要删掉，要不这摇出来也放不了」
             * ```
             * 反向同理：如果这次某个库没拉到（网络抖动），
             * 那批条目会被误判成「已删除」而从池子里清掉。
             * 所以只要有一个库失败，就放弃本次重建，保留旧池子。
             */
            if (failed) return 0
        }

        if (collected.isEmpty()) return 0

        /**
         * **内容没变就不写盘**（用户口径「有变化你就更新，没变化就不动」）。
         *
         * 签名 = 所有 id 排序后拼起来。数量变了或有增删 → 签名不同 → 写盘。
         */
        val signature = collected.map { it.id }.sorted().joinToString(",")
        val p = prefs(context, accountKey)
        if (p.getString(KEY_SIG, null) == signature) {
            /* 诊断（临时）：签名没变时池子里的样本字段 */
            run {
                val sample = runCatching { read(context, accountKey).firstOrNull()?.item }.getOrNull()
                android.util.Log.i(
                    "ETKN-Hero",
                    "HeroPool skip(sig): count=${collected.size} sample=${sample?.id} " +
                        "bd=${sample?.backdropTags} img=${sample?.imageTags?.keys}",
                )
            }
            return collected.size
        }

        /**
         * 存**重建后的最小字段集**（不存原始 JSON）。
         *
         * 原始 JsonObject 每条约 3-6KB（带 People / MediaSources / UserData），
         * 1000 条就是 4-6MB，SharedPreferences 读写会明显变慢。
         *
         * 这里只留轮播首屏需要的字段，约 300-500 字节/条 → 总约 400KB。
         * 摇出来能直接显示：标题、年份、评分、类型；海报由 Coil 按 id 异步拉。
         */
        val array = buildJsonArray {
            collected.forEach { item ->
                add(buildJsonObject {
                    put("Id", item.id)
                    put("Name", item.name)
                    put("Type", item.type)
                    item.collectionType?.let { put("CollectionType", it) }
                    item.seriesId?.let { put("SeriesId", it) }
                    item.seriesName?.let { put("SeriesName", it) }
                    item.overview?.takeIf { it.isNotBlank() }?.let { put("Overview", it.take(200)) }
                    item.productionYear?.let { put("ProductionYear", it) }
                    item.premiereDate?.let { put("PremiereDate", it) }
                    item.officialRating?.let { put("OfficialRating", it) }
                    if (item.runTimeTicks > 0) put("RunTimeTicks", item.runTimeTicks)
                    item.communityRating?.let { put("CommunityRating", it) }
                    item.tmdbRating?.let { put("TMDbRating", it) }
                    item.imdbRating?.let { put("IMDbRating", it) }
                    /* 海报 tag 必须带上，否则 Coil 拼不出图 URL */
                    if (item.imageTags.isNotEmpty()) {
                        put("ImageTags", buildJsonObject {
                            item.imageTags.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
                        })
                    }
                    if (item.backdropTags.isNotEmpty()) {
                        put("BackdropImageTags", buildJsonArray {
                            item.backdropTags.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                    if (item.genres.isNotEmpty()) {
                        put("Genres", buildJsonArray { item.genres.forEach { add(JsonPrimitive(it)) } })
                    }
                })
            }
        }

        p.edit().apply {
            putString(KEY_JSON, array.toString())
            putString(KEY_SIG, signature)
            putLong(KEY_AT, System.currentTimeMillis())
            putInt(KEY_COUNT, collected.size)
            /* 记下今天 —— 当天再切账号不会重复拉全库 */
            putString(
                KEY_BUILT_DAY,
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(java.util.Date()),
            )
        }.apply()
        return collected.size
    }

    fun clear(context: Context, accountKey: String?) {
        if (accountKey.isNullOrBlank()) return
        prefs(context, accountKey).edit().clear().apply()
    }
}
