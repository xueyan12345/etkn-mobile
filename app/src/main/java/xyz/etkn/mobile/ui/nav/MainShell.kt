package xyz.etkn.mobile.ui.nav

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.etkn.mobile.OpenRequest
import xyz.etkn.mobile.data.session.ActiveSession
import xyz.etkn.mobile.data.session.SavedAccount
import xyz.etkn.mobile.data.session.StoredSessions
import xyz.etkn.mobile.data.settings.NavPosition
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.actions.ItemMenu
import xyz.etkn.mobile.ui.actions.ItemMenuHost
import xyz.etkn.mobile.ui.actions.LocalItemMenu
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.WhileStarted
import xyz.etkn.mobile.ui.common.currentWindowLayout
import xyz.etkn.mobile.ui.components.LocalHaze
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.screens.music.MiniPlayer
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.LocalSettings
import xyz.etkn.mobile.ui.common.isTabletDevice
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.height

/** Space screens must leave at the bottom for the floating dock / mini player. */
val LocalBottomInset = staticCompositionLocalOf { 0.dp }

/**
 * Space a tab page's content leaves at the start for the side dock. Pages under it get it as
 * padding; 首页 takes it itself so its poster runs on under the glass.
 */
val LocalStartInset = staticCompositionLocalOf { 0.dp }

@Composable
fun MainShell(session: ActiveSession) {
    val context = LocalContext.current
    val controller = rememberNavController()
    // 用户口径（2026-11-23）：列表页点击时要异步查续播，所以把 composition scope 交给 AppNav。
    val navScope = rememberCoroutineScope()
    val nav = remember(controller, navScope) { AppNav(controller, context, navScope) }
    val hazeState = rememberHazeState()
    val backStack by controller.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val isNowPlaying = destination?.hasRoute<NowPlayingRoute>() == true
    val music = context.graph.music
    val nowPlaying by music.state.collectAsStateWithLifecycle()
    val layout = currentWindowLayout()
    /**
     * 用户口径（2026-11-26）：**手机横屏不再被当成宽屏**。
     * 必须同时是「宽窗口」且「确实是平板设备」，才启用侧栏 Dock 那套布局。
     */
    val wide = layout.wide && isTabletDevice()
    val canDiscover by context.graph.discover.allowed.collectAsStateWithLifecycle()
    val settings = LocalSettings.current
    // Phones always use the bottom dock; wide windows use the side dock unless the user prefers the bottom one.
    val side = wide && settings.navPosition == NavPosition.Side
    val tabs = visibleTabs(settings.tabs, canDiscover, side)
    val pager = rememberPagerState { tabs.size }
    val pagerScope = rememberCoroutineScope()
    // 2026-12-08（#392）切页动画互斥：上一次没跑完就再点 Dock，
    // 两个 animateScrollToPage 打架会把 pager 停在半页。
    val tabAnimJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    /**
     * 2026-12-06：**恢复原版切换动画**。
     *
     * 中间试过两版（先硬跳再滚一格 / 欠阻尼弹簧全程滚），用户都不接受：
     * 前者硬跳生硬，后者跨多页时动画被中间页吃掉。
     * 现在回到最初那版 —— 直接用主题的 spatial spec 一次滚到目标页。
     */
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    nav.tabs = tabs
    nav.selectTab = { tab ->
        val index = tabs.indexOf(tab)
        if (index >= 0) {
            tabAnimJob[0]?.cancel()
            tabAnimJob[0] = pagerScope.launch { pager.animateScrollToPage(index, animationSpec = spring) }
        }
    }
    val onTabs = destination == null || destination.hasRoute<TabsRoute>()
    // On the pager the highlight follows the page being swiped to; over pages, a pushed tab route.
    val current = if (onTabs) tabs.getOrNull(pager.targetPage)
    else TopLevel.entries.firstOrNull { tab -> destination?.hierarchy?.any { tab.matches(it) } == true }

    /**
     * 用户口径（2026-11-27，#29）**迷你播放条只常驻音乐页**。
     *
     * 用户原话：
     *  「音乐播放时候，下面的这个播放条常驻，关不掉，改一下逻辑，
     *    这个播放条无论是否播放，都让它常住在音乐菜单界面，
     *    也就是关掉 app 重新打开，切换到菜单界面，也直接就能看到这个播放条，
     *    但是其他界面啥时候都不要显示」
     *
     * 旧判据 `nowPlaying.current != null && !isNowPlaying` 有两个问题：
     *  · 依赖「有没有正在播的歌」→ 没播时就没了
     *  · 没限定标签页 → 首页/探索/我的 都能看到
     *
     * 现在只看「当前是不是音乐标签页」，和播放状态无关。
     */
    val showMini = current == TopLevel.Music && !isNowPlaying

    LaunchedEffect(session.key) {
        val discover = context.graph.discover
        discover.clearData()
        val prefs = context.getSharedPreferences("etkn_discover_prefs", android.content.Context.MODE_PRIVATE)
        val cacheKey = "allowed_${session.key}"
        if (prefs.contains(cacheKey)) {
            discover.allowed.value = prefs.getBoolean(cacheKey, false)
        }
        launch {
            runCatching { context.graph.api.canDiscover() }
                .onSuccess { ok ->
                    discover.allowed.value = ok
                    prefs.edit().putBoolean(cacheKey, ok).apply()
                }
        }
        // 2026-12-13 用户口径：主题只保留浅色/深色，不再跟随服务器。
        // 这里不再拉取服务端主题模式（syncServerAppearance），避免旧值把界面拉成「跟随服务器」。
    }

    val dockVisible = onTabs && !side
    val sideVisible = onTabs && side
    val bottomInset: Dp = (if (dockVisible) Etkn.space.dockBottomInset else 24.dp) +
        (if (showMini) Etkn.space.miniPlayer + 8.dp else 0.dp)

    LaunchedEffect(Unit) {
        context.graph.openRequests.collect { request ->
            context.graph.openRequests.resetReplayCache()
            when (request) {
                is OpenRequest.Title -> nav.to(DetailRoute(request.itemId))
                OpenRequest.Search -> nav.top(TopLevel.Search)
                OpenRequest.Downloads -> nav.to(DownloadsRoute)
                /** 系统播放卡片（#224）：直达音乐播放页。 */
                OpenRequest.NowPlaying -> nav.to(NowPlayingRoute)
            }
        }
    }
    IngestNoticesEffect(session, settings.ingestNotices)

    val menuScope = rememberCoroutineScope()
    val itemMenu = remember(session.key) { ItemMenu(context.graph, menuScope) }
    // 用户口径（2026-11-22）：底栏长按「我的」快捷切号。
    val storedSessions by context.graph.sessions.accounts.collectAsStateWithLifecycle(initialValue = StoredSessions())
    val switchAccount: suspend (SavedAccount) -> Unit = { account ->
        if (account.key != session.key) context.graph.sessions.switchTo(account)
    }

    CompositionLocalProvider(
        LocalNav provides nav,
        LocalHaze provides hazeState,
        LocalBottomInset provides bottomInset,
        LocalStartInset provides if (sideVisible) Etkn.space.sideDockInset else 0.dp,
        LocalWindowLayout provides layout,
        LocalItemMenu provides itemMenu,
    ) {
        /**
         * 2026-12-14 底部区块（迷你播放条 + Dock）占用的**像素高度**，
         * 由 Column 自己 `onGloballyPositioned` 量出来，供拦截层使用。
         */
        var dockBlockHeight by remember { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize()) {
            AppNavHost(controller, tabs, pager, verticalTabs = side, modifier = Modifier.fillMaxSize().glassSource(hazeState))
            /**
             * 2026-12-14 **底部留白区域禁止穿透点击**。
             *
             * ## 现象（用户真机截图指出）
             *
             * 音乐页里，迷你播放条与 Dock 之间的缝隙、Dock 左右两侧、
             * Dock 下方到底部安全区，这几块看着是空白，但点下去会穿透到
             * 底层的歌曲列表并触发播放。其他页面 Dock 左右/下方也一样。
             *
             * ## 做法
             *
             * 在 `AppNavHost` **之上**、`MiniPlayer` / `Dock` 所在 `Column`
             * **之下**铺一层全宽的透明触摸拦截：
             * ```text
             * 起点 = 迷你条顶部（有迷你条时）或 Dock 顶部（没有时）
             * 终点 = 屏幕底
             * ```
             * 高度用 `onGloballyPositioned` 实测，不写死。
             * 层级：放在 `AppNavHost` **之后**、`Column` **之前** ——
             * 它盖住的是内容区，`MiniPlayer` / `Dock` 又压在它上面，
             * 所以栏本身照常可点，只有栏外的空隙被吃掉。
             */
            if (dockVisible) {
                val density = LocalDensity.current
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(with(density) { dockBlockHeight.toDp() })
                        /**
                         * 在 Initial 阶段就消费：此时底层 `LazyColumn` 还没看到事件，
                         * 也就不会起滚动手势、不会触发点击。
                         */
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
            AnimatedVisibility(
                sideVisible,
                modifier = Modifier.align(Alignment.CenterStart)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start))
                    .padding(start = 12.dp),
                enter = fadeIn() + slideInHorizontally { -it },
                exit = fadeOut() + slideOutHorizontally { -it },
            ) {
                Dock(
                    tabs, current, nav, pager, vertical = true,
                    storedAccounts = storedSessions.accounts,
                    activeAccountKey = session.key,
                    onSwitchAccount = switchAccount,
                )
            }
            Column(
                Modifier.align(if (side) Alignment.BottomEnd else Alignment.BottomCenter)
                    .then(if (wide) Modifier.widthIn(max = if (side) 520.dp else 640.dp) else Modifier).fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    /**
                     * 2026-11-29（#284）：**去掉左右内边距，Dock 铺满整宽**。
                     *
                     * 用户原话：「底部 Dock 栏怎么缩短了呢？原来是能铺满整个下边了」
                     *
                     * 原来这里是 `Etkn.space.screen`（约 16dp）的左右 padding，
                     * 用来让 Dock 和上面的顶栏/内容边缘对齐 —— 但那会让
                     * Dock 两侧露出手指宽的空隙，看起来"缩短"了。
                     *
                     * 迷你播放条（MiniPlayer）仍保留原边距：
                     * 它是浮在内容上的卡片，需要留白；Dock 是底部导航条，
                     * 按用户要求铺到底。
                     */
                    .padding(bottom = if (dockVisible) 10.dp else 12.dp)
                    /**
                     * 2026-12-14 量出这块（迷你条 + Dock + 内边距）的总高，
                     * 拦截层按这个高度铺满，不写死 dp。
                     */
                    .onGloballyPositioned { coords ->
                        val h = coords.size.height
                        if (h != dockBlockHeight) dockBlockHeight = h
                    },
            ) {
                AnimatedVisibility(showMini, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
                    // 迷你条保持原来的左右留白（它是浮在内容上的卡片，不是通栏导航条）
                    MiniPlayer(
                        onOpen = { nav.to(NowPlayingRoute) },
                        modifier = Modifier.padding(horizontal = Etkn.space.screen, vertical = 0.dp).padding(bottom = 10.dp),
                    )
                }
                AnimatedVisibility(dockVisible, enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
                    Dock(
                        tabs, current, nav, pager, vertical = false,
                        storedAccounts = storedSessions.accounts,
                        activeAccountKey = session.key,
                        onSwitchAccount = switchAccount,
                    )
                }
            }
            ItemMenuHost(itemMenu, hazeState)
        }
    }
}

/**
 * While the app is in front: asks once for the notification permission (Android 13+), then
 * checks 入库通知 and pending acquisitions every minute.
 */
@Composable
private fun IngestNoticesEffect(session: ActiveSession, enabled: Boolean) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(enabled) {
        val prefs = context.getSharedPreferences("ingest_notices", Context.MODE_PRIVATE)
        if (enabled && Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked_permission", false) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.edit().putBoolean("asked_permission", true).apply()
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    WhileStarted(session.key to enabled) {
        if (!enabled) return@WhileStarted
        while (true) {
            context.graph.ingest.check(session)
            delay(60_000)
        }
    }
}
