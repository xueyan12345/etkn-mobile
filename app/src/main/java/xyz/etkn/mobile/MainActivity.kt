package xyz.etkn.mobile

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import xyz.etkn.mobile.data.session.SessionState
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.settings.UiScale
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.LocalImages
import xyz.etkn.mobile.ui.nav.MainShell
import xyz.etkn.mobile.ui.screens.connect.ConnectScreen
import xyz.etkn.mobile.ui.screens.me.UpdatePrompt
import xyz.etkn.mobile.ui.theme.EtknTheme
import androidx.compose.animation.core.tween
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        UiScale.applyTo(this, newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        /**
         * 2026-12-03（#364）**删掉 `etkn_task` 的写入**。
         *
         * 这两行（`taskKilled` / `appForeground`）全工程**只有写、没有任何读** ——
         * 配套的「被系统重建就停服务」逻辑早就删了。
         * 每次启动多一次 SharedPreferences 写盘，纯浪费。
         */
        preferFastestRefreshRate()
        openFrom(intent)
        // 2026-12-19：冷启动首帧底色跟随应用内浅色/深色主题（同步读镜像，不跟随系统日夜模式）。
        val initialIsDark = graph.settings.cachedIsDark()
        val startBgColor = android.graphics.Color.parseColor(if (initialIsDark) "#0E1513" else "#F5FBF8")
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(startBgColor))
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !initialIsDark
            isAppearanceLightNavigationBars = !initialIsDark
        }
        setContent { EtknRoot(graph) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /**
     * 用户口径（2026-11-28，#185）**每次回到这个界面都点亮控制中心卡片**。
     *
     * 用户实测：
     * ```
     * 「第一次显示，第二次不显示，第三次显示第4次不显示」
     * 「我点每次都把后台彻底杀掉」「把后台卡片都彻底划掉」
     * ```
     *
     * ## 为什么挂在 `EtknApp.onCreate` 不行（实测确认）
     *
     * adb 观察：用户「划掉」App 之后，
     * **进程号一直没变**（还是同一个），说明 ColorOS 只是把界面划掉了，
     * 进程还在。于是：
     * ```
     * 再点图标 → Activity 重建 → Application.onCreate 不会执行
     * → `allowWakeAgain()` 不执行 → wakeForCard 保持上一轮的值 → 交替
     * ```
     * 只有 `am force-stop`（我在命令行测试时用的）才会真杀进程，
     * 所以「我用命令行每次都出、你手动就交替」—— 两个现象完全对上。
     *
     * ## 现在挂到 onStart
     *
     * `onStart` 比 `onCreate` 可靠得多：
     * ```
     * 进程被杀 → 冷启动 → onCreate + onStart 都走 → 唤醒
     * 进程还在 → 点图标 → onStart 走（onCreate 不走）→ 也会唤醒
     * ```
     * 这样两种情况都能保证「打开就有卡片」。
     *
     * 为什么不用 `onResume`：`onResume` 在弹窗关闭、切回来时也会频繁触发，
     * 会不必要地多次静音轻播；`onStart` 只在「界面真正从不可见到可见」时走一次。
     */
    override fun onStart() {
        super.onStart()
        /**
         * 用户口径（2026-11-28，#192）**自我修复 MusicService**。
         *
         * ## 为什么不再猜「谁杀了它」
         *
         * 用户实测卡片的故障是「一次显示一次不显示」，adb 抓到的故障态：
         * ```
         * 进程活着，但 MusicService 不在、会话空、通知无
         * ```
         * 前面几版分别怀疑过 `Application.onCreate` 未执行、`_player` 未初始化、
         * `onTaskRemoved` 自杀 —— 其中 `onTaskRemoved` 那条是**判断错了**：
         * 日志里服务停掉的时刻（19.679）在进程启动（19.619）**之后**，
         * 那是新进程里发生的事，不是用户划掉旧进程造成的。
         *
         * ColorOS 的服务生命周期受 `UserAwareMgr` / `OplusBatteryStatsManager` /
         * `ConferenceScene` 等多个厂商策略影响，我们在代码里堵不完每一条。
         *
         * ## 所以改成「状态自愈」
         *
         * 不关心是谁停的，只检查一件事：**服务现在在不在**。
         * ```
         * 不在 → 立刻重新 startService，再等它就绪后唤醒卡片
         * 在   → 只走原来的唤醒逻辑
         * ```
         * 这样无论 ColorOS 用什么手段停掉它，只要用户在看 App，就会被拉回来。
         */
        runCatching {
            if (!xyz.etkn.mobile.music.MusicService.alive) {
                android.util.Log.i("ETKN-App", "onStart 发现 MusicService 不在 → 重新拉起")
                startService(
                    Intent(this, xyz.etkn.mobile.music.MusicService::class.java),
                )
            }
        }.onFailure { android.util.Log.w("ETKN-App", "onStart 补拉 MusicService 失败", it) }

        runCatching {
            graph.music.allowWakeAgain()
            android.util.Log.i("ETKN-App", "MainActivity.onStart → 允许唤醒卡片")
        }.onFailure { android.util.Log.w("ETKN-App", "onStart 唤醒失败", it) }

        /**
         * 用户口径（2026-11-28，#201）**删掉每秒巡检**。
         *
         * 用户实测：「那个播放卡片一直在跳，好像是频繁启停」
         *
         * 每秒检查 `MusicService.alive`，不在就 `startService` —— 这等于
         * 用应用层去跟 ColorOS 的服务管理对抗：
         * ```
         * 系统停服务 → 我们 1 秒内补拉 → 系统再停 → 再拉 ...
         * ```
         * 卡片就跟着「出现→消失」地跳，而且会被判定成异常应用，
         * 待机分桶继续降级（现在已是 5 = RESTRICTED 最差一档）。
         */
    }

    override fun onResume() {
        super.onResume()
        preferFastestRefreshRate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        preferFastestRefreshRate()
    }

    override fun onStop() {
        super.onStop()
    }

    /**
     * Several ROMs keep apps at 60 Hz unless they ask, which makes page turns and scrolling stutter
     * on 90 / 120 / 144 Hz panels. Ask for the panel's fastest mode at the current resolution (a
     * different resolution would rescale the UI). Only this window asks; the player sets its own
     * rate from the video, and an adaptive (LTPO) panel still drops its rate while nothing moves.
     * Re-runs when a fold or a resolution change recreates the activity.
     */
    private fun preferFastestRefreshRate() {
        val display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else null)
            ?: @Suppress("DEPRECATION") windowManager.defaultDisplay
            ?: return
        val current = display.mode
        val fastest = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        if (window.attributes.preferredDisplayModeId != fastest.modeId ||
            window.attributes.preferredRefreshRate != fastest.refreshRate
        ) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = fastest.modeId
                preferredRefreshRate = fastest.refreshRate
            }
        }
    }

    /** Notification, shortcut or widget: the shell opens it from [AppGraph.openRequests]. */
    private fun openFrom(intent: Intent?) {
        intent ?: return
        /**
         * 用户实测（2026-11-29，#224 诊断）**点系统播放卡片没进音乐页**。
         *
         * 先确认系统到底给我们送了什么：action / data / extras 全打出来。
         * 三种可能：
         *   ① 走了 setSessionActivity 的 PendingIntent → 能拿到 EXTRA_PAGE
         *   ② 走了 launcher Intent（MAIN/LAUNCHER）→ extras 全丢，只有 action
         *   ③ 走了别的组件 → component 不同
         */
        android.util.Log.i(
            "ETKN-Open",
            "openFrom: action=${intent.action} data=${intent.data} " +
                "comp=${intent.component} flags=0x${Integer.toHexString(intent.flags)} " +
                "extras=${intent.extras?.keySet()?.joinToString()}",
        )
        val request = intent.getStringExtra(EXTRA_ITEM)?.let(OpenRequest::Title) ?: when (intent.getStringExtra(EXTRA_PAGE)) {
            PAGE_SEARCH -> OpenRequest.Search
            PAGE_DOWNLOADS -> OpenRequest.Downloads
            /** 系统播放卡片点进来（#224）：直达音乐播放页，不落在首页。 */
            PAGE_NOW_PLAYING -> OpenRequest.NowPlaying
            else -> null
        }
        request?.let(graph.openRequests::tryEmit)
    }

    companion object {
        const val EXTRA_ITEM = "xyz.etkn.mobile.ITEM"
        const val EXTRA_PAGE = "xyz.etkn.mobile.PAGE"
        const val PAGE_SEARCH = "search"
        const val PAGE_DOWNLOADS = "downloads"
        const val PAGE_NOW_PLAYING = "now_playing"
    }
}

@Composable
fun EtknRoot(graph: AppGraph) {
    // Wait for the stored preferences (a few ms) so page size and theme never flash a default.
    val stored: Settings? by graph.settings.flow.collectAsStateWithLifecycle(initialValue = null)
    val state by graph.sessions.state.collectAsStateWithLifecycle()
    val initialIsDark = remember { graph.settings.cachedIsDark() }
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val prefs = graph.settings.flow.first()
        graph.updates.setSource(prefs.updateSource)
        if (prefs.autoUpdate) graph.updates.autoCheck()
    }
    LaunchedEffect(stored?.themeMode) {
        stored?.let { graph.settings.syncThemeMirror(it.themeMode) }
    }
    // settings 一就绪立刻淡出启动页，不做任何人工等待。
    LaunchedEffect(stored != null) {
        if (stored != null) showSplash = false
    }
    val settings = stored
    Box(Modifier.fillMaxSize()) {
      if (settings != null) {
        EtknTheme(settings) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            /**
             * 用户口径（2026-11-26）**切换账号轮播图白闪的真正根因在这里**。
             *
             * 这里原来写的是 `fadeIn() togetherWith fadeOut()`：
             * 切换账号 → targetState（session.key）变化 → 整棵树淡出再淡入。
             * 淡出到中间那一刻，屏幕上所有内容（含轮播图）都是半透明的，
             * 叠在 Surface 的纯色背景上 → 视觉上就是「闪一下白」。
             * 实测录屏抓到一帧顶部大图整体泛白、图片近乎消失，就是这一帧。
             *
             * 改法：
             *  · 只在「登录态之间」切换时不做全屏淡入淡出，直接切（内容自己会变）
             *  · 只有进入/退出登录（登录页 ↔ 主界面）这种跨场景才需要淡入淡出
             */
            val target = when (val s = state) {
                is SessionState.SignedIn -> s.session.key
                SessionState.SignedOut -> "signed-out"
                SessionState.Restoring -> "restoring"
            }
            AnimatedContent(
                targetState = target,
                transitionSpec = {
                    /**
                     * 只有「登录页 ↔ 主界面」这类跨场景切换才淡入淡出；
                     * 账号 ↔ 账号、账号 ↔ 恢复中 一律瞬时切换，避免整屏闪一下。
                     */
                    val scene = { key: String -> key == "signed-out" || key == "restoring" }
                    if (scene(initialState) || scene(targetState)) {
                        fadeIn() togetherWith fadeOut()
                    } else {
                        fadeIn(animationSpec = tween(0)) togetherWith fadeOut(animationSpec = tween(0))
                    }
                },
                label = "session",
            ) { target ->
                when {
                    target == "restoring" -> LoadingState()
                    target == "signed-out" -> ConnectScreen()
                    else -> {
                        val session = (state as? SessionState.SignedIn)?.session
                        if (session != null && session.key == target) {
                            val urls = remember(session.server, session.userId) { graph.images(session) }
                            key(session.key) {
                                CompositionLocalProvider(LocalImages provides urls) { MainShell(session) }
                            }
                        } else {
                            LoadingState()
                        }
                    }
                }
            }
            UpdatePrompt()
        }
      }
      }
      AnimatedVisibility(
          visible = showSplash,
          exit = fadeOut(animationSpec = tween(200)),
      ) {
          OsmSplashOverlay(isDark = stored?.themeMode?.isDark ?: initialIsDark)
      }
    }
}

/** 风格 3 冷启动覆盖层：无框光晕 Logo + 宽字距 OSM 字标，严格跟随应用内浅色/深色主题。 */
@Composable
private fun OsmSplashOverlay(isDark: Boolean) {
    val bgColor = if (isDark) androidx.compose.ui.graphics.Color(0xFF0E1513) else androidx.compose.ui.graphics.Color(0xFFF5FBF8)
    val glowColor = if (isDark) androidx.compose.ui.graphics.Color(0xFF3E8EBF).copy(alpha = 0.24f) else androidx.compose.ui.graphics.Color(0xFF4A8EC2).copy(alpha = 0.16f)
    val logoTint = if (isDark) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color(0xFF1F6396)
    val textColor = if (isDark) androidx.compose.ui.graphics.Color(0xFFF0F5F3).copy(alpha = 0.90f) else androidx.compose.ui.graphics.Color(0xFF1B2A26).copy(alpha = 0.85f)

    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(260.dp)) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor, Color.Transparent),
                ),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(id = R.drawable.splash_logo_mark),
                contentDescription = null,
                colorFilter = ColorFilter.tint(logoTint),
                modifier = Modifier.size(76.dp),
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "OSM",
                color = textColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 6.sp,
            )
        }
    }
}
