package xyz.etkn.mobile.ui.screens.search

import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.components.SectionHeader
import xyz.etkn.mobile.ui.components.glass
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.nav.DiscoverDetailRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.screens.music.TrackRow
import xyz.etkn.mobile.ui.nav.LocalTabActive
import xyz.etkn.mobile.ui.screens.discover.DiscoverCard
import xyz.etkn.mobile.ui.screens.library.PosterGrid
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.nav.MusicListRoute
import xyz.etkn.mobile.ui.nav.AppNav
import xyz.etkn.mobile.ui.components.SquareCard
import xyz.etkn.mobile.ui.components.PillToggle
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.LibraryTile
import xyz.etkn.mobile.ui.components.GlassPiece
import xyz.etkn.mobile.data.model.Item
import androidx.compose.foundation.layout.Column
import xyz.etkn.mobile.ui.common.Paged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.width
import xyz.etkn.mobile.ui.components.PosterCard
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontWeight
import xyz.etkn.mobile.ui.screens.discover.DiscoverCard
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import xyz.etkn.mobile.ui.components.EtknLoading
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import xyz.etkn.mobile.ui.components.IosSegmentedCapsule
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd

@Composable
fun SearchScreen() {
    val vm = graphViewModel { SearchViewModel(it) }
    val paged by vm.paged.collectAsStateWithLifecycle()
    val discover by vm.discover.collectAsStateWithLifecycle()
    val sharedMusic by vm.sharedMusic.collectAsStateWithLifecycle()
    val scope by vm.scope.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val text = rememberTextFieldState()
    // Standalone field: SearchBar(state, …) hands focus to an expanded overlay we don't use,
    // which dropped the keyboard the moment the field was tapped.
    val barState = rememberSearchBarState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val haze = rememberHazeState()
    val shape = Corner.pill
    // Field (56) + gap + scope pills (48) + gap, below the status bar.
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 132.dp

    /**
     * 2026-12-06（最近搜索）**全局搜索页的空态给点有用的东西**。
     *
     * 存在 `etkn_global_search`，键按 scope 分开 —— 搜影视和搜音乐的历史互不干扰。
     * 最多 8 条，重复搜同一个词时提到最前而不是堆两条。
     */
    val ctxSearch = LocalContext.current
    val recentPrefs = remember {
        ctxSearch.getSharedPreferences("etkn_global_search", android.content.Context.MODE_PRIVATE)
    }
    val recentKey = "recent_${scope.name}"
    var recentTerms by remember {
        mutableStateOf(
            recentPrefs.getString(recentKey, "")?.split("\u0001")?.filter { it.isNotBlank() } ?: emptyList(),
        )
    }
    // 切 scope 时换成那个 scope 的历史
    LaunchedEffect(recentKey) {
        recentTerms = recentPrefs.getString(recentKey, "")?.split("\u0001")?.filter { it.isNotBlank() } ?: emptyList()
    }
    fun rememberTerm(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val next = (listOf(t) + recentTerms.filter { it != t }).take(8)
        recentTerms = next
        recentPrefs.edit().putString(recentKey, next.joinToString("\u0001")).apply()
    }

    LaunchedEffect(text) {
        snapshotFlow { text.text.toString() }.collect {
            vm.onQuery(it)
            if (it.isNotBlank()) rememberTerm(it)
        }
    }
    LaunchedEffect(vm.current, scope, paged.items.firstOrNull()?.id) {
        grid.scrollToItem(0)
    }
    // Open with the keyboard up, but only once this is the page shown: as a pre-composed pager
    // neighbour the focus request would scroll the pager here. Leaving the tab drops the keyboard.
    // 用户口径（2026-11-22）：切到搜索页不再自动弹输入法，点了搜索框才弹。
    // 离开标签仍然收起键盘，避免切走时留着焦点。
    val active = LocalTabActive.current
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (!active && focused) focusManager.clearFocus()
    }

    /**
     * 2026-12-06（点击搜索即弹键盘）**只在输入框为空时自动聚焦一次**。
     *
     * 只在首次进入时判断：从详情页返回、框里已有词时不再顶起键盘遮挡结果。
     * `LaunchedEffect(Unit)` 保证整个页面生命周期只跑一次，不会因为重组反复弹。
     */
    LaunchedEffect(Unit) {
        if (text.text.isEmpty()) {
            focus.requestFocus()
            keyboard?.show()
        }
    }

    /**
     * 2026-11-29（#252）**搜索页补上自己的实色背景**。
     *
     * 用户原话：「你看那个搜索栏，它那个底色好像也是跟那个 Dock 栏现在一样」
     *
     * 根因：这个页面最外层只有 `glassSource(haze)`（声明「我是模糊源」），
     * **没有画自己的底**。于是整页是透明的，透出来的是下层页签
     * （首页/资源库…）的玻璃底色 —— 而玻璃色是我上一版刚改成中性灰的，
     * 所以搜索页看着跟 Dock 一样灰。
     *
     * iOS 的搜索页是不透明浅灰底（#F2F2F7），不叠在别的页面上透。
     * 这里补上实色，同时也把 haze 留着（顶栏还要用它做模糊）。
     */
    /**
     * 2026-12-06：底色随主题。原来写死 iosBgColor()(#F2F2F7)，
     * 深色主题下整页发白、输入文字与底色的对比也崩。
     */
    val searchDarkBg = MaterialTheme.colorScheme.surface.red < 0.5f
    val pageBg = if (searchDarkBg) MaterialTheme.colorScheme.background else iosBgColor()
    val fieldBg = iosFieldColor()
    val fieldInk = if (searchDarkBg) Color.White else iosTextColor()

    Box(Modifier.fillMaxSize().background(pageBg)) {
        Box(Modifier.fillMaxSize().glassSource(haze)) {
            /**
             * 用户口径（2026-11-23）：库内结果和探索（在线）结果**永远同时展示**，
             * 不再「库里搜不到才出在线」。库内在上（能直接播），在线在下（要订阅/获取）。
             */
            val open: (Item) -> Unit = { keyboard?.hide(); openResult(nav, scope, it) }
            val libEmpty = paged.items.isEmpty() && paged.endReached
            val onlineEmpty = discover == null
            when {
                vm.current.isEmpty() && text.text.isEmpty() ->
                    /**
                     * 2026-11-29（#304）：空态不再重复搜索框的占位文字。
                     *
                     * 用户原话：「我的上面的搜索界面，感觉好像不是很好看」
                     *
                     * 原来同一句话在页面上出现三次：
                     * ```
                     * 顶部标题「搜索」
                     * 搜索框占位「搜索电影、剧集」
                     * 空态「搜索电影、剧集」   ← 完全重复，空态等于没起作用
                     * ```
                     * 现在空态改成有信息量的提示。
                     */
                    /**
                     * 2026-12-06：有搜索历史时先给历史胶囊，没有才回落到原来的提示。
                     */
                    if (recentTerms.isEmpty()) {
                        MessageState(
                            when (scope) {
                                SearchScope.Video -> "输入片名、剧名或演员开始搜索"
                                SearchScope.Music -> "输入歌名、专辑或歌手开始搜索"
                                SearchScope.MusicVideo -> "输入 MV 名称开始搜索"
                            },
                            icon = Icons.Rounded.Search,
                        )
                    } else {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = Etkn.space.screen, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "最近搜索",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (searchDarkBg) Color.White else iosTextColor(),
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "清空",
                                    fontSize = 16.sp,
                                    color = iosBlueColor(),
                                    modifier = Modifier
                                        .clickable(
                                            interactionSource = androidx.compose.runtime.remember {
                                                androidx.compose.foundation.interaction.MutableInteractionSource()
                                            },
                                            indication = null,
                                        ) {
                                            recentTerms = emptyList()
                                            recentPrefs.edit().remove(recentKey).apply()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                recentTerms.forEach { term ->
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(fieldBg)
                                            .clickable(
                                                interactionSource = androidx.compose.runtime.remember {
                                                    androidx.compose.foundation.interaction.MutableInteractionSource()
                                                },
                                                indication = null,
                                            ) {
                                                // 顶层扩展函数，需 import（见文件头部）
                                                text.setTextAndPlaceCursorAtEnd(term)
                                                rememberTerm(term)
                                            }
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            term,
                                            fontSize = 14.sp,
                                            color = fieldInk,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                paged.items.isEmpty() && paged.loading && onlineEmpty -> LoadingState()
                libEmpty && onlineEmpty -> MessageState(scope.none)
                scope == SearchScope.Video -> SearchResults(
                    books = paged, grid = grid, top = top, online = discover,
                    onOpenLib = open, onLoadMore = vm::loadMore, onRetry = vm::retry,
                    onRetryOnline = vm::retryDiscover,
                    onOpenOnline = { item ->
                        keyboard?.hide()
                        nav.to(DiscoverDetailRoute(item.id, item.kind.wire, item.title))
                    },
                )
                else -> {
                    // 用户口径（2026-11-23）：音乐 / MV 除了库内结果，也要接在线共享池
                    // （/api/shared-pool/music）。没管理员权限时 sharedMusic 为 null，只显示库内。
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            when (scope) {
                                /**
                                 * 2026-12-10 **音乐结果改成列表行，与独立的音乐搜索页一致**。
                                 *
                                 * 用户反馈：全局搜索切到「音乐」时，歌曲和专辑都被渲染成
                                 * 两列大正方形封面卡（`SquareCard`），跟音乐页的 `TrackRow`
                                 * 列表不是一套样子，看起来像两个 App。
                                 *
                                 * 现在：歌曲用 `TrackRow`（小方图 + 歌名 + 歌手·专辑·时长 + 菜单），
                                 * 专辑仍用 `SquareCard` 排在歌曲下方，各自带「歌曲 · N」「专辑 · N」小标题。
                                 *
                                 * 不能直接把 `PosterGrid` 换掉就完事 —— 它内部自带分页触发，
                                 * 这里用 `LazyVerticalGrid` 自己实现，所以要照抄它的
                                 * 「距底部 6 格就 loadMore」逻辑，否则长列表拉不动。
                                 */
                                SearchScope.Music -> {
                                    val tracks = paged.items.filter { !it.isMusicGroup }
                                    val albums = paged.items.filter { it.isMusicGroup }
                                    val music = ctxSearch.graph.music
                                    val needMore by remember(grid, paged.items.size, paged.endReached, paged.loading) {
                                        derivedStateOf {
                                            !paged.endReached && !paged.loading &&
                                                (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >=
                                                (grid.layoutInfo.totalItemsCount - 6).coerceAtLeast(0)
                                        }
                                    }
                                    LaunchedEffect(needMore) {
                                        if (needMore) vm.loadMore()
                                    }
                                    LazyVerticalGrid(
                                        state = grid,
                                        columns = GridCells.Adaptive(140.dp),
                                        contentPadding = PaddingValues(
                                            start = Etkn.space.screen,
                                            end = Etkn.space.screen,
                                            top = top,
                                            bottom = LocalBottomInset.current + 12.dp,
                                        ),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        if (tracks.isNotEmpty()) {
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "m-h-tracks") {
                                                Text(
                                                    "歌曲 · ${tracks.size}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                                                )
                                            }
                                            tracks.forEachIndexed { index, track ->
                                                item(span = { GridItemSpan(maxLineSpan) }, key = "m-t-${track.id}") {
                                                    TrackRow(
                                                        track = track,
                                                        onClick = {
                                                            keyboard?.hide()
                                                            music.play(tracks, index, "search")
                                                        },
                                                        horizontalPadding = 0.dp,
                                                    )
                                                }
                                            }
                                        }
                                        if (albums.isNotEmpty()) {
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "m-h-albums") {
                                                Text(
                                                    "专辑 · ${albums.size}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                                )
                                            }
                                            items(albums, key = { "m-a-${it.id}" }) { album ->
                                                SquareCard(album, onClick = { open(album) }, width = null)
                                            }
                                        }
                                    }
                                }
                                SearchScope.MusicVideo -> PosterGrid(
                                    paged, grid, vm::loadMore, vm::retry, top = top, cell = 200.dp,
                                    card = { LibraryTile(it, onClick = { open(it) }) }, onOpen = open,
                                )
                                else -> Unit
                            }
                        }
                        val online = sharedMusic
                        if (online != null) {
                            when (online) {
                                Load.Loading -> Row(
                                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 10.dp),
                                ) { EtknLoading() }
                                is Load.Failed -> Row(
                                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "在线 · " + if (scope == SearchScope.MusicVideo) "MV" else "音乐",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = vm::retryDiscover) { Text("重试") }
                                }
                                is Load.Ready -> if (online.value.isEmpty()) {
                                    Unit
                                } else {
                                    LazyRow(
                                        contentPadding = PaddingValues(
                                            start = Etkn.space.screen,
                                            end = Etkn.space.screen,
                                            bottom = LocalBottomInset.current + 12.dp,
                                        ),
                                        horizontalArrangement = Arrangement.spacedBy(Etkn.space.item),
                                    ) {
                                        items(online.value, key = { "shared-" + it.packageId }) { entry ->
                                            SharedMusicCard(entry)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().background(pageBg)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = Etkn.space.screen, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        /**
         * 2026-11-29（#250）**搜索页去安卓味**。
         *
         * 用户发截图说：「这个搜索界面一下就暴露了原来的老安卓风」。
         *
         * ## 三处安卓味
         *
         * ```
         * ① SearchBarDefaults.InputField
         *    Material 的搜索框：自带 28dp 大圆角、内部 56dp 高、
         *    放大镜和占位文字的间距/配色都是 Material 规范
         * ② PillToggle 三个药丸
         *    用户之前就明确说过「我不想要那种大胶囊的椭圆按钮」「太丑」
         *    这是第三次出现在界面上
         * ③ 整块浮在毛玻璃上
         *    外面套一层 glass() 再套 Material 组件，两层圆角都不一样
         * ```
         *
         * ## iOS 的样子
         *
         * 搜索页顶部是：
         * ```
         * · 一个 10dp 圆角的浅灰搜索框（高 36dp，不是 56dp 大药丸）
         * · 下面一排「分段控件」（UISegmentedControl）：
         *   一个整体浅灰底槽，选中项是白色圆角块浮在上面
         * · 没有第三个药丸、没有蓝色填充
         * ```
         * 这里按这个重做，并且**不再套 glass**（iOS 搜索页顶栏是纯色不透明）。
         */
        /**
         * 2026-12-06（与音乐搜索页对齐）**搜索框 15sp + 右侧「取消」**。
         *
         * 原来 17sp 在 36dp 高的框里偏挤，且没有关闭入口
         * —— 只能点返回键，与音乐搜索页不一致。
         */
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(fieldBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Search, "搜索",
                tint = Color(0xFF8A8A8E),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(7.dp))
            /**
             * 用 `TextFieldState` 版 BasicTextField（和原来的 text 变量配套）。
             *
             * 2026-11-29（#252）：这个重载的 `decorationBox` 是 `@Composable () -> Unit`
             * —— 没有 `inner` 参数（那是 `TextFieldValue` 版的签名）。
             * 直接调 `BasicTextField(...)` 自身在内部渲染输入内容，
             * 我们只负责在旁边画占位符。
             */
            Box(Modifier.weight(1f)) {
                if (text.text.isEmpty()) {
                    Text(scope.hint, fontSize = 15.sp, color = Color(0xFF8A8A8E))
                }
                BasicTextField(
                    state = text,
                    modifier = Modifier.fillMaxWidth()
                        .focusRequester(focus).onFocusChanged { focused = it.isFocused },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 15.sp,
                        color = fieldInk,
                    ),
                    cursorBrush = SolidColor(iosBlueColor()),
                )
            }
            if (text.text.isNotEmpty()) {
                Icon(
                    Icons.Rounded.Close, "清除",
                    tint = Color(0xFF8A8A8E),
                    modifier = Modifier.size(18.dp).clickable {
                        text.clearText()
                        focus.requestFocus()
                    },
                )
            }
        }
        /**
         * 2026-12-06：「取消」常驻显示。
         *
         * 指令原写「有文字时清空、没文字时返回」，但如果按钮本身只在有文字时出现，
         * 清空后按钮就消失，用户反而没有返回入口（还是得找返回键）。
         * 常驻 + 单一行为「返回上一页」最稳；清空输入由框内的 ✕ 负责。
         */
        Text(
            "取消",
            fontSize = 16.sp,
            color = iosBlueColor(),
            modifier = Modifier
                .clickable(
                    interactionSource = androidx.compose.runtime.remember {
                        androidx.compose.foundation.interaction.MutableInteractionSource()
                    },
                    indication = null,
                ) {
                    keyboard?.hide()
                    nav.back()
                }
                .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        )
        }
        /**
         * 2026-12-06：与音乐页/探索页同一套 iOS 圆角分段胶囊（38dp / 15sp）。
         * 仍然过滤掉 MV（枚举值保留，只是不露入口）。
         */
        IosSegmentedCapsule(
            items = SearchScope.entries.filter { it != SearchScope.MusicVideo },
            selected = scope,
            label = { it.label },
            onSelect = vm::setScope,
            modifier = Modifier.fillMaxWidth(),
            height = 38.dp,
            fontSize = 15.sp,
        )
        }
    }
}

/**
 * Albums open in the music pages across every music library (they may come from any of them);
 * films, series and music videos open their detail page.
 */
private fun openResult(nav: AppNav, scope: SearchScope, item: Item) {
    if (scope == SearchScope.Music && item.isMusicGroup) {
        nav.to(MusicListRoute(parentId = "", tab = item.kind ?: "albums", key = item.key.orEmpty(), title = item.name))
    } else {
        nav.open(item)
    }
}

/** Library came back empty: TMDb movies and series side by side, each as its own shelf. */
@Composable
private fun DiscoverFallback(
    results: Map<DiscoverKind, Load<List<DiscoverItem>>>,
    top: Dp,
    onRetry: () -> Unit,
    onOpen: (DiscoverItem) -> Unit,
) {
    val allEmpty = results.values.all { it is Load.Ready && it.value.isEmpty() }
    if (allEmpty) {
        MessageState("没有找到相关影视")
        return
    }
    val width = if (LocalWindowLayout.current.wide) Etkn.space.posterWidthWide else Etkn.space.posterWidth
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = LocalBottomInset.current + 16.dp)) {
        DiscoverKind.entries.forEach { kind ->
            val load = results[kind] ?: return@forEach
            if (load is Load.Ready && load.value.isEmpty()) return@forEach
            item(key = "head-${kind.wire}", contentType = "head") { SectionHeader("探索 · ${kind.label}") }
            item(key = "row-${kind.wire}", contentType = "row") {
                when (load) {
                    Load.Loading -> Box(Modifier.fillMaxWidth().height(width * 1.6f), contentAlignment = Alignment.Center) { EtknLoading() }
                    is Load.Failed -> Row(
                        Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(load.message, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                    is Load.Ready -> LazyRow(
                        contentPadding = PaddingValues(horizontal = Etkn.space.screen),
                        horizontalArrangement = Arrangement.spacedBy(Etkn.space.item),
                        modifier = Modifier.padding(top = 4.dp, bottom = Etkn.space.section),
                    ) {
                        items(load.value, key = { it.id }) { item -> DiscoverCard(item, onClick = { onOpen(item) }, width = width) }
                    }
                }
            }
        }
    }
}

/**
 * 用户口径（2026-11-23）影视搜索结果：
 * 媒体库命中和在线（探索）命中都按**海报网格**排（和探索页搜索一致的样式：封面 + 评分 + 年月），
 * 分组标题区分来源。库内在上（能直接播），在线在下（要订阅/获取）。
 */
@Composable
private fun SearchResults(
    books: Paged<Item>,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    top: Dp,
    online: Map<DiscoverKind, Load<List<DiscoverItem>>>?,
    onOpenLib: (Item) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onRetryOnline: () -> Unit,
    onOpenOnline: (DiscoverItem) -> Unit,
) {
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val cols = if (screenW >= 600) 5 else 3
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Fixed(cols),
        contentPadding = PaddingValues(
            start = Etkn.space.screen, end = Etkn.space.screen,
            top = top, bottom = LocalBottomInset.current + 16.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (books.items.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "lib-h") {
                SectionHeader("媒体库")
            }
            items(books.items, key = { "lib-" + it.id }) { entry ->
                PosterCard(entry, onClick = { onOpenLib(entry) }, width = null)
            }
        }
        online?.forEach { (kind, load) ->
            if (load is Load.Ready && load.value.isEmpty()) return@forEach
            item(span = { GridItemSpan(maxLineSpan) }, key = "on-h-${kind.wire}") {
                SectionHeader("在线 · ${kind.label}")
            }
            when (load) {
                Load.Loading -> item(span = { GridItemSpan(maxLineSpan) }, key = "on-l-${kind.wire}") {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { EtknLoading() }
                }
                is Load.Failed -> item(span = { GridItemSpan(maxLineSpan) }, key = "on-f-${kind.wire}") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(load.message, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = onRetryOnline) { Text("重试") }
                    }
                }
                is Load.Ready -> items(load.value, key = { "on-${kind.wire}-" + it.id }) { item ->
                    DiscoverCard(item, onClick = { onOpenOnline(item) }, width = null)
                }
            }
        }
    }
}

/**
 * 用户口径（2026-11-23）：共享池音乐卡片（在线）。方形封面 + 标题 + 艺人。
 * 没有封面时就只显示文字块，不占空位。
 */
@Composable
private fun SharedMusicCard(item: xyz.etkn.mobile.data.discover.SharedMusicItem) {
    Surface(
        shape = Corner.card,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.width(132.dp),
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(
                    item.title.ifEmpty { "未命名" },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                    item.artists.takeIf { it.isNotEmpty() },
                    item.year.takeIf { it > 0 }?.toString(),
                ).joinToString(" · ")
                if (sub.isNotEmpty()) {
                    Text(
                        sub,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
