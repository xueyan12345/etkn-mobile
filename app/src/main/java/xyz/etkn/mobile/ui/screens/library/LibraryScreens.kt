package xyz.etkn.mobile.ui.screens.library

import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.api.LibraryQuery
import xyz.etkn.mobile.data.api.PlayedFilter
import xyz.etkn.mobile.data.api.SortKey
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.actions.LocalItemMenu
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.actions.RefreshDialog
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.Paged
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.ArtworkBackButton
import xyz.etkn.mobile.ui.components.CardShape
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.components.InlineLoading
import xyz.etkn.mobile.ui.components.LibraryTile
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.PillToggle
import xyz.etkn.mobile.ui.components.PosterCard
import xyz.etkn.mobile.ui.components.glass
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.components.px
import xyz.etkn.mobile.ui.nav.FacetRoute
import xyz.etkn.mobile.ui.nav.LibraryRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp

@Composable
fun LibrariesScreen() {
    val vm = graphViewModel { LibrariesViewModel(it) }
    val graph = LocalContext.current.graph
    val session = graph.sessions.current
    val admin = session?.isAdmin == true
    val canRefresh = admin || session?.canRefreshMetadata == true
    val scope = rememberCoroutineScope()
    val menu = LocalItemMenu.current
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    var refreshing by remember { mutableStateOf<Item?>(null) }

    /** Runs one maintenance call and reports it in the glass notice pill. */
    fun submit(done: String, block: suspend () -> Unit) {
        scope.launch { menu?.notice = runCatching { block() }.fold({ done }, { it.userMessage() }) }
    }

    /** The Web library card menu: 生成封面 / 提取缩略图 / 扫描 for administrators, 刷新 for refresh accounts too. */
    fun choices(library: Item): List<PopupChoice> = buildList {
        if (!LIBRARY_ID.matches(library.id)) return@buildList
        if (admin) {
            add(PopupChoice("生成封面", Icons.Rounded.Image) { submit("「${library.name}」封面已生成") { graph.api.generateLibraryCover(library.id); vm.load() } })
            if (library.collectionType != "music") {
                add(PopupChoice("提取缩略图", Icons.Rounded.Slideshow) { submit("缩略图任务已提交，已有缩略图自动跳过") { graph.api.extractLibraryPreviews(library.id) } })
            }
            if (library.sourceType in SCANNABLE) {
                add(PopupChoice("扫描", Icons.Rounded.Sync) { submit("已开始扫描「${library.name}」") { graph.api.scanLibrary(library.id) } })
            }
        }
        if (canRefresh && library.sourceType != "personal_recommendation") add(PopupChoice("刷新", Icons.Rounded.Refresh) { refreshing = library })
    }

    when (val s = state) {
        Load.Loading -> LoadingState()
        is Load.Failed -> ErrorState(s.message, vm::load)
        is Load.Ready -> LazyVerticalGrid(
            columns = GridCells.Adaptive(if (LocalWindowLayout.current.wide) 220.dp else 156.dp),
            contentPadding = PaddingValues(start = Etkn.space.screen, end = Etkn.space.screen, bottom = LocalBottomInset.current + 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "title", span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                LargeTitle("媒体库", horizontal = 0.dp)
            }
            items(s.value, key = { it.id }, contentType = { "library" }) { library ->
                val anchor = rememberPopupAnchor()
                val actions = choices(library)
                LibraryTile(
                    library,
                    onClick = { nav.openLibrary(library) },
                    onLongClick = if (actions.isNotEmpty()) { { anchor.open(actions) } } else null,
                    modifier = anchor.modifier,
                )
            }
        }
    }

    refreshing?.let { library ->
        RefreshDialog(onDismiss = { refreshing = null }) { action ->
            refreshing = null
            scope.launch {
                menu?.notice = runCatching { graph.api.refreshLibrary(library.id, action) }
                    .fold({ if (it) "已提交刷新「${library.name}」" else "「${library.name}」没有需要刷新的条目" }, { it.userMessage() })
            }
        }
    }
}

/** Page title under the status bar (no bottom inset: callers add their own content padding). */
@Composable
fun LargeTitle(title: String, horizontal: Dp = Etkn.space.screen) {
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Text(
        title,
        style = MaterialTheme.typography.headlineLarge,
        modifier = Modifier.padding(start = horizontal, end = horizontal, top = status + 16.dp, bottom = 4.dp),
    )
}

@Composable
fun LibraryScreen(route: LibraryRoute) {
    val vm = graphViewModel(key = route.id) { LibraryViewModel(it, route.id, route.collectionType) }
    val paged by vm.paged.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val view by vm.view.collectAsStateWithLifecycle()
    val resume by vm.resume.collectAsStateWithLifecycle()
    val genres by vm.facetGenres.collectAsStateWithLifecycle()
    val networks by vm.facetNetworks.collectAsStateWithLifecycle()
    val years by vm.facetYears.collectAsStateWithLifecycle()
    val companies by vm.facetCompanies.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val nav = LocalNav.current
    val facets = view.facet != null
    /** 2026-12-03（#369）筛选面板开关 + 按钮高亮态（顶栏 actions 里用）。 */
    var filterOpen by remember { mutableStateOf(false) }
    val filtering = vm.hasActiveFilter
    PosterGridScaffold(
        title = route.name,
        paged = paged,
        onBack = nav::back,
        onLoadMore = vm::loadMore,
        onRetry = vm::retry,
        onOpen = { item ->
            // 用户口径（2026-11-23）：列表里点剧集时——有播放记录直接进续播那一集的单集详情页，
            // 没记录进剧集详情页。续播列表已在 ViewModel 里取好，点击纯本地判断、零请求。
            if (item.isFacet) nav.to(FacetRoute(route.id, item.kind.orEmpty(), item.name))
            else nav.openSmart(item, resume)
        },
        cell = if (facets) 156.dp else null,
        card = if (facets) { item -> FacetCard(route.id, item, vm) } else null,
        /**
         * 2026-12-03（#369）**顶栏重构：排序 + 筛选 + 项数全部塞进标题栏右侧**。
         *
         * ## 用户原话
         * 「媒体库详情页顶栏重构（移除分类 Tab 行与工具行，合并到标题栏右侧，
         *   影片网格整体上移）」
         *
         * ## 删掉了什么
         * ```
         * 之前：标题栏（返回 + 库名）
         *       ↓ 分类 Tab 行（全部 / 类型 / 标签 / 合集 / 文件夹）
         *       ↓ 工具行（≡ 最新入库 ↓         ♡ 收藏   92 项）
         *       ↓ 影片网格
         *
         * 现在：标题栏（返回 + 库名 + ≡排序 + 筛选 + 92 项）
         *       ↓ 影片网格
         * ```
         * 两行整块删掉，网格直接上移两行高度。
         *
         * ## 分类 Tab 为什么也删
         * 用户说的是「移除分类 Tab 行与工具行」，两行都走。
         *
         * 2026-12-03（#370）用户进一步明确：**不要保留视图切换入口**，
         * 标题栏右侧严格只有「排序 + 筛选 + 项数」三个元素，
         * 不许再自作主张加按钮（上一个版本我加过一个「视图」下拉，被明确要求撤掉）。
         */
        actions = if (vm.isFolderView) null else {
            {
                SortMenu(query.sort, query.descending, vm::setSort, compact = true)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            filterOpen = true
                            scope.launch { vm.loadFilterOptions() }
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.Rounded.Tune,
                        null,
                        Modifier.size(14.dp),
                        tint = if (filtering) iosBlueColor() else iosSecondaryColor(),
                    )
                    Text(
                        "筛选",
                        fontSize = 13.sp,
                        fontWeight = if (filtering) FontWeight.Medium else FontWeight.Normal,
                        color = if (filtering) iosBlueColor() else iosSecondaryColor(),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (paged.total >= 0) {
                    /** 竖线分隔符：把「项数」和前面的操作按钮分开，避免看成同一个控件。 */
                    Box(
                        Modifier
                            .padding(horizontal = 3.dp)
                            .width(1.dp)
                            .height(11.dp)
                            .background(iosSeparatorColor()),
                    )
                    Text(
                        "${paged.total} 项",
                        fontSize = 12.sp,
                        color = iosSecondaryColor(),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                }
            }
        },
        header = null,
    )

    /**
     * 2026-12-03（#369）筛选面板。
     *
     * 挂在 `PosterGridScaffold` **外面**（不是 header/actions 里）——
     * 它是 `Dialog`，与 scaffold 无布局关系；放在里面会跟着重组被反复创建。
     */
    if (filterOpen) {
        FilterSheet(
            query = query,
            genres = genres,
            networks = networks,
            years = years,
            companies = companies,
            onDismiss = { filterOpen = false },
            onPlayed = vm::setPlayed,
            onFavorites = vm::setFavoritesOnly,
            onToggleGenre = vm::toggleGenre,
            onClearGenres = vm::clearGenres,
            onToggleNetwork = vm::toggleNetwork,
            onClearNetworks = vm::clearNetworks,
            onToggleYear = vm::toggleYear,
            onClearYears = vm::clearYears,
            onToggleCompany = vm::toggleCompany,
            onClearCompanies = vm::clearCompanies,
            onReset = vm::resetFilters,
        )
    }
}

/**
 * One category card (genre, tag, network, company): its cover when the server has one, else the
 * name on a tonal tile. Long press offers 生成封面 to accounts allowed to make covers.
 */
@Composable
private fun FacetCard(libraryId: String, card: Item, vm: LibraryViewModel) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val menu = LocalItemMenu.current
    val anchor = rememberPopupAnchor()
    val url = images().facet(libraryId, card, 360.dp.px())
    Column(
        Modifier.fillMaxWidth().then(anchor.modifier).clip(CardShape).combinedClickable(
            onClick = { nav.to(FacetRoute(libraryId, card.kind.orEmpty(), card.name)) },
            onLongClick = if (vm.canMakeCovers) {
                {
                    anchor.open(
                        listOf(
                            PopupChoice(if (url == null) "生成封面" else "重新生成封面", Icons.Rounded.Image) {
                                scope.launch {
                                    menu?.notice = vm.makeCover(card).fold({ "「${card.name}」封面已更新" }, { it.userMessage() })
                                }
                            },
                        ),
                    )
                }
            } else null,
        ),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(CardShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            if (url != null) {
                Artwork(url, Modifier.fillMaxSize(), card.name, contentScale = if (card.kind == "Networks" || card.kind == "Companies") ContentScale.Fit else ContentScale.Crop, background = Color.Transparent)
            } else {
                Text(card.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
            }
        }
        if (url != null) {
            Text(card.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
        }
    }
}

/** Titles of one category card. */
@Composable
fun FacetScreen(route: FacetRoute) {
    val vm = graphViewModel(key = route.libraryId + route.kind + route.value) { FacetViewModel(it, route.libraryId, route.kind, route.value) }
    val paged by vm.paged.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    PosterGridScaffold(
        title = route.value,
        paged = paged,
        onBack = nav::back,
        onLoadMore = vm::loadMore,
        onRetry = vm::retry,
        onOpen = nav::open,
        header = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SortMenu(sort.first, sort.second, vm::setSort)
                if (paged.total >= 0) {
                    Text("${paged.total} 项", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    )
}

/**
 * 2026-12-03（#367）**媒体库筛选面板 —— 同一窗口内分页切换**。
 *
 * ## 这一版修的是什么
 * 上一版（#365）把「主列表 ↔ 二级选项」做成了：
 * ```
 * FilterSheet (独立 Dialog 窗口)
 *   └─ anchor.open(...)  →  GlassPopup 画在底层主窗口的 ItemMenuHost 上
 * ```
 * 两个窗口层级不同 —— 弹出来的选项浮层**被 Dialog 的遮罩和白底整块盖住**，
 * 用户点「年份/类型/电视网」看着有反应（值没变），实际选项根本点不到。
 *
 * 同时只有「播放状态」那一行传了 `anchor.modifier`，其余四行没有锚点，
 * 就算不被遮住，浮层坐标也是错的。
 *
 * ## 现在
 * 全部在**同一个 Dialog 内部**用 [AnimatedContent] 切换页面：
 * - 主页面：六行筛选项
 * - 二级页：当前项的选项列表（`LazyColumn` + 选中打勾）
 * - 选完自动回主页面，可以连续组合多个条件
 * - 底部加 `navigationBars` 安全区，不被系统导航条压住
 *
 * 不再依赖 `ItemMenuHost`，因此不受跨窗口层级影响。
 */
private enum class FilterPage(val title: String) {
    Main("筛选"),
    Played("播放状态"),
    Year("年份"),
    Genre("类型"),
    Network("电视网"),
    Company("出品公司"),
}

@Composable
private fun FilterSheet(
    query: LibraryQuery,
    genres: List<String>,
    networks: List<String>,
    years: List<String>,
    companies: List<String>,
    onDismiss: () -> Unit,
    onPlayed: (PlayedFilter) -> Unit,
    onFavorites: (Boolean) -> Unit,
    onToggleGenre: (String) -> Unit,
    onClearGenres: () -> Unit,
    onToggleNetwork: (String) -> Unit,
    onClearNetworks: () -> Unit,
    onToggleYear: (String) -> Unit,
    onClearYears: () -> Unit,
    onToggleCompany: (String) -> Unit,
    onClearCompanies: () -> Unit,
    onReset: () -> Unit,
) {
    var page by remember { mutableStateOf(FilterPage.Main) }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            /** 遮罩：点空白关闭。 */
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { onDismiss() },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(if (iosDark()) Color(0xFF1C1C1E) else Color.White)
                    /** 底部避让系统导航条（手势条/三键导航都会挡住最后一行）。 */
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (page != FilterPage.Main) {
                        Text(
                            "‹ 返回",
                            fontSize = 16.sp,
                            color = iosBlueColor(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { page = FilterPage.Main }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        page.title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = iosTextColor(),
                        modifier = Modifier.weight(1f),
                    )
                    if (page == FilterPage.Main) {
                        Text(
                            "重置",
                            fontSize = 15.sp,
                            color = if (hasAny(query)) iosBlueColor() else iosSecondaryColor(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = hasAny(query)) { onReset() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "完成",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = iosBlueColor(),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))

                androidx.compose.animation.AnimatedContent(
                    targetState = page,
                    label = "filter-page",
                ) { current ->
                    when (current) {
                        FilterPage.Main -> Column {
                            FilterRow(
                                label = "播放状态",
                                value = query.played?.label ?: "任何",
                                active = query.played != null,
                                onClick = { page = FilterPage.Played },
                            )
                            FilterCheckRow(
                                label = "收藏",
                                checked = query.favoritesOnly,
                                onToggle = { onFavorites(it) },
                            )
                            FilterRow(
                                label = "年份",
                                value = multiSummary(query.years),
                                active = query.years.isNotEmpty(),
                                onClick = { page = FilterPage.Year },
                            )
                            FilterRow(
                                label = "类型",
                                value = multiSummary(query.genres),
                                active = query.genres.isNotEmpty(),
                                onClick = { page = FilterPage.Genre },
                            )
                            FilterRow(
                                label = "电视网",
                                value = multiSummary(query.studios),
                                active = query.studios.isNotEmpty(),
                                onClick = { page = FilterPage.Network },
                            )
                            FilterRow(
                                label = "出品公司",
                                value = multiSummary(query.companies),
                                active = query.companies.isNotEmpty(),
                                showDivider = false,
                                onClick = { page = FilterPage.Company },
                            )
                        }

                        FilterPage.Played -> FilterOptionList(
                            options = PlayedFilter.entries.map { it.label },
                            selected = query.played?.label ?: PlayedFilter.ANY.label,
                            onPick = { label ->
                                val chosen = PlayedFilter.entries.firstOrNull { it.label == label }
                                if (chosen != null) onPlayed(chosen)
                                page = FilterPage.Main
                            },
                        )

                        /**
                         * 2026-12-03（#368）四个多选项都用 `FilterMultiOptionList`：
                         * 点一项只切换勾选、不跳回主页，可以连着勾 2026 和 2025。
                         * 点「任何」= 清空该项并回主页。
                         */
                        FilterPage.Year -> FilterMultiOptionList(
                            options = years,
                            selected = query.years,
                            onToggle = onToggleYear,
                            onClear = { onClearYears(); page = FilterPage.Main },
                        )

                        FilterPage.Genre -> FilterMultiOptionList(
                            options = genres,
                            selected = query.genres,
                            onToggle = onToggleGenre,
                            onClear = { onClearGenres(); page = FilterPage.Main },
                        )

                        FilterPage.Network -> FilterMultiOptionList(
                            options = networks,
                            selected = query.studios,
                            onToggle = onToggleNetwork,
                            onClear = { onClearNetworks(); page = FilterPage.Main },
                        )

                        FilterPage.Company -> FilterMultiOptionList(
                            options = companies,
                            selected = query.companies,
                            onToggle = onToggleCompany,
                            onClear = { onClearCompanies(); page = FilterPage.Main },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

/**
 * 二级选项列表 —— **单选版**（播放状态用）。
 *
 * 点一项就生效并回主页面。
 */
@Composable
private fun FilterOptionList(
    options: List<String>,
    selected: String,
    onPick: (String) -> Unit,
) {
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp),
    ) {
        items(options.size) { index ->
            val opt = options[index]
            val isSelected = opt == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onPick(opt) }
                    .padding(vertical = 13.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    opt,
                    fontSize = 16.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) iosBlueColor() else iosTextColor(),
                    modifier = Modifier.weight(1f),
                )
                if (isSelected) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = Color(0xFF007AFF))
                }
            }
            if (index < options.lastIndex) HorizontalDividerLine()
        }
    }
}

/**
 * 2026-12-03（#368）**二级选项列表 —— 多选版**（年份 / 类型 / 电视网 / 出品公司用）。
 *
 * ## 交互（用户明确要求）
 * - 第一行「任何」：`selected` 为空时打勾；点它 = 清空该项已选，然后回主页面；
 * - 下面每项：点一下**只切换勾选状态、立即生效**，**不跳回主页面** ——
 *   这样能一次连选「2026」和「2025」，不用每选一个就重新点进来一次；
 * - 靠左上角「‹ 返回」或右上角「完成」离开。
 *
 * ## 勾选图标
 * 用圆形勾选圈（与 iOS「提醒事项」的多选一致）：选中 = 蓝底白勾，
 * 未选 = 空心灰圈。不用复选框方块 —— 这个 App 没有方框勾选的语言，
 * 「收藏」那一行是唯一例外（参考图就是方框）。
 */
@Composable
private fun FilterMultiOptionList(
    options: List<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
) {
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp),
    ) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        onClear()
                    }
                    .padding(vertical = 13.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "任何",
                    fontSize = 16.sp,
                    fontWeight = if (selected.isEmpty()) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected.isEmpty()) iosBlueColor() else iosTextColor(),
                    modifier = Modifier.weight(1f),
                )
                if (selected.isEmpty()) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = Color(0xFF007AFF))
                }
            }
            HorizontalDividerLine()
        }
        items(options.size) { index ->
            val opt = options[index]
            val isSelected = opt in selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onToggle(opt) }
                    .padding(vertical = 13.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    opt,
                    fontSize = 16.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) iosBlueColor() else iosTextColor(),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (isSelected) Color(0xFF007AFF) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Icon(
                            Icons.Rounded.Check, null,
                            Modifier.size(14.dp),
                            tint = Color.White,
                        )
                    } else {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(if (iosDark()) Color(0xFF48484A) else Color(0xFFE5E5EA)),
                        )
                    }
                }
            }
            if (index < options.lastIndex) HorizontalDividerLine()
        }
    }
}

/**
 * 多选行在主页上的摘要文字。
 *
 * - 空 → 「任何」
 * - 1~2 项 → 直接列名字（`2026、2025`）
 * - 3 项以上 → `已选 3 项`（避免把行挤爆）
 */
private fun multiSummary(selected: Set<String>): String = when {
    selected.isEmpty() -> "任何"
    selected.size <= 2 -> selected.sortedDescending().joinToString("、")
    else -> "已选 ${selected.size} 项"
}

/** 面板里「有筛选生效」判定（决定「重置」是否可点）。 */
private fun hasAny(q: LibraryQuery): Boolean =
    q.played != null || q.favoritesOnly || q.genres.isNotEmpty() ||
        q.years.isNotEmpty() || q.studios.isNotEmpty() || q.companies.isNotEmpty()

/** 一行「标题 —— 当前值 ›」。 */
@Composable
private fun FilterRow(
    label: String,
    value: String,
    active: Boolean,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = iosTextColor(), modifier = Modifier.weight(1f))
        Text(
            value,
            fontSize = 16.sp,
            color = if (active) iosBlueColor() else iosSecondaryColor(),
        )
        Spacer(Modifier.width(4.dp))
        Text("›", fontSize = 18.sp, color = iosSecondaryColor())
    }
    if (showDivider) HorizontalDividerLine()
}

/** 一行勾选框（收藏）。 */
@Composable
private fun FilterCheckRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onToggle(!checked) }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = iosTextColor(), modifier = Modifier.weight(1f))
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (checked) iosBlueColor() else if (iosDark()) Color(0xFF48484A) else Color(0xFFE5E5EA)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = Color.White)
            }
        }
    }
    HorizontalDividerLine()
}

/** 0.5dp 分隔线。 */
@Composable
private fun HorizontalDividerLine() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(iosSeparatorColor()),
    )
}

@Composable
private fun SortMenu(
    sort: SortKey,
    descending: Boolean,
    onSelect: (SortKey) -> Unit,
    /**
     * 2026-12-03（#369）**紧凑模式**：塞进 52dp 标题栏右侧时用。
     * 图标 14dp、字号 13sp、间距 3dp —— 比工具行版本小一档。
     */
    compact: Boolean = false,
) {
    val anchor = rememberPopupAnchor()
    val order = if (descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward
    /**
     * 2026-11-29（#356）**排序按钮去 Material 胶囊**。
     *
     * 用户原话：「这个上部分，我画圈的这一整个部分不都是安卓风吗」
     *
     * 原来是 `FilledTonalButton` —— Material 的 tonal 填充按钮，
     * 自带胶囊形、填充底色、涟漪与默认内边距，是安卓最典型的按钮形态。
     *
     * iOS 的排序入口是**纯文字 + 图标**（系统「文件」App 的排序就是这么做的）：
     * 灰色小图标 + 当前排序名 + 升降序箭头，没有底色和外框。
     */
    Box {
        Row(
            Modifier
                .then(anchor.modifier)
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    anchor.open(
                        SortKey.entries.map { key ->
                            PopupChoice(
                                key.label,
                                selected = key == sort,
                                trailing = order.takeIf { key == sort && key != SortKey.Random },
                                onClick = { onSelect(key) },
                            )
                        },
                    )
                }
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.Sort, null,
                Modifier.size(if (compact) 14.dp else 16.dp),
                tint = iosSecondaryColor(),
            )
            Text(
                sort.label,
                fontSize = if (compact) 13.sp else 15.sp,
                color = iosBlueColor(),
                maxLines = 1,
                softWrap = false,
            )
            if (sort != SortKey.Random) {
                Icon(
                    if (descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    null,
                    Modifier.size(if (compact) 11.dp else 13.dp),
                    tint = Color(0xFF007AFF),
                )
            }
        }
    }
}

@Composable
fun FavoritesScreen() {
    val vm = graphViewModel { FavoritesViewModel(it) }
    val paged by vm.paged.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    PosterGridScaffold("我的收藏", paged, nav::back, vm::loadMore, vm::retry, nav::open)
}

/** Floating glass bar (title + optional filters) over an adaptive poster grid with infinite scroll. */
@Composable
fun PosterGridScaffold(
    title: String,
    paged: Paged<Item>,
    onBack: (() -> Unit)?,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (Item) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 2026-12-03（#369）**标题栏右侧插槽**。
     *
     * 用户要求：删掉标题下面那两行（分类 Tab + 排序/收藏/项数），
     * 排序与筛选合并到标题栏右侧，影片网格整体上移。
     * 这个插槽就是那些按钮的新位置。
     */
    actions: (@Composable RowScope.() -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    grid: LazyGridState = rememberLazyGridState(),
    cell: Dp? = null,
    card: (@Composable (Item) -> Unit)? = null,
) {
    val haze = rememberHazeState()
    val density = LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var barHeight by remember { mutableStateOf(64.dp) }
    /**
     * 2026-12-03（#370）**`top` 必须包含状态栏高度**（#369 的改动是错的）。
     *
     * ## 为什么 #369 那个判断错了
     * `Column` 的修饰符链是：
     * ```kotlin
     * .windowInsetsPadding(WindowInsets.statusBars)   // 外层：加 padding
     * .padding(...)
     * .onSizeChanged { barHeight = it.height }        // ← 量的是 padding 内侧
     * ```
     * `onSizeChanged` 报的是**内容区**尺寸 —— `windowInsetsPadding` 是外层修饰符，
     * 它加的 padding 在测量之后才叠加，所以 `barHeight` 只等于内部 64dp，
     * **不含**状态栏。
     *
     * 去掉 `status +` 的后果：网格顶部往上顶了一个状态栏的高度，
     * 第一行海报被顶栏盖住（用户实测就是这个现象）。
     *
     * 现在恢复 `status + barHeight`，间距从 12dp 收到 6dp（顶栏本身已经合并了两行，
     * 不需要再多留白）。
     */
    /**
     * 2026-12-03（#371）**再往下让 10dp**（6 → 16）。
     *
     * 用户实测：第一行海报顶部还是贴得太近，视觉上像被顶栏压着。
     * 顶栏现在只有一行（排序/筛选/项数都在标题栏里），
     * 多出的 10dp 正好补回原来工具行留下的呼吸位。
     */
    val top = status + barHeight + 16.dp
    /**
     * 2026-11-29（#272）：网格页铺 iOS 页面底色。
     * 用户截图「我的收藏」空态是一整张白纸，和设置页浅灰不是一套。
     */
    Box(modifier.fillMaxSize().background(iosBgColor())) {
        Box(Modifier.fillMaxSize().glassSource(haze)) {
            when {
                paged.items.isEmpty() && paged.loading -> LoadingState()
                paged.items.isEmpty() && paged.error != null -> ErrorState(paged.error, onRetry)
                paged.items.isEmpty() && paged.endReached -> MessageState("这里还没有内容")
                else -> PosterGrid(paged, grid, onLoadMore, onRetry, top = top, cell = cell, card = card, onOpen = onOpen)
            }
        }
        // 用户口径（2026-11-23）：列表页顶部不要那个大椭圆气泡（毛玻璃胶囊/面板）。
        // 参考图是纯扁平的一整块：返回箭头 + 库名，下面一排文字标签（选中带下划线），
        // 再下面一排工具图标 + 「N 项目」，全程无圆角底框、无毛玻璃。
        // 没有底框就不能再靠玻璃吃背景，直接给一层不透明的 surface 色，保证图标清晰。
        Column(
            Modifier.fillMaxWidth()
                /**
                 * 2026-11-29（#272）：顶栏底色从 Material surface 改成 iOS 页面底色。
                 * 用户截图里「我的收藏」整页偏白、和设置页的浅灰不是一套。
                 */
                .background(iosBgColor())
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = Etkn.space.screen, vertical = 6.dp)
                .onSizeChanged { barHeight = with(density) { it.height.toDp() } },
        ) {
            Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                // Same geometry as GlassBackBar so every secondary page's bar lines up.
                if (onBack != null) ArtworkBackButton(onBack, Modifier.padding(start = 2.dp), onGlass = true)
                else Spacer(Modifier.width(8.dp))
                Text(
                    title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp, end = 4.dp),
                )
                if (actions != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        actions()
                    }
                }
            }
            if (header != null) Box(Modifier.padding(bottom = HEADER_GAP)) { header() }
        }
    }
}

/** The filter rows' inset inside the bar: pills this far from the panel's edge are concentric with it. */
private val HEADER_GAP = 8.dp

@Composable
fun PosterGrid(
    paged: Paged<Item>,
    grid: LazyGridState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    top: Dp = 8.dp,
    cell: Dp? = null,
    card: (@Composable (Item) -> Unit)? = null,
    onOpen: (Item) -> Unit,
) {
    val shouldLoad by remember(paged) {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            paged.canLoadMore && last >= paged.items.size - 18
        }
    }
    LaunchedEffect(grid, paged) {
        snapshotFlow { shouldLoad }.collect { if (it) onLoadMore() }
    }
    /**
     * 2026-12-06（媒体库列数与首页/探索页不一致）**常规海报库与探索页对齐**。
     *
     * 原来用 Adaptive(140/108dp)：平板竖屏 640dp 下只放得下 4 列，
     * 单张海报被拉到 ~141dp，比首页海报行和探索页大一圈；窄屏手机还可能掉成 2 列。
     *
     * 2026-12-08：与探索页同步改为按宽度自适应
     * `if (screenW < 600) 3 else ((screenW - 20) / 130).coerceAtLeast(5)`，
     * 保证手机 3 列、各尺寸平板竖/横屏下封面宽度都稳定在 ~112-128dp。
     *
     * 外部显式传了 cell（搜索页的音乐 140dp / MV 200dp）时保持原 Adaptive 行为。
     */
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val cols = if (screenW < 600) 3 else ((screenW - 20) / 130).coerceAtLeast(5)
    LazyVerticalGrid(
        state = grid,
        columns = if (cell != null) GridCells.Adaptive(cell) else GridCells.Fixed(cols),
        contentPadding = PaddingValues(start = Etkn.space.screen, end = Etkn.space.screen, top = top, bottom = LocalBottomInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(paged.items, key = { it.id }, contentType = { "poster" }) { item ->
            // Removals and in-place updates (favourite, delete) slide neighbours into place.
            Box(Modifier.animateItem()) {
                if (card != null) card(item)
                else if (item.type == "CollectionFolder" || item.collectionType != null && item.type != "BoxSet") {
                    LibraryTile(item, onClick = { onOpen(item) })
                } else {
                    PosterCard(item, onClick = { onOpen(item) }, width = null)
                }
            }
        }
        if (paged.loading) item(span = { GridItemSpan(maxLineSpan) }) { InlineLoading() }
        if (paged.error != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "加载失败，点击重试",
                        fontSize = 15.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = iosBlueColor(),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/** Library sources the server can re-scan (TV shows 扫描 for the same ones). */
private val SCANNABLE = setOf("path", "list")
private val LIBRARY_ID = Regex("library-\\d+")
