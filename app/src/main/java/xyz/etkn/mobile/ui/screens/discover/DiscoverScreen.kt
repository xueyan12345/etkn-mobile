package xyz.etkn.mobile.ui.screens.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.rememberHazeState
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.data.discover.DoubanChart
import xyz.etkn.mobile.data.discover.DiscoverSource
import xyz.etkn.mobile.data.discover.DiscoverStatus
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.Paged
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.CardShape
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.components.GlassPiece
import xyz.etkn.mobile.ui.components.InlineLoading
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.formatRating
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.nav.DiscoverDetailRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import xyz.etkn.mobile.ui.screens.me.IosSettingsBackground
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

@Composable
fun DiscoverScreen() {
    val vm = graphViewModel { DiscoverViewModel(it) }
    val kind by vm.kind.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val paged by vm.paged.collectAsStateWithLifecycle()
    val options by vm.options.collectAsStateWithLifecycle()
    /**
     * 2026-12-05（豆瓣数据源接入）**数据源与豆瓣筛选状态**。
     *
     * `mpConfig.enabled == false` 时整个「TMDb | 豆瓣」切换条不存在，
     * 顶栏/筛选/列表/点击行为与接入前完全一致（txt 的硬要求）。
     */
    val source by vm.source.collectAsStateWithLifecycle()
    val chart by vm.chart.collectAsStateWithLifecycle()
    val doubanSort by vm.doubanSort.collectAsStateWithLifecycle()
    val doubanTags by vm.doubanTags.collectAsStateWithLifecycle()
    val mpConfig by LocalContext.current.graph.moviePilot.config.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val haze = rememberHazeState()
    /**
     * 用户口径（2026-11-24）**修「探索页点进详情再返回，滚动位置回到顶部」**。
     *
     * 原来用 rememberLazyGridState()：状态只活在当前组合里，
     * 导航去详情页再返回时页面被重新组合 → 状态重建 → 位置归零。
     *
     * 改成 rememberSaveable + LazyGridState.Saver：
     * 首项 index 和偏移量会被存进 SavedStateRegistry，
     * 返回时原样恢复，停在你刚才翻到的位置。
     */
    /**
     * 用户口径（2026-11-24）**探索页返回必须停在原位置**（第二次修）。
     *
     * 上一次用 rememberSaveable(Saver) 没生效 —— 实测返回还是回顶。
     * 原因是这个页面在导航返回时是「重新进入」而不是「配置变更」，
     * rememberSaveable 依赖的 SavedStateRegistry 在这条路径上不保证恢复。
     *
     * 现在改成把位置存进 ViewModel（导航期间保活，不随组合销毁）：
     *  · 离开页面时把 index/offset 写进 vm
     *  · 重新进入时用 vm 里存的值初始化 LazyGridState
     */
    val grid = remember {
        androidx.compose.foundation.lazy.grid.LazyGridState(
            firstVisibleItemIndex = vm.gridIndex,
            firstVisibleItemScrollOffset = vm.gridOffset,
        )
    }
    // 位置变化时同步回 ViewModel（DisposableEffect 保证离开时也写一次）
    DisposableEffect(grid) {
        onDispose {
            vm.gridIndex = grid.firstVisibleItemIndex
            vm.gridOffset = grid.firstVisibleItemScrollOffset
        }
    }
    LaunchedEffect(grid) {
        snapshotFlow { grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }
            .collect { (i, o) ->
                vm.gridIndex = i
                vm.gridOffset = o
            }
    }
    val density = LocalDensity.current
    // Measured with the status bar and its padding: the grid starts right below the bar.
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var headerHeight by remember { mutableStateOf(status + 60.dp) }
    var searching by remember { mutableStateOf(filter.query.isNotEmpty()) }
    var filtering by remember { mutableStateOf(false) }
    /** 豆瓣筛选面板是否打开（与 TMDb 的 [filtering] 分开，两套筛选项不同）。 */
    var doubanFiltering by remember { mutableStateOf(false) }
    /** 豆瓣卡片点进详情时的转换中状态：防重复点击 + 轻量提示。 */
    var resolving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val text = rememberTextFieldState(filter.query)

    /**
     * 用户口径（2026-11-26）**探索页返回必回顶部的真正根因（第三次修）**。
     *
     * 前两次都在「怎么存位置 / 怎么恢复位置」上打补丁，都没用 ——
     * 真正的原因是这一行：
     *     LaunchedEffect(kind) { grid.scrollToItem(0) }
     *
     * 它本意是「切换分类（电影/剧集）时回到顶部」，
     * 但 `LaunchedEffect` 在每次**组合进入**时都会跑一次，
     * 从详情页返回 → 页面重新组合 → 这个 effect 重新执行 → 强制滚回 0。
     * 所以无论前面存位置做得多么正确，最后都被这一行覆盖掉。
     *
     * 现在改成「只在分类真的发生变化时」才回顶：
     * 用 remember 记住上一次的分类，相同就不动。
     */
    var lastKind by remember { mutableStateOf(kind) }
    LaunchedEffect(kind) {
        if (kind != lastKind) {
            lastKind = kind
            // 换分类：数据会重新拉，位置回到顶部是对的
            grid.scrollToItem(0)
            vm.gridIndex = 0
            vm.gridOffset = 0
        } else {
            /**
             * 同一个分类重新进入（从详情页返回）：
             * 保持在 ViewModel 里记着的位置，不做任何滚动。
             */
            val i = vm.gridIndex
            val o = vm.gridOffset
            if (i > 0 || o > 0) grid.scrollToItem(i, o)
        }
    }

    /**
     * 2026-11-29（#252）**补实色背景**。
     *
     * 原来最外层只有 `glassSource(haze)`（模糊源声明），没有画自己的底 →
     * 整页透明，透出来的是下层页签的玻璃灰，看着"底色不纯"。
     * 用户对搜索页提过这个问题，这里是同一个根因。
     */
    Box(Modifier.fillMaxSize().background(IosSettingsBackground)) {
        Box(Modifier.fillMaxSize().glassSource(haze)) {
            when {
                paged.items.isEmpty() && paged.loading -> LoadingState()
                paged.items.isEmpty() && paged.error != null -> ErrorState(paged.error!!, vm::retry)
                paged.items.isEmpty() && paged.endReached -> MessageState("暂无匹配结果，可调整筛选或搜索词", icon = Icons.Rounded.Search)
                else -> DiscoverGrid(paged, grid, top = headerHeight, onLoadMore = vm::loadMore, onRetry = vm::retry) { item ->
                    /**
                     * 2026-12-05（豆瓣数据源接入）**豆瓣卡片先换 TMDb id 再进详情**。
                     *
                     * 原有详情页/订阅/115 搜索全走 TMDb id，豆瓣 id 直接传进去
                     * 会查到错片。这里在协程里换，期间置 `resolving` 防连点；
                     * 换不到就 Toast 提示，不跳转。
                     */
                    if (source == DiscoverSource.DoubanCharts || source == DiscoverSource.Douban) {
                        if (!resolving) {
                            resolving = true
                            scope.launch {
                                val tmdbId = vm.resolveDoubanTmdbId(item)
                                resolving = false
                                if (tmdbId != null) {
                                    nav.to(DiscoverDetailRoute(tmdbId, item.kind.wire, item.title))
                                } else {
                                    android.widget.Toast
                                        .makeText(context, "未匹配到 TMDb 条目", android.widget.Toast.LENGTH_SHORT)
                                        .show()
                                }
                            }
                        }
                    } else {
                        nav.to(DiscoverDetailRoute(item.id, item.kind.wire, item.title))
                    }
                }
            }
        }
        DiscoverTopBar(
            kind = kind,
            onKind = vm::setKind,
            /**
             * MoviePilot 未配置时传 null：顶栏内部据此完全不画数据源切换条，
             * 这就是"未配置时 UI 100% 保持原样"的落点。
             */
            source = if (mpConfig.enabled) source else null,
            onSource = vm::setSource,
            /**
             * 2026-12-05（豆瓣榜单）榜单模式下服务端只支持 page/count，没有排序与标签，
             * 所以筛选按钮整个隐藏（传 -1 给顶栏表示「不画这个按钮」）。
             */
            filters = when (source) {
                DiscoverSource.DoubanCharts -> -1
                DiscoverSource.Douban -> doubanTags.size + if (doubanSort != "U") 1 else 0
                DiscoverSource.Tmdb -> filter.active
            },
            onFilter = {
                if (source == DiscoverSource.Douban) doubanFiltering = true else filtering = true
            },
            /** 榜单栏：仅榜单模式下渲染，横向可滑动。 */
            chart = if (source == DiscoverSource.DoubanCharts) chart else null,
            onChart = vm::setChart,
            searching = searching,
            onToggleSearch = {
                searching = !searching
                if (!searching && filter.query.isNotEmpty()) {
                    text.setTextAndPlaceCursorAtEnd("")
                    vm.setFilter(filter.copy(query = ""))
                }
            },
            text = text,
            /**
             * 2026-12-05（豆瓣数据源接入）**搜索与数据源的关系**。
             *
             * 豆瓣两种模式都没有关键词查询能力，所以回车 → 自动切回 TMDb 搜索
             * （[DiscoverViewModel.searchInTmdb]）；TMDb 模式下行为与接入前完全一致。
             */
            onSearch = { query ->
                if (source == DiscoverSource.Tmdb) vm.setFilter(filter.copy(query = query.trim()))
                else vm.searchInTmdb(query.trim())
            },
            haze = haze,
            modifier = Modifier.onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
        )
    }

    if (filtering) {
        FilterSheet(filter, options, vm::findPeople, onDismiss = { filtering = false }) { next ->
            filtering = false
            vm.setFilter(next.copy(query = filter.query))
        }
    }
    /** 2026-12-05（豆瓣数据源接入）豆瓣筛选面板。 */
    if (doubanFiltering) {
        DoubanFilterSheet(doubanSort, doubanTags, onDismiss = { doubanFiltering = false }) { sort, tags ->
            doubanFiltering = false
            vm.setDoubanSort(sort)
            vm.setDoubanTags(tags)
        }
    }
}

/** Split glass bar like 首页: 电影 / 剧集 on the left, search and filters on the right, the search field below. */
@Composable
private fun DiscoverTopBar(
    kind: DiscoverKind,
    onKind: (DiscoverKind) -> Unit,
    /** null = MoviePilot 未配置 → 不画数据源切换条（UI 与接入前一致）。 */
    source: DiscoverSource?,
    onSource: (DiscoverSource) -> Unit,
    /** 负数 = 不画筛选按钮（豆瓣榜单模式，服务端没有排序/标签）。 */
    filters: Int,
    onFilter: () -> Unit,
    /** null = 当前不是榜单模式 → 不画榜单栏。 */
    chart: DoubanChart?,
    onChart: (DoubanChart) -> Unit,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    text: TextFieldState,
    onSearch: (String) -> Unit,
    haze: HazeState,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    /**
     * 2026-11-29（#258）**探索页顶栏去安卓味**。
     *
     * 用户原话：「还有探索的页面最上方那几个，改一下」
     *
     * ## 原来
     *
     * ```
     * 左：玻璃胶囊里塞三个 PillToggle 药丸（影视/剧集/人物）
     * 右：两个圆形玻璃按钮（搜索、筛选）悬浮着
     * 搜索时：再叠一个 GlassPiece + SearchBarDefaults.InputField 大药丸
     * ```
     * 三个不同形状的玻璃块拼在一起，是典型的"Material + 自定义玻璃"混搭。
     *
     * ## 现在（和搜索页同一套语言）
     *
     * ```
     * 第一行：iOS 分段控件（浅灰底槽 + 白色选中块，通栏）
     * 第二行（仅搜索时）：10dp 圆角浅灰搜索框，右侧一个蓝色"取消"
     * 右上角两个动作 → 合并成行尾的一个「筛选」图标按钮（无玻璃底）
     * ```
     * 不再有胶囊、不再有圆形玻璃、不再有第三个形状。
     */
    /**
     * 2026-11-29（#265）**顶栏加实色背景，内容不再透到状态栏**。
     *
     * 用户原话：「这个顶部莫不如就直接不让它这种透过来，像是音乐那个界面……
     *            音乐的顶上是全白的，就不会出现这种透过去的情况」
     *
     * 原来这一栏只有 `windowInsetsPadding(statusBars)`（把内容往下推），
     * 自身是透明的，列表滚上来就从它后面透过去。
     *
     * 现在给整栏铺 #F2F2F7（和页面同色），滚动内容被挡在下面。
     */
    Column(
        modifier.fillMaxWidth()
            .background(IosSettingsBackground)
            .windowInsetsPadding(WindowInsets.statusBars)
            // #298：与音乐页顶栏统一（原来这里是 6dp，音乐页是 8dp，高度差 4dp）
            .padding(horizontal = Etkn.space.screen, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        /**
         * 2026-12-05（顶栏瘦身）**数据源分段条改成一个紧凑下拉胶囊**。
         *
         * 原来是整行通栏的三段条，和下面「电影 | 剧集」、再下面的榜单栏叠成三层，
         * 手机竖屏时海报区被压得很矮。现在只在左上角放一个小胶囊（当前源名 + ▾），
         * 点了才出菜单 —— 视觉上从「三层」降到「一层 + 一个角标」。
         * `source == null`（未配置 MoviePilot）时整块不渲染，行为与接入前一致。
         */
        if (source != null) {
            var sourceMenu by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFFE8F0FE))
                            .clickable { sourceMenu = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            source.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF007AFF),
                            maxLines = 1,
                        )
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换数据源",
                            tint = Color(0xFF007AFF),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(expanded = sourceMenu, onDismissRequest = { sourceMenu = false }) {
                        DiscoverSource.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        option.label,
                                        fontSize = 14.sp,
                                        color = if (option == source) Color(0xFF007AFF) else Color(0xFF000000),
                                    )
                                },
                                onClick = {
                                    sourceMenu = false
                                    if (option != source) onSource(option)
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                // 右上角：搜索（+ 筛选，若当前模式有）
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
                        .background(Color(0x12000000))
                        .clickable(onClick = onToggleSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                        if (searching) "关闭搜索" else "搜索",
                        tint = Color(0xFF007AFF),
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (filters >= 0) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
                            .background(Color(0x12000000))
                            .clickable(onClick = onFilter),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = "筛选",
                            tint = Color(0xFF007AFF),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
        /**
         * 2026-12-05（豆瓣榜单）**第二行**。
         *
         * 榜单模式下：左边是 6 个榜单胶囊（横向可滑），右边只有搜索图标；
         * 「电影 | 剧集」分段控件在这一行不出现 —— 榜单自己已经固定了电影/剧集
         * （`DoubanChart.kind`），再给一个开关只会让人以为能切。
         * 其它模式（豆瓣 / TMDb / 未配置）保持原来的「电影 | 剧集」一行不动。
         */
        if (chart != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // 用 LazyListScope 的成员函数 item（不用扩展 items），
                    // 避免它与网格的 grid.items 同名 import 冲突；6 个固定项没有性能差异。
                    DoubanChart.entries.forEach { option ->
                        item(key = option.name) {
                            val sel = option == chart
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (sel) Color.White else Color(0xFFE3E3E8))
                                    .clickable { onChart(option) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    option.label,
                                    fontSize = 14.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (sel) Color(0xFF000000) else Color(0xFF3C3C43),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                // 2026-12-05：搜索按钮已经统一放在第一行右侧，这里不再重复出现
            }
        } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFFE3E3E8))
                    .padding(2.dp),
            ) {
                DiscoverKind.entries.forEach { option ->
                    val sel = option == kind
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .then(if (sel) Modifier.background(Color.White, RoundedCornerShape(7.dp)) else Modifier)
                            // #353：垂直 8→6dp，控件实际高度 32dp（iOS UISegmentedControl 规格）
                            .clickable { onKind(option) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            option.label,
                            fontSize = 14.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (sel) Color(0xFF000000) else Color(0xFF3C3C43),
                        )
                    }
                }
            }
            // 2026-12-05：搜索 / 筛选都已统一到第一行右侧，这里删掉避免一排出现两遍
        }
        }
        if (searching) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFE3E3E8))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, "搜索", tint = Color(0xFF8A8A8E), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Box(Modifier.weight(1f)) {
                    if (text.text.isEmpty()) {
                        Text("搜索 TMDb 片名", fontSize = 17.sp, color = Color(0xFF8A8A8E))
                    }
                    BasicTextField(
                        state = text,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, color = Color(0xFF000000)),
                        cursorBrush = SolidColor(Color(0xFF007AFF)),
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        onKeyboardAction = {
                            keyboard?.hide()
                            onSearch(text.text.toString())
                        },
                    )
                }
                Text(
                    "取消",
                    fontSize = 15.sp,
                    color = Color(0xFF007AFF),
                    modifier = Modifier.clickable { keyboard?.hide(); onToggleSearch() },
                )
            }
        }
    }
}

@Composable
private fun DiscoverGrid(
    paged: Paged<DiscoverItem>,
    grid: LazyGridState,
    top: Dp,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (DiscoverItem) -> Unit,
) {
    val shouldLoad by remember(paged) {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            paged.canLoadMore && last >= paged.items.size - 18
        }
    }
    LaunchedEffect(grid, paged) { snapshotFlow { shouldLoad }.collect { if (it) onLoadMore() } }
    /**
     * **探索页封面尺寸对齐首页**（2026-11-30）。
     *
     * 用户原话：
     * ```
     * 「探索界面的封面大小好像跟主页的不是一套？」
     * 「能统一成跟桌面的大小一样吗」
     * ```
     *
     * ## 原来为什么不一致
     * ```
     * 首页   PosterCard，宽度固定 112dp（Etkn.space.posterWidth）
     * 探索页 GridCells.Adaptive(108.dp) —— 每列「至少」108dp，再按屏宽撑满
     *        360dp 屏 → 2 列 → 每张 ~170dp，明显比首页大一圈
     * ```
     *
     * ## 现在
     * 用 `Fixed` 算列数，让每张的实际宽度落在首页那个 112dp 附近：
     * ```
     * 可用宽度 = 屏宽 - 左右边距
     * 列数 = 可用宽度 / (112 + 12间距) 向下取整，至少 3 列
     * ```
     * 小屏会得到 2~3 列、大屏/平板更多列，单张宽度与首页一致。
     */
    /**
     * **手机一行 3 张，卡片大小对齐主页**（2026-11-30）。
     *
     * 用户原话：
     * ```
     * 「探索的界面要跟主页长得一样」
     * 「主页的大小的话，它是左右可以滑动的，探索界面不行，
     *   现在我的探索界面一行只显示两个，手机版，你让它一行显示3个」
     * ```
     *
     * ## 为什么是 3 列
     * 主页卡片固定 **112dp**、间距 **12dp**、左右边距各 **20dp**（横向可滑）。
     * 探索页是网格，只能放整数张，没法做 2.68 张：
     * ```
     * 400dp 屏（0.9 倍率）：
     *   2 列 → 每张 172dp（比主页大一圈，就是现在的问题）
     *   3 列 → 每张 112dp（和主页一模一样）✅
     * ```
     *
     * ## 倍率跟随
     * 卡片宽度由网格均分得出（dp），而「封面缩放倍率」是覆盖 densityDpi 实现的
     * （见 `UiScale`）—— 整个 App 一起缩放。
     * 所以倍率调到 0.8 或 1.2 时，3 列仍是 3 列，卡片随之等比变化，
     * 与主页表现一致，不需要额外读设置。
     *
     * ## 平板
     * 宽屏按同一套公式算，一行能放几张就放几张（140dp 一列）。
     */
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    /**
     * **手机 3 列 / 平板 5 列**（2026-11-30 用户口径）。
     *
     * 用户原话：
     * ```
     * 「现在手机是探索界面显示3个，但是平板怎么办呀，
     *   我现在OPPO的平板是宽屏版，显示4个，我想让它显示5个能做到吗，
     *   还不影响手机版」
     * ```
     *
     * ## 判定依据
     * 用 **`screenWidthDp >= 600`** 区分手机和平板 —— 这和 `WindowLayout` 的
     * 判定标准一致（手机横屏的 `smallestScreenWidthDp` 仍在 360-420，
     * 平板恒 ≥ 600），所以手机横过来也不会被误判成平板。
     *
     * ## 列数
     * ```
     * 手机   → 固定 3 列（每张约 112dp，与主页卡片同大）
     * 平板   → 固定 5 列（卡片由屏宽均分，自动适应各种平板尺寸）
     * ```
     * 平板 5 列时单张会变窄（例如 1200dp 宽：约 (1200-40-48)/5 ≈ 222dp），
     * 这是用户明确要的密度，不影响手机端。
     */
    val cols = if (screenW >= 600) 5 else 3
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Fixed(cols),
        contentPadding = PaddingValues(start = Etkn.space.screen, end = Etkn.space.screen, top = top, bottom = LocalBottomInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(paged.items, key = { it.kind.wire + it.id }, contentType = { "discover" }) { item ->
            DiscoverCard(item, onClick = { onOpen(item) })
        }
        if (paged.loading) item(span = { GridItemSpan(maxLineSpan) }) { InlineLoading() }
        if (paged.error != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
Text(
                        "加载失败，点击重试",
                        fontSize = 15.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = Color(0xFF007AFF),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFE3E3E8))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/** 2:3 TMDb poster with status ribbon and rating, title and year below (mirrors PosterCard). */
@Composable
fun DiscoverCard(item: DiscoverItem, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = null) {
    val url = images().tmdb(item.posterPath, "w342")
    /**
     * 2026-11-29（#267）**修「卡片圆角把年份切掉」**。
     *
     * 用户原话：
     *   「它的每一个影视好像都有，外边包着一个胶囊，它那个下边的倒角会盖住
     *    下边的年份……探索界面的好像都是这个问题」
     *
     * 根因：
     * ```kotlin
     * Column(... .clip(CardShape) ...) {      // ← 整个卡片（含文字）被圆角裁
     *     Box(... .clip(CardShape)) { 海报 }
     *     Text(标题)
     *     Text(年份)                            // ← 落在底部圆角里，被切掉
     * }
     * ```
     * `clip` 是"裁切"不是"圆角背景"，所以卡片底部的年份正好被圆角吃掉。
     *
     * iOS/安卓的常规做法：**只有图片裁圆角，文字区域不裁**。
     * 现在去掉外层 clip，保留海报自己那层。
     */
    /**
     * 2026-11-29（#357）**探索页卡片补上 iOS 化**（上一版漏了这个组件）。
     *
     * 上一版我只改了公共 `PosterCard`，而探索页用的是**它自己的** `DiscoverCard`，
     * 所以媒体库页变了、探索页一点没变。用户两次反馈：
     * ```
     * 「探索跟之前一样，没啥变化啊」
     * 「这个上部分，我画圈的这一整个部分不都是安卓风吗」
     * ```
     *
     * 现在与 `PosterCard` 对齐：
     * ```
     * · 评分从海报右上角半透明黑胶囊（Material badge）→ 移到片名下那行灰字
     * · 片名 15sp Medium 纯黑，元信息 13sp #8E8E93
     * · 海报保留 StatusPill（在库/已订阅）——那是真实状态，不是元数据
     * ```
     */
    Column(
        modifier.then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(CardShape)) {
            Artwork(url, Modifier.fillMaxSize(), item.title, placeholder = Icons.Rounded.Movie)
            item.status?.let { StatusPill(it, Modifier.align(Alignment.TopStart).padding(6.dp)) }
        }
        Text(
            item.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF000000),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // #360：与首页/媒体库页的 PosterCard 一致，居中显示
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 2.dp, end = 2.dp),
        )
        val rating = formatRating(item.vote)
        val year = item.year.takeIf { it.isNotEmpty() }
        if (rating != null || year != null) {
            val meta = buildAnnotatedString {
                if (rating != null) {
                    withStyle(
                        SpanStyle(
                            color = Color(0xFFFF9F0A),
                            fontWeight = FontWeight.SemiBold,
                        ),
                    ) { append("★ $rating") }
                    if (year != null) append(" · ")
                }
                if (year != null) append(year)
            }
            Text(
                meta,
                fontSize = 13.sp,
                color = Color(0xFF8E8E93),
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 6.dp),
            )
        }
    }
}

@Composable
fun StatusPill(status: DiscoverStatus, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (status) {
        DiscoverStatus.InLibrary -> scheme.primary to scheme.onPrimary
        DiscoverStatus.Subscribed, DiscoverStatus.Wanted -> scheme.tertiary to scheme.onTertiary
        else -> scheme.surfaceContainerHighest to scheme.onSurface
    }
    Surface(modifier, shape = Corner.small, color = container, contentColor = content) {
        Text(status.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}
