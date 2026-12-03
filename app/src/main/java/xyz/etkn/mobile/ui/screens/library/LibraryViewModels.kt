package xyz.etkn.mobile.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.api.LibraryQuery
import xyz.etkn.mobile.data.api.PlayedFilter
import xyz.etkn.mobile.data.api.SortKey
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.ItemsPage
import xyz.etkn.mobile.data.net.ResponseCache
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.Paged
import xyz.etkn.mobile.ui.common.userMessage

class LibrariesViewModel(private val graph: AppGraph) : ViewModel() {
    private val api = graph.api
    private val _state = MutableStateFlow<Load<List<Item>>>(Load.Loading)
    val state: StateFlow<Load<List<Item>>> = _state.asStateFlow()

    init {
        // Last session's list first; the network answer replaces it quietly.
        viewModelScope.launch {
            val cached = runCatching { withContext(graph.cacheUse(ResponseCache.Mode.Read)) { api.views() } }.getOrNull()
            if (!cached.isNullOrEmpty() && _state.value !is Load.Ready) _state.value = Load.Ready(cached)
        }
        load()
    }

    fun load() {
        if (_state.value !is Load.Ready) _state.value = Load.Loading
        viewModelScope.launch {
            val result = runCatching { withContext(graph.cacheUse(ResponseCache.Mode.Store)) { api.views() } }
            result.onSuccess { _state.value = Load.Ready(it) }
                .onFailure { if (_state.value !is Load.Ready) _state.value = Load.Failed(it.userMessage()) }
        }
    }
}

/**
 * Generic paged grid. [fetch] receives the start index and page size; StartIndex advances by
 * rows actually returned, stopping at TotalRecordCount or an empty page.
 */
abstract class PagedViewModel : ViewModel() {
    protected val _paged = MutableStateFlow(Paged<Item>())
    val paged: StateFlow<Paged<Item>> = _paged.asStateFlow()
    private var job: Job? = null
    private var generation = 0
    protected open val pageSize = 60

    protected abstract suspend fun fetch(start: Int, limit: Int): ItemsPage

    fun reset() {
        job?.cancel()
        generation++
        _paged.value = Paged()
        loadMore()
    }

    fun retry() {
        _paged.update { it.copy(error = null) }
        loadMore()
    }

    fun loadMore() {
        val current = _paged.value
        if (!current.canLoadMore) return
        val ticket = generation
        _paged.value = current.copy(loading = true)
        job = viewModelScope.launch {
            try {
                val start = current.items.size
                val page = fetch(start, pageSize)
                if (ticket != generation) return@launch
                val seen = current.items.mapTo(HashSet()) { it.id }
                val merged = current.items + page.items.filter { seen.add(it.id) }
                _paged.value = Paged(
                    items = merged,
                    total = page.total,
                    loading = false,
                    endReached = page.items.isEmpty() || merged.size >= page.total,
                )
            } catch (error: Exception) {
                if (ticket != generation) return@launch
                _paged.update { it.copy(loading = false, error = error.userMessage()) }
            }
        }
    }

    fun replace(item: Item) {
        _paged.update { p -> p.copy(items = p.items.map { if (it.id == item.id) item else it }) }
    }

    /** Drops deleted rows and re-reads changed ones in place, keeping the scroll position. */
    protected fun followChanges(graph: AppGraph) {
        viewModelScope.launch {
            graph.itemChanges.collect { change ->
                if (_paged.value.items.none { it.id == change.id }) return@collect
                if (change.deleted) {
                    _paged.update { p -> p.copy(items = p.items.filterNot { it.id == change.id }, total = if (p.total > 0) p.total - 1 else p.total) }
                } else {
                    runCatching { graph.api.item(change.id, EtknApi.LIST_FIELDS) }.onSuccess(::replace)
                }
            }
        }
    }
}

/**
 * Ways into one library besides the full poster wall: its TMDb collections and the server's
 * category cards ([facet] is the `U/Facets` kind). Which ones a library offers follows its type.
 */
enum class LibraryView(val label: String, val facet: String? = null) {
    All("全部"), Collections("合集"), Types("类型", "Types"), Networks("电视网", "Networks"), Companies("出品公司", "Companies");

    companion object {
        fun forType(collectionType: String?): List<LibraryView> = when (collectionType) {
            "movies" -> listOf(All, Collections, Types, Companies)
            "tvshows" -> listOf(All, Types, Networks, Companies)
            null, "mixed" -> listOf(All, Types)
            else -> emptyList()
        }
    }
}

/**
 * 2026-12-03（#368）**媒体库筛选条件的持久化存储**（按「账号 + 媒体库」隔离）。
 *
 * 用户要求：「退出重进固定保留」—— 选完筛选后退出媒体库、甚至杀进程重开，
 * 再进同一个库依然是那次的条件，直到点「重置」或把条件全部取消。
 *
 * ## 为什么按账号隔离
 * 同一台服务器上不同账号的可播放范围不同（e.g. 儿童账号只看动画库），
 * 筛选条件跟着账号走才不会串。key 用 `serverId|userId`，
 * 不是 `server`（地址），换内网/公网地址不会丢。
 *
 * ## 为什么存 SharedPreferences 而不是 DataStore
 * 构造 `LibraryViewModel` 时就要**同步**读到（第一帧列表要是筛过的），
 * DataStore 只有 suspend API，用 `runBlocking` 读反而更慢。这里数据量极小
 * （一个 JSON 字符串），SharedPreferences 完全够用。
 */
@kotlinx.serialization.Serializable
internal data class SavedLibraryFilter(
    val played: String? = null,
    val favoritesOnly: Boolean = false,
    val years: Set<String> = emptySet(),
    val genres: Set<String> = emptySet(),
    val studios: Set<String> = emptySet(),
    val companies: Set<String> = emptySet(),
) {
    val isEmpty: Boolean
        get() = played == null && !favoritesOnly && years.isEmpty() &&
            genres.isEmpty() && studios.isEmpty() && companies.isEmpty()
}

internal object LibraryFilterStore {
    private const val FILE = "etkn_library_filters"

    private fun key(accountKey: String?, libraryId: String): String =
        "${accountKey.orEmpty()}|$libraryId"

    /** 读出上次固定的条件；没有记录或解析失败都返回空条件（= 不过滤）。 */
    fun read(
        context: android.content.Context,
        accountKey: String?,
        libraryId: String,
    ): SavedLibraryFilter {
        val prefs = context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        val raw = prefs.getString(key(accountKey, libraryId), null) ?: return SavedLibraryFilter()
        return runCatching {
            xyz.etkn.mobile.data.net.EtknJson.decodeFromString(SavedLibraryFilter.serializer(), raw)
        }.getOrDefault(SavedLibraryFilter())
    }

    /**
     * 保存当前条件。
     *
     * **空条件时删除记录**而不是存一个空 JSON —— 用户把条件全取消
     * （或点了重置）就等于「这个库不再固定筛选」，下次进来是默认全量。
     */
    fun write(
        context: android.content.Context,
        accountKey: String?,
        libraryId: String,
        q: LibraryQuery,
    ) {
        val k = key(accountKey, libraryId)
        val prefs = context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        val saved = SavedLibraryFilter(
            played = q.played?.name,
            favoritesOnly = q.favoritesOnly,
            years = q.years,
            genres = q.genres,
            studios = q.studios,
            companies = q.companies,
        )
        if (saved.isEmpty) {
            prefs.edit().remove(k).apply()
            return
        }
        runCatching {
            prefs.edit().putString(
                k,
                xyz.etkn.mobile.data.net.EtknJson.encodeToString(SavedLibraryFilter.serializer(), saved),
            ).apply()
        }
    }

    /** 退出登录时清空本机所有账号的筛选记忆（账号已经换了，留着也无意义）。 */
    fun clearAll(context: android.content.Context) {
        runCatching {
            context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
                .edit().clear().apply()
        }
    }
}

class LibraryViewModel(private val graph: AppGraph, private val libraryId: String, private val collectionType: String?) : PagedViewModel() {
    private val api = graph.api

    /**
     * 2026-12-03（#368）**进库先读回上次固定的筛选条件**。
     *
     * 用户要求「退出重进还保留」。读取放在 `_query` 初始化里（构造期同步读
     * SharedPreferences，几百微秒，可接受），这样第一帧列表就是筛过的，
     * 不会先闪一下全量再跳成筛过的。
     */
    private val savedFilter: SavedLibraryFilter = LibraryFilterStore.read(
        graph.app,
        (graph.sessions.state.value as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session?.key,
        libraryId,
    )

    private val _query = MutableStateFlow(
        LibraryQuery(
            parentId = libraryId,
            includeTypes = EtknApi.includeTypesFor(collectionType),
            sort = if (collectionType == "boxsets") SortKey.SortName else SortKey.DateCreated,
            descending = collectionType != "boxsets",
            favoritesOnly = savedFilter.favoritesOnly,
            genres = savedFilter.genres,
            played = savedFilter.played?.let { n ->
                runCatching { PlayedFilter.valueOf(n) }.getOrNull()
            },
            years = savedFilter.years,
            studios = savedFilter.studios,
            companies = savedFilter.companies,
        ),
    )
    val query: StateFlow<LibraryQuery> = _query.asStateFlow()
    private val _view = MutableStateFlow(LibraryView.All)
    val view: StateFlow<LibraryView> = _view.asStateFlow()

    /** Groups and plain folders list their direct children only (no recursion, no type filter). */
    val isFolderView = collectionType == "group" || collectionType == "folder"
    val views: List<LibraryView> = if (isFolderView) emptyList() else LibraryView.forType(collectionType)

    /** Category covers can be generated by administrators and accounts allowed to refresh metadata. */
    val canMakeCovers: Boolean get() = graph.sessions.current?.let { it.isAdmin || it.canRefreshMetadata } == true

    /**
     * 用户口径（2026-11-23）：列表页点剧集也要判断「有没有播放记录」。
     * 续播条目在这里一次性取好（每条是 Episode，自带 SeriesId），
     * 点击时纯本地匹配 → 不打请求、不会点不动。
     */
    private val _resume = MutableStateFlow<List<Item>>(emptyList())
    val resume: StateFlow<List<Item>> = _resume.asStateFlow()

    init {
        reset()
        followChanges(graph)
        viewModelScope.launch {
            _resume.value = runCatching { api.resume(50) }.getOrDefault(emptyList())
        }
    }

    override suspend fun fetch(start: Int, limit: Int): ItemsPage {
        val view = _view.value
        if (isFolderView || view != LibraryView.All) {
            if (start > 0) return ItemsPage(emptyList(), start)
            val items = when {
                isFolderView -> api.children(libraryId)
                view == LibraryView.Collections -> api.libraryCollections(libraryId)
                else -> api.facets(libraryId, view.facet!!)
            }
            return ItemsPage(items, items.size)
        }
        return api.libraryItems(_query.value, start, limit)
    }

    fun setView(view: LibraryView) {
        if (_view.value == view) return
        _view.value = view
        reset()
    }

    fun setSort(sort: SortKey) {
        _query.update { if (it.sort == sort) it.copy(descending = !it.descending) else it.copy(sort = sort, descending = sort != SortKey.SortName) }
        reset()
    }

    fun toggleFavorites() {
        _query.update { it.copy(favoritesOnly = !it.favoritesOnly) }
        reset()
    }

    /**
     * 2026-12-03（#365）**筛选菜单的可选项**。
     *
     * 类型 / 电视网来自服务端 `U/Facets`（`Kind=Types` / `Kind=Networks`）——
     * 这两种卡片列表页本来就在用（见 `FacetRoute`），所以一定有数据。
     *
     * 年份：服务端提供 `/Years` 端点会返回 422（ETKN 未实现），
     * 改为从本库条目里聚合 `ProductionYear`（一次 `Limit=200` 的请求，缓存住）。
     *
     * 标签 / 出品公司：ETKN 的 `Tags` 参数在列表接口里是生效的（已实测），
     * 但 `Facets` 没有对应 Kind，无法列出全量选项 —— 因此菜单里不展示这两项，
     * 避免给出「点了没反应」的空下拉。
     */
    private val _facetGenres = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val facetGenres: kotlinx.coroutines.flow.StateFlow<List<String>> = _facetGenres.asStateFlow()

    private val _facetNetworks = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val facetNetworks: kotlinx.coroutines.flow.StateFlow<List<String>> = _facetNetworks.asStateFlow()

    private val _facetYears = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val facetYears: kotlinx.coroutines.flow.StateFlow<List<String>> = _facetYears.asStateFlow()

    /**
     * 2026-12-03（#366）**出品公司**（用户要求补的第四项）。
     *
     * 服务端 `Facets?Kind=Companies`：电影库（华语/外语/动画）有 10~12 条，
     * 但「国产剧集」这个库实测返回 **0 条** —— 不是代码问题，是这个库的条目
     * 没有写 `Studios` 字段。所以剧集页打开出品公司下拉只会看到「任何」一项，
     * 属于**数据缺失**而不是按钮坏了。
     */
    private val _facetCompanies = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val facetCompanies: kotlinx.coroutines.flow.StateFlow<List<String>> = _facetCompanies.asStateFlow()

    /**
     * 一次加载四个下拉的选项；失败静默（下拉里就是空的，不影响主列表）。
     *
     * 2026-12-03（#367）**改成并发**。
     *
     * 原来四个 `runCatching` 是串行的 —— 用户点开「筛选」后要等
     * 类型 → 电视网 → 出品公司 → 年份 四个请求**依次**回来（每个 200~800ms，
     * 年份那个还要拉 200 条），面板打开后两秒内下拉都是空的，
     * 点进去只看到「任何」一项。
     *
     * 四个请求互不依赖，`coroutineScope + launch` 并发，总耗时 = 最慢那个。
     */
    suspend fun loadFilterOptions() = kotlinx.coroutines.coroutineScope {
        launch {
            runCatching {
                _facetGenres.value = api.facets(libraryId, "Types")
                    .filter { it.kind == "Genres" }
                    .map { it.name }
            }
        }
        launch {
            runCatching {
                _facetNetworks.value = api.facets(libraryId, "Networks").map { it.name }
            }
        }
        launch {
            runCatching {
                _facetCompanies.value = api.facets(libraryId, "Companies").map { it.name }
            }
        }
        launch {
            runCatching {
                val page = api.libraryItems(
                    LibraryQuery(parentId = libraryId, includeTypes = null),
                    start = 0,
                    limit = 200,
                )
                _facetYears.value = page.items
                    .mapNotNull { it.productionYear?.toString() }
                    .distinct()
                    .sortedDescending()
            }
        }
    }

    /**
     * 2026-12-03（#368）**所有筛选变更统一走这里：改条件 + 落盘 + 重载列表**。
     *
     * 为什么要统一：之前每个 `setXxx` 各自 `_query.update` + `reset()`，
     * 加持久化就得在七八个方法里各贴一遍写盘代码，漏一个就会出现
     * 「某项筛选重启后不保留」的怪现象。收口成一处，新增筛选维度只改这里。
     */
    private fun updateFilter(transform: (LibraryQuery) -> LibraryQuery) {
        val next = transform(_query.value)
        _query.value = next
        LibraryFilterStore.write(graph.app, accountKey(), libraryId, next)
        reset()
    }

    /** 当前账号 key（`serverId|userId`），用于筛选条件按账号隔离。 */
    private fun accountKey(): String? = graph.sessions.current?.key

    fun setPlayed(played: PlayedFilter) = updateFilter {
        it.copy(played = if (played == PlayedFilter.ANY) null else played)
    }

    fun toggleGenre(genre: String) = updateFilter { q ->
        q.copy(genres = if (genre in q.genres) q.genres - genre else q.genres + genre)
    }

    fun clearGenres() = updateFilter { it.copy(genres = emptySet()) }

    fun toggleYear(year: String) = updateFilter { q ->
        q.copy(years = if (year in q.years) q.years - year else q.years + year)
    }

    fun clearYears() = updateFilter { it.copy(years = emptySet()) }

    fun toggleNetwork(studio: String) = updateFilter { q ->
        q.copy(studios = if (studio in q.studios) q.studios - studio else q.studios + studio)
    }

    fun clearNetworks() = updateFilter { it.copy(studios = emptySet()) }

    fun toggleCompany(company: String) = updateFilter { q ->
        q.copy(companies = if (company in q.companies) q.companies - company else q.companies + company)
    }

    fun clearCompanies() = updateFilter { it.copy(companies = emptySet()) }

    fun setFavoritesOnly(on: Boolean) {
        if (_query.value.favoritesOnly == on) return
        updateFilter { it.copy(favoritesOnly = on) }
    }

    /** 清空全部筛选条件（同时擦掉磁盘里的记忆）。 */
    fun resetFilters() = updateFilter {
        it.copy(
            played = null,
            favoritesOnly = false,
            years = emptySet(),
            genres = emptySet(),
            studios = emptySet(),
            companies = emptySet(),
        )
    }

    /** 是否有任何筛选生效（用于「筛选」按钮高亮）。 */
    val hasActiveFilter: Boolean
        get() = _query.value.run {
            played != null || favoritesOnly || genres.isNotEmpty() ||
                !tag.isNullOrBlank() || years.isNotEmpty() ||
                studios.isNotEmpty() || companies.isNotEmpty()
        }
    /** Generates or fetches one category card's cover, then re-reads the cards. */
    suspend fun makeCover(card: Item): Result<Unit> = runCatching {
        api.generateFacetArtwork(libraryId, card.kind.orEmpty(), card.name)
    }.onSuccess { reset() }
}

/** Every title of one category card, with the library's sort keys. */
class FacetViewModel(graph: AppGraph, private val libraryId: String, private val kind: String, private val value: String) : PagedViewModel() {
    private val api = graph.api
    private val _sort = MutableStateFlow(SortKey.DateCreated to true)
    val sort: StateFlow<Pair<SortKey, Boolean>> = _sort.asStateFlow()

    init {
        reset()
        followChanges(graph)
    }

    override suspend fun fetch(start: Int, limit: Int): ItemsPage {
        val (key, descending) = _sort.value
        return api.facetItems(libraryId, kind, value, key, descending, start, limit)
    }

    fun setSort(key: SortKey) {
        _sort.update { (current, descending) -> if (current == key) key to !descending else key to (key != SortKey.SortName) }
        reset()
    }
}

class FavoritesViewModel(graph: AppGraph) : PagedViewModel() {
    private val api = graph.api
    // Favourite collections lead the list (read once per refresh); titles page after them.
    private var collections: List<Item> = emptyList()

    init {
        reset()
        followChanges(graph)
    }

    override suspend fun fetch(start: Int, limit: Int): ItemsPage {
        if (start > 0) return merge(start, limit, api.favorites((start - collections.size).coerceAtLeast(0), limit))
        return coroutineScope {
            val sets = async { runCatching { api.favoriteCollections() }.getOrDefault(emptyList()) }
            val titles = async { api.favorites(0, limit) }
            collections = sets.await()
            merge(0, limit, titles.await())
        }
    }

    private fun merge(start: Int, limit: Int, titles: ItemsPage): ItemsPage {
        val lead = collections.drop(start).take(limit)
        return ItemsPage(lead + titles.items.take(limit - lead.size), collections.size + titles.total)
    }
}
