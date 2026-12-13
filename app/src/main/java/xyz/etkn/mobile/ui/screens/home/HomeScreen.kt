package xyz.etkn.mobile.ui.screens.home

import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.settings.HeroMode
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.WhileStarted
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.common.windowSizeDp
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.components.HeroCarousel
import xyz.etkn.mobile.ui.components.LibraryCard
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.PosterCard
import xyz.etkn.mobile.ui.components.SquareCard
import xyz.etkn.mobile.ui.components.WideCard
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.shelf
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.LocalStartInset
import xyz.etkn.mobile.ui.nav.TopLevel
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.LocalSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.asPaddingValues

@Composable
fun HomeScreen() {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val vm = graphViewModel { HomeViewModel(it, appContext) }
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }
    WhileStarted(vm) { vm.followServer() }

    when (val s = state) {
        Load.Loading -> LoadingState()
        is Load.Failed -> ErrorState(s.message, vm::refresh)
        is Load.Ready -> PullToRefreshBox(isRefreshing = refreshing, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
            HomeContent(s.value, vm)
        }
    }
}

@Composable
private fun HomeContent(data: HomeData, vm: HomeViewModel) {
    val nav = LocalNav.current
    val list = rememberLazyListState()
    val screenHeight = windowSizeDp().height
    /** 2026-12-09：「媒体库」右侧放大镜 → 搜索页。 */
    val wide = LocalWindowLayout.current.wide
    // Tablets: a cinematic band instead of a near-full-screen poster.
    val heroHeight = if (wide) (screenHeight * 0.58f).coerceIn(380.dp, 560.dp) else (screenHeight * 0.64f).coerceIn(420.dp, 620.dp)
    val revealPx = with(LocalDensity.current) { 96.dp.toPx() }
    // 用户口径（2026-11-23）：轮播图按账号独立设置。
    val context = androidx.compose.ui.platform.LocalContext.current
    val accountKey = (context.graph.sessions.state.collectAsStateWithLifecycle().value as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session?.key
    val settingsHero = LocalSettings.current.heroMode
    val heroMode = remember(accountKey, settingsHero) {
        xyz.etkn.mobile.data.settings.HeroModePerAccount.read(context, accountKey, settingsHero)
    }
    /**
     * 用户口径（2026-11-23）：外观页「隐藏媒体库」开关（按账号独立）。
     * 打开 → 首页最上面那一行「媒体库」整块不渲染，
     * 继续观看 / 最新媒体库 / 其他区块照常。
     */
    val hideLibraries = remember(accountKey) {
        xyz.etkn.mobile.data.settings.HiddenLibrariesPerAccount.read(context, accountKey)
    }
    // 用户口径（2026-11-23）：媒体库长按菜单只给有管理权限的账号（与「媒体库」页同一套接口）。
    val session = (context.graph.sessions.state.collectAsStateWithLifecycle().value as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session
    val canManage = session?.isAdmin == true
    val refreshAccount = session?.canRefreshMetadata == true
    val itemMenu = xyz.etkn.mobile.ui.actions.LocalItemMenu.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val graph = context.graph
    // 用户口径（2026-11-22）：轮播图要保留（上次误删，已恢复）。
    val hasHero = data.hero.isNotEmpty() && heroMode != HeroMode.Off
    // 0 over the untouched hero (bar invisible, poster unobstructed) → 1 after ~96 dp of scrolling.
    val reveal by remember(hasHero) {
        derivedStateOf {
            if (!hasHero || list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / revealPx).coerceIn(0f, 1f)
        }
    }
    val haze = rememberHazeState()

    /**
     * 2026-11-29（#265）**状态栏区域盖一层实色，内容不再往上传透**。
     *
     * 用户原话：
     *   「这个顶部莫不如就直接不让它这种透过来，像是音乐那个界面，我觉得还行，
     *    按那个样整吧，音乐的顶上是全白的，就不会出现这种透过去的情况，
     *    还有主页也是，主页也是在上边套一个纯白色的底，不让它往状态栏上透」
     *
     * 原来：内容 `LazyColumn` 铺满整屏，只用一个 Spacer 把第一项往下推，
     * 滚动时内容会从状态栏下面穿过去（半透明可见）。
     *
     * 现在：外层 Box 里先铺一层状态栏高度的实色，
     * 内容层被这个 padding 裁在下面，滚不上来。
     */
    Box(Modifier.fillMaxSize().background(iosBgColor())) {
        /**
         * 2026-11-29（#294）**修：这个遮罩之前高度是 0，什么都没挡住**。
         *
         * 用户原话：
         * ```
         * 「这个首页顶部，它能滑到状态栏，手机信号那块，我想在上面加一个白色块，
         *   不让它出去类似于音乐和探索界面的那个」
         * ```
         *
         * ## 错在哪
         *
         * ```kotlin
         * Box(Modifier.fillMaxWidth()
         *     .windowInsetsPadding(WindowInsets.statusBars)   // ← 这是内边距，不是高度
         *     .background(色))
         * ```
         * `windowInsetsPadding` 给**子内容**加 padding，Box 自身没有子内容时高度就是 0，
         * 所以这条"遮罩"从头到尾一次都没挡住过任何东西。
         *
         * ## 正确写法
         *
         * 用 `height()` 显式撑到状态栏高度，再铺色：
         * ```kotlin
         * val statusH = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
         * Box(Modifier.fillMaxWidth().height(statusH).background(色))
         * ```
         * 内容层再单独往下推一个 statusH，两者配合才真正"挡 + 推"。
         */
        val statusH = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        /**
         * 2026-11-29（#315）**修：内容仍能穿到状态栏**。
         *
         * 用户原话：「首页的界面滑动，还是会穿过系统状态栏，
         *            能跟系统状态栏上面的时间、信号啥的重叠，不让它穿到状态栏」
         *
         * ## 上一版只做了一半
         *
         * 铺了一层状态栏高度的遮罩，但 `LazyColumn` 仍然 `fillMaxSize()` 从屏幕顶端开始
         * 绘制 —— 内容在遮罩**下面**画，遮罩是后写的所以在上面，理论上应该挡住；
         * 但列表滚动时首项是 Hero 轮播图（`glassSource(haze)`），
         * 模糊取样取的是它自己，边滚边实时重绘，遮罩边缘会出现内容透出。
         *
         * ## 现在两道保险一起上
         * ```
         * ① contentPadding(top = statusH)：内容从状态栏下方开始，物理上滚不上去
         * ② 遮罩放在 LazyColumn 之后声明 → 绘制顺序在顶层，压住一切
         * ```
         * 只做 ① 也已够用；② 是防止某些机型 Insets 上报延迟时露馅。
         */
        /**
         * 2026-11-29（#336）**状态栏白条按滚动位置淡入淡出**。
         *
         * 用户原话：
         * ```
         * 「现在如果不用轮播图的情况下，这个效果非常好，但是如果有轮播图的情况下，
         *   那个轮播图上面有一个大白条，特别不好看，这个能不能做一个条件？
         *   就是假如轮播图打开的情况下，状态栏那个白条就给它隐藏掉，
         *   相当于轮播图可以透过系统的状态栏，但是如果往上翻的时候，
         *   轮播图越过了状态栏的时候，再把那个白条加上，
         *   中间可能会有点过渡，这个过渡需要做一下，从没有白条到有白条，
         *   这个过渡要自然一些」
         * ```
         *
         * ## 做法
         * ```
         * ① 有轮播图 → contentPadding top = 0，轮播图真的能画到状态栏下面
         *    无轮播图 → contentPadding top = statusH，行为与之前完全一致
         * ② 白条 alpha 由滚动量线性映射：
         *    顶部 offset=0        → alpha 0（完全透明，轮播图透出）
         *    滚动 >= FADE_DP(56dp) → alpha 1（白条完全盖住）
         *    中间连续插值 → 过渡自然，不做硬切
         * ③ 只有第 0 项被滚走后才可能 >FADE，所以判断 firstVisibleItemIndex==0
         * ```
         * `derivedStateOf` 保证只在滚动量真正变化时重组，不会每帧刷整页。
         */
        // 56dp 换算成 px 要用 LocalDensity，不能按 dp.value 硬乘密度系数
        val density = androidx.compose.ui.platform.LocalDensity.current
        val fadePx = with(density) { 56.dp.toPx() }
        val statusAlpha by remember(hasHero, fadePx) {
            derivedStateOf {
                when {
                    // 没有轮播图：白条恒亮，与改动前行为一致
                    !hasHero -> 1f
                    // 第 0 项已被滚走：说明轮播图早越过了状态栏，白条满亮
                    list.firstVisibleItemIndex != 0 -> 1f
                    else -> (list.firstVisibleItemScrollOffset / fadePx).coerceIn(0f, 1f)
                }
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().glassSource(haze),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = if (hasHero) 0.dp else statusH,
            ),
        ) {
            if (hasHero) {
                item(key = "hero", contentType = "hero") {
                    /**
                     * 用户口径（2026-11-27）**页数固定 10，缺的页先占位后填充**。
                     *
                     * 用户原话：「我打开的瞬间，让它显示 10 个点……可以先显示前几个，
                     * 然后后边那些点可以慢慢填充，因为我也不能马上就去滑动那个轮播图」
                     * 「曲线救国」「在后台我也看不到」。
                     *
                     * 所以：圆点自始至终 10 个，前几页立刻有内容（快照/旧 hero），
                     * 后面没数据的页显示占位色块，等主路径补齐时**只填后面，不动前面**。
                     */
                    HeroCarousel(
                        items = data.hero,
                        pageCount = 7,
                        height = heroHeight,
                        autoAdvance = heroMode == HeroMode.Auto,
                        scrollOffsetPx = { if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else 0 },
                        onPlay = { nav.play(it) },
                        onOpen = { nav.open(it) },
                        /**
                         * 2026-12-03（#363）**切账号把轮播重置回第 1 页**。
                         * 第 0 页才是「继续播放」抽出来的那部。
                         */
                        resetKey = accountKey,
                    )
                }
            } else {
                // 用户口径（2026-11-22）：没有轮播图时不要留 64dp 空档，直接贴状态栏起头。
                /**
                 * #335：**去掉重复避让**。
                 *
                 * 用户原话：「首页媒体库的上方，是不是有一行空」
                 *
                 * `LazyColumn` 已设 `contentPadding(top = statusH)`，内容本来就落在
                 * 状态栏下方；这个 Spacer 又 `windowInsetsPadding(statusBars)` 一次，
                 * 等于避让了两遍 —— 那多出来的一行就是它。
                 *
                 * 现在只留 8dp 呼吸感，不再重复避让。
                 */
                item(key = "top-space") { Spacer(Modifier.height(8.dp)) }
            }
            // 用户口径（2026-11-23）：媒体库提到最上面。
            // 用户口径（2026-11-23 后续）：最上面这个「媒体库」标题去掉 > 并且整行不可点
            // （下面的「国产剧集」「华语电影」等分区标题保持可点带 >，不动）。
            // 长按封面 → 弹服务端功能菜单（生成封面/提取缩略图/扫描/刷新），非管理员自动不出菜单项。
            if (!hideLibraries) {
            // #295：第一个区块去掉顶部 18dp，避免「媒体库」上方多一行空行
            shelf(
                key = "libraries",
                title = "媒体库",
                items = data.libraries,
                onMore = null,
                showChevron = false,
                topPadding = 0.dp,
                trailing = {
                    IconButton(
                        onClick = { nav.to(xyz.etkn.mobile.ui.nav.SearchRoute) },
                        modifier = Modifier
                            .padding(end = (Etkn.space.screen - 8.dp).coerceAtLeast(0.dp))
                            .size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索",
                            tint = iosTextColor(),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
            ) { library ->
                val anchor = xyz.etkn.mobile.ui.actions.rememberPopupAnchor()
                val actions = buildList {
                    if (canManage) {
                        add(xyz.etkn.mobile.ui.actions.PopupChoice("生成封面", Icons.Rounded.Image) {
                            scope.launch { itemMenu?.notice = runCatching { graph.api.generateLibraryCover(library.id) }
                                .fold({ "「${library.name}」封面已生成" }, { it.message ?: "失败" }) }
                        })
                        if (library.collectionType != "music") {
                            add(xyz.etkn.mobile.ui.actions.PopupChoice("提取缩略图", Icons.Rounded.Slideshow) {
                                scope.launch { itemMenu?.notice = runCatching { graph.api.extractLibraryPreviews(library.id) }
                                    .fold({ "缩略图任务已提交" }, { it.message ?: "失败" }) }
                            })
                        }
                        add(xyz.etkn.mobile.ui.actions.PopupChoice("扫描", Icons.Rounded.Sync) {
                            scope.launch { itemMenu?.notice = runCatching { graph.api.scanLibrary(library.id) }
                                .fold({ "已开始扫描「${library.name}」" }, { it.message ?: "失败" }) }
                        })
                    }
                    if (refreshAccount) {
                        add(xyz.etkn.mobile.ui.actions.PopupChoice("刷新", Icons.Rounded.Refresh) {
                            scope.launch { itemMenu?.notice = runCatching { graph.api.refreshLibrary(library.id, "full") }
                                .fold({ "已刷新「${library.name}」" }, { it.message ?: "失败" }) }
                        })
                    }
                }
                LibraryCard(
                    library,
                    onClick = { nav.openLibrary(library) },
                    onLongClick = if (actions.isNotEmpty()) { { anchor.open(actions) } } else null,
                )
            }
            }  // end if (!hideLibraries)
            /**
             * 用户口径（2026-11-26）：**续播刷新后横条回到最左端**。
             *
             * resetKey 用「第一条的 id + 列表长度」：
             * 新记录同步过来 → 第一位变了 → 横条自动滚回位置 0，
             * 刚播的那部直接出现在最左边，不用往右划。
             * 只是上下滚动首页不会触发（值没变）。
             */
            shelf(
                "resume", "继续观看", data.resume,
                resetKey = data.resume.firstOrNull()?.id to data.resume.size,
            ) { item ->
                // 用户口径（2026-11-23）：继续观看里点「四周」直接进这一集的单集详情页（第二层），
                // 不再走 openTitle（那样会先落到剧集详情页 = 第一层）。中间播放按钮仍然直接播。
                WideCard(item, onClick = { nav.open(item) }, resume = true, onPlay = { nav.play(item) })
            }
            data.latest.forEach { shelfData ->
                val library = shelfData.library
                // 用户口径（2026-11-23）：去掉「最新 · 」前缀，直接显示库名。
                shelf("latest-${library.id}", library.name, shelfData.items,
                    onMore = { nav.openLibrary(library) }) { item ->
                    // 用户口径（2026-11-23）：首页各区块（国产剧集/华语电影…）点剧集要和「继续观看」
                    // 一样走续播判断——有播放记录进续播那集（第二层），没记录进剧集详情页（第一层）。
                    // 用户口径（2026-11-23）：传入首页已有的续播列表，本地判断，点击零延迟。
                    PosterCard(item, onClick = { nav.openSmart(item, data.resume) })
                }
            }
            data.musicLatest?.let { (library, albums) ->
                shelf("music-${library.id}", "新专辑", albums,
                    onMore = { nav.openLibrary(library) }, showChevron = false) { album ->
                    SquareCard(album, onClick = { nav.open(album) })
                }
            }
            item(key = "bottom") { Spacer(Modifier.height(LocalBottomInset.current + 16.dp)) }
        }
        /**
         * #315：遮罩放在 LazyColumn **之后**声明 → 绘制顺序在其上层。
         *
         * 主保险是 `contentPadding(top = statusH)`（内容物理上到不了状态栏），
         * 这层是双保险，防止个别机型 Insets 上报延迟时露馅。
         */
        // #336：白条按 statusAlpha 渐显；有轮播图且在最顶部时 alpha=0 → 轮播图透出
        Box(
            Modifier.fillMaxWidth().height(statusH)
                .background(iosBgColor().copy(alpha = statusAlpha)),
        )
    }
}
