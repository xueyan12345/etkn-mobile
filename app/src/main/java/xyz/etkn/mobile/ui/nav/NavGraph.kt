package xyz.etkn.mobile.ui.nav

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.launch
import xyz.etkn.mobile.ui.screens.detail.DetailScreen
import xyz.etkn.mobile.ui.screens.detail.EpisodesScreen
import xyz.etkn.mobile.ui.screens.discover.CloudScreen
import xyz.etkn.mobile.ui.screens.discover.DiscoverDetailScreen
import xyz.etkn.mobile.ui.screens.discover.DiscoverPersonScreen
import xyz.etkn.mobile.ui.screens.discover.DiscoverScreen
import xyz.etkn.mobile.ui.screens.discover.MadreelWebScreen
import xyz.etkn.mobile.ui.screens.home.HomeScreen
import xyz.etkn.mobile.ui.screens.library.FacetScreen
import xyz.etkn.mobile.ui.screens.library.FavoritesScreen
import xyz.etkn.mobile.ui.screens.library.LibrariesScreen
import xyz.etkn.mobile.ui.screens.library.LibraryScreen
import xyz.etkn.mobile.ui.screens.me.AccountsScreen
import xyz.etkn.mobile.ui.screens.me.DownloadsScreen
import xyz.etkn.mobile.ui.screens.me.MeScreen
import xyz.etkn.mobile.ui.screens.me.SettingsPage
import xyz.etkn.mobile.ui.screens.me.SettingsScreen
import xyz.etkn.mobile.ui.screens.music.MusicHomeScreen
import xyz.etkn.mobile.ui.screens.music.MusicListScreen
import xyz.etkn.mobile.ui.screens.music.NowPlayingScreen
import xyz.etkn.mobile.ui.screens.person.PersonScreen
import xyz.etkn.mobile.ui.screens.search.SearchScreen
import xyz.etkn.mobile.ui.theme.Motion
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.runtime.snapshotFlow
import xyz.etkn.mobile.ui.screens.music.MusicSearchScreen

/**
 * False while a tab sits in the pager without being the page shown: the neighbours are composed
 * in advance, so a screen must not grab focus (a focused field scrolls the pager to itself) or
 * start work meant for when it is open until this turns true. Always true outside the pager.
 */
val LocalTabActive = compositionLocalOf { true }

/** Every destination inside the shell. */
@Composable
internal fun AppNavHost(controller: NavHostController, tabs: List<TopLevel>, pager: PagerState, verticalTabs: Boolean, modifier: Modifier = Modifier) {
    // 用户口径（2026-11-22）：翻书动画删掉，页面之间改成淡入淡出。
    // 六个转场照样全部显式设置，避免 NavHost 默认的缩小/滑动冒出来。
    val fadeIn = fadeIn(tween(Motion.FADE_IN))
    val fadeOut = fadeOut(tween(Motion.FADE_OUT))
    NavHost(
            navController = controller,
            startDestination = TabsRoute,
            modifier = modifier,
            enterTransition = { fadeIn },
            exitTransition = { fadeOut },
            popEnterTransition = { fadeIn },
            popExitTransition = { fadeOut },
            predictivePopEnterTransition = { fadeIn },
            predictivePopExitTransition = { fadeOut },
        ) {
            page<TabsRoute> { TabPager(tabs, pager, verticalTabs) }
            // Tabs left out of the dock still open as ordinary pages.
            page<HomeRoute> { HomeScreen() }
            page<LibrariesRoute> { LibrariesScreen() }
            page<MusicRoute> { MusicHomeScreen() }
            page<SearchRoute> { SearchScreen() }
            page<MeRoute> { MeScreen() }
            page<LibraryRoute> { LibraryScreen(it.toRoute()) }
            page<FacetRoute> { FacetScreen(it.toRoute()) }
            page<DetailRoute> { DetailScreen(it.toRoute<DetailRoute>().id) }
            page<EpisodesRoute> { EpisodesScreen(it.toRoute()) }
            page<PersonRoute> { PersonScreen(it.toRoute()) }
            page<FavoritesRoute> { FavoritesScreen() }
            page<MusicListRoute> { MusicListScreen(it.toRoute()) }
            page<NowPlayingRoute> { NowPlayingScreen() }
            /** 用户口径（2026-11-27，#33）音乐专用搜索页。 */
            page<MusicSearchRoute> { MusicSearchScreen(it.toRoute()) }
            page<AccountsRoute> { AccountsScreen() }
            page<DownloadsRoute> { DownloadsScreen() }
            page<DiscoverRoute> { DiscoverScreen() }
            page<DiscoverDetailRoute> { DiscoverDetailScreen(it.toRoute()) }
            page<DiscoverPersonRoute> { DiscoverPersonScreen(it.toRoute()) }
            page<CloudRoute> { CloudScreen(it.toRoute()) }
            /** 2026-12-14 内置浏览器（MADREEL）。 */
            page<WebViewRoute> {
                val route = it.toRoute<WebViewRoute>()
                /**
                 * 2026-12-14 传 onClose：内置浏览器「关闭」与「不可后退时的返回」
                 * 都要真正退出这一页（原来只调 onBackPressed，嵌套导航下可能被吞）。
                 */
                val nav = LocalNav.current
                MadreelWebScreen(
                    route.title,
                    route.url,
                    jumpTitle = route.jumpTitle,
                    jumpTmdbId = route.jumpTmdbId,
                    jumpMediaType = route.jumpMediaType,
                    onClose = { nav.back() },
                )
            }
            page<SettingsRoute> { entry ->
                val page = entry.toRoute<SettingsRoute>().page
                SettingsScreen(SettingsPage.entries.firstOrNull { it.name == page } ?: SettingsPage.Appearance)
            }
        }
}

/**
 * The dock's tabs side by side: switching is a pager scroll, not a navigation, so the screens
 * stay composed (scroll position, loaded data), the neighbour is laid out in advance and a
 * horizontal swipe on a page moves between tabs (bottom dock only). Back returns to 首页 first.
 */
@Composable
private fun TabPager(tabs: List<TopLevel>, pager: PagerState, vertical: Boolean) {
    val scope = rememberCoroutineScope()
    /**
     * 2026-12-03（#363）**删掉「非首页按返回 → 跳回首页」的 BackHandler**。
     *
     * 用户反馈：「在其他菜单页滑动影片时偶尔会跳回首页菜单」。
     *
     * 原因：这段 `BackHandler(enabled = currentPage != 0)` 会在**系统侧滑返回手势**
     * 被识别时触发（包括在列表边缘横向拖动被误判成返回手势），
     * 于是用户只是横滑看列表，页面就被弹回首页。
     *
     * 一级菜单本来就只通过点击 Dock 切换，返回键不需要在标签之间跳转。
     */
    /**
     * 2026-12-02（#345）**删掉「归位保护」整段逻辑**（用户口径）。
     *
     * ## 用户原话
     * 「我觉得误划这个问题不应该加锁去解决，你直接把这整体的功能都删掉不就完了？
     *   不让它有这个功能，还为什么要用锁呀」
     *
     * ## 为什么删而不是修
     * 这段代码本来就是为了兜「两页并排」那个历史 bug 加的，
     * 而它自己写着写着变成了「offset 一非零就主动翻到相邻页」——
     * 用户看到的「无意间滑到下一页」就是它干的。
     *
     * 既然功能目标本身是「页面不能左右滑动切换」，
     * 那正确的做法是**不存在任何能改变页码的自发逻辑**：
     * 页码只由两个地方改 —— 点 Dock（MainShell）、返回首页（上面那个 BackHandler）。
     *
     * 现在的配置已经足够：
     *  · `HorizontalPager(userScrollEnabled = false)` → 用户滑不动
     *  · `beyondViewportPageCount = 0` → 相邻页不预构建，不会再出现两页并排
     *  · 没有归位逻辑 → 不存在「自己翻页」的路径
     */
    /**
     * 2026-12-08（#392）**停止后非整页偏移自愈**。
     *
     * 内层横滑残余惯性可能把 pager 推到半页位置；
     * 一旦滚动停下且 offset 不是 0，立刻滚回整数页。
     * 这不是「自己翻页」——它只会回到 currentPage，不会换页。
     */
    LaunchedEffect(pager.isScrollInProgress, pager.currentPageOffsetFraction) {
        if (!pager.isScrollInProgress && pager.currentPageOffsetFraction != 0f) {
            pager.scrollToPage(pager.currentPage)
        }
    }
    val key = { page: Int -> tabs.getOrNull(page)?.name ?: page }
    val content: @Composable PagerScope.(Int) -> Unit = { page -> TabPage(tabs.getOrNull(page), pager.settledPage == page) }
    // Pages run the way the dock does. Beside a side dock they slide vertically and only the dock
    // moves them: a vertical swipe on a page scrolls the page.
    if (vertical) {
        VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = false, key = key, pageContent = content)
    } else {
        /**
         * 用户口径（2026-11-23）**彻底禁止在页面上左右滑动切换标签**。
         *
         * 只写 userScrollEnabled = false 不够 —— 实测还能滑，而且松手会卡在
         * 两页中间（左露媒体库网格、右露音乐页），能来回拖。
         * 这可能来自内层 LazyRow 的手势竞争：横滑先被 Pager 认领、又被内层抢回去，
         * 两边都不 settle。
         *
         * 现在的双保险：
         *  ① userScrollEnabled = false（禁 Pager 自己的拖拽）
         *  ② 外层把横向拖拽事件消费掉，不让它传到 Pager
         *     只吃横向（|dx| > |dy|），纵向和点击照常透传，
         *     所以页面上下滚动、点卡片都不受影响。
         */
        /**
         * 用户口径（2026-11-24）**修「轮播图不能手动滑动」**。
         *
         * 上一版在 PointerEventPass.Initial 阶段就 consume 横向事件 ——
         * 那是最早的一轮，内层（轮播图 HorizontalPager、各 LazyRow）
         * 根本还没机会拿到手势，所以轮播图滑不动。
         *
         * 现在改到 Final 阶段（最后一轮）：
         *  · 内层已经消费了（change.isConsumed == true）→ 放行，不动
         *    这样轮播图、横向列表照常滑动
         *  · 内层没消费（普通页面区域横滑）→ 在这里吃掉
         *    外层 TabPager 收不到，标签页就不会被拖成两页并排
         *  · 纵向 / 点击 → 直接放行（不影响页面滚动和点按）
         */
        /**
         * 用户口径（2026-11-24，第三次修正）**不再用「吃掉横滑事件」的方式**。
         *
         * 前两次都造成了副作用：
         *  · Initial 阶段吃 → 轮播图完全滑不动
         *  · Final 阶段吃 → 首页横向列表（LazyRow）时灵时不灵
         *    （LazyRow 要靠连续几帧位移才能认定拖拽，中间被吃几帧就判定失败）
         *
         * 正确做法：外层 Pager 的 userScrollEnabled = false 已经足够
         * 阻止「滑页面切标签」—— 它本身就不接收横滑手势了。
         * 不需要额外拦截，让内层所有横向滚动组件正常工作。
         */
        /**
         * 用户口径（2026-11-26）**修「偶现两页并排 + 中间一条线可以拖动切换标签」**。
         *
         * 两个来源叠加：
         *  ① `beyondViewportPageCount = 1` 会预构建并**保留相邻页**。
         *     一旦 pager 的 `currentPageOffsetFraction` 停在 0.5 附近
         *     （手势中途被系统打断、转屏重新测量、动画被取消后没补偿），
         *     两页就会各占一半同时画出来 —— 中间那条「可以左右拖的线」就是两页交界。
         *  ② 宽屏/横屏判定只看窗口宽度，手机横过来也可能被当成宽屏，
         *     于是侧栏 Dock 出现、内容被压窄，更容易触发上面那种半页状态。
         *
         * 这里先做两件能从根上收口的事：
         *  · `beyondViewportPageCount = 0`：只构建当前页，
         *    即使 offset 异常也不会两页同时可见。
         *  · 加一个「归位」保护：offset 一旦非 0 且稳定下来，立刻滚回整数页。
         */
        HorizontalPager(
            pager,
            Modifier.fillMaxSize(),
            beyondViewportPageCount = 0,
            userScrollEnabled = false,
            key = key,
            pageContent = content,
        )
    }
}

/**
 * 2026-12-08（#392）**只拦截横向残余嵌套滚动**。
 *
 * 内层 LazyRow / 轮播图滑到边缘时，没消费完的横向惯性会透传给外层 TabPager，
 * 把相邻页拖出来卡成半页并排。
 *
 * 只在 onPostScroll / onPostFling 拦（内层已经先拿到手势）：
 *  · onPreScroll 不动 → 轮播图、各 LazyRow 的正常左右滑动完全不受影响
 *  · 只吃掉横向（x），纵向原样归还 → 页面上下滚动正常
 */
private val BlockHorizontalLeak = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

@Composable
private fun TabPage(tab: TopLevel?, active: Boolean) {
    // 首页 runs its poster under the side dock and insets the rest itself; other tabs just start after it.
    val inset = LocalStartInset.current
    val ownInset = tab == TopLevel.Home
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .nestedScroll(BlockHorizontalLeak)
            .padding(start = if (ownInset) 0.dp else inset),
    ) {
        CompositionLocalProvider(LocalTabActive provides active, LocalStartInset provides if (ownInset) inset else 0.dp) {
            when (tab) {
                TopLevel.Home -> HomeScreen()
                TopLevel.Libraries -> LibrariesScreen()
                TopLevel.Music -> MusicHomeScreen()
                TopLevel.Discover -> DiscoverScreen()
                TopLevel.Search -> SearchScreen()
                TopLevel.Me -> MeScreen()
                null -> Unit
            }
        }
    }
}

/**
 * Every destination draws its own opaque page, so a page turning over another never shows through.
 */
private inline fun <reified T : Any> NavGraphBuilder.page(
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable<T> { entry -> PageFrame { content(entry) } }

/**
 * 页面切换：翻书动画已按用户要求删除（2026-11-22），这里只保留每个目标自己的不透明底。
 * 转场由 NavHost 的 fadeIn/fadeOut 负责（见 AppNavHost）。
 */
@Composable
private fun AnimatedContentScope.PageFrame(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha }
            .background(MaterialTheme.colorScheme.surface),
    ) {
        content()
    }
}
