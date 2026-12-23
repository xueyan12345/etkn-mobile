package xyz.etkn.mobile.ui.screens.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.ItemsPage
import xyz.etkn.mobile.data.model.Playlist
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.screens.library.PagedViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.combine
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * 用户口径（2026-11-27，#33）**首页分类精简并重排**。
 *
 * 用户原话：
 *  「去掉三个画圈的部分，两个按钮，一个模块。然后剩下的按钮排下顺序，推荐/歌曲/歌手/歌单」
 *
 * 删掉的：
 *  · 专辑（Albums）—— 用户圈掉
 *  · 文件夹（Folders）—— 用户圈掉
 *  · 「最新专辑」模块 —— 用户圈掉（见 Recommended）
 *
 * 顺序改成：推荐 → 歌曲 → 歌手 → 歌单
 */
enum class MusicTab(val wire: String, val label: String) {
    Recommended("recommended", "推荐"),
    Songs("songs", "歌曲"),
    Artists("artists", "歌手"),
    Playlists("playlists", "歌单"),
}

class MusicLibrariesViewModel(private val graph: AppGraph) : ViewModel() {
    private val _libraries = MutableStateFlow<Load<List<Item>>>(Load.Loading)
    val libraries: StateFlow<Load<List<Item>>> = _libraries.asStateFlow()

    init {
        load()
        /**
         * 2026-12-03（#363）**切账号必须重新拉音乐库**。
         *
         * 用户反馈：「切到无音乐权限的账号再切回有权限的账号，音乐播放列表一直显示 0 首」。
         *
         * 原因：`MusicLibrariesViewModel` 挂在 NavBackStackEntry 上，切账号不会重建，
         * `init { load() }` 只跑一次 —— 切回来之后拿的还是那个空列表。
         */
        viewModelScope.launch {
            var lastKey: String? =
                (graph.sessions.state.value as? xyz.etkn.mobile.data.session.SessionState.SignedIn)
                    ?.session?.key
            graph.sessions.state.collect { st ->
                val nextKey =
                    (st as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session?.key
                if (nextKey != null && nextKey != lastKey) {
                    lastKey = nextKey
                    load()
                }
            }
        }
    }

    fun load() {
        _libraries.value = Load.Loading
        viewModelScope.launch {
            _libraries.value = runCatching { graph.api.libraries().filter { it.collectionType == "music" } }
                .fold({ list ->
                    if (graph.music.libraryId.value == null || list.none { it.id == graph.music.libraryId.value }) {
                        list.firstOrNull()?.let { graph.music.selectLibrary(it.id) }
                    }
                    Load.Ready(list)
                }, { Load.Failed(it.userMessage()) })
        }
    }
}

/**
 * 用户口径（2026-11-27，#89）**推荐页也要先显示缓存，不要每次进来都转圈**。
 *
 * 用户原话：
 * ```
 * 「现在播放记录正常了，可以续播了，但是首页还是转圈，转一会才能有」
 * 「说错了，推荐页啊」
 * ```
 *
 * 根因（原来只有 7 行）：
 * ```
 * private val _state = MutableStateFlow(Load.Loading)   ← 进来必定是 Loading
 * init { load() }                                       ← 每次都等网络
 * ```
 * 没有任何本地缓存 → 每次进推荐页都要等一次 `musicHome` 网络请求。
 *
 * 现在：
 * ```
 * init → 先读本地缓存（IO）
 *        有缓存 → 立刻 Ready(缓存)，界面秒出
 *        → 后台再拉最新，拿到后覆盖并回写缓存
 *        没缓存 → 保持 Loading，走正常网络请求
 * ```
 */
/**
 * 2026-12-06（每日随机）**当天固定、跨天换新的种子**。
 *
 * 存在 `etkn_music_daily`：`date_<key> == 今天` 时直接复用 `seed_<key>`，
 * 所以同一天反复进出页面看到的是同一批顺序；跨天第一次进来才换新种子。
 * 只在用户真的点进音乐页时才调用（页面懒加载），不点就不产生任何后台开销。
 */
fun dailyMusicSeed(context: android.content.Context, key: String): Int {
    val prefs = context.getSharedPreferences("etkn_music_daily", android.content.Context.MODE_PRIVATE)
    val today = java.time.LocalDate.now().toString()
    val savedDate = prefs.getString("date_$key", null)
    val savedSeed = prefs.getInt("seed_$key", Int.MIN_VALUE)
    if (savedDate == today && savedSeed != Int.MIN_VALUE) return savedSeed
    val fresh = kotlin.random.Random.nextInt()
    prefs.edit().putString("date_$key", today).putInt("seed_$key", fresh).apply()
    return fresh
}

/** 同一天内手动再点一次「随机」时用：强制换种子并落盘。 */
fun bumpDailyMusicSeed(context: android.content.Context, key: String): Int {
    val prefs = context.getSharedPreferences("etkn_music_daily", android.content.Context.MODE_PRIVATE)
    val fresh = kotlin.random.Random.nextInt()
    prefs.edit()
        .putString("date_$key", java.time.LocalDate.now().toString())
        .putInt("seed_$key", fresh)
        .apply()
    return fresh
}

class MusicRecommendedViewModel(private val graph: AppGraph, private val parentId: String) : ViewModel() {
    /**
     * 2026-12-06（每日推荐）**推荐页 = 每天首次打开随机抽 50 首**。
     *
     * 原来是服务端给的「最近听的 / 最近常听」两段，同一批歌天天不变。
     * 现在改成从全库歌曲里按「今天」的种子抽 50 首：同一天不变，跨天换一批。
     * 数据来自 `MusicListCache`（歌曲页会写全库缓存）；没有缓存时才现拉全量。
     */
    private val _state = MutableStateFlow<Load<List<Item>>>(Load.Loading)
    val state: StateFlow<Load<List<Item>>> = _state.asStateFlow()

    /** 当前这 50 首，播放/随机都基于它。 */
    private var daily: List<Item> = emptyList()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            val seed = dailyMusicSeed(graph.app, "rec_$parentId")
            // ① 歌曲页写过全库缓存 → 直接按今天的种子抽 50 首
            val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { xyz.etkn.mobile.music.MusicListCache.read(graph.app, parentId, "songs") }
                    .getOrDefault(emptyList())
            }
            var pool = cached
            // ② 没有缓存（第一次装/还没进过歌曲页）→ 现拉全量
            if (pool.isEmpty()) {
                pool = runCatching { loadAllSongs() }.getOrDefault(emptyList())
                if (pool.isNotEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { xyz.etkn.mobile.music.MusicListCache.write(graph.app, parentId, "songs", pool) }
                    }
                }
            }
            if (pool.isEmpty()) {
                _state.value = Load.Failed("没有取到歌曲")
                return@launch
            }
            val picked = kotlin.random.Random(seed).let { rnd -> pool.shuffled(rnd) }.take(50)
            daily = picked
            _state.value = Load.Ready(picked)
            AppLog.i("ETKN-Music", "每日推荐：全库 ${pool.size} 首 → 今日抽 ${picked.size} 首")
        }
    }

    /** 分页把全库歌曲拉完（只在没有缓存时走这条路，一次成本）。 */
    private suspend fun loadAllSongs(): List<Item> {
        val pageSize = 200
        val first = graph.api.musicList(parentId, "songs", "", 0, pageSize)
        val all = first.items.filter { it.isAudio && !it.isMusicGroup }.toMutableList()
        var start = pageSize
        while (start < first.total) {
            val page = runCatching { graph.api.musicList(parentId, "songs", "", start, pageSize) }.getOrNull() ?: break
            all += page.items.filter { it.isAudio && !it.isMusicGroup }
            start += pageSize
        }
        return all
    }

    /** 按当前这 50 首的顺序播放。 */
    fun playAll() {
        if (daily.isNotEmpty()) graph.music.play(daily, 0, "daily")
    }

    /** 打乱这 50 首再播。 */
    fun shuffle() {
        if (daily.isNotEmpty()) graph.music.play(daily.shuffled(), 0, "daily")
    }

    /**
     * 2026-12-14 点播其中一首 → **插到当前曲下一首，不清空队列**。
     *
     * 用户口径：「任何界面点播单曲都绝不允许清空或整表替换当前队列。」
     * 「播放全部 / 随机」才整表替换（那两个是显式按钮）。
     */
    fun play(track: Item) {
        graph.music.playInsertNext(track)
    }
}

class MusicPlaylistsViewModel(private val graph: AppGraph, private val parentId: String) : ViewModel() {
    private val _state = MutableStateFlow<Load<List<Playlist>>>(Load.Loading)
    val state: StateFlow<Load<List<Playlist>>> = _state.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _state.value = runCatching { graph.api.playlists(parentId) }.fold({ Load.Ready(it) }, { Load.Failed(it.userMessage()) })
        }
    }

    fun create(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { runCatching { graph.api.createPlaylist(name) }; load() }
    }

    fun delete(playlist: Playlist) {
        viewModelScope.launch { runCatching { graph.api.deletePlaylist(playlist.key) }; load() }
    }
}

/** Paged `U/Music` listing for a tab / group key. Folder entries and artist bio come with page 0. */
/**
 * 用户口径（2026-11-27，#11）**按字母/拼音排序用系统 Collator**。
 *
 * 为什么不用自建的「汉字 Unicode 区段 → 首字母」表：
 * 同一区段里常混着不同拼音首字母的字（阿 a / 波 b / 次 c 可能相邻），
 * 靠区段猜必然出错。`Collator.getInstance(Locale.CHINA)` 是 JDK 内置的
 * 中文排序规则，**本身就是按拼音排的**，这才是正统做法。
 */
/**
 * 用户口径（2026-11-27，#11/#13）**按首字母排序必须从 A 开始，且不能崩**。
 *
 * 之前用 `Collator.getInstance(Locale.CHINA)` 直接比较整串：
 *  · 崩溃：`Comparison method violates its general contract!`
 *    —— Collator 在多音字/变体上不满足传递性，TimSort 直接抛异常（点了就闪退）
 *  · 顺序错：用户看到第一个是「以沫」而不是 a 开头的歌
 *
 * 现在的做法（简单、稳定、可验证）：
 *  ① 从歌名/歌手名里取出**拼音首字母**（英文取首字母大写、数字/符号归 #）
 *  ② 先按「首字母」排，再按「原串小写」排
 *  ③ 纯 `String.compareTo`，天然满足传递性，不会崩
 *
 * 首字母表用「汉字 → 拼音首字母」的完整 GB2312 区段划分（22 个区间，覆盖常用字）。
 * 一个字的拼音首字母是唯一确定的，所以按它排序必然从 A 走到 Z。
 */
private fun pinyinInitialOf(text: String): Char {
    val c = text.trim().firstOrNull() ?: return '#'
    // 英文/数字直接用它自己
    if (c in 'a'..'z') return c.uppercaseChar()
    if (c in 'A'..'Z') return c
    if (c in '0'..'9') return '#'
    if (c.code < 0x4E00 || c.code > 0x9FFF) return '#'
    /**
     * GB2312 一级汉字按拼音排序，区段边界如下（每个区间首字母相同）。
     * 这是被广泛使用的标准分段，比"猜"准确得多。
     */
    val bounds = arrayOf(
        'A' to 0xB0A1, 'B' to 0xB0C5, 'C' to 0xB2C1, 'D' to 0xB4EE,
        'E' to 0xB6EA, 'F' to 0xB7A2, 'G' to 0xB8C1, 'H' to 0xB9FE,
        'J' to 0xBBF7, 'K' to 0xBFA6, 'L' to 0xC0AC, 'M' to 0xC2E8,
        'N' to 0xC4C3, 'O' to 0xC5B6, 'P' to 0xC5BE, 'Q' to 0xC6DA,
        'R' to 0xC8BB, 'S' to 0xC8F6, 'T' to 0xCBFA, 'W' to 0xCDDA,
        'X' to 0xCEF4, 'Y' to 0xD1B9, 'Z' to 0xD4D1,
    )
    /**
     * 汉字用 GBK 编码字节做区间判定（String 的 UTF-16 码位不能直接比 GB2312 区段）。
     * 拿不到 GBK 字节时退回码位近似。
     */
    val gbk = runCatching { text.trim().substring(0, 1).toByteArray(charset("GBK")) }.getOrNull()
    if (gbk != null && gbk.size == 2) {
        val code = ((gbk[0].toInt() and 0xFF) shl 8) or (gbk[1].toInt() and 0xFF)
        var result = '#'
        for ((letter, bound) in bounds) {
            if (code >= bound) result = letter else break
        }
        return result
    }
    return '#'
}

/**
 * 排序键：首字母 + 原串（小写）。纯 String，保证比较可传递。
 *
 * 用户口径（2026-11-27，#16）**剥掉歌名前的书名号等标点再取首字母**。
 *
 * 用户截图实测：《以沫》排在最前面（它应该是 Y）。
 * 根因：这首歌全名是「《以沫》——默读广播剧主题曲」，
 * 第一个字符是 `《`，不是字母也不是汉字 → 归到 `#`，
 * 而 `#` 的 ASCII 是 0x23，比 `A` 的 0x41 小 → 排到 A 前面去了。
 *
 * 修法两条：
 *  ① 取首字母前先剥掉开头的标点/空白（《》【】「」""''·《》等）
 *  ② 归到 `#` 的（数字/符号开头的）用 `~`(0x7E) 作 key，**排到 Z 后面**
 *     而不是排在 A 前面
 */
/**
 * 会被剥掉的「前缀噪音字符」：书名号、引号、括号、标点、空白。
 *
 * 用 `charArrayOf` 显式列出，避免字符串转义踩坑（之前 `"` 和 `\` 混在一起导致语法错误）。
 */
/**
 * 会被剥掉的「前缀噪音字符」：书名号、引号、括号、标点、空白。
 *
 * 用 Unicode 码位显式构造，避免 Kotlin 字符串里 `"` 和 `\` 的转义踩坑
 * （之前写字符字面量时被 Python 二次转义，导致语法错误）。
 */
private val LEADING_JUNK: Set<Char> = buildSet {
    // 中文书名号 / 引号 / 括号 / 间隔号 / 顿号（用码位声明）
    val cjk = intArrayOf(
        0x300A, 0x300B, 0x3010, 0x3011, 0x300C, 0x300D, 0x300E, 0x300F,
        0xFF08, 0xFF09, 0x3014, 0x3015, 0x3008, 0x3009, 0x00B7, 0x3001,
        0xFF0C, 0x3002, 0xFF1A, 0xFF1B, 0xFF01, 0xFF1F, 0x2014, 0x3000,
    )
    cjk.forEach { add(it.toChar()) }
    // ASCII 标点与空白：0x20-0x2F / 0x3A-0x40 / 0x5B-0x60 / 0x7B-0x7E
    for (c in 0x20..0x2F) add(c.toChar())
    for (c in 0x3A..0x40) add(c.toChar())
    for (c in 0x5B..0x60) add(c.toChar())
    for (c in 0x7B..0x7E) add(c.toChar())
    // 制表 / 换行
    intArrayOf(0x09, 0x0A, 0x0D).forEach { add(it.toChar()) }
}

private fun stripLeadingJunk(text: String): String {
    var i = 0
    val t = text.trim()
    while (i < t.length && t[i] in LEADING_JUNK) i++
    return if (i >= t.length) t else t.substring(i)
}

private fun sortKeyOf(text: String): String {
    val cleaned = stripLeadingJunk(text)
    val initial = pinyinInitialOf(cleaned)
    /** `#` 换成 `~`（0x7E），保证排到 Z 之后，而不是排在 A 之前。 */
    val key = if (initial == '#') '~' else initial
    return "$key\u0000${cleaned.lowercase()}\u0000${text.lowercase()}"
}

class MusicListViewModel(
    private val graph: AppGraph,
    private val parentId: String,
    private val tab: String,
    private val key: String,
    private val tracksOnly: Boolean,
) : PagedViewModel() {
    private val _folders = MutableStateFlow<List<Item>>(emptyList())
    val folders: StateFlow<List<Item>> = _folders.asStateFlow()
    private val _overview = MutableStateFlow<String?>(null)
    val overview: StateFlow<String?> = _overview.asStateFlow()
    override val pageSize = if (tab == "albums" && key.isNotEmpty()) 200 else 60

    init { reset() }

    override suspend fun fetch(start: Int, limit: Int): ItemsPage {
        val page = graph.api.musicList(parentId, tab, key, start, limit, tracksOnly)
        if (start == 0) {
            _folders.value = page.folders
            _overview.value = page.artistOverview
        }
        return ItemsPage(page.items, page.total)
    }

    val tracks: List<Item> get() = paged.value.items.filter { it.isAudio && !it.isMusicGroup }

    /**
     * 用户口径（2026-11-27，#34）**歌曲列表的排序方式**。
     *
     * 用户原话（截图里的排序菜单）：
     *  「播放全部按钮，然后右边有个排序菜单，可以点开之后按照选择的方式排序，
     *    点这个播放全部就会把这些歌曲全部加入播放列表，并且顺序就按照排序的顺序添加到播放列表」
     *
     * 四种方式与参考图一致：添加时间 / 首字母 / 歌手首字母 / 播放次数。
     */
    /**
     * 用户口径（2026-11-27，#8）**排序选项要能记住**。
     *
     * 原话：「排序固定不住，没有记忆，每次都恢复默认初始的状态，你要把这个选项有记忆固定住」
     *
     * 存 SharedPreferences（按 tab 分开存），进页面时读回来。
     */
    private val _sort = MutableStateFlow(readSortPref())

    /**
     * 2026-12-02（#345）**随机排序的种子**。
     *
     * · 不持久化 —— 每次启动 App 重新洗一批，符合「随机」的直觉
     * · 用户再点一次「随机排序」时换种子 → 立刻打乱一次
     * · 排序期间种子不变 → 列表稳定，不会自己跳
     */
    /**
     * 2026-12-06：种子改成「按天」的。
     * 原来写死 0 —— 每天进来顺序永远一样，用户看到的就是「随机排序从来不变」。
     * 现在每天首次进页面换一次；同一天内保持稳定，不会自己跳。
     */
    private var shuffleSeed: Int = dailyMusicSeed(graph.app, "sort_${parentId}_$tab")

    private fun sortPrefKey() = "music_sort_$tab"
    private fun readSortPref(): MusicSort = runCatching {
        val name = graph.app.getSharedPreferences("etkn_music_sort", android.content.Context.MODE_PRIVATE)
            .getString(sortPrefKey(), null)
        name?.let { MusicSort.valueOf(it) }
    }.getOrNull() ?: MusicSort.Random

    private fun saveSortPref(v: MusicSort) {
        runCatching {
            graph.app.getSharedPreferences("etkn_music_sort", android.content.Context.MODE_PRIVATE)
                .edit().putString(sortPrefKey(), v.name).apply()
        }
    }
    val sort: StateFlow<MusicSort> = _sort.asStateFlow()

    /**
     * 用户口径（2026-11-27，#47）**排序必须真的让列表变**。
     *
     * 修的 bug（用户原话）：
     *  「必须要保证点完之后，这个排序要好使，不能光把这个按钮加上」
     *
     * 根因：原来写的是
     * ```
     * val sortedTracks: List<Item> get() = applySort(tracks, _sort.value)
     * ```
     * 这是个**普通 getter**，Compose 在重组时读到它不会订阅 `_sort` 的变化，
     * 所以点排序后 `_sort.value` 变了、`sortedTracks` 算出来也变了，
     * **但界面不会重组** → 看起来就是「点了没反应」。
     *
     * 现在改成 StateFlow：排序变化 + 分页数据变化都会推一次新列表，
     * UI 用 collectAsStateWithLifecycle 订阅它，一定会刷新。
     */
    private val _sortedTracks = MutableStateFlow<List<Item>>(emptyList())
    val sortedTracks: StateFlow<List<Item>> = _sortedTracks.asStateFlow()

    /**
     * 用户口径（2026-11-27，#17）**歌曲清单必须一次全部加载完，不能翻着翻着才出来**。
     *
     * 用户原话：
     *  「我每次打开，看到得歌曲清单界面是不全的…虽然显示的歌曲是按照字母排序的，
     *    但是还有部分音乐得我向下翻，往下一直翻，翻着翻着就一个个都出来了，
     *    它还不是按照这个排序的顺序出来，它是跳着出来的，一会上面出来点，一会下面出来点」
     *
     * 根因：列表是分页的（一次 60 条 / 601 首 = 11 页），
     * 而排序只能排「已加载的那部分」。用户往下翻的时候，
     * 新一页的数据被追加到列表末尾再重排 → 视觉上就是"跳着出来"。
     *
     * 修法：**歌曲 tab 进页面就一次把全库拉完**（601 首约 11 个请求，并发 4 路，
     * 一两秒内完成），拿到完整列表后统一排序、一次性渲染。
     * 这样用户看到的第一眼就是完整的、正确排序的清单。
     */
    private val _allLoaded = MutableStateFlow(false)
    val allLoaded: StateFlow<Boolean> = _allLoaded.asStateFlow()

    init {
        /**
         * 用户口径（2026-11-28，#135）**歌单也要全量加载后再排序**。
         *
         * 用户原话：
         * ```
         * 「歌单里边的排序跟歌曲里面的排序一样啊，一共有四种选项，
         *   选哪个都可以排呀，现在选哪个都不好使没有什么变化」
         * ```
         *
         * 原来只有 `songs` / `tracksOnly` 走全量路径，歌单（tab=`playlists`）
         * 走下面的分页路径 —— 分页只拉了第一页 60 首，
         * 排序也只能作用在这 60 首上，所以看起来「怎么点都没变化」。
         *
         * 歌单最多几百首（xue 461 / zhang 140），全量拉完全没问题。
         */
        if (tab == "songs" || tab == "playlists" || tracksOnly) {
            /**
             * 用户口径（2026-11-27，#19）**先显示本地缓存，再后台刷新**。
             *
             * 原话：「刚进去先看到的是本地缓存，要不进去之后看到的是空白，
             *        然后等刷新之后才能看到缓存」
             *
             * 顺序：
             * ① 同步读磁盘缓存（几毫秒）→ 立刻渲染出来
             * ② 后台拉服务端全量 → 和缓存比对，内容变了才替换
             */
            /**
             * 用户口径（#88）**读缓存放到 IO 线程，不能阻塞主线程**。
             *
             * 原来这里是同步调用（在 ViewModel init 里 = 主线程）：
             * ```
             * read() → SharedPreferences 载入整个 XML
             *        → 601 段 split
             *        → 601 次 Item 构造
             * ```
             * 用户看到的就是「每次打开都转圈」，转完才出列表。
             *
             * 现在放到 viewModelScope + Dispatchers.IO，读完再回主线程更新 state，
             * UI 立刻能画出骨架，列表在几十毫秒内填上。
             */
            viewModelScope.launch {
                val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    xyz.etkn.mobile.music.MusicListCache.read(graph.app, parentId, tab)
                }
                if (cached.isNotEmpty()) {
                    _sortedTracks.value = applySort(cached, _sort.value, shuffleSeed)
                    _allLoaded.value = true
                }
            }
            /** 后台刷新（不管有没有缓存都拉一次，保证数据是最新的）。 */
            viewModelScope.launch {
                runCatching {
                    val all = loadEverything()
                    if (all.isNotEmpty()) {
                        _sortedTracks.value = applySort(all, _sort.value, shuffleSeed)
                        _allLoaded.value = true
                        /** 写回缓存（下次进页面秒开）。 */
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            xyz.etkn.mobile.music.MusicListCache.write(
                                graph.app, parentId, tab, all,
                            )
                        }
                        AppLog.i("ETKN-Music", "列表已刷新并落盘 ${all.size} 首")
                    }
                }
            }
        } else {
            /** 其他 tab（专辑/歌手/歌单）：保持分页（本身就是分组卡片，不需要全量）。 */
            viewModelScope.launch {
                combine(_sort, _paged) { sort, page ->
                    applySort(page.items.filter { it.isAudio && !it.isMusicGroup }, sort, shuffleSeed)
                }.collect { _sortedTracks.value = it }
            }
        }
    }

    /**
     * 用户口径（2026-11-27，#9）**切排序必须先把整库拉完再排**。
     *
     * 用户原话：
     *  「排序固定不住…而且排序有问题，选中之后需要往下滑动一会，
     *    然后才会刷新不会整库直接刷新，全部直接就变」
     *  「它不是一次性请求所有的歌曲数据，好像一次请求60个，
     *    我往下翻到60之后他才刷新全部」
     *  「所以就导致排序出问题，因为不是全部的」
     *
     * 根因：列表是分页的（一次 60 条），排序只作用于「已加载的那部分」，
     * 所以看上去只有翻页后才"慢慢刷新"，而且排出来的顺序是错的
     * （比如「以沫」y 开头却排在最前面 —— 因为它只在第一页里出现过）。
     *
     * 现在：切换排序时先 `loadEverything()` 把全库拉完，再整体重排。
     * 中途给 UI 一个 loading 标记，避免用户以为没反应。
     */
    fun setSort(value: MusicSort) {
        /**
         * 2026-12-02（#345）**重复点「随机排序」要重新洗一批**。
         *
         * 原来 `if (_sort.value == value) return` 会在重复点击时直接返回，
         * 用户点十次「随机排序」看到的还是同一套顺序，会以为按钮坏了。
         * 现在：同一个 Random 再点一次 = 换种子 + 重排；其它排序保持原逻辑。
         */
        if (_sort.value == value) {
            if (value != MusicSort.Random) return
            shuffleSeed = (shuffleSeed + 1) or (System.nanoTime().toInt() shl 1)
        } else {
            _sort.value = value
            // 2026-12-06：手动再点一次「随机排序」→ 当天也换一批
            if (value == MusicSort.Random) {
                shuffleSeed = bumpDailyMusicSeed(graph.app, "sort_${parentId}_$tab")
            }
        }
        saveSortPref(value)
        /** 全量拉取后重排（歌曲 tab / 歌单 / 歌手全部歌曲；其他 tab 本身就是分组卡片）。 */
        if (tab == "songs" || tab == "playlists" || tracksOnly) {
            viewModelScope.launch {
                _sortLoading.value = true
                runCatching {
                    /** 全量数据已缓存就直接排；没有就拉一次。 */
                    val all = if (_allLoaded.value) {
                        _sortedTracks.value
                    } else {
                        loadEverything()
                    }
                    _sortedTracks.value = applySort(all, value, shuffleSeed)
                    _allLoaded.value = true
                }
                _sortLoading.value = false
            }
        }
    }

    /** 切换排序时全量重排的加载态。 */
    private val _sortLoading = MutableStateFlow(false)
    val sortLoading: StateFlow<Boolean> = _sortLoading.asStateFlow()

    /**
     * 用户口径（2026-11-27，#34）**「播放全部」要把整张列表都加进队列，按当前排序**。
     *
     * 难点：列表是分页的（每页 60，601 首要 11 页），
     * 直接拿已加载的 60 条去播，用户点「播放全部 601 首」实际只有 60 首。
     *
     * 所以这里先把剩余页全部拉完（并发 4 路），再按当前排序整批加入队列。
     */
    fun playAll(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val all = loadEverything()
            /** 用户口径（#47）「播放全部」按当前排序整体进队列。 */
            val ordered = applySort(all, _sort.value, shuffleSeed)
            if (ordered.isNotEmpty()) {
                graph.music.play(ordered, 0, "$tab:$key")
                onDone(ordered.size)
            }
        }
    }

    fun shuffle() {
        val list = tracks.shuffled()
        if (list.isNotEmpty()) graph.music.play(list, 0, "$tab:$key")
    }

    /**
     * 用户口径（2026-11-27，#20）**从缓存列表点歌也能播**。
     *
     * 缓存里的 Item 只有展示字段（没有 MediaSources / 直链），
     * 直接拿去播放会解析失败。这里交给 `MusicConnection.playFromCache()`：
     * 它会把列表里的每首歌按 id 去补详情（有并发限制），再真正起播。
     */
    fun play(track: Item?) {
        /**
         * 2026-12-14 **点具体某一首 → 插队**，不清空当前队列；
         * 只有 `track == null`（列表头部的「播放全部」）才整表起播。
         */
        if (track != null) {
            graph.music.playInsertNext(track)
            return
        }
        val list = _sortedTracks.value.ifEmpty { tracks }
        if (list.isEmpty()) return
        graph.music.play(list, 0, "$tab:$key")
    }

    /** 把整张列表（所有分页）拉完；已加载的部分直接复用，只补后面的页。 */
    private suspend fun loadEverything(): List<Item> {
        /**
         * 用户口径（#17）**先把 total 探出来，再决定要不要补页**。
         *
         * 注意 `paged.value.total` 在首页还没返回时是 0，
         * 之前直接 `if (total <= start) return` 会误以为"已经全了"，
         * 只返回 60 条 —— 这就是"清单不全"的另一半原因。
         */
        var total = paged.value.total
        if (total <= 0) {
            /** 首页还没到：先拉一次首页拿 total。 */
            runCatching { fetch(0, pageSize) }.onSuccess { total = it.total }
        }
        val loaded = paged.value.items.toMutableList()
        var start = loaded.size
        if (total > 0 && total <= start) return loaded.filter { it.isAudio && !it.isMusicGroup }
        // 剩余页分批并发，每批 4 个请求
        val starts = (start until total step pageSize).toList()
        for (batch in starts.chunked(4)) {
            val parts: List<List<Item>> = coroutineScope {
                val deferreds = batch.map { pageStart ->
                    async<List<Item>> {
                        runCatching { fetch(pageStart, pageSize).items }.getOrDefault(emptyList())
                    }
                }
                deferreds.awaitAll()
            }
            parts.forEach { page -> loaded += page }
            start += batch.size * pageSize
        }
        return loaded.filter { it.isAudio && !it.isMusicGroup }.distinctBy { it.id }
    }
}

/**
 * 用户口径（2026-11-27，#34）**歌曲排序方式**（和参考图的四项一致）。
 */
enum class MusicSort(val label: String) {
    /**
     * 2026-12-02（#345）**「随机排序」放第一位，且是默认排序**。
     *
     * 用户原话：
     * ``` 「这个歌曲列表加个随机排序列表，还有那个歌单那快也加，
     *      放在这几个排序的上方，第一个就是随机排序，
     *      然后这个app打开默认就设置第一个味随机排序」
     * ```
     *
     * 枚举顺序 = 菜单显示顺序（UI 用 `MusicSort.entries.forEach`），
     * 所以 Random 声明在第一个，菜单里就排第一。
     */
    Random("随机排序"),
    AddedTime("按添加时间排序"),
    FirstLetter("按首字母排序"),
    ArtistLetter("按歌手首字母"),
    PlayCount("按播放次数排序"),
}

/**
 * 按 [sort] 排序。中文用拼音首字母（`pinyinInitial`），
 * 缺数据时退回原顺序，不会因为字段为空而乱序。
 */
/**
 * 用户口径（2026-11-27，#34）**中文按拼音首字母排序**。
 *
 * 不引第三方拼音库（AGENTS.md 里明确禁止为了小功能加依赖）。
 * 实现方式：GBK 编码区间映射 —— 汉字按拼音在 GBK 里是连续区段，
 * 拿每个区段的首字定边界即可。
 *
 * 非中文直接取首字符（英文歌按字母排），数字/符号统一排到 `#`。
 */
private val PINYIN_BOUNDS: List<Pair<Char, Char>> = listOf(
    // 每个区间的首字 → 首字母
    'A' to '阿', 'B' to '八', 'C' to '擦', 'D' to '搭', 'E' to '蛾',
    'F' to '发', 'G' to '噶', 'H' to '哈', 'J' to '击', 'K' to '喀',
    'L' to '垃', 'M' to '妈', 'N' to '拿', 'O' to '哦', 'P' to '啪',
    'Q' to '期', 'R' to '然', 'S' to '撒', 'T' to '塌', 'W' to '挖',
    'X' to '昔', 'Y' to '压', 'Z' to '匝',
)

private fun pinyinInitial(text: String): String {
    val c = text.trim().firstOrNull() ?: return "#"
    if (c.code < 0x4E00 || c.code > 0x9FA5) {
        // 非汉字：英文按大写字母，其余归到 #
        return if (c.isLetter()) c.uppercaseChar().toString() else "#"
    }
    // 找到最后一个 <= c 的边界（区段是单调递增的）
    var result = "#"
    for ((letter, bound) in PINYIN_BOUNDS) {
        if (c >= bound) result = letter.toString() else break
    }
    return result
}

/**
 * 2026-12-02（#345）**随机排序必须「稳定」**。
 *
 * ## 为什么不能直接 `shuffled()`
 * `applySort()` 每次排序被调用都会执行 —— 切 tab、刷新、翻页后重排都会调。
 * 如果里面直接 `shuffled()`，同一批歌每调一次顺序就变一次：
 * ```
 * 用户看到的列表    A B C
 * 后台重排一次      C A B   ← 列表自己跳动
 * 点第 3 首         播的是别的歌
 * ```
 *
 * ## 做法
 * ``` 用 (歌曲 id + 种子) 的 hashCode 当排序键 ```
 * · 同一个种子、同一批歌 → 每次都算出同一个顺序（稳定）
 * · 用户重新点一次「随机排序」→ 换种子 → 整体打乱一次（可预期）
 */
private fun shuffleKeyOf(id: String, seed: Int): Int = (id + ":" + seed).hashCode()

private fun applySort(list: List<Item>, sort: MusicSort, shuffleSeed: Int = 0): List<Item> = when (sort) {
    MusicSort.AddedTime -> list.sortedByDescending { it.dateCreated ?: "" }
    /**
     * 用户口径（#11/#13）**按首字母：纯字符串比较，从 A 开始**。
     *
     * 用 `sortKeyOf()` 生成 "首字母\0原串" 的 key —— 纯 String.compareTo，
     * 满足传递性，不会触发 TimSort 的 "Comparison method violates its general contract"。
     */
    MusicSort.FirstLetter -> list.sortedBy { sortKeyOf(it.name) }
    MusicSort.ArtistLetter -> list.sortedBy { sortKeyOf(it.artistLine) + "\u0000" + it.name.lowercase() }
    MusicSort.PlayCount -> list.sortedByDescending { it.userData.playCount }
    MusicSort.Random -> list.sortedBy { shuffleKeyOf(it.id, shuffleSeed) }
}
