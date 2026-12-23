package xyz.etkn.mobile.data.api

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import xyz.etkn.mobile.data.discover.CloudProvider
import xyz.etkn.mobile.data.discover.CloudResource
import xyz.etkn.mobile.data.discover.CloudResources
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.data.discover.DiscoverPage
import xyz.etkn.mobile.data.discover.DiscoverPerson
import xyz.etkn.mobile.data.discover.DiscoverSeason
import xyz.etkn.mobile.data.discover.PersonMatch
import xyz.etkn.mobile.data.events.AcquireStatus
import xyz.etkn.mobile.data.events.IngestPage
import xyz.etkn.mobile.data.model.EpisodePage
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.ItemsPage
import xyz.etkn.mobile.data.model.LibraryCounts
import xyz.etkn.mobile.data.model.LiveChapters
import xyz.etkn.mobile.data.model.MediaSource
import xyz.etkn.mobile.data.model.MusicHome
import xyz.etkn.mobile.data.model.MusicPage
import xyz.etkn.mobile.data.model.PlaybackInfo
import xyz.etkn.mobile.data.model.Playlist
import xyz.etkn.mobile.data.model.UserInfo
import xyz.etkn.mobile.data.model.itemList
import xyz.etkn.mobile.data.model.items
import xyz.etkn.mobile.data.net.ApiClient
import xyz.etkn.mobile.data.net.Credentials
import xyz.etkn.mobile.data.net.EtknException
import xyz.etkn.mobile.data.net.bool
import xyz.etkn.mobile.data.net.double
import xyz.etkn.mobile.data.net.enc
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.intOrNull
import xyz.etkn.mobile.data.net.long
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.objects
import xyz.etkn.mobile.data.net.query
import xyz.etkn.mobile.data.net.rows
import xyz.etkn.mobile.data.net.str
import xyz.etkn.mobile.data.net.strOrNull
import xyz.etkn.mobile.data.session.ActiveSession
import xyz.etkn.mobile.player.danmaku.DanmakuPage
import xyz.etkn.mobile.player.danmaku.DanmakuTimeline
import xyz.etkn.mobile.data.discover.SharedMusicItem
import xyz.etkn.mobile.data.diagnostics.AppLog

/** Sort keys exposed by the TV poster wall; ratings are separate server fields. */
enum class SortKey(val wire: String, val label: String) {
    DateCreated("DateCreated", "最新入库"),
    PremiereDate("PremiereDate", "首映日期"),
    SortName("SortName", "名称"),
    Tmdb("TMDbRating", "TMDb 评分"),
    Douban("DoubanRating", "豆瓣评分"),
    Imdb("IMDbRating", "IMDb 评分"),
    Critic("CriticRating", "烂番茄"),
    Year("ProductionYear", "年份"),
    Played("DatePlayed", "最近播放"),
    Random("Random", "随机"),
}

/**
 * 媒体库列表查询条件。
 *
 * 2026-12-03（#365）**补齐筛选菜单需要的四个维度**（详见 `FilterSheet`）：
 * - [played]：播放状态（任何 / 已播放 / 未播放 / 继续播放）
 * - [favoritesOnly]：收藏
 * - [genre]：类型（服务端 `Genres`）
 * - [tag]：标签（服务端 `Tags`，ETKN 支持）
 * - [year]：年份（服务端 `Years`）
 * - [studio]：出品公司 / 工作室（服务端 `Studios`）
 *
 * 全为空时行为与旧版完全一致（不带任何筛选参数）。
 *
 * 2026-12-03（#368）**单值改成集合**，支持多选：
 * 服务端这几个参数本来就接受逗号分隔的多值（`Genres=剧情,喜剧`），
 * 之前每项只能选一个，用户要「2026 和 2025 一起看」做不到。
 */
data class LibraryQuery(
    val parentId: String,
    val includeTypes: String?,
    val sort: SortKey = SortKey.DateCreated,
    val descending: Boolean = true,
    val favoritesOnly: Boolean = false,
    /** 类型（服务端 `Genres`），多选。 */
    val genres: Set<String> = emptySet(),
    /** 播放状态；null = 任何。 */
    val played: PlayedFilter? = null,
    /** 标签（服务端 `Tags`）。 */
    val tag: String? = null,
    /** 年份（服务端 `Years`），多选。 */
    val years: Set<String> = emptySet(),
    /** 电视网（服务端 `Networks`），多选。 */
    val studios: Set<String> = emptySet(),
    /** 出品公司（服务端 `Companies`），多选。 */
    val companies: Set<String> = emptySet(),
)

/**
 * 播放状态筛选。
 *
 * 对应服务端 `Filters` 参数：
 * ```
 * IsPlayed        已播放
 * IsUnplayed      未播放
 * IsResumable     继续播放（有进度但没看完）
 * ```
 * `ANY` 不发这个参数。
 */
enum class PlayedFilter(val wire: String?, val label: String) {
    ANY(null, "任何"),
    PLAYED("IsPlayed", "已播放"),
    UNPLAYED("IsUnplayed", "未播放"),
    RESUMABLE("IsResumable", "继续播放"),
}

/**
 * Typed wrapper over the ETKN TV-dedicated routes (`/api/tv`). Every call is bound to the
 * session it was issued with; callers compare [ActiveSession.generation] to drop stale results.
 */
class EtknApi(
    private val client: ApiClient,
    private val session: () -> ActiveSession,
    private val onExpired: (ActiveSession) -> Unit,
) {

    private val s get() = session()
    private fun cred(a: ActiveSession = s) = Credentials(a.server, a.token)
    private fun u(a: ActiveSession = s) = "/api/tv/Users/${enc(a.userId)}"

    private suspend fun send(method: String, path: String, body: JsonElement? = null, raw: RequestBody? = null): JsonObject {
        val active = s
        try {
            return client.call(cred(active), method, path, body, raw)
        } catch (expired: EtknException.AuthExpired) {
            onExpired(active)
            throw expired
        }
    }

    suspend fun get(path: String): JsonObject = send("GET", path)
    suspend fun post(path: String, body: JsonElement = EMPTY): JsonObject = send("POST", path, body)
    suspend fun put(path: String, body: JsonElement): JsonObject = send("PUT", path, body)
    suspend fun delete(path: String): JsonObject = send("DELETE", path)

    // ---------- Account ----------

    suspend fun authenticate(server: String, username: String, password: String): Pair<String, UserInfo> {
        val body = buildJsonObject { put("Username", username); put("Pw", password) }
        val result = client.call(Credentials(server, ""), "POST", "/api/tv/Users/AuthenticateByName", body)
        val token = result.str("AccessToken")
        val user = result.obj("User") ?: throw EtknException.BadResponse(200)
        if (token.isEmpty()) throw EtknException.BadResponse(200)
        return token to UserInfo.from(user, topLevelPrivate = result.bool("PrivateAccount"))
    }

    suspend fun me(server: String, token: String): UserInfo =
        UserInfo.from(client.call(Credentials(server, token), "GET", "/api/tv/Users/Me"))

    suspend fun rememberAdmin(server: String, token: String): Boolean {
        val value = client.call(Credentials(server, token), "GET", "/api/tv/Users/Me/AccountPreferences")
        return value.bool("remember_admin_account")
    }

    suspend fun logout(a: ActiveSession) {
        runCatching { client.call(cred(a), "POST", "/api/tv/Sessions/Logout", EMPTY) }
    }

    suspend fun clientPreferences(): JsonObject = get("/api/tv/Users/Me/ClientPreferences")

    /** Audio / subtitle language priority (null = follow the server-wide default) or hide-watched-latest; one key per call. */
    suspend fun savePlaybackPreference(key: String, value: JsonElement) {
        post("/api/tv/Users/Me/PlaybackPreferences", buildJsonObject { put(key, value) })
    }

    /** New, replaced or extra versions since [after] (empty = start a cursor). */
    suspend fun ingestUpdates(after: String): IngestPage =
        IngestPage.from(get(query("${u()}/IngestUpdates", "After" to after.ifEmpty { null })))

    suspend fun acquireStatus(runId: Long): AcquireStatus = AcquireStatus.from(get("$D/acquire-status/$runId"))

    // ---------- Home ----------

    suspend fun views(): List<Item> = get("${u()}/Views").items()

    /**
     * Every library the user can see. `Views` lists a library group (分组) in place of its members,
     * so anything looking for libraries by type (music, the newest shelves) asks here, where each
     * group is opened into its libraries in place.
     */
    suspend fun libraries(): List<Item> = coroutineScope {
        views().map { view ->
            async { if (view.isLibraryGroup) children(view.id) else listOf(view) }
        }.flatMap { it.await() }
    }

    suspend fun resume(limit: Int = 24): List<Item> =
        get(query("${u()}/Items/Resume", "Limit" to limit, "Fields" to "Overview")).items()

    suspend fun latest(parentId: String, includeTypes: String?, limit: Int = 24): List<Item> =
        get(query("${u()}/Items/Latest", "ParentId" to parentId, "IncludeItemTypes" to includeTypes, "Limit" to limit)).items()

    suspend fun recommendations(seed: String, cursor: String?, limit: Int = 1): ItemsPage {
        val path = "${u()}/Items/PersonalRecommendations?Stream=true&Limit=$limit&Fields=Overview" +
            "&ShuffleSeed=${enc(seed)}&Cursor=${enc(cursor ?: "")}"
        val result = get(path)
        val next = result["NextCursor"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return ItemsPage(result.items(), 0, next)
    }

    // ---------- Library ----------

    suspend fun libraryItems(q: LibraryQuery, start: Int, limit: Int): ItemsPage {
        val path = query(
            "${u()}/Items",
            "Recursive" to true,
            "ParentId" to q.parentId,
            "IncludeItemTypes" to q.includeTypes,
            "Limit" to limit,
            "StartIndex" to start,
            "SortBy" to q.sort.wire,
            "SortOrder" to if (q.sort == SortKey.Random) "Ascending" else if (q.descending) "Descending" else "Ascending",
            "Fields" to LIST_FIELDS,
            /**
             * 2026-12-03（#365）**多个筛选条件用逗号合并**（Emby/ETKN 的 `Filters` 就是这个格式）。
             * 例如「收藏 + 未播放」= `IsFavorite,IsUnplayed`。
             */
            "Filters" to buildList {
                if (q.favoritesOnly) add("IsFavorite")
                q.played?.wire?.let { add(it) }
            }.takeIf { it.isNotEmpty() }?.joinToString(","),
            /**
             * 2026-12-03（#368）**多选值用英文逗号拼接**（服务端原生支持）。
             *
             * 空集合 = 不带这个参数（等于「任何」），与旧版行为一致。
             */
            "Genres" to q.genres.takeIf { it.isNotEmpty() }?.joinToString(","),
            "Tags" to q.tag,
            "Years" to q.years.takeIf { it.isNotEmpty() }?.joinToString(","),
            /**
             * 2026-12-03（#366）**电视网与出品公司是两个参数**。
             *
             * ETKN/Emby 里：
             * - `Studios` 是通用「制片方」字段（但这版接口返回 422，未实现）
             * - `Networks` 是电视网（CCTV-1、优酷、网飞…）
             * - `Companies` 是出品公司（华谊兄弟、DC…）
             */
            "Networks" to q.studios.takeIf { it.isNotEmpty() }?.joinToString(","),
            "Companies" to q.companies.takeIf { it.isNotEmpty() }?.joinToString(","),
        )
        val result = get(path)
        val items = result.items()
        return ItemsPage(items, result.int("TotalRecordCount", start + items.size))
    }

    suspend fun children(parentId: String): List<Item> = get(query("${u()}/Items", "ParentId" to parentId)).items()

    /** TMDb collections with a member in this library; members list through [children]. */
    suspend fun libraryCollections(libraryId: String): List<Item> =
        get(query("${u()}/Libraries/${enc(libraryId)}/Collections", "Limit" to 200)).items()

    /** Collections a movie belongs to (empty for anything else). */
    suspend fun itemCollections(itemId: String): List<Item> =
        get(query("${u()}/Items/${enc(itemId)}/Collections", "Limit" to 60)).items()

    /** Category cards of a library: [kind] `Types` (genres and tags), `Networks` or `Companies`. */
    suspend fun facets(libraryId: String, kind: String): List<Item> =
        get(query("${u()}/Facets", "ParentId" to libraryId, "Kind" to kind)).items()

    /** Titles of one category card ([kind] is the card's own `Kind`: Genres, Tags, Networks, Companies). */
    suspend fun facetItems(libraryId: String, kind: String, value: String, sort: SortKey, descending: Boolean, start: Int, limit: Int): ItemsPage {
        val result = get(
            query(
                "${u()}/Browse",
                "ParentId" to libraryId, kind to value, "Limit" to limit, "StartIndex" to start,
                "SortBy" to sort.wire, "SortOrder" to if (sort == SortKey.Random || !descending) "Ascending" else "Descending",
                "Fields" to LIST_FIELDS,
            ),
        )
        val items = result.items()
        return ItemsPage(items, result.int("TotalRecordCount", start + items.size))
    }

    /** Generates (genres, tags) or fetches the logo of (networks, companies) one category card; admins and 刷新元数据 accounts. */
    suspend fun generateFacetArtwork(libraryId: String, kind: String, value: String) {
        post(query("${u()}/FacetArtwork", "ParentId" to libraryId, "Kind" to kind, "Value" to value, "Action" to if (kind == "Networks" || kind == "Companies") "icon" else null))
    }

    /** Re-scans a path / list library for new files (administrators). */
    suspend fun scanLibrary(libraryId: String) {
        post("/api/tv/Items/${enc(libraryId)}/Scan")
    }

    /**
     * 2026-12-02（#345）**收藏列表必须走 `/Items`，不能用 `/Browse`**。
     *
     * ## 实测（同一账号、同一 Filters）
     * ```
     * /Users/{uid}/Browse?Filters=IsFavorite   → Total: 0    ← 收藏页一直是空的
     * /Users/{uid}/Items?Recursive=true&Filters=IsFavorite → Total: 1  ✅
     * ```
     * ETKN 的 `Browse`（虚拟文件夹视图）不实现 `IsFavorite` 过滤，
     * 传了也当没传，所以「我的 → 收藏」永远显示「这里还没有内容」。
     *
     * `/Items` 是通用条目查询，`Filters=IsFavorite` 是它的一等公民。
     */
    suspend fun favorites(start: Int, limit: Int): ItemsPage {
        val path = query(
            "${u()}/Items",
            "Recursive" to true,
            "Limit" to limit, "StartIndex" to start,
            "SortBy" to "DateCreated", "SortOrder" to "Descending",
            "Filters" to "IsFavorite",
        )
        val result = get(path)
        val items = result.items()
        return ItemsPage(items, result.int("TotalRecordCount", start + items.size))
    }

    /**
     * Favourite collections. `Filters=IsFavorite` never returns BoxSets (the server keeps them out
     * of item-state queries), but each collection's `UserData.IsFavorite` is real, so read the
     * collection list and keep the favourites.
     */
    suspend fun favoriteCollections(): List<Item> =
        get(query("${u()}/Items", "Recursive" to true, "IncludeItemTypes" to "BoxSet", "SortBy" to "SortName", "Limit" to 1000))
            .items().filter { it.userData.isFavorite }

    /**
     * What the account's libraries hold, by kind. Counts only: with `Limit=0` and no sort the
     * server answers from its count path without loading any item.
     */
    suspend fun libraryCounts(): LibraryCounts = coroutineScope {
        fun count(type: String) = async {
            get(query("${u()}/Items", "Recursive" to true, "IncludeItemTypes" to type, "Limit" to 0)).int("TotalRecordCount", 0)
        }
        val movies = count("Movie")
        val series = count("Series")
        val episodes = count("Episode")
        LibraryCounts(movies.await(), series.await(), episodes.await())
    }

    /**
     * 全局搜索。
     *
     * `IncludeItemTypes` 必须带 `Video`：LTX破解 / 推送下载 两个库的条目类型是
     * `Video`（少数 `Episode`），原来只写 `Movie,Series` 会把它们全部过滤掉——
     * 实测搜「JUR-887」返回 0 条，加上 Video 立刻命中。
     *
     * 不加 `Episode`：家庭库「国产视频合集」有 26597 个 episode，加进来会把
     * 每集都混进搜索结果，淹没番号。
     *
     * 不会串用户：结果由 `Users/{uid}` 的库权限过滤，xy 账号搜这些词仍是 0 条。
     */
    suspend fun search(term: String, start: Int, limit: Int): ItemsPage = coroutineScope {
        val titleDeferred = async {
            val path = query(
                "${u()}/Items",
                "Recursive" to true, "IncludeItemTypes" to "Movie,Series,Video", "Limit" to limit, "StartIndex" to start,
                "SortBy" to "SortName", "Fields" to "PrimaryImageAspectRatio,Overview,ProductionYear,CommunityRating,TMDbRating,UserData",
                "SearchTerm" to term,
            )
            val result = get(path)
            val items = result.items()
            items to result.int("TotalRecordCount", start + items.size)
        }

        /**
         * 2026-12-10 **按演员名搜索本地参演作品**（服务端 1.0.26 起支持）。
         *
         * 用户口径：「本地媒体库支持按演员搜剧」。
         *
         * `GET /Persons/{演员名}` 直接按名字拿 Person（id / 头像），
         * 再 `/Persons/{id}/Items` 取其参演的 Movie/Series，
         * 与片名搜索结果合并去重。任一步异常都 runCatching 兜底为空，
         * 绝不影响正常的片名搜索。
         *
         * 实测（1.0.26）：
         *   · 「郭京飞」→ person-16784，参演 8 部（漂白/极限挑战/驻站/黄雀…）
         *   · 是**精确名字**匹配，`Persons/郭京` 返 404，不做模糊
         *   · 不存在的名字返 404，被 runCatching 吃掉 → 当没有演员结果
         *
         * 旧写法 `/Persons?SearchTerm=` 在 1.0.17 及更早是 404，
         * 别再回退到那个形状。
         *
         * 只在首页（start == 0）做，翻页时不重复请求演员。
         */
        val personWorksDeferred = async {
            if (start != 0) return@async emptyList()
            runCatching {
                val person = get(query("/api/tv/Persons/${enc(term)}", "UserId" to s.userId))
                val pid = person.str("Id")
                if (pid.isBlank()) {
                    emptyList()
                } else {
                    runCatching {
                        get(
                            query(
                                "/api/tv/Persons/${enc(pid)}/Items",
                                "UserId" to s.userId,
                                "IncludeItemTypes" to "Movie,Series",
                                "StartIndex" to 0,
                                "Limit" to limit,
                                "Fields" to "PrimaryImageAspectRatio,Overview,ProductionYear,CommunityRating,TMDbRating,UserData",
                            ),
                        ).items()
                    }.getOrDefault(emptyList())
                }
            }.getOrDefault(emptyList())
        }

        val (titleItems, titleTotal) = titleDeferred.await()
        val personWorks = personWorksDeferred.await()
        if (personWorks.isEmpty()) {
            return@coroutineScope ItemsPage(titleItems, titleTotal)
        }
        val merged = (titleItems + personWorks).distinctBy { it.id }
        val total = if (titleItems.size < limit) {
            merged.size
        } else {
            val extra = merged.size - titleItems.size
            titleTotal + extra
        }
        ItemsPage(merged, total)
    }

    /**
     * Albums whose name or artist matches (pinyin too), across every music library the user sees:
     * `U/Music` without `ParentId` reads all of them, groups included.
     */
    /**
     * 用户口径（2026-11-23，修「只能搜到专辑，搜不到歌名」）：
     * 原来写死 Tab=albums —— 实测 ETKN 回 0 条（搜「晴天」得 0）。
     * 现在两路并发取，合并成一个列表：
     *   ①音频（歌名）Items?IncludeItemTypes=Audio&SearchTerm=  → 晴天 / 叶惠美
     *   ②专辑     Users/{uid}/Music/Albums/Search?keyword=    → 专辑封面卡
     * 专辑排前面（视觉主体），音频紧随其后。
     */
    suspend fun searchMusic(term: String, start: Int, limit: Int): ItemsPage = coroutineScope {
        val albumsDeferred = async {
            runCatching {
                get(query("${u()}/Music/Albums/Search", "keyword" to term))
                    .items()
            }.getOrDefault(emptyList())
        }
        val audioDeferred = async {
            runCatching {
                get(
                    query(
                        "${u()}/Items", "Recursive" to true, "IncludeItemTypes" to "Audio",
                        "SearchTerm" to term, "SortBy" to "SortName", "Limit" to limit,
                        "Fields" to "PrimaryImageAspectRatio,ProductionYear,UserData",
                    ),
                ).items()
            }.getOrDefault(emptyList())
        }
        val albums = albumsDeferred.await()
        val audio = audioDeferred.await()
        // 分页只在合并结果上做，避免两路各自分页错位
        val merged = (albums + audio).distinctBy { it.id }
        val page = merged.drop(start).take(limit)
        ItemsPage(page, merged.size)
    }

    /**
     * Music videos matching [term]: the server files them as `Video` items flagged `MusicVideo`, and
     * no query narrows to that flag, so one generous page of videos is filtered here.
     */
    /**
     * 用户口径（2026-11-27，#37）**在指定音乐库内按关键字搜索**。
     *
     * 与全局 `searchMusic()` 的区别：
     *  · 传 `ParentId` —— 只搜这一个库，不会把别的音乐库/影视库扫进来
     *  · 支持 `includeTypes` 指定 Audio / MusicAlbum / MusicArtist
     *
     * 参数用 `SearchTerm`（**不是** `Music` 接口的 `Key`）——
     * 实测 `Key=邓紫棋` 返回全部 601 条，`SearchTerm=邓紫棋` 才返回正确的 14 条。
     */
    suspend fun searchMusicInLibrary(
        parentId: String,
        term: String,
        includeTypes: String,
        start: Int,
        limit: Int,
    ): Pair<List<Item>, Int> {
        val result = get(
            query(
                "${u()}/Items",
                "ParentId" to parentId,
                "Recursive" to true,
                "IncludeItemTypes" to includeTypes,
                "SearchTerm" to term,
                "SortBy" to "SortName",
                "StartIndex" to start,
                "Limit" to limit,
                "Fields" to "PrimaryImageAspectRatio,ProductionYear,UserData,DateCreated,Artists,Album",
            ),
        )
        val items = result.items()
        return items to result.int("TotalRecordCount", items.size)
    }

    suspend fun searchMusicVideos(term: String): ItemsPage {
        val result = get(
            query(
                "${u()}/Items", "Recursive" to true, "IncludeItemTypes" to "Video", "SearchTerm" to term,
                "SortBy" to "SortName", "Limit" to MV_SEARCH_LIMIT, "Fields" to "PrimaryImageAspectRatio,ProductionYear,UserData",
            ),
        )
        val items = result.rows().filter { it.bool("MusicVideo") }.map(Item::from)
        return ItemsPage(items, items.size)
    }

    // ---------- Detail ----------

    suspend fun item(id: String, fields: String? = null): Item =
        Item.from(get(query("${u()}/Items/${enc(id)}", "Fields" to fields)))

    /**
     * 2026-12-15 **实时章节轮询**（服务端在本地播放缓存里扫到广告指纹后推送的新章节）。
     *
     * 对齐 TV 端 0.1.140：`GET /api/tv/Items/{id}/LiveChapters?MediaSourceId=&rev=&wait=0`
     * 返回 `{Revision, Changed, Chapters}`；`Revision` 单调递增，`Changed=true` 时
     * 才带新 `Chapters` 数组（元素结构同 `Item.chapters`：MarkerType/StartPositionTicks/Name）。
     *
     * 内网才有意义：服务端只在「本机/本地播放」时才会扫缓存推广告章节，
     * 外网播放它不会算，所以调用方要先判 `isLanServer(session.server)`。
     */
    suspend fun liveChapters(itemId: String, mediaSourceId: String, rev: Long): LiveChapters =
        LiveChapters.from(
            get(
                query(
                    "/api/tv/Items/${enc(itemId)}/LiveChapters",
                    "MediaSourceId" to mediaSourceId,
                    "rev" to rev,
                    "wait" to 0,
                ),
            ),
        )

    /**
     * 2026-12-15 **动态判内网**（每次起播调一次，不缓存）。
     *
     * 服务端 1.0.36 规则：`/api/system/tv-discovery` 的 `MediaServerAddress`
     * 非空 = 本次请求来自内网（哪怕客户端用的是公网域名）；空串 = 来自外网。
     * 所以用它就能解决「域名登录时内网播放也识别不到」的问题
     * （字面量 isLanServer 只认内网 IP，域名一律 false）。
     *
     * 3 秒超时兜底（弱网/异常 → false，宁可不轮询也别卡住播放）。
     */
    suspend fun isLanByDiscovery(): Boolean {
        val result = kotlinx.coroutines.withTimeoutOrNull(3_000L) {
            runCatching {
                val obj = get("/api/system/tv-discovery")
                val addr = obj.strOrNull("MediaServerAddress").orEmpty()
                val lan = addr.isNotBlank()
                AppLog.i("ETKN-Skip", "tv-discovery MediaServerAddress='$addr' isLan=$lan")
                lan
            }.onFailure { e ->
                AppLog.w("ETKN-Skip", "tv-discovery 探测异常: ${e.message}")
            }.getOrDefault(false)
        }
        if (result == null) {
            AppLog.w("ETKN-Skip", "tv-discovery 探测超时(3s)")
            return false
        }
        return result
    }

    suspend fun similar(id: String): List<Item> =
        get(query("/api/tv/Items/${enc(id)}/Similar", "UserId" to s.userId, "Limit" to 20)).items()

    suspend fun person(id: String): Item = Item.from(get(query("/api/tv/Persons/${enc(id)}", "UserId" to s.userId)))

    suspend fun personItems(id: String, start: Int, limit: Int = 40): ItemsPage {
        val result = get(
            query(
                "/api/tv/Persons/${enc(id)}/Items",
                "UserId" to s.userId, "IncludeItemTypes" to "Movie,Series", "StartIndex" to start, "Limit" to limit,
            ),
        )
        val items = result.items()
        return ItemsPage(items, result.int("TotalRecordCount", start + items.size))
    }

    suspend fun seasons(seriesId: String): List<Item> =
        get(query("/api/tv/Shows/${enc(seriesId)}/Seasons", "UserId" to s.userId)).items()

    suspend fun playbackTarget(seriesId: String, seasonId: String? = null): Item? =
        get(
            query(
                "/api/tv/Shows/${enc(seriesId)}/PlaybackTarget",
                "UserId" to s.userId, "Fields" to "MediaSources,MediaStreams,Overview", "SeasonId" to seasonId,
            ),
        ).items().firstOrNull()

    suspend fun episodePage(
        seriesId: String,
        seasonId: String?,
        start: Int? = null,
        anchorId: String? = null,
        limit: Int = 40,
    ): EpisodePage {
        val result = get(
            query(
                "/api/tv/Shows/${enc(seriesId)}/EpisodePage",
                "UserId" to s.userId, "Limit" to limit, "SeasonId" to seasonId,
                "AnchorId" to anchorId, "StartIndex" to start,
            ),
        )
        val items = result.items()
        val startIndex = result.int("StartIndex", start ?: 0)
        return EpisodePage(
            items = items,
            startIndex = startIndex,
            nextStartIndex = result.int("NextStartIndex", startIndex + items.size),
            total = result.int("TotalRecordCount", startIndex + items.size),
        )
    }

    suspend fun nextEpisode(itemId: String): Item? =
        get(query("/api/tv/Items/${enc(itemId)}/NextEpisode", "UserId" to s.userId)).items().firstOrNull()

    suspend fun setFavorite(id: String, favorite: Boolean): JsonObject {
        val path = "${u()}/FavoriteItems/${enc(id)}"
        return if (favorite) post(path) else delete(path)
    }

    suspend fun setPlayed(id: String, played: Boolean): JsonObject {
        val path = "${u()}/PlayedItems/${enc(id)}"
        return if (played) post(path) else delete(path)
    }

    suspend fun hideFromResume(id: String) {
        post("${u()}/Items/${enc(id)}/HideFromResume")
    }

    // ---------- Management (permissions: admin, or TvPermissions per action) ----------

    /** The account as the server sees it now (permissions can change while signed in). */
    suspend fun currentUser(): UserInfo = UserInfo.from(get("/api/tv/Users/Me"))

    /** Raw detail JSON (Tags, CustomRating, DoubanId, Versions …) for the editors. */
    suspend fun rawItem(id: String): JsonObject = get("${u()}/Items/${enc(id)}")

    /** `action`: replace_metadata / replace_images / replace_metadata_images. Reply may carry `RefreshRunId` or `reason`. */
    suspend fun refreshItem(id: String, action: String): JsonObject = post(query("/api/tv/Items/${enc(id)}/Refresh", "Action" to action))

    /** `{RefreshRunId, status, finished}` for a run started by [refreshItem]. */
    suspend fun refreshStatus(id: String, runId: Long): JsonObject = get("/api/tv/Items/${enc(id)}/Refresh/$runId")

    /** Linked delete of every version (and seasons / episodes below a series). */
    suspend fun deleteItem(id: String) {
        delete("/api/tv/Items/${enc(id)}")
    }

    suspend fun deleteVersion(id: String, versionId: String) {
        delete("/api/tv/Items/${enc(id)}/Versions/${enc(versionId)}")
    }

    /** Saves a subtitle calibration for this version (Web and TV apply it too); 0 removes it. */
    suspend fun saveSubtitleOffset(itemId: String, mediaSourceId: String, key: String, offsetMs: Int) {
        post(
            "/api/tv/Items/${enc(itemId)}/${enc(mediaSourceId)}/SubtitleOffsets",
            buildJsonObject {
                put("SubtitleKey", key)
                put("OffsetMs", offsetMs)
            },
        )
    }

    /** Seek-thumbnail manifest of one version (empty object when none were extracted). */
    suspend fun previewThumbnails(itemId: String, mediaSourceId: String): JsonObject =
        get(query("/api/tv/Items/${enc(itemId)}/PreviewThumbnails", "MediaSourceId" to mediaSourceId))

    /** Queues seek-preview thumbnail extraction; titles that already have them are skipped. */
    suspend fun extractPreviews(ids: List<String>) {
        post("/api/tv/Manage/Items/preview-thumbnails", buildJsonObject { put("media_item_ids", stringArray(ids)) })
    }

    // ---------- Library maintenance (Web 媒体库卡片菜单) ----------

    /** Administrators: regenerates the library cover now; the server's error when it could not. */
    suspend fun generateLibraryCover(libraryId: String) {
        val result = post("/api/tv/Manage/Libraries/GenerateCover", libraries(libraryId))
        val failed = result.objects("items").firstOrNull { !it.bool("generated") }
        if (failed != null) error(failed.str("error").ifEmpty { "封面生成失败" })
    }

    /** Administrators: queues seek-preview extraction for the whole library (existing ones are skipped). */
    suspend fun extractLibraryPreviews(libraryId: String) {
        post("/api/tv/Manage/Libraries/PreviewThumbnails", libraries(libraryId))
    }

    /** Administrators and 刷新元数据 accounts; [action] as in [refreshItem]. False when there was nothing to refresh. */
    suspend fun refreshLibrary(libraryId: String, action: String): Boolean {
        val result = post("/api/tv/Manage/Libraries/Refresh", buildJsonObject {
            put("library_ids", stringArray(listOf(libraryId)))
            put("action", action)
        })
        check(result.str("reason") != "task_already_running") { "已有刷新任务正在运行，请稍后重试" }
        return result.bool("submitted")
    }

    private fun libraries(libraryId: String) = buildJsonObject { put("library_ids", stringArray(listOf(libraryId))) }

    /** Admin only: `{items: [{label, value}]}` for the custom rating picker. */
    suspend fun ratingOptions(): List<Pair<String, String>> =
        get("/api/tv/Manage/RatingOptions").objects("items").map { it.str("label") to it.str("value") }.filter { it.second.isNotEmpty() }

    /** Admin only. Body fields: name, overview, genres, tags, custom_rating, douban_id, tmdb_rating, douban_rating. */
    suspend fun updateMetadata(id: String, body: JsonObject) {
        put("/api/tv/Items/${enc(id)}/Metadata", body)
    }

    /** Admin only: online candidates `{type, url, thumbnail_url, source_url, source_provider, language, width, height}`. */
    suspend fun remoteImages(id: String, allLanguages: Boolean): List<JsonObject> =
        get(query("/api/tv/Items/${enc(id)}/RemoteImages", "include_all_languages" to allLanguages)).objects("items")

    suspend fun selectImage(id: String, candidate: JsonObject, type: String) {
        val body = buildJsonObject {
            put("url", candidate.str("source_url"))
            put("image_type", type.lowercase())
            put("source_provider", candidate.str("source_provider").ifEmpty { "tmdb" })
            candidate.strOrNull("language")?.let { put("language", it) }
        }
        post("/api/tv/Items/${enc(id)}/RemoteImages", body)
    }

    /** Raw image bytes as the request body; `type` is Primary / Backdrop / Logo. */
    suspend fun uploadImage(id: String, type: String, fileName: String, mime: String, bytes: ByteArray) {
        send(
            "POST",
            query("/api/tv/Items/${enc(id)}/Images/Upload", "image_type" to type, "file_name" to fileName),
            raw = bytes.toRequestBody(mime.toMediaType()),
        )
    }

    // ---------- Playback ----------

    suspend fun playbackInfo(itemId: String, audio: Boolean = false): PlaybackInfo {
        val path = if (audio) "/api/tv/Items/${enc(itemId)}/PlaybackInfo"
        else query("/api/tv/Items/${enc(itemId)}/PlaybackInfo", "UserId" to s.userId)
        val result = post(path)
        return PlaybackInfo(
            result.str("PlaySessionId"),
            result.objects("MediaSources").map(MediaSource::from),
            danmakuAvailable = result.obj("Danmaku")?.bool("Available"),
        )
    }

    /** `event` is "" (started), "Progress" or "Stopped". The reply may carry a fresh `Danmaku` state. */
    suspend fun report(event: String, payload: JsonObject, a: ActiveSession = s): JsonObject {
        val path = "/api/tv/Sessions/Playing" + if (event.isEmpty()) "" else "/$event"
        return client.call(cred(a), "POST", path, payload)
    }

    // ---------- Discover (TMDb ids; `D` = /api/tv/discover) ----------

    /** Discovery is a per-account right; the server enforces it again on every `D` route. */
    suspend fun canDiscover(): Boolean = get("/api/tv/auth/check_status").obj("user")?.bool("can_access_discovery") == true

    suspend fun discoverOptions(kind: DiscoverKind): JsonObject = get(query("$D/options", "media_type" to kind.wire))

    suspend fun discoverQuery(kind: DiscoverKind, body: JsonObject): DiscoverPage {
        val result = post("$D/query/${kind.wire}", body)
        return DiscoverPage(result.rows().map { DiscoverItem(it, kind) }, result.int("total_pages", 1).coerceIn(1, 500))
    }

    /** TMDb people by name for the actor / director filters: label = name, value = person id. */
    suspend fun discoverPeople(name: String): List<PersonMatch> =
        get(query("$D/people", "q" to name)).objects("items").mapNotNull { o ->
            val id = o.str("id").ifEmpty { return@mapNotNull null }
            PersonMatch(id, o.str("name").ifEmpty { id }, o.str("department"), o.str("known_for"))
        }

    suspend fun discoverSeries(tmdbId: String): JsonObject = get("$D/series/${enc(tmdbId)}")

    /** Same path segment the TV client sends (`series` for shows). */
    suspend fun discoverCredits(kind: DiscoverKind, tmdbId: String): JsonObject = get("$D/media/${kind.wire}/${enc(tmdbId)}/credits")

    suspend fun discoverPerson(personId: String): DiscoverPerson {
        val result = get("$D/person/${enc(personId)}/credits")
        val person = result.obj("person")
        return DiscoverPerson(
            name = person?.str("name").orEmpty(),
            biography = person?.str("biography").orEmpty().trim(),
            profilePath = person?.str("profile_path").orEmpty(),
            works = result.objects("works").map { DiscoverItem(it) },
        )
    }

    /** Movie (`season` null) or one season; returns the server's `demand_id` if any. */
    suspend fun discoverSubscribe(item: DiscoverItem, season: DiscoverSeason?): String {
        val poster = season?.posterPath?.ifEmpty { null } ?: item.posterPath
        var date = if (season == null) item.raw.str("release_date") else season.airDate
        if (date.isEmpty() && season != null) date = item.raw.str("first_air_date")
        val body = buildJsonObject {
            put("tmdb_id", item.id)
            put("name", item.title + if (season == null) "" else " 第 ${season.number} 季")
            put("entity_type", if (season == null) "movie" else "season")
            put("poster_path", poster)
            put("release_date", date)
            put("first_air_date", item.raw.str("first_air_date"))
            put("priority", 50)
            if (season != null) put("season_number", season.number)
        }
        return post("$D/subscribe", body).str("demand_id")
    }

    /**
     * 用户口径（2026-11-23，列表页点击行为）：查这部剧「看到哪一集」。
     * 实测 /Users/{uid}/Items/Resume 返回 Episode 且带 SeriesId（25 条样本）。
     * 只翻前若干页就够：续播列表按最近播放排序，目标剧通常在前几十条内。
     * 找不到就返回 null，调用方回退到剧集详情页（第一层）。
     */
    suspend fun resumeEpisodeOf(seriesId: String): Item? {
        var start = 0
        val limit = 100
        repeat(3) {
            val result = runCatching {
                get(query("${u()}/Items/Resume", "Limit" to limit, "StartIndex" to start, "Fields" to "SeriesId,UserData"))
            }.getOrNull() ?: return null
            val rows = result.rows().map(Item::from)
            rows.firstOrNull { it.isEpisode && it.seriesId == seriesId }?.let { return it }
            if (rows.size < limit) return null
            start += limit
        }
        return null
    }

    /**
     * 用户口径（2026-11-23）：探索搜索的音乐 / MV。
     *
     * 走独立接口 `GET /api/shared-pool/music`（不是 discover/shared-resources，
     * 实测那个只接受 movie|tv|season|episode，传 music 直接 422）。
     * 参数：kind=music|music_video，q 关键词，limit 1~200。
     *
     * ⚠️ 这个接口要管理员权限（普通账号 403「需要管理员权限」）。
     * 所以先探一次权限，没有就返回 null，界面上不显示音乐/MV 标签页。
     */
    suspend fun sharedPoolMusic(kind: String, term: String, start: Int = 0, limit: Int = 60): List<SharedMusicItem>? {
        val path = query(
            "/api/shared-pool/music",
            "kind" to kind,
            "q" to term,
            "limit" to limit.coerceIn(1, 200),
            "offset" to start,
        )
        return runCatching {
            get(path).rows().map(SharedMusicItem::from)
        }.getOrNull()
    }

    /** 当前账号能不能用共享池音乐（管理员才行）。 */
    suspend fun canSharedMusic(): Boolean = runCatching {
        get(query("/api/shared-pool/music", "kind" to "music", "q" to "", "limit" to 1))
        true
    }.getOrDefault(false)

    suspend fun cloudResources(provider: CloudProvider, item: DiscoverItem, season: Int?): List<CloudResource> {
        if (provider == CloudProvider.Pt) return emptyList()
        val type = item.kind.mediaType
        val path = when (provider) {
            CloudProvider.SharedPool -> query(
                "$D/shared-resources", "tmdb_id" to item.id, "item_type" to (if (season == null) type else "season"),
                "q" to item.title, "limit" to 100,
            )
            CloudProvider.Re0 -> query(
                "$D/re0-resources", "tmdb_id" to item.id, "media_type" to type, "require_complete" to "false", "season" to season,
            )
            CloudProvider.Channel -> query(
                "$D/channel-resources", "tmdb_id" to item.id, "media_type" to type, "q" to item.title, "year" to item.year,
                "season_number" to season,
            )
            CloudProvider.Pt -> return emptyList()
        }
        return CloudResources.parse(provider, get(path), season)
    }

    /**
     * 用户口径（2026-12-12）**PT 资源流式搜索**。
     *
     * 服务端接口：`POST /api/tv/discover/pt-resources/stream`
     * 返回 NDJSON 流（`init` → 多个 `site` → `done`），逐站点推送结果，
     * 避免多个 PT 站点串行搜索时整体超时。
     *
     * 只在用户手动点「点击搜索 PT 资源」时调用 —— 默认不搜，防止站点限流。
     */
    suspend fun ptResourcesStream(
        item: DiscoverItem,
        season: Int?,
        onEvent: (JsonObject) -> Unit,
    ) {
        val active = s
        val tmdbId = if (item.id.startsWith("douban:")) "" else item.id
        val body = buildJsonObject {
            put("keyword", item.title)
            put("tmdb_id", tmdbId)
            put("media_type", item.kind.mediaType)
            put("year", item.year.toIntOrNull() ?: 0)
            put("strict_match", tmdbId.isNotEmpty())
            if (season != null) put("season", season)
        }
        try {
            client.streamNdjson(cred(active), "$D/pt-resources/stream", body, onEvent)
        } catch (expired: EtknException.AuthExpired) {
            onExpired(active)
            throw expired
        }
    }

    /**
     * 用户口径（2026-11-26）**拉取某个共享资源的分集清单**（供集号网格）。
     *
     * 服务端接口：`GET /api/shared-pool/resources/children`
     *  · 参数：source_kind / source_id（或 hub_id）
     *  · 返回 items[]，每项含 episode_number、sha1、size、source_ref_id、file_name 等
     *  · 这是网页端集号网格的数据源
     *
     * 注意：这个接口需要管理员权限（普通账号 403）。
     * 失败时返回空列表，调用方按「不支持选集」处理，退回整季转存。
     */
    suspend fun sharedResourceChildren(row: CloudResource): List<CloudResource> {
        val kind = row.source.str("source_kind").ifBlank { row.source.str("resource_type") }
        val id = row.source.str("source_ref_id").ifBlank { row.source.str("source_id") }
        if (kind.isBlank() || id.isBlank()) return emptyList()
        return runCatching {
            val result = get(
                query(
                    "/api/shared-pool/resources/children",
                    "source_kind" to kind,
                    "source_id" to id,
                ),
            )
            CloudResources.parseChildren(row.provider, result, row.source)
        }.getOrDefault(emptyList())
    }

    /**
     * 用户口径（2026-11-26）**按集转存（共享池）**。
     *
     * 服务端实证（`acquisition.py` 的 `_select_manual_shared_version_files`）：
     * 当 `source` 满足下面三条时，只转存**指定的那一集**：
     *   ① `source_kind` ∈ {movie, episode, logical_episode}
     *   ② `sha1` 是 40 位十六进制
     *   ③ `size` > 0
     * 然后按 sha1 + source_id 精确匹配到单个文件。
     *
     * 所以「选集」不需要服务端加参数，只要把该集的 sha1/size/source_id
     * 塞进 source 即可。这正是网页端集号网格的做法。
     *
     * @param episode 选中的单集（来自 `/api/shared-pool/resources/children`）；
     *                传 null = 整个资源全转（原行为）
     */
    suspend fun acquire(
        row: CloudResource,
        item: DiscoverItem,
        season: Int?,
        episode: CloudResource? = null,
    ): AcquireOutcome {
        val watch = query("", "TmdbId" to item.id, "MediaType" to (if (item.kind == DiscoverKind.Movie) "movie" else "series"), "SeasonNumber" to season)
        val result = when (row.provider) {
            CloudProvider.SharedPool -> post("$D/shared-resources/acquire$watch", buildJsonObject {
                /**
                 * 选了某一集时，用该集自己的 source 覆盖（含 sha1/size/source_id），
                 * 服务端就会只转这一集；没选就沿用整季的 source。
                 */
                put("source", CloudResources.sharedSource(episode?.source ?: row.source))
            })
            CloudProvider.Channel -> post("$D/channel-resources/acquire$watch", buildJsonObject { put("resource", row.source) })
            CloudProvider.Re0 -> post(
                "$D/re0-resources/acquire$watch",
                buildJsonObject {
                    put("slug", row.source.str("slug").ifEmpty { row.source.str("id") })
                    put("title", item.title)
                    put("tmdb_id", item.id)
                    put("media_type", item.kind.mediaType)
                    if (season != null) put("season_number", season)
                },
            )
            CloudProvider.Pt -> post(
                "$D/pt-resources/acquire$watch",
                buildJsonObject {
                    val tmdbId = if (item.id.startsWith("douban:")) "" else item.id
                    put("site_key", row.source.str("site_key"))
                    put("guid", row.source.str("guid"))
                    put("title", row.source.str("title"))
                    put("subtitle", row.source.str("subtitle"))
                    put("download_url", row.source.str("download_url"))
                    put("detail_url", row.source.str("detail_url"))
                    /**
                     * 2026-12-13 **必须是整数，不能是浮点**。
                     *
                     * 实测（真实服务端 POST /api/discover/pt-resources/acquire）：
                     * ```text
                     * size_bytes: 1.5    -> HTTP 422 {"detail":"请求 JSON 无效"}
                     * size_bytes: 1024.0 -> HTTP 422 同上（整数值的浮点也不行）
                     * size_bytes: 123456 -> 通过校验（后续才是下载 .torrent 的错）
                     * ```
                     * 原来用 `double()`，JSON 里就成了 `1.8E+10` / `1024.0`，
                     * 服务端按 int 解析直接判「请求 JSON 无效」——
                     * 这就是用户点推送后一直失败的原因。
                     *
                     * web 端是 `Number(u.size_bytes||0)`，整数时序列化成整数字面量，
                     * 所以网页端正常。这里改成 long 对齐。
                     */
                    put("size_bytes", row.source.long("size_bytes"))
                    put("tmdb_id", tmdbId)
                    put("media_type", item.kind.mediaType)
                    put("media_title", item.title)
                    put("poster_path", item.posterPath)
                    put("release_date", item.raw.str("release_date").ifEmpty { item.raw.str("first_air_date") })
                    val sNum = season ?: row.source.intOrNull("season_number")?.takeIf { it >= 0 }
                    if (sNum != null) put("season", sNum)
                },
            )
        }
        return AcquireOutcome(result.long("workflow_run_id"), result.str("downloader"))
    }

    // ---------- Danmaku ----------

    /** Server-side danmaku service switch (read only; the client never toggles it). */
    suspend fun danmakuAvailable(): Boolean = get("/api/tv/System/Danmaku").bool("Available")

    /** One 120 s window of comments starting at [startMs] for this play session. */
    suspend fun danmaku(itemId: String, playSessionId: String, startMs: Long): DanmakuPage {
        val result = get(query("/api/tv/Items/${enc(itemId)}/Danmaku", "local" to "true", "session" to playSessionId, "start" to startMs))
        return DanmakuPage(
            enabled = result.bool("enabled"),
            status = result.str("status"),
            cues = DanmakuTimeline.parse(result.objects("comments")),
        )
    }

    // ---------- Music ----------

    suspend fun musicHome(parentId: String, frequent: Int = 12): MusicHome {
        val result = get(
            query(
                "${u()}/Music",
                "ParentId" to parentId, "Key" to "", "Tab" to "recommended", "SortBy" to "Name",
                "SortOrder" to "Ascending", "FrequentLimit" to frequent,
            ),
        )
        return MusicHome(result.itemList("Latest"), result.itemList("Recent"), result.itemList("Frequent"))
    }

    suspend fun musicList(
        parentId: String,
        tab: String,
        key: String,
        start: Int,
        limit: Int = 60,
        tracksOnly: Boolean = false,
        newest: Boolean = key.isEmpty() && tab in setOf("albums", "artists", "songs"),
    ): MusicPage {
        val result = get(
            query(
                "${u()}/Music",
                "ParentId" to parentId, "Tab" to tab, "Key" to key,
                "SortBy" to if (newest) "DateCreated" else "Name",
                "SortOrder" to if (newest) "Descending" else "Ascending",
                "Tracks" to if (tracksOnly) 1 else null,
                "StartIndex" to start, "Limit" to limit,
            ),
        )
        val items = result.items()
        return MusicPage(
            items = items,
            folders = result.itemList("Folders"),
            total = result.int("TotalRecordCount", start + items.size),
            title = result.str("Title"),
            artistOverview = result.obj("Artist")?.strOrNull("Overview"),
        )
    }

    /**
     * 2026-12-01（#344）**推荐页三组数据**。
     *
     * `/Music?Tab=recommended` 不返回 `Items`，而是三个独立数组：
     * `Latest`（最新）/ `Recent`（最近播放）/ `Frequent`（常听）。
     * 实测数量 20 / 12 / 12，`TotalRecordCount=601` 是全库歌曲数，不是推荐数。
     */
    suspend fun recommendedMusic(limit: Int = 30): Triple<List<Item>, List<Item>, List<Item>> {
        val result = get(
            query(
                "${u()}/Music",
                "ParentId" to "", "Tab" to "recommended", "Key" to "",
                "StartIndex" to 0, "Limit" to limit,
            ),
        )
        return Triple(
            result.itemList("Latest"),
            result.itemList("Recent"),
            result.itemList("Frequent"),
        )
    }

    /**
     * 2026-12-01（#344）**歌单条目**。
     *
     * `/Music?Tab=playlists` 的数组键是 `Playlists` 不是 `Items`，且里面是**歌曲**
     * （`Type=Audio`、`IsFolder=false`），不是歌单对象。要歌单列表本身用 [playlists]。
     */
    suspend fun playlistItems(parentId: String, limit: Int = 60): List<Item> {
        val result = get(
            query(
                "${u()}/Music",
                "ParentId" to parentId, "Tab" to "playlists", "Key" to "",
                "StartIndex" to 0, "Limit" to limit,
            ),
        )
        return result.itemList("Playlists")
    }

    suspend fun playlists(parentId: String): List<Playlist> {
        val result = get(
            query("${u()}/Music", "ParentId" to parentId, "Tab" to "playlists", "Key" to "", "SortBy" to "Name", "SortOrder" to "Ascending"),
        )
        return result.objects("Playlists").map { Playlist(it.str("Key"), it.str("Name"), it.int("Count")) }
    }

    suspend fun createPlaylist(name: String): String =
        post("${u()}/Music/Playlists", buildJsonObject { put("Name", name.trim().take(80)) }).str("Key")

    suspend fun deletePlaylist(key: String) {
        delete("${u()}/Music/Playlists/${enc(key)}")
    }

    suspend fun addToPlaylist(key: String, itemId: String) {
        post("${u()}/Music/Playlists/${enc(key)}/Items/${enc(itemId)}")
    }

    /**
     * 用户口径（2026-11-27，#128）**歌词要缓存，不要每次重拉**。
     *
     * 用户原话：
     * ```
     * 「那个歌词是不是也加缓存，要不每次都要拉数据」
     * ```
     *
     * 实测：歌词**完全没有缓存**，而且同一首歌要拉两次
     * （`MiniLyrics` 迷你条一次 + `LyricsPane` 歌词区一次），
     * 每次进页面、每次切歌都重新请求 —— `GET` 拿不到再 `POST` 在线查找，
     * 一次切换最多 4 个请求。
     *
     * 现在：**磁盘缓存**（`lyricscache/<itemId>.lrc`），进程重启也在。
     * ```
     * 命中 → 直接读盘，零请求
     * 未命中 → 走原来的 GET/POST，成功且非空才写盘
     * ```
     * 只缓存**非空**结果 —— 空结果不缓存，否则某次服务端抽风会把"没词"永久钉死。
     */
    suspend fun lyrics(itemId: String, sourceId: String): String {
        val cached = xyz.etkn.mobile.music.LyricsCache.read(itemId)
        if (cached != null) return cached
        val path = query("/api/tv/Music/${enc(itemId)}/Lyrics", "MediaSourceId" to sourceId)
        val text = get(path).str("text")
        if (text.isNotBlank()) {
            xyz.etkn.mobile.music.LyricsCache.write(itemId, text)
            return text
        }
        val found = runCatching { post(path).str("text") }.getOrDefault("")
        if (found.isNotBlank()) xyz.etkn.mobile.music.LyricsCache.write(itemId, found)
        return found
    }

    companion object {
        val EMPTY = JsonObject(emptyMap())
        private const val D = "/api/tv/discover"
        private const val MV_SEARCH_LIMIT = 200
        const val LIST_FIELDS =
            "PrimaryImageAspectRatio,Overview,CommunityRating,TMDbRating,DoubanRating,IMDbRating,CriticRating,ProductionYear,RecursiveItemCount,UserData"
        // 用户口径（2026-11-23）：片头片尾跳过要能用，必须向服务端索取 Chapters。
        // 原来这里只有 MediaSources/MediaStreams/Overview，ETKN 就不会返回章节标记，
        // App 永远拿不到 IntroStart/IntroEnd/CreditsStart → 片头片尾跳不了、按钮也不显示。
        // 数据在 media.version_analysis.chapter_markers_json 里是全的（谷雨 30/30 集都有）。
        const val DETAIL_FIELDS = "MediaSources,MediaStreams,Overview,Chapters"

        /**
         * 各 collectionType 对应的服务端条目类型过滤。
         *
         * ## homevideos 必须同时包含 Video 和 Series（2026-12-04 修）
         *
         * ETKN 在 homevideos 库里建的条目类型**不统一**，同一套后端两种形态：
         *   · LTX破解（library-17）      → 848 条全是 Video
         *   · 国产视频合集（library-24）  → 25 条全是 Series（按合集分季）
         *   · 推送下载（library-18）      → 14 Video + 1 Series
         *
         * 原来这里写死 `"Video"`，于是「国产视频合集」请求回来的
         * TotalRecordCount=0 → 列表页显示「这里还没有内容」。
         * 但「继续播放」走 /Items/Resume 不按类型过滤，所以那些片子
         * 在续播里点得动 —— 用户看到的就是「库里空了但还能播」。
         *
         * 不能改成只 "Series"（LTX破解 848 条会全消失），
         * 必须两个都要；服务端对逗号分隔的多类型是 OR 关系。
         */
        fun includeTypesFor(collectionType: String?): String? = when (collectionType) {
            "movies" -> "Movie"
            "tvshows" -> "Series"
            "homevideos" -> "Video,Series"
            "boxsets" -> "BoxSet"
            "musicvideos" -> "MusicVideo"
            else -> "Movie,Series,Video"
        }

        fun stringArray(values: List<String>?): JsonElement =
            values?.let { JsonArray(it.map(::JsonPrimitive)) } ?: kotlinx.serialization.json.JsonNull
    }
}

/** Result of submitting a cloud resource acquisition. [downloader] is the PT downloader name, empty for non-PT providers. */
data class AcquireOutcome(val runId: Long, val downloader: String = "")
