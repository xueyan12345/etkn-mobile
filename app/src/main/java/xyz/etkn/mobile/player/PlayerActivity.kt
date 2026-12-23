package xyz.etkn.mobile.player

import androidx.core.content.ContextCompat
import android.graphics.drawable.Icon
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.app.RemoteAction
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.VideoSize
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.settings.UiScale
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.LocalImages
import xyz.etkn.mobile.ui.theme.EtknTheme
import xyz.etkn.mobile.data.diagnostics.AppLog

class PlayerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        UiScale.applyTo(this, newBase)
    }

    /** The title on screen; a new intent (singleTask: another title picked while in PiP or playing in the background) replaces it. */
    private var session by mutableStateOf<VideoSession?>(null)
    private var inPip by mutableStateOf(false)
    private var wasPlaying = false
    private var backgroundPlay = false

    /**
     * 2026-12-13 **画中画窗口底部三个按钮**。
     *
     * 修的 bug：PiP 里的「上一集 / 播放暂停 / 下一集」点了没反应，
     * 中间那个还永远显示成「▶」（明明在播）。
     *
     * 三个根因：
     * ```text
     * ① pipParams() 只设了 setAspectRatio / setAutoEnterEnabled，
     *    从没调 builder.setActions(...) —— 系统根本没收到这三个按钮的定义，
     *    画出来的是系统兜底控件，点下去没有任何接收方。
     * ② VideoPlaybackService 的 MediaSession 只在「后台播放」开关打开时才挂，
     *    默认关闭 → 没有会话可转发。
     * ③ updatePipParams() 只在 onCreate 调一次，播放状态变了不再刷新，
     *    所以中间图标停在初始的「▶」。
     * ```
     *
     * 现在用**应用内部广播**把点击送回 Activity，直接操作当前 VideoSession，
     * 不依赖 MediaSession 是否挂载。
     */
    private val pipPrevAction = "xyz.etkn.mobile.pip.PREVIOUS"
    private val pipPlayPauseAction = "xyz.etkn.mobile.pip.PLAY_PAUSE"
    private val pipNextAction = "xyz.etkn.mobile.pip.NEXT"

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                pipPrevAction -> session?.playPrevious()
                pipPlayPauseAction -> {
                    val p = session?.player ?: return
                    if (p.isPlaying) p.pause() else p.play()
                    // 立即刷新一次，别等下次状态回调（用户点完马上要看到图标变）。
                    updatePipParams()
                }
                pipNextAction -> session?.playNext()
            }
        }
    }
    private var pipReceiverRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                exitPlayer()
            }
        })
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars()
        allowOrientationOverride()

        val active = graph.sessions.current
        if (active != null) {
            startPlayer(active)
            return
        }
        if (graph.sessions.state.value !is xyz.etkn.mobile.data.session.SessionState.Restoring) {
            finish()
            return
        }
        lifecycleScope.launch {
            val settled = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                graph.sessions.state.first { it !is xyz.etkn.mobile.data.session.SessionState.Restoring }
            }
            val signedIn = (settled as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session
            if (signedIn == null) {
                finish()
                return@launch
            }
            startPlayer(signedIn)
        }
    }

    /** Starts the player once a session is available (cold start from a home-screen widget may need to wait for [graph.sessions]). */
    private fun startPlayer(active: xyz.etkn.mobile.data.session.ActiveSession) {
        if (!open(intent)) {
            finish()
            return
        }
        // 后台播放: a media session around whichever core is playing, while the setting is on.
        lifecycleScope.launch {
            val players = snapshotFlow { session }.flatMapLatest { it?.players ?: flowOf(null) }
            combine(graph.settings.flow.map { it.backgroundPlay }.distinctUntilChanged(), players) { on, player -> on to player }
                .collect { (on, player) ->
                    backgroundPlay = on
                    if (on && player != null) VideoPlaybackService.attach(this@PlayerActivity, player) else VideoPlaybackService.detach(this@PlayerActivity)
                }
        }
        val urls = graph.images(active)
        /**
         * 2026-12-13 PiP 三个按钮的接收器。
         *
         * RECEIVER_NOT_EXPORTED：只接本应用自己发的广播，
         * 配合 PendingIntent 里的 setPackage(packageName)，
         * 满足 Android 14+ 对隐式广播的要求（否则 registerReceiver 直接抛
         * SecurityException）。
         */
        if (!pipReceiverRegistered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val filter = IntentFilter().apply {
                addAction(pipPrevAction)
                addAction(pipPlayPauseAction)
                addAction(pipNextAction)
            }
            ContextCompat.registerReceiver(
                this,
                pipReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            pipReceiverRegistered = true
        }
        /**
         * 2026-12-13 **播放状态一变就刷新 PiP 参数**。
         *
         * 只订阅 `ui`（contains next / item）不够 —— 播放/暂停状态在 player 上，
         * 不在 ui 里。这里把两者合起来：
         * ```text
         * ui.next           → 「下一集」按钮是否可点
         * ui.item?.isEpisode → 「上一集」按钮是否可点
         * player.isPlaying  → 中间按钮显示播放还是暂停
         * player.videoSize  → 宽高比（原来只在 onCreate 取过一次）
         * ```
         */
        lifecycleScope.launch {
            snapshotFlow { session?.ui?.value?.next?.id to session?.ui?.value?.item?.isEpisode }
                .distinctUntilChanged()
                .collect { updatePipParams() }
        }
        lifecycleScope.launch {
            snapshotFlow { session?.player?.isPlaying == true }
                .distinctUntilChanged()
                .collect { updatePipParams() }
        }
        lifecycleScope.launch {
            snapshotFlow {
                val v = session?.player?.videoSize
                (v?.width ?: 0) to (v?.height ?: 0)
            }
                .distinctUntilChanged()
                .collect { updatePipParams() }
        }
        updatePipParams()
        setContent {
            val settings by graph.settings.flow.collectAsStateWithLifecycle(initialValue = Settings())
            EtknTheme(settings, forceDark = true) {
                CompositionLocalProvider(LocalImages provides urls) {
                    session?.let { video ->
                        key(video) {
                            PlayerScreen(
                                session = video,
                                inPip = inPip,
                                onBack = { exitPlayer() },
                                onPip = { enterPip() },
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 从桌面小组件直接拉起的播放器返回栈里没有 MainActivity，直接 finish() 会退回手机桌面。
     * 这里（widget 启动 或 当前就是任务栈根）先把首页拉起来再关掉自己，保证左上角 ← 和系统侧滑都回 OSM 首页。
     */
    private fun exitPlayer() {
        val fromWidget = intent.getBooleanExtra(PlayerLauncher.EXTRA_FROM_WIDGET, false)
        if (fromWidget || isTaskRoot) {
            startActivity(
                Intent(this, xyz.etkn.mobile.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The media notification only brings the player back to the front; a title replaces it.
        if (intent.getStringExtra(PlayerLauncher.EXTRA_ITEM) == null) return
        setIntent(intent)
        close()
        if (!open(intent)) finish()
    }

    /** Starts the title [intent] names; false when there is nothing to play. */
    private fun open(intent: Intent): Boolean {
        val itemId = intent.getStringExtra(PlayerLauncher.EXTRA_ITEM) ?: return false
        graph.music.pause()
        val video = VideoSession(this, graph, lifecycleScope)
        session = video
        /**
         * 用户口径（2026-11-27，#16）**把详情页选的音轨/字幕传给播放器**。
         *
         * 约定：-99 = 没选过（按服务端默认）；-1 = 关闭字幕；>=0 = 指定流的 Index。
         * 用 -99 而不是"不传"，是因为 Intent 的 getIntExtra 默认值也会是 0，
         * 无法区分"用户选了第 0 条"和"用户没选"。
         */
        val audioIdx = intent.getIntExtra(PlayerLauncher.EXTRA_AUDIO_INDEX, -99)
        val subIdx = intent.getIntExtra(PlayerLauncher.EXTRA_SUBTITLE_INDEX, -99)
        video.setTrackPreference(
            audioIndex = audioIdx.takeIf { it != -99 },
            subtitleIndex = subIdx.takeIf { it != -99 },
        )
        val download = intent.getLongExtra(PlayerLauncher.EXTRA_DOWNLOAD, -1L).takeIf { it >= 0 }
            ?.let { id -> graph.downloads.entries.value.firstOrNull { it.downloadId == id } }
        if (download != null) video.startOffline(download) else video.start(
            itemId = itemId,
            type = intent.getStringExtra(PlayerLauncher.EXTRA_TYPE),
            seriesId = intent.getStringExtra(PlayerLauncher.EXTRA_SERIES),
            seasonId = intent.getStringExtra(PlayerLauncher.EXTRA_SEASON),
            startMs = intent.getLongExtra(PlayerLauncher.EXTRA_START_MS, 0L),
            resume = intent.getBooleanExtra(PlayerLauncher.EXTRA_RESUME, true),
            sourceId = intent.getStringExtra(PlayerLauncher.EXTRA_SOURCE),
        )
        return true
    }

    /** Ends the current title: media session first, then its core (libmpv allows one per process). */
    private fun close() {
        VideoPlaybackService.detach(this)
        session?.release()
        session = null
        // 用户口径（2026-11-23）：退出播放/切集时把所有缓存下载一起停掉。
        // 之前 PlaybackCache 用的是 object 级常驻协程，退出后下载还在跑，
        // 用户能看到「退出播放了网速还在持续跑」。
        PlaybackCache.stopAll()
        /**
         * 2026-12-03（#362）**`VideoCache.stopPreload()` 全工程零调用**。
         *
         * `VideoCache` 的 `preloadLoop` 是独立协程（`preloadJob`），
         * 只调 `PlaybackCache.stopAll()` 停不掉它 —— 用户能看到
         * 「退出播放页了，网速还在跑」，日志里也一直有 `preload chunk / preload hold`。
         */
        xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
    }

    /**
     * 用户口径（2026-11-23）OPPO Pad Mini / 平板专项 —— 这是让旋转真正生效的关键。
     *
     * 现象：只在这台平板上点旋转毫无反应，系统一直是竖屏；手机完全正常。
     * 根因（Android 16 官方行为变更）：宽 ≥600dp 的大屏设备上，
     * 系统**默认忽略**应用发来的 requestedOrientation 请求。
     * 所以 SenPlayer / AfuseKit 这些播放器在它上面同样转不了 —— 不是我们的锅，
     * 但我们可以主动申请「允许覆盖」。
     *
     * 官方 API（API 35+）：
     *   Activity.setShouldDismissRequestedOrientation(false)
     * 意思是「别丢弃我发的方向请求」。必须在 onCreate 里、任何方向请求之前调用。
     * API < 35 没有这个限制，直接跳过。
     */
    /**
     * 用户口径（2026-11-23）OPPO Pad Mini / 平板专项。
     *
     * 现象：只在这台平板上点旋转毫无反应，系统一直竖屏；手机完全正常。
     * 根因（Android 16 大屏行为变更）：宽 ≥600dp 的应用在大屏设备上，
     * 系统默认忽略 requestedOrientation。SenPlayer / AfuseKit 同样转不了。
     *
     * 可用的真实手段（按优先级，都不存在就跳过，最后还有画面旋转兜底）：
     *  ① Activity.requestedOrientation = USER_LANDSCAPE
     *     —— 比 SCREEN_ORIENTATION_LANDSCAPE 更"强"，部分 ROM 认这个
     *  ② activity.setRequestedOrientation 之后再手动触发一次
     *     resources.updateConfiguration 不可行，但可以 adjustResize + 重设布局
     *  ③ 都无效时由 PlayerScreen 的画面级 90° 旋转兜底
     */
    /**
     * 用户口径（2026-11-23）OPPO Pad Mini 旋转专项 —— **最终方案**。
     *
     * 事实（日志 + 已证实）：
     *  · 手机正常，这台平板点旋转毫无反应，SenPlayer/AfuseKit 同样。
     *  · Android 16(API 36) 起，≤600dp 以上的大屏**默认忽略** requestedOrientation。
     *  · 画⾯旋转（graphicsLayer 90°）走不通：SurfaceView 是独立硬件层，
     *    Compose 转不动它，实测把画面转成「竖排文字」。
     *
     * 所以只能让系统重新承认方向请求。三条手段，按可用性依次尝试：
     *  ① 清单里已声明 PROPERTY_COMPAT_ALLOW_ORIENTATION_OVERRIDE（首选，系统级）
     *  ② 运行时通过反射打开「应用兼容性变更」的同类开关（部分 ROM 需要）
     *  ③ 打开 Android 的「大屏多窗口自适应」兼容模式：
     *     resizeableActivity=false + 固定方向 → 系统把窗口当固定型，不再套用大屏策略
     *
     * 全部失败也不崩：最终仍靠 requestedOrientation 走传统路径（小屏设备本来就好使）。
     */
    private fun allowOrientationOverride() {
        // Activity 里读 resources 是当前实时值（非 Compose 组合缓存），这里没问题
        val smallest = resources.configuration.smallestScreenWidthDp
        AppLog.i(
            "ETKN-Rotate",
            "init smallestWidthDp=$smallest sdk=${Build.VERSION.SDK_INT} large=${smallest >= 600}",
        )
        if (smallest < 600) return   // 不是大屏设备，系统本来就尊重方向请求

        // 手段②：反射尝试系统兼容性开关（不同 ROM 方法名不一样，逐个试，全不中就算了）
        val tried = mutableListOf<String>()
        for ((cls, method, arg) in listOf(
            Triple("android.app.Activity", "setShouldDismissRequestedOrientation", false),
            Triple("android.app.Activity", "setIgnoreOrientationRequest", false),
            Triple("android.view.WindowManager", "setIgnoreOrientationRequest", false),
        )) {
            val ok = runCatching {
                val c = Class.forName(cls)
                val m = c.getDeclaredMethod(method, Boolean::class.javaPrimitiveType)
                m.isAccessible = true
                val target: Any? = when (cls) {
                    "android.app.Activity" -> this
                    "android.view.WindowManager" -> windowManager
                    else -> null
                }
                if (target != null) { m.invoke(target, arg); true } else false
            }.getOrDefault(false)
            tried += "$cls.$method=$ok"
        }
        AppLog.i("ETKN-Rotate", "compat-switches ${tried.joinToString()}")
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val size: VideoSize = session?.player?.videoSize ?: VideoSize.UNKNOWN
        val ratio = if (size.width > 0 && size.height > 0) {
            val r = size.width.toFloat() / size.height
            Rational(size.width, size.height).takeIf { r in 0.42f..2.38f } ?: Rational(16, 9)
        } else Rational(16, 9)
        val builder = PictureInPictureParams.Builder().setAspectRatio(ratio)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(session?.player?.isPlaying == true)
            builder.setSeamlessResizeEnabled(true)
        }
        /**
         * 2026-12-13 **注册画中画底部的三个 RemoteAction**。
         *
         * 原来完全没有 setActions —— 系统画出来的是兜底控件，
         * 点下去没有接收方，所以「上一集 / 播放暂停 / 下一集」全部无效。
         *
         * ```text
         * 上一集   可点条件：当前是剧集（电影/单片没有上一集）
         *          —— 服务端没有 PreviousEpisode 接口，客户端靠拉整季列表找前一个，
         *             无法在点之前确定是否存在，所以这里只挡「不是剧集」的情况
         * 播放暂停 图标按 player.isPlaying 实时切换（暂停中显示 ▶，播放中显示 ⏸）
         * 下一集   可点条件：ui.next != null（服务端确认有下一集）
         * ```
         *
         * requestCode 必须互不相同，否则 PendingIntent 会复用同一个 Intent 的缓存。
         */
        val item = session?.ui?.value?.item
        val playing = session?.player?.isPlaying == true
        val canPrev = item?.isEpisode == true
        val canNext = session?.ui?.value?.next != null
        builder.setActions(
            listOf(
                remoteAction(
                    android.R.drawable.ic_media_previous,
                    "上一集",
                    pipPrevAction,
                    requestCode = 1,
                    enabled = canPrev,
                ),
                remoteAction(
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "暂停" else "播放",
                    pipPlayPauseAction,
                    requestCode = 2,
                    enabled = session?.player != null,
                ),
                remoteAction(
                    android.R.drawable.ic_media_next,
                    "下一集",
                    pipNextAction,
                    requestCode = 3,
                    enabled = canNext,
                ),
            ),
        )
        return builder.build()
    }

    /**
     * 2026-12-13 造一个画中画 RemoteAction。
     *
     * `setPackage(packageName)` 不能省：Android 14 起对隐式广播收得更紧，
     * 不带包名的 PendingIntent 发出去会被系统丢掉（点了毫无反应，
     * 也不报错，很难查）。配合注册时的 RECEIVER_NOT_EXPORTED 一起用。
     *
     * FLAG_IMMUTABLE 是 Android 12+ 的强制要求，FLAG_UPDATE_CURRENT
     * 让同一个 requestCode 重建时能带上新的 action 内容。
     */
    private fun remoteAction(
        iconRes: Int,
        title: String,
        action: String,
        requestCode: Int,
        enabled: Boolean,
    ): RemoteAction {
        val intent = Intent(action).setPackage(packageName)
        val pending = PendingIntent.getBroadcast(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pending).apply {
            setEnabled(enabled)
        }
    }

    fun updatePipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) pipParams()?.let { setPictureInPictureParams(it) }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) pipParams()?.let { enterPictureInPictureMode(it) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S && session?.player?.isPlaying == true) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        // 进入 PiP 的瞬间状态可能是刚变化的（比如刚暂停），这里补一次刷新。
        if (isInPictureInPictureMode) updatePipParams()
    }

    override fun onStart() {
        super.onStart()
        /**
         * 用户口径（2026-11-27，#125）**进入视频播放器时，音乐让出媒体键和系统卡片**。
         *
         * 用户原话：
         * ```
         * 「当切换到播放视频时候第一应该屏蔽蓝牙控制器对音乐的控制，可以控制视频暂停，
         *   现在我用蓝牙暂停视频暂停然后音乐就从暂停状态转为播放状态了」
         * 「播放视频时候应该把系统状态栏的那个音乐播放卡片停掉了，就是恢复到纯灰色的状态」
         * ```
         *
         * 音乐和视频各有一个 MediaSession，同时 active 时按键会串。
         * 这里在视频页进入前台时让音乐失活，媒体键就只会落到视频会话上，
         * 系统卡片也回到无播放的灰态。
         */
        xyz.etkn.mobile.music.MusicSessionHolder.yieldToVideo()
        if (wasPlaying) session?.player?.play()
    }

    override fun onPause() {
        super.onPause()
        // Release now, not in onDestroy: that can run after the next player activity has already
        // started its own core, and libmpv allows one instance per process.
        if (isFinishing) close()
    }

    override fun onStop() {
        super.onStop()
        /**
         * 用户口径（#125）**视频结束/离开后，把媒体键还给音乐**。
         *
         * 用户原话：「播放视频结束之后应该就把蓝牙对音乐的控制恢复了」
         *
         * 放在 onStop 而不是 onDestroy：PiP 和后台播放时页面也可能 stop，
         * 但那时视频会话自己还在管按键，恢复音乐由 onDestroy 负责更准确 ——
         * 见下面的 onDestroy。
         */
        val player = session?.player ?: return
        // With 后台播放 the sound goes on (the media notification controls it, so coming back
        // leaves it as it is); closing PiP or leaving the app otherwise pauses, and the progress
        // report goes out on pause.
        if (backgroundPlay && !inPip && !isFinishing) {
            wasPlaying = false
            return
        }
        wasPlaying = player.isPlaying
        player.pause()
    }

    override fun onDestroy() {
        if (pipReceiverRegistered) {
            runCatching { unregisterReceiver(pipReceiver) }
            pipReceiverRegistered = false
        }
        close()
        /** 用户口径（#125）视频彻底退出，把媒体键还给音乐。 */
        xyz.etkn.mobile.music.MusicSessionHolder.resumeFromVideo()
        super.onDestroy()
    }
}
