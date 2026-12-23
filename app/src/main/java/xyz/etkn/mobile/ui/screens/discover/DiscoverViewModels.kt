package xyz.etkn.mobile.ui.screens.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.api.AcquireOutcome
import xyz.etkn.mobile.data.discover.CastMember
import xyz.etkn.mobile.data.discover.CloudProvider
import xyz.etkn.mobile.data.discover.CloudResource
import xyz.etkn.mobile.data.discover.CloudResources
import xyz.etkn.mobile.data.discover.PtSiteStatus
import xyz.etkn.mobile.data.discover.DiscoverFilter
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.data.discover.DiscoverOptions
import xyz.etkn.mobile.data.discover.DiscoverPerson
import xyz.etkn.mobile.data.discover.DiscoverSeason
import xyz.etkn.mobile.data.discover.DoubanChart
import xyz.etkn.mobile.data.discover.LibraryIndex
import xyz.etkn.mobile.data.discover.DiscoverSource
import xyz.etkn.mobile.data.discover.PersonMatch
import xyz.etkn.mobile.data.discover.withValues
import xyz.etkn.mobile.data.net.arr
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.objects
import xyz.etkn.mobile.data.net.str
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.Paged
import xyz.etkn.mobile.ui.common.userMessage

/**
 * 2026-12-23 **探索页共享的「已入库」索引**（进程内单例）。
 *
 * 索引与账号绑定（`graph.sessions.current?.key`），切账号自动重建；
 * 列表与详情页共用同一份内存快照，避免各自拉一遍片库。
 */
internal object DiscoverLibraryIndex {
    private val holder = HashMap<String, LibraryIndex>()

    fun of(graph: AppGraph): LibraryIndex {
        val key = graph.sessions.current?.key ?: "anonymous"
        return holder.getOrPut(key) { LibraryIndex({ graph.api }, { graph.sessions.current?.key }) }
    }
}

/** Poster wall: page numbers from 1, stops on an empty page or `total_pages` (≤ 500). */
class DiscoverViewModel(private val graph: AppGraph) : ViewModel() {
    private val api = graph.api
    private val douban = graph.douban
    private val _kind = MutableStateFlow(DiscoverKind.Movie)
    val kind: StateFlow<DiscoverKind> = _kind.asStateFlow()
    private val _filter = MutableStateFlow(DiscoverFilter())
    val filter: StateFlow<DiscoverFilter> = _filter.asStateFlow()
    private val _paged = MutableStateFlow(Paged<DiscoverItem>())
    val paged: StateFlow<Paged<DiscoverItem>> = _paged.asStateFlow()
    private val _options = MutableStateFlow(DiscoverOptions())
    val options: StateFlow<DiscoverOptions> = _options.asStateFlow()
    private var page = 0
    private var loadJob: Job? = null

    /**
     * 2026-12-08（豆瓣直连）**默认落在「豆瓣榜单」**。
     *
     * 豆瓣改成客户端直连公开接口后不再需要任何配置，探索页一进来就是豆瓣榜单。
     */
    private val _source = MutableStateFlow(DiscoverSource.DoubanCharts)
    val source: StateFlow<DiscoverSource> = _source.asStateFlow()
    /** 当前选中的豆瓣榜单（只在 [DiscoverSource.DoubanCharts] 下有意义）。 */
    private val _chart = MutableStateFlow(DoubanChart.Showing)
    val chart: StateFlow<DoubanChart> = _chart.asStateFlow()
    /** 豆瓣排序代码：U 综合 / R 最新上映 / S 评分最高 / T 标记最多。 */
    private val _doubanSort = MutableStateFlow("U")
    val doubanSort: StateFlow<String> = _doubanSort.asStateFlow()
    /** 豆瓣标签（风格/地区/年代混选，逗号传给服务端）。 */
    private val _doubanTags = MutableStateFlow<List<String>>(emptyList())
    val doubanTags: StateFlow<List<String>> = _doubanTags.asStateFlow()

    /** Poster wall scroll position, kept alive across navigation (see DiscoverScreen). */
    var gridIndex: Int = 0
    var gridOffset: Int = 0

    init {
        reload()
    }

    fun setKind(kind: DiscoverKind) {
        if (kind == _kind.value) return
        _kind.value = kind
        _filter.value = DiscoverFilter(query = _filter.value.query)
        reload()
    }

    fun setFilter(filter: DiscoverFilter) {
        if (filter == _filter.value) return
        _filter.value = filter
        reload()
    }

    /** 切换数据源（豆瓣榜单 / 豆瓣 / TMDb）。同一源重复点不做任何事。 */
    fun setSource(source: DiscoverSource) {
        if (source == _source.value) return
        _source.value = source
        reload()
    }

    /** 切换豆瓣榜单；只在榜单模式下立刻重载，避免在别的源上白跑请求。 */
    fun setChart(chart: DoubanChart) {
        if (chart == _chart.value) return
        _chart.value = chart
        if (_source.value == DiscoverSource.DoubanCharts) reload()
    }

    fun setDoubanSort(sort: String) {
        if (sort == _doubanSort.value) return
        _doubanSort.value = sort
        if (_source.value == DiscoverSource.Douban) reload()
    }

    fun setDoubanTags(tags: List<String>) {
        if (tags == _doubanTags.value) return
        _doubanTags.value = tags
        if (_source.value == DiscoverSource.Douban) reload()
    }

    /**
     * 2026-12-05（豆瓣数据源接入）**豆瓣模式下搜索自动切回 TMDb**。
     *
     * 豆瓣发现接口没有关键词参数（只有 sort/tags/start/count），
     * 榜单接口更是只有 page/count，所以豆瓣两种模式下输入关键词无处可发。
     * 用户按了搜索却什么都不发生比提示更糟，这里直接切回 TMDb 并带上关键词
     * —— 搜索框回车行为不变，只是数据源跟着换。
     */
    fun searchInTmdb(query: String) {
        _source.value = DiscoverSource.Tmdb
        _filter.value = _filter.value.copy(query = query)
        reload()
    }

    fun reload() {
        loadJob?.cancel()
        page = 0
        _paged.value = Paged()
        loadOptions()
        loadMore()
    }

    fun retry() {
        _paged.update { it.copy(error = null) }
        refreshLibraryIndex(force = true)
        loadMore()
    }

    fun loadMore() {
        val state = _paged.value
        if (!state.canLoadMore) return
        val target = page + 1
        _paged.update { it.copy(loading = true, error = null) }
        if (_source.value == DiscoverSource.DoubanCharts) {
            loadDoubanChart(target)
            return
        }
        if (_source.value == DiscoverSource.Douban) {
            loadDouban(target)
            return
        }
        val kind = _kind.value
        val filter = _filter.value
        loadJob = viewModelScope.launch {
            runCatching { api.discoverQuery(kind, filter.body(kind, target)) }
                .onSuccess { result ->
                    page = target
                    /**
                     * 2026-12-14 **TMDb 关键词搜索要客户端补筛补排**。
                     *
                     * 现象：搜索后右上角筛选红点有数字、条件也填了，
                     * 但结果没被过滤也没排序。
                     *
                     * 根因：`filter.body()` 把 query / sort_by / with_genres /
                     * release_date_gte / vote_average_gte 全发给 `/api/tv/discover`，
                     * 但服务端对 TMDb 原生关键词搜索（`/search/movie`、`/search/tv`）
                     * **不支持这些参数**，只会按相关度返回原始结果。
                     *
                     * 所以在这条路径上，拿到 `result.items` 后按当前 filter
                     * 在本地再过一遍 —— 服务端能筛的照旧由服务端筛，
                     * 这里只兜住它没做到的那部分。
                     */
                    val items = if (_source.value == DiscoverSource.Tmdb && filter.query.isNotBlank()) {
                        applyFilterLocally(result.items, filter)
                    } else {
                        result.items
                    }
                    items.forEach(graph.discover::put)
                    _paged.update {
                        val merged = (it.items + items).distinctBy { item -> item.kind to item.id }
                        it.copy(items = merged, loading = false, endReached = result.items.isEmpty() || target >= result.totalPages)
                    }
                }
                .onFailure { error -> _paged.update { it.copy(loading = false, error = error.userMessage()) } }
        }
    }

    /**
     * 2026-12-14 TMDb 关键词搜索的**本地补筛 + 补排**。
     *
     * ## 为什么需要
     *
     * `/search/movie`、`/search/tv` 是 TMDb 原生的相关度搜索，
     * 它**不接受** `sort_by` / `with_genres` / `release_date_gte` /
     * `vote_average_gte` 这些 discover 参数。服务端把筛选条件原样转过去后
     * 这些参数被静默忽略 —— 表现就是「筛选了但结果没变」。
     *
     * ## 只做能做的
     *
     * `DiscoverItem` 上能可靠拿到的只有：`year`（字符串）、`vote`、
     * `inLibrary`。**没有 genreIds**（raw 里可能没有 `genre_ids`），
     * 所以类型筛选在这里不猜、不误杀 —— 缺字段就不参与过滤。
     */
    private fun applyFilterLocally(
        items: List<xyz.etkn.mobile.data.discover.DiscoverItem>,
        filter: xyz.etkn.mobile.data.discover.DiscoverFilter,
    ): List<xyz.etkn.mobile.data.discover.DiscoverItem> {
        val filtered = items.filter { item ->
            val year = item.year.trim().toIntOrNull()
            val yearOk = when {
                filter.yearFrom == null && filter.yearTo == null -> true
                /** 没有年份的条目在设有年份条件时无法判断 → 不保留（否则等于没筛）。 */
                year == null -> false
                else -> (filter.yearFrom == null || year >= filter.yearFrom!!) &&
                    (filter.yearTo == null || year <= filter.yearTo!!)
            }
            val voteOk = filter.minVote?.let { item.vote >= it - 1e-6 } ?: true
            val libraryOk = !filter.hideInLibrary || !item.inLibrary
            yearOk && voteOk && libraryOk
        }
        return when (filter.sort) {
            /* 默认「热度降序」= 保持搜索相关度原顺序，不重排。 */
            xyz.etkn.mobile.data.discover.DiscoverSort.PopularDesc -> filtered
            xyz.etkn.mobile.data.discover.DiscoverSort.PopularAsc -> filtered
            xyz.etkn.mobile.data.discover.DiscoverSort.VoteDesc -> filtered.sortedByDescending { it.vote }
            xyz.etkn.mobile.data.discover.DiscoverSort.VoteAsc -> filtered.sortedBy { it.vote }
            xyz.etkn.mobile.data.discover.DiscoverSort.DateDesc -> filtered.sortedByDescending {
                it.year.trim().toIntOrNull() ?: 0
            }
            xyz.etkn.mobile.data.discover.DiscoverSort.DateAsc -> filtered.sortedBy {
                it.year.trim().toIntOrNull() ?: 0
            }
        }
    }

    /**
     * 豆瓣一页。`totalPages` 由 DoubanClient 按「返回不足 30 条即最后一页」算出，
     * 这里只负责并进列表与结束判定。
     */
    private fun loadDouban(target: Int) {
        val kind = _kind.value
        val sort = _doubanSort.value
        val tags = _doubanTags.value
        loadJob = viewModelScope.launch {
            runCatching { douban.fetchDouban(kind, sort, tags, target) }
                .onSuccess { result ->
                    page = target
                    /** 先用内存索引立刻 annotate（微秒级，首屏零等待），后台再刷新索引。 */
                    val annotated = DiscoverLibraryIndex.of(graph).annotateAll(result.items)
                    annotated.forEach(graph.discover::put)
                    _paged.update {
                        val items = (it.items + annotated).distinctBy { item -> item.kind to item.id }
                        it.copy(items = items, loading = false, endReached = result.items.isEmpty() || target >= result.totalPages)
                    }
                    refreshLibraryIndex()
                }
                .onFailure { error -> _paged.update { it.copy(loading = false, error = error.userMessage()) } }
        }
    }

    /**
     * 豆瓣榜单的一页。与 [loadDouban] 逻辑一致，只是取数走 [DoubanClient.fetchDoubanChart]。
     * 榜单种类（电影/剧集）由 [DoubanChart.kind] 决定，与当前 `kind` 开关无关。
     */
    private fun loadDoubanChart(target: Int) {
        val chart = _chart.value
        loadJob = viewModelScope.launch {
            runCatching { douban.fetchDoubanChart(chart, target) }
                .onSuccess { result ->
                    page = target
                    val annotated = DiscoverLibraryIndex.of(graph).annotateAll(result.items)
                    annotated.forEach(graph.discover::put)
                    _paged.update {
                        val items = (it.items + annotated).distinctBy { item -> item.kind to item.id }
                        it.copy(items = items, loading = false, endReached = result.items.isEmpty() || target >= result.totalPages)
                    }
                    refreshLibraryIndex()
                }
                .onFailure { error -> _paged.update { it.copy(loading = false, error = error.userMessage()) } }
        }
    }

    /** 后台刷新入库索引；索引重建后对当前列表再 annotate 一遍，把刚点亮的角标推进 UI。 */
    private fun refreshLibraryIndex(force: Boolean = false) {
        viewModelScope.launch {
            val index = DiscoverLibraryIndex.of(graph)
            val before = index.generation()
            index.ensureLoaded(force = force)
            if (index.generation() == before) return@launch
            val updated = _paged.value.items.map { saved ->
                val next = index.annotate(saved)
                if (next !== saved) graph.discover.put(next)
                next
            }
            _paged.update { it.copy(items = updated) }
        }
    }

    /**
     * 点击豆瓣卡片：豆瓣 id → TMDb id，供原有详情页复用
     * （详情/订阅/115 搜索全走 TMDb id，所以必须先换）。
     * 换不到返回 null，由页面提示「未匹配到 TMDb 条目」。
     */
    suspend fun resolveDoubanTmdbId(item: DiscoverItem): String? =
        runCatching { douban.resolveTmdbId(item, api) }
            .getOrNull()
            ?.also { tmdbId ->
                graph.discover.put(item.copyWith("id" to JsonPrimitive(tmdbId)))
            }

    /**
     * 2026-12-06：**只查缓存不请求**。
     *
     * 页面点击时用它判断能不能直接拿真实 TMDb id 跳转（0ms）；
     * 没解析过就先用 `douban:` 临时 id 进详情，由详情页后台补解析。
     */
    fun cachedDoubanTmdbId(item: DiscoverItem): String? = douban.cachedTmdbId(item)

    private fun loadOptions() {
        val kind = _kind.value
        graph.discover.options[kind]?.let {
            _options.value = DiscoverOptions.from(it)
            return
        }
        _options.value = DiscoverOptions()
        viewModelScope.launch {
            runCatching { api.discoverOptions(kind) }.onSuccess { raw ->
                graph.discover.options[kind] = raw
                if (_kind.value == kind) _options.value = DiscoverOptions.from(raw)
            }
        }
    }

    /** People matching [name] for the actor / director pickers; empty on failure. */
    suspend fun findPeople(name: String): List<PersonMatch> =
        if (name.isBlank()) emptyList() else runCatching { api.discoverPeople(name.trim()) }.getOrDefault(emptyList())
}

data class DetailExtras(
    val seasons: List<DiscoverSeason> = emptyList(),
    val seasonsLoading: Boolean = false,
    val cast: List<CastMember> = emptyList(),
)

/** Detail of one TMDb title: enrich from series / credits, subscribe movie, season or all missing seasons. */
class DiscoverDetailViewModel(private val graph: AppGraph, id: String, kind: DiscoverKind, title: String) : ViewModel() {
    private val api = graph.api
    private val _item = MutableStateFlow(
        graph.discover.get(kind, id) ?: DiscoverItem(
            JsonObject(
                mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "media_type" to JsonPrimitive(kind.mediaType)),
            ),
            kind,
        ),
    )
    val item: StateFlow<DiscoverItem> = _item.asStateFlow()
    private val _extras = MutableStateFlow(DetailExtras(seasonsLoading = kind == DiscoverKind.Series))
    val extras: StateFlow<DetailExtras> = _extras.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        val index = DiscoverLibraryIndex.of(graph)
        /** 进来立刻用内存索引 annotate 一次（微秒级）；索引若还没建好，后台再补。 */
        _item.value = index.annotate(_item.value)
        viewModelScope.launch {
            index.ensureLoaded()
            val annotated = index.annotate(_item.value)
            if (annotated !== _item.value) update(annotated)
        }
        val current = _item.value
        viewModelScope.launch {
            /**
             * 2026-12-06（豆瓣卡片秒进）**`douban:` 临时 id 在详情页内部解析**。
             *
             * 页面点卡片时为了 0ms 跳转，没有等外网换 id，直接传了 `douban:<豆瓣 id>`
             * 进来。这里先在后台换成真正的 TMDb id，换到后再用真 id 拉剧集/演职员；
             * 换不到就只是没有剧集信息，不会卡死，也不会把豆瓣 id 拿去查错片。
             */
            var effective = current
            if (current.id.startsWith("douban:")) {
                val realId = runCatching {
                    graph.douban.resolveTmdbId(current, api)
                }.getOrNull()
                if (realId == null) {
                    _extras.update { it.copy(seasonsLoading = false) }
                    return@launch
                }
                effective = current.copyWith("id" to JsonPrimitive(realId))
                // 真 id 存进 store，返回列表再点就是缓存命中、0ms 直达
                update(effective)
            }
            if (effective.kind == DiscoverKind.Series) {
                val details = runCatching { api.discoverSeries(effective.id) }.getOrNull()
                if (details != null) {
                    update(_item.value.enrich(details))
                    _extras.update { it.copy(seasons = details.objects("seasons").map(::DiscoverSeason).filter { s -> s.number >= 0 }.sortedBy { s -> s.number }) }
                }
                _extras.update { it.copy(seasonsLoading = false) }
            }
        }
        viewModelScope.launch {
            /**
             * 演职员同样要等 id 换成真的再拉 —— 如果一进来是 `douban:`，
             * 共享库里已经写过真 id（上面那个协程），这里轮询等它落定；
             * 最多等 15 秒，超时就按原 id 试一次（换不到就是空的，不影响页面）。
             */
            var waitMs = 0
            while (_item.value.id.startsWith("douban:") && waitMs < 15_000) {
                kotlinx.coroutines.delay(200)
                waitMs += 200
            }
            val target = _item.value
            runCatching { api.discoverCredits(target.kind, target.id) }.onSuccess { credits ->
                update(_item.value.enrich(credits))
                val cast = credits.objects("cast").map {
                    CastMember(it.str("id"), it.str("name"), it.str("character"), it.str("profile_path"))
                }.filter { it.name.isNotEmpty() }
                _extras.update { it.copy(cast = cast) }
            }
        }
    }

    private fun update(item: DiscoverItem) {
        val annotated = DiscoverLibraryIndex.of(graph).annotate(item)
        _item.value = annotated
        graph.discover.put(annotated)
    }

    /** Subscribes the movie (season null) or one season; returns a message for the user. */
    suspend fun subscribe(season: DiscoverSeason?): Result<String> {
        _busy.value = true
        return try {
            val demand = api.discoverSubscribe(_item.value, season)
            markWanted(listOfNotNull(season?.number), whole = season == null)
            Result.success("已写入统一需求" + (if (demand.isEmpty()) "" else "（需求 #$demand）") + "，服务端将按订阅配置自动获取资源，入库后会发送通知。")
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            _busy.value = false
        }
    }

    /** Season by season, stopping at the first error; earlier successes stay. */
    suspend fun subscribeMissing(): Result<String> {
        val missing = _extras.value.seasons.filter { it.subscribable }
        if (missing.isEmpty()) return Result.success("所有季度均已入库或订阅。")
        _busy.value = true
        val done = ArrayList<Int>()
        try {
            for (season in missing) {
                api.discoverSubscribe(_item.value, season)
                done += season.number
            }
            markWanted(done, whole = true)
            return Result.success("已按季度写入 ${done.size} 条统一需求。")
        } catch (error: Exception) {
            markWanted(done, whole = false)
            return Result.failure(IllegalStateException("${error.userMessage()}（已完成 ${done.size} 条）"))
        } finally {
            _busy.value = false
        }
    }

    private fun markWanted(numbers: List<Int>, whole: Boolean) {
        val wanted = "subscription_status" to JsonPrimitive("WANTED")
        if (whole) update(_item.value.copyWith(wanted))
        if (numbers.isNotEmpty()) {
            _extras.update { extras ->
                extras.copy(seasons = extras.seasons.map { if (it.number in numbers) DiscoverSeason(it.raw.withValues(wanted)) else it })
            }
        }
    }
}

class DiscoverPersonViewModel(private val graph: AppGraph, private val id: String) : ViewModel() {
    private val _state = MutableStateFlow<Load<DiscoverPerson>>(Load.Loading)
    val state: StateFlow<Load<DiscoverPerson>> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = Load.Loading
        viewModelScope.launch {
            _state.value = runCatching { graph.api.discoverPerson(id) }
                .onSuccess { person -> person.works.forEach(graph.discover::put) }
                .fold({ Load.Ready(it) }, { Load.Failed(it.userMessage()) })
        }
    }
}

/** Search results for one title. 共享池 always searched; PT is opt-in (manual trigger) to avoid site rate limits. */
class CloudViewModel(private val graph: AppGraph, val item: DiscoverItem, val season: Int?) : ViewModel() {
    private val _results = MutableStateFlow(mapOf<CloudProvider, Load<List<CloudResource>>>(CloudProvider.SharedPool to Load.Loading))
    val results: StateFlow<Map<CloudProvider, Load<List<CloudResource>>>> = _results.asStateFlow()
    private val _ptStarted = MutableStateFlow(false)
    val ptStarted: StateFlow<Boolean> = _ptStarted.asStateFlow()
    private val _ptProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val ptProgress: StateFlow<Pair<Int, Int>?> = _ptProgress.asStateFlow()
    /**
     * 用户口径（2026-12-13）**PT 站点搜索状态**（非管理员也要能看到）。
     *
     * 流式接口每完成一个站点就推一条状态（命中数/耗时/失败/限流），
     * 页面顶部做成胶囊栏，点一下按站点过滤。
     */
    private val _ptSiteStatuses = MutableStateFlow<List<PtSiteStatus>>(emptyList())
    val ptSiteStatuses: StateFlow<List<PtSiteStatus>> = _ptSiteStatuses.asStateFlow()
    private val _submitted = MutableStateFlow<Set<CloudResource>>(emptySet())
    val submitted: StateFlow<Set<CloudResource>> = _submitted.asStateFlow()
    private var ptJob: Job? = null

    init {
        search()
    }

    /**
     * 用户口径（2026-12-12）**默认只搜共享池，不自动请求 PT**。
     *
     * PT 站点对频繁搜索有流控（馒头等站点还会记分），进入详情页就并发搜全部站点
     * 会白白触发限流。所以这里只查共享池，PT 要用户点「点击搜索 PT 资源」才发起，
     * 见 [searchPt]。
     */
    fun search() {
        ptJob?.cancel()
        _ptStarted.value = false
        _ptProgress.value = null
        _ptSiteStatuses.value = emptyList()
        _results.value = mapOf(CloudProvider.SharedPool to Load.Loading)
        viewModelScope.launch {
            val result = runCatching { graph.api.cloudResources(CloudProvider.SharedPool, item, season) }
            _results.update { it + (CloudProvider.SharedPool to result.fold({ rows -> Load.Ready(rows) }, { error -> Load.Failed(error.userMessage()) })) }
        }
    }

    /** 关掉 PT 开关：停搜索、清状态、把 PT 分栏从结果里摘掉。 */
    fun resetPt() {
        ptJob?.cancel()
        _ptStarted.value = false
        _ptProgress.value = null
        _ptSiteStatuses.value = emptyList()
        _results.update { it - CloudProvider.Pt }
    }

    /** 按需触发 PT 流式搜索（默认关闭，仅在用户手动点击后执行）。 */
    fun searchPt() {
        if (_ptStarted.value && _results.value[CloudProvider.Pt] is Load.Loading) return
        ptJob?.cancel()
        _ptStarted.value = true
        _ptProgress.value = null
        _ptSiteStatuses.value = emptyList()
        _results.update { it + (CloudProvider.Pt to Load.Loading) }
        ptJob = viewModelScope.launch {
            val accumulated = ArrayList<CloudResource>()
            val siteMap = LinkedHashMap<String, PtSiteStatus>()
            val result = runCatching {
                graph.api.ptResourcesStream(item, season) { event ->
                    when (event.str("type")) {
                        "init" -> {
                            val sites = event.arr("sites")
                            val total = event.int("total_sites", sites?.size ?: 0)
                            _ptProgress.value = 0 to total
                            synchronized(siteMap) {
                                sites?.forEach { el ->
                                    val obj = el as? JsonObject ?: return@forEach
                                    CloudResources.ptSiteStatusFromJson(obj, pending = true)?.let { siteMap[it.siteKey] = it }
                                }
                                _ptSiteStatuses.value = siteMap.values.toList()
                            }
                        }
                        "site" -> {
                            val completed = event.int("completed", 0)
                            val total = event.int("total_sites", _ptProgress.value?.second ?: 0)
                            _ptProgress.value = completed to total
                            event.obj("status")?.let { statusObj ->
                                CloudResources.ptSiteStatusFromJson(statusObj, pending = false)?.let { st ->
                                    synchronized(siteMap) {
                                        siteMap[st.siteKey] = st
                                        _ptSiteStatuses.value = siteMap.values.toList()
                                    }
                                }
                            }
                            val batch = CloudResources.parsePtResults(event.arr("results"))
                            if (batch.isNotEmpty()) {
                                synchronized(accumulated) {
                                    accumulated.addAll(batch)
                                    val sorted = CloudResources.sortPt(accumulated.toList())
                                    _results.update { it + (CloudProvider.Pt to Load.Ready(sorted)) }
                                }
                            }
                        }
                        "done" -> {
                            _ptProgress.value = null
                            val enabled = (event["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
                            if (!enabled) {
                                val reason = event.str("reason").ifEmpty { "未启用内置 PT" }
                                _ptSiteStatuses.value = emptyList()
                                _results.update { it + (CloudProvider.Pt to Load.Failed(reason)) }
                            } else {
                                event.arr("site_statuses")?.let { arr ->
                                    val finalSites = arr.mapNotNull { (it as? JsonObject)?.let { o -> CloudResources.ptSiteStatusFromJson(o) } }
                                    if (finalSites.isNotEmpty()) _ptSiteStatuses.value = finalSites
                                }
                                val finalRows = CloudResources.sortPt(CloudResources.parsePtResults(event.arr("results")))
                                _results.update { it + (CloudProvider.Pt to Load.Ready(finalRows)) }
                            }
                        }
                    }
                }
            }
            _ptProgress.value = null
            result.onFailure { error ->
                _results.update { it + (CloudProvider.Pt to Load.Failed(error.userMessage())) }
            }
        }
    }

    /** Submits one acquisition; its result is reported later by [xyz.etkn.mobile.data.events.IngestNotices]. */
    /**
     * 用户口径（2026-11-26）**按集转存**。
     *
     * @param episode 选中的单集（null = 整个资源全转）
     */
    suspend fun acquire(row: CloudResource, episode: CloudResource? = null): Result<AcquireOutcome> =
        runCatching { graph.api.acquire(row, item, season, episode) }
            .onSuccess { outcome ->
                if (outcome.runId > 0) graph.sessions.current?.let { graph.ingest.track(it, outcome.runId) }
            }
            .onSuccess { _submitted.update { it + row } }

    /**
     * 用户口径（2026-11-26）**拉取某资源的分集清单**（供集号网格）。
     *
     * 只有共享池且是整季资源才有；普通账号没有权限时返回空列表，
     * 调用方退回「整季转存」。
     */
    suspend fun children(row: CloudResource): List<CloudResource> =
        runCatching { graph.api.sharedResourceChildren(row) }.getOrDefault(emptyList())
}
