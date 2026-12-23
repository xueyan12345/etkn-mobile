package xyz.etkn.mobile.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.diagnostics.Diagnostics
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.cast.CastDevice
import xyz.etkn.mobile.data.downloads.DownloadEntry
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.MediaSource
import xyz.etkn.mobile.data.model.MediaStream
import xyz.etkn.mobile.data.model.TICKS_PER_MS
import xyz.etkn.mobile.data.net.bool
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.session.ActiveSession
import xyz.etkn.mobile.data.settings.DanmakuStyle
import xyz.etkn.mobile.data.settings.PlayerEngine
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.settings.SkipMode
import xyz.etkn.mobile.player.bluray.BlurayMediaSourceFactory
import xyz.etkn.mobile.player.bluray.BlurayTag
import xyz.etkn.mobile.player.bluray.DiscHint
import xyz.etkn.mobile.player.danmaku.DanmakuCue
import xyz.etkn.mobile.player.danmaku.DanmakuFeed
import xyz.etkn.mobile.player.mpv.MpvPlayer
import xyz.etkn.mobile.ui.common.userMessage
import java.util.Locale
import java.io.File

@Immutable
data class TrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val selected: Boolean,
    val stream: MediaStream? = null,
    /** 2026-12-05（字幕记忆）轨道 id：`local-<文件名>` / `ext-<index>` / 内嵌轨道的 format.id。 */
    val formatId: String? = null,
)

/** 定时关闭: after [minutes], or at the end of the current title (minutes = 0). */
enum class SleepTimer(val label: String, val minutes: Int) {
    EndOfItem("本集播完", 0), M15("15 分钟", 15), M30("30 分钟", 30), M45("45 分钟", 45), M60("60 分钟", 60), M90("90 分钟", 90),
}

/** Calibration of the shown subtitle: [ms] in effect, [saved] on the server; only the mpv core can shift. */
@Immutable
data class SubtitleOffset(val key: String, val ms: Int, val saved: Int)

@Immutable
data class SkipSegment(val kind: Kind, val startMs: Long, val endMs: Long) {
    enum class Kind { Intro, Ad, Credits }
}

@Immutable
data class VideoUi(
    val title: String = "",
    val subtitle: String = "",
    val item: Item? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val audio: List<TrackOption> = emptyList(),
    val text: List<TrackOption> = emptyList(),
    val textEnabled: Boolean = true,
    val sources: List<MediaSource> = emptyList(),
    val sourceIndex: Int = 0,
    /**
     * 2026-12-14 **这份 `sources` 属于哪一集**。
     *
     * 修的是「切集瞬间读到上一集的尺寸，把竖屏视频拧回横屏」：
     * `showItem()` 和 `sources = ...` 原本是两次独立 `_ui.update`，
     * 中间存在一个 `item` 已是新集、`sources` 还是旧集的窗口。
     * 播放器那边若在这个窗口里读 `sources[i].video.width/height`，
     * 拿到的是上一集的 1920x1080，判定成横屏。
     *
     * 有了这个字段，读取方可以先校验 `sourcesItemId == item?.id`，
     * 不相等就等播放器自己的 `onVideoSizeChanged`。
     */
    val sourcesItemId: String? = null,
    val next: Item? = null,
    val segments: List<SkipSegment> = emptyList(),
    val speed: Float = 1f,
    val skipMode: SkipMode = SkipMode.Button,
    val finished: Boolean = false,
    /** Server advertised danmaku for this playback (button shown). */
    val danmakuSupported: Boolean = false,
    /** A feed is running and the overlay should draw. */
    val danmakuOn: Boolean = false,
    val notice: String? = null,
    /** Seek thumbnails of the playing version, when the server has extracted them. */
    val previews: SeekPreviews? = null,
    /** Offset controls for the selected subtitle; null when it cannot be shifted. */
    val subtitleOffset: SubtitleOffset? = null,
    /** 2026-12-05（字幕大小 / 位置）1.0 = 与原来一致；用户拖动后持久化。 */
    val subtitleScale: Float = 1.0f,
    /** 距底百分比（0~35），MPV 换算成 sub-pos，Exo 换算成 bottomPaddingFraction。 */
    val subtitleBottomPct: Int = 5,
    val sleep: SleepTimer? = null,
    /** Name of the DLNA renderer this title was handed to. */
    val castingTo: String? = null,
    /** 用户口径（2026-11-23）：进度条要显示已缓冲区间。 */
    val bufferedPosition: Long = 0L,
    /** 用户口径（2026-11-23）：下一集已经预加载到本地（控制「下一集」按钮上的闪电小圆）。 */
    val nextPreloaded: Boolean = false,
    /** 用户口径（2026-11-23）：磁盘缓存已覆盖到的位置（毫秒），驱动进度条上的缓冲段。 */
    val cachedPosition: Long = 0L,
)

private const val TAG = "ETKN-Play"

/**
 * 用户口径（2026-11-27）**剩余多少时长就开始预加载下一集**。
 *
 * 5 分钟：足够铺好下一集「片头 + 1 分钟」，又不会太早去抢当前集带宽。
 * 这是「缓冲条到不了片尾」时的兜底 —— 保证临到片尾一定已经开始铺，
 * 不用用户把进度条拉到最末尾才触发。
 */
private const val PRELOAD_LEAD_MS = 5 * 60 * 1000L
private const val MAX_OFFSET_MS = 600_000
/** 2026-12-05（字幕大小 / 位置）偏好键，与 `SharedPreferences("etkn_player")` 对应。 */
private const val PREF_SUB_SCALE = "subtitle_scale"
private const val PREF_SUB_BOTTOM = "subtitle_bottom_pct"

/** The two video cores. */
enum class Engine(val label: String) { Exo("ExoPlayer"), Mpv("mpv") }

/**
 * Owns the video core for the player screen and talks to ETKN:
 * PlaybackInfo → direct stream → Playing / Progress (every 10 s and on state changes) / Stopped.
 * Reports run on the application scope so the final Stopped survives the activity; everything
 * else runs in the session's own scope (a child of [parent]), which [release] cancels.
 *
 * The core is chosen per source ([engineFor]): discs and HDR / Dolby Vision play on ExoPlayer,
 * which hands HDR straight to the display; everything else on mpv. A core that fails switches
 * to the other once, at the same position. Both are Media3 [Player]s, so the rest is shared.
 */
class VideoSession(
    private val context: Context,
    private val graph: AppGraph,
    parent: CoroutineScope,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val api = graph.api
    private val _player = MutableStateFlow<Player?>(null)
    /** Current core; null until the first source is known. */
    val players: StateFlow<Player?> = _player.asStateFlow()
    val player: Player? get() = _player.value
    private var engine: Engine? = null
    /**
     * 用户口径（2026-11-23）修「设置里的播放内核/解码不生效」：
     *
     * 之前这里是 `private val settings: Settings`，在 init 里
     * `runBlocking { graph.settings.flow.first() }` 读一次就定死 ——
     * 相当于播放器一创建就把当时的设置拍了个快照。
     * 于是「在设置里换内核/换解码」对正在播的这一集完全无效，
     * 甚至换集也不会重读，用户看到的永远是进播放器那一刻的旧值。
     *
     * 现在改成每次用时现读（DataStore 的 flow 里取当前值），
     * 设置一改立刻生效，不用退出播放器。
     */
    /**
     * 2026-12-03（#364）**`settings` 改为内存实时缓存，不再每次 runBlocking**。
     *
     * ## 原来的问题
     * ```kotlin
     * get() = runBlocking { graph.settings.flow.first() }
     * ```
     * 这个 getter 被 `tickCache`（每秒跑）、`playSource`、各个 onXxx 回调频繁调用，
     * 每次都在**主线程阻塞等 DataStore** 返回 ——
     * 实测表现为播放中周期性卡顿、拖进度时界面顿一下。
     *
     * ## 现在
     * 启动时同步读一次拿到初值，之后由 `init` 里的订阅持续更新，
     * getter 只读内存字段（纳秒级）。
     */
    @Volatile
    private var latestSettings: Settings = kotlinx.coroutines.runBlocking {
        runCatching { graph.settings.flow.first() }.getOrDefault(Settings())
    }

    private val settings: Settings get() = latestSettings
    private val session: ActiveSession = graph.sessions.require()

    /** 2026-12-05（字幕大小 / 位置）播放器偏好，跨集跨片共享；`_ui` 初值要用它，必须先声明。 */
    private val prefs by lazy { context.getSharedPreferences("etkn_player", android.content.Context.MODE_PRIVATE) }

    /**
     * 2026-12-05（字幕记忆）**每集记一份「上次手动选的字幕」**。
     *
     * 单独一个文件：它不是全局偏好，key 带 itemId，条目会随看的片变多而变多，
     * 和「字幕大小」那种全局设置分开存更好清理。
     */
    private val subPrefs by lazy { context.getSharedPreferences("etkn_sub_prefs", android.content.Context.MODE_PRIVATE) }

    /**
     * 2026-12-05（字幕大小 / 位置）初值从偏好读，**必须在使用 prefs 之前定义**，
     * 否则 `prefs` 的 lazy 初始化会读到尚未赋值的 context 之外的路径（此处 context 已是构造参数，安全）。
     */
    private val _ui = MutableStateFlow(
        VideoUi(
            subtitleScale = prefs.getFloat(PREF_SUB_SCALE, 1.0f),
            subtitleBottomPct = prefs.getInt(PREF_SUB_BOTTOM, 5),
        ),
    )
    val ui: StateFlow<VideoUi> = _ui.asStateFlow()

    private var item: Item? = null
    private var source: MediaSource? = null
    private var discTried = false
    /** Set after a core failed on the current source; the other core plays it. */
    private var forcedEngine: Engine? = null

    /**
     * 用户口径（2026-11-26）**「本次播放用户手动选过内核」标记**。
     *
     * 修的问题：「手动切 Exo 后 2 秒被 HDR 自动逻辑拉回 mpv」
     * 日志实证（走马上任）：12:16:53 手动→Exo，12:16:55 自动→mpv，
     * 12:16:57 手动→Exo……用户看到的就是「点了没反应」。
     *
     * 一旦用户点过按钮，本次播放内所有自动切换全部停止，
     * 直到换集（playSource 新 item）或退出播放器才重置。
     */
    private var userPickedEngineThisPlayback = false

    /**
     * 用户口径（2026-11-26）**每次起播只自动决策一次内核**。
     *
     * 防止 onTracksChanged 被多次回调时反复切核（切一次就够，
     * 反复切会让画面一直重新起播）。
     */
    private var autoPickDone = false

    /** DV 识别等待计数：轨道信息可能分两次回调才完整（见 onTracksChanged 里的说明）。 */
    private var dvSettleTicks = 0

    /**
     * 用户口径（2026-11-26）：下次创建的 mpv 是否是杜比视界源。
     * mpv 必须在 load 之前知道这件事，才能按 IPTPQc2 解析颜色。
     */
    private var pendingDvSource = false

    /**
     * 用户口径（2026-11-26）**设置里的内核选择优先级最高**。
     *
     * 实测问题：设置改成 Exo / mpv 后「完全没感觉」——因为
     *  ① engineFor 只在起播/换集时读设置，正在播的这一集不会重选
     *  ② forcedEngine（自动换核）一旦被设上会一直覆盖设置
     *  ③ 新加的「DV5 自动切 mpv」「无解码器自动切 mpv」会把手动选的 Exo 盖掉
     *
     * 现在的规则：
     *  · 设置 = Exo  → 永远 Exo，禁止任何自动换核
     *  · 设置 = Mpv  → 永远 mpv
     *  · 设置 = 自动 → 才允许「不支持的解码 / DV profile5」时自动切 mpv
     */
    private val autoSwitchAllowed: Boolean
        get() = settings.engine == PlayerEngine.Auto

    /**
     * 用户口径（2026-11-26）：把「播放内核」设置暴露成 Flow，供播放页监听。
     * 设置一变就能重选内核，不用退出播放器。
     */
    fun settingsEngineFlow(): kotlinx.coroutines.flow.Flow<PlayerEngine> =
        runCatching {
            graph.settings.flow.map { it.engine }
        }.getOrElse { kotlinx.coroutines.flow.flowOf(PlayerEngine.Auto) }

    /**
     * 2026-12-13 **手势相关设置流**（设置 → 手势操作）。
     *
     * 只挑手势那 10 个字段，其它设置变化不触发重组 ——
     * 播放器本来就每秒都在重组，不能再让无关设置参与。
     */
    fun gestureSettingsFlow(): kotlinx.coroutines.flow.Flow<Settings> =
        runCatching {
            graph.settings.flow
                .map { it }
                .distinctUntilChanged { a, b ->
                    a.gestureDoubleTap == b.gestureDoubleTap &&
                        a.doubleTapSeekSeconds == b.doubleTapSeekSeconds &&
                        a.gestureSeekDrag == b.gestureSeekDrag &&
                        a.gestureBrightness == b.gestureBrightness &&
                        a.gestureVolume == b.gestureVolume &&
                        a.gestureLongPressSpeed == b.gestureLongPressSpeed &&
                        a.gestureLongPressTopSpeed == b.gestureLongPressTopSpeed &&
                        a.gestureLongPressMidSpeed == b.gestureLongPressMidSpeed &&
                        a.gestureLongPressBottomSpeed == b.gestureLongPressBottomSpeed &&
                        a.gestureLongPressSlideSpeed == b.gestureLongPressSlideSpeed
                }
        }.getOrElse { kotlinx.coroutines.flow.flowOf(Settings()) }

    private var loadStartedAt = 0L

    /**
     * 2026-12-03（#345）**磁盘预缓存的启动延迟**。
     *
     * 起播后这段时间内只让播放器自己拉数据（`CacheDataSource`），
     * 不走 `preloadAhead` 那条「额外 400MB 下载器」，避免两条流抢带宽。
     *
     * 依据：日志里最慢一次起播 3.4 秒，加上点开、看片头，
     * 15 秒足够覆盖「刚点开」这段敏感期（实测起播 512~590ms，留了 25 倍余量）；
     * 之后用户已在正常观看，感受不到竞争。
     *
     * 用户口径（2026-12-03）：从 30 秒改成 15 秒 —— 缓存铺得早一点，
     * 又不至于插在起播最需要带宽的那几秒。
     */
    private val PRELOAD_DELAY_MS = 5_000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Tracks of the current source as last reported (the player clears them on an error). */
    private var lastTracks: Tracks = Tracks.EMPTY
    /** Formats whose decoder failed on this source; never offered again. */
    private val failedFormats = HashSet<String>()
    /** Track types whose server default is still to be applied to the current media. */
    private var pendingDefaults = emptySet<Int>()
    private var playSession = ""
    private var started = false
    private var stopped = true
    private var completedBySkip = false
    private var released = false
    /** Playing a downloaded file: nothing is asked of or reported to the server. */
    private var offline = false
    private var progressJob: Job? = null
    private var loadJob: Job? = null
    private var previewJob: Job? = null
    private var previewKey = ""
    /** 当前集的实际播放地址（含 token，仅用于缓存下载）。 */
    private var currentUrl: String? = null

    /** 复用的带 302 记忆的上游数据源工厂，避免每次 playSource 重建丢掉跳转记录。 */
    private val resolvedHttpUpstream: androidx.media3.datasource.DataSource.Factory by lazy {
        ResolvedRedirects(
            xyz.etkn.mobile.player.cache.httpFactory(
                graph.http.media,
                graph.identity.userAgent,
            ),
        )
    }

    /**
     * 2026-12-03（#369）**直链过期自动刷新的次数保护**（每集最多 2 次）。
     *
     * 115 网盘的 `.strm` 直链是带时效的，播到一半过期会返回 **403/410**。
     * 以前这种行为会走「换内核」分支（Exo → mpv），但换内核拿的还是同一条
     * 过期 URL，照样失败，用户看到的就是播到一半突然报错。
     *
     * 现在先尝试重新拉 `playbackInfo` 拿新直链，从断点续播。
     * 每集限 2 次，防止服务端一直返回坏链时无限重试。
     */
    private var urlRefreshAttempts = 0
    /**
     * 2026-12-06（切 Exo 直接失败）**SimpleCache 位置越界只重试一次**。
     *
     * 症状：Exo 报 `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE` 直接失败，
     * 因为该集的 SimpleCache 里留了长度异常的元数据。
     * 处理：清掉这一集的缓存元数据后从原进度重试一次；再失败就交给原有换核逻辑。
     */
    private var rangeRetryAttempted = false
    /** 2026-12-19：被截断的 exo_len 原地修复只尝试一次。 */
    private var rangeRepairAttempted = false
    /** 清缓存直连重试后若紧接着遇 PARSING_CONTAINER_UNSUPPORTED（常见于上游瞬时截断/无容器头），延迟再试一次再切核。 */
    private var rangeParseRetryAttempted = false
    /** 当前集资源总字节数（-1 = 未知）。 */
    private var currentLength: Long = -1L
    /**
     * 用户口径（2026-11-27）**服务端给的时长（毫秒），Exo 给不出 duration 时用它兜底**。
     *
     * 日志实证：strm 源播放时 Exo 一直返回 duration=0，
     * 导致缓存阈值、缓冲条刻度、预加载触发全部失效。
     * 而服务端的 MediaSource.runTimeTicks 里一直有这个值。
     */
    private var serverDurationMs: Long = 0L
    /** 下一集资源总字节数（-1 = 未知，预加载时现场探）。 */
    private var nextLength: Long = -1L
    /** 下一集的 (episodeId, url)，用于流水线预加载。 */
    private var nextUrl: Pair<String, String>? = null

    /**
     * 用户口径（2026-11-27，#16）**详情页选中的音轨/字幕索引**。
     *
     * null = 没选过，按服务端默认；-1 = 明确关闭字幕；>=0 = 指定那条流的 Index。
     * 由 PlayerActivity 从详情页透传进来，起播时优先于服务端默认值。
     */
    private var audioPreference: Int? = null
    private var subtitlePreference: Int? = null

    /** 供详情页/播放器 Activity 设置：播放时按用户选的音轨、字幕走。 */
    fun setTrackPreference(audioIndex: Int?, subtitleIndex: Int?) {
        audioPreference = audioIndex
        subtitlePreference = subtitleIndex
    }
    /**
     * 用户口径（2026-11-24）：下一集的片头结束位置与总时长。
     * 预加载量要用「片头结束 + 1 分钟」做下限（不受配额限制），
     * 没有片头数据时 introEndMs = -1，退回纯配额。
     */
    private var nextIntroEndMs: Long = -1L
    /** 正在取下一集直链（避免 tick 每 5 秒重复发起）。 */
    private var nextFetching = false

    /**
     * 2026-12-14 **`nextEpisode` 是否已经请求回来过。**
     *
     * 「preload skip: next 为空」原来每 tick 都可能打印，
     * 包括「还在请求中」和「从没请求过」两种情况 —— 日志不可信，
     * 排查时会被误导成「本片没有下一集」。
     * 现在只有真的请求完成且确实没有下一集时才打印。
     */
    private var nextResolved = false

    /** 缓存占用是否已记录（避免每 tick 刷屏）。 */
    private var cacheUsageLogged = false

    /** 缓冲条换算的日志计数（只打前 60 次，避免刷屏）。 */
    private var cacheCalcLogged = 0

    /** tickCache 是否已经打过首轮日志（避免刷屏）。 */
    private var tickLogged = false

    /**
     * 用户口径（2026-11-26）**当前源是否 Dolby Vision（DV profile 5 等）**。
     *
     * 平板日志实证：
     *  · 正常集：mimeType=video/hevc, codecs=hvc1.2.4.L150.90 → TextureView 正常出画
     *  · 黑屏集：mimeType=video/dolby-vision, codecs=dvhe.05.08, color=NA/NA/NA
     *            解码器 c2.qti.dv.decoder 初始化成功、进度照走，但画面出不来
     *
     * 结论：TextureView（画布旋转的必要条件）与 DV profile 5 在这台高通车机上
     * 渲染路径不兼容。遇到 DV 必须换回 SurfaceView ——
     * 代价是不能再画布旋转，但至少画面能出来（这类片源本身就是宽画幅）。
     */
    /**
     * 用户口径（2026-11-26）**DV profile 5 单独标记**。
     *
     * 谷雨 = dvhe.05.08 = profile 5（单层、无 HDR10 基础层、纯 DV）。
     * 这类片源的 SPS/VUI 里**故意不写色彩信息**（规范如此），
     * 日志实证 color=NA/NA/NA/8/8。
     * 颜色完全由 DV RPU 驱动，解码器输出 IPTPQc2 色彩空间。
     *
     * 关键：IPTPQc2 一旦被当成普通 BT709 解释 → 画面偏绿。
     * 平板上为了画布旋转走 TextureView（GPU 纹理上传），
     * 元数据在这一层丢失 → 偏绿。
     *
     * 所以 profile 5 必须走「Surface 直通」，不能用 TextureView 中间层。
     */
    private val _isDvProfile5 = MutableStateFlow(false)
    val isDvProfile5: StateFlow<Boolean> = _isDvProfile5.asStateFlow()

    private val _isDolbyVision = MutableStateFlow(false)

    /** 供 UI 读取：当前源是否为 DV（决定用 SurfaceView 还是 TextureView）。 */
    val isDolbyVision: StateFlow<Boolean> = _isDolbyVision.asStateFlow()

    /**
     * 用户口径（2026-11-26）**当前源是否为 HDR（HDR10 / HLG / PQ）**。
     *
     * 日志实证：走马上任那一集
     *   color=BT2020/Limited range/ST2084 PQ/10/10
     * 这是 HDR10（PQ 曲线，0-10000 nit）。
     * 在平板上走 TextureView 时 HDR 元数据丢失 → 按 SDR 解释 → 整体发暗发灰。
     * 手机正常是因为渲染路径不同，系统做了转换。
     *
     * 处理：HDR 片源切到 mpv 引擎（mpv 自带 tone-map，见 MpvPlayer.load）。
     */
    private val _isHdr = MutableStateFlow(false)
    val isHdr: StateFlow<Boolean> = _isHdr.asStateFlow()
    private var nextDurationMs: Long = 0L
    private var autoSkippedIntro = false
    private var autoSkippedCredits = false
    /** 2026-12-15 广告段（可多段）：已自动跳过的段 key（"start-end"）集合，每段只自动跳一次。 */
    private val autoSkippedAds = HashSet<String>()
    /** LiveChapters 轮询：只记「已应用过的 Revision」和当前 job。 */
    private var liveChaptersRev: Long = 0L
    private var liveChaptersJob: Job? = null
    /** 最近一次从 LiveChapters 拿到的章节（合并进 segments 时用）。 */
    private var liveChapters: List<xyz.etkn.mobile.data.model.Chapter> = emptyList()
    /** LiveChapters 当前对应的集 id（切集要清空上一集状态）。 */
    private var liveChaptersItemId: String? = null

    private val _danmakuStyle = MutableStateFlow(DanmakuStyle())
    val danmakuStyle: StateFlow<DanmakuStyle> = _danmakuStyle.asStateFlow()
    private val _danmakuCues = MutableStateFlow<List<DanmakuCue>>(emptyList())
    val danmakuCues: StateFlow<List<DanmakuCue>> = _danmakuCues.asStateFlow()
    /** Last server answer: null = not advertised, false = service off, true = available. */
    private var danmakuAvailable: Boolean? = null
    private var danmakuFeed: DanmakuFeed? = null

    init {
        _danmakuStyle.value = settings.danmaku
        _ui.update { it.copy(speed = settings.defaultSpeed, skipMode = settings.skipMode) }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    runCatching {
                        val exo = player as? ExoPlayer
                        val audioFormat = lastTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
                            ?.let { g -> runCatching { g.getTrackFormat(0) }.getOrNull() }
                        val videoFormat = lastTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                            ?.let { g -> runCatching { g.getTrackFormat(0) }.getOrNull() }
                        Diagnostics.record(
                            "ETKN-Audio",
                            "ready engine=${engine?.label} vol=${player?.volume} pwr=${player?.playWhenReady} " +
                                "audioSessionId=${exo?.audioSessionId} " +
                                "video=${videoFormat?.sampleMimeType}/${videoFormat?.codecs} " +
                                "audio=${audioFormat?.sampleMimeType}/${audioFormat?.codecs}/${audioFormat?.channelCount}ch/${audioFormat?.sampleRate}Hz",
                        )
                    }
                    _ui.update { it.copy(loading = false, error = null) }
                    if (!started) {
                        started = true
                        /**
                         * 2026-12-06（续播起播慢 2 秒）**首帧就绪后立刻恢复精确 seek**。
                         *
                         * 起播阶段为了不丢帧用了 PREVIOUS_SYNC（见下面 setMediaItem 前那处），
                         * 那只对「第一次定位」有效。首帧一到就换回 EXACT，
                         * 保证用户手动拖进度条、快进快退仍是精确到帧。
                         */
                        (player as? ExoPlayer)?.setSeekParameters(SeekParameters.EXACT)
                        Log.i(TAG, "ready on ${engine?.label} after ${SystemClock.elapsedRealtime() - loadStartedAt} ms")
                        report("")
                    }
                }
                Player.STATE_BUFFERING -> _ui.update { it.copy(loading = true) }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (started) report("Progress")
        }

        override fun onTracksChanged(tracks: Tracks) {
            runCatching {
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                val sb = StringBuilder("tracks audioGroups=${audio.size}")
                for (g in audio) {
                    for (i in 0 until g.length) {
                        val f = runCatching { g.getTrackFormat(i) }.getOrNull() ?: continue
                        sb.append(" | mime=${f.sampleMimeType} codecs=${f.codecs} ch=${f.channelCount} sr=${f.sampleRate} lang=${f.language} sel=${g.isTrackSelected(i)}")
                    }
                }
                Diagnostics.record("ETKN-Audio", sb.toString())
            }
            if (!tracks.isEmpty) lastTracks = tracks
            /**
             * 用户口径（2026-11-26）：识别 Dolby Vision 片源。
             * 判据（两者任一成立即算 DV）：
             *  · MIME 为 video/dolby-vision
             *  · codec 字符串以 dvhe / dvh1 开头（DV profile 5/8 都在此列）
             */
            runCatching {
                /**
                 * 用户口径（2026-11-26）**按片源类型自动选内核（这是「自动」模式的完整规则）**。
                 *
                 * 需求原文：
                 *  · 「谷雨好像只有Exo不偏色，MPV偏色」
                 *  · 「《走马上任》，这两个内核，有一个暗，有一个不暗，
                 *     我觉得这个应该也自动模式就能自动判定」
                 *  · 「我设置里选的是自动啊，它不应该自动给我判定这个剧用哪个好用吗」
                 *
                 * 三条规则（按优先级，只判断一次就定下来）：
                 *  ① 杜比视界 profile 5（dvhe.05 / dvh1.05）→ **Exo**
                 *     mpv 对这类片源色彩转换不正确（实测：Exo 颜色对、mpv 偏绿）
                 *  ② HDR10 / HLG / PQ（非 DV）→ **mpv**
                 *     走 Exo 时平板纹理视图丢 HDR 元数据 → 亮度被当 SDR → 发暗
                 *     mpv 自带 tone-map → 亮度正常
                 *  ③ 其余（SDR）→ **Exo**（性能最好，且没有色彩问题）
                 *
                 * 生效条件（严格遵守）：
                 *  · 设置必须是「自动」——手动选了 Exo 或 mpv 就完全不动
                 *  · 本次播放没有手动切换过内核 —— 用户点过按钮就尊重他的选择
                 *  · 每次起播只决策一次（recordedAutoPick 防重入）
                 */
                /**
                 * 用户口径（2026-11-27）**取视频格式时不要按 mime 过滤**。
                 *
                 * 修的 bug：原来写的是
                 *   firstOrNull { g.getTrackFormat(it).sampleMimeType != null }
                 * 也就是「只认 mime 非空的轨道」。而 msmpeg4v2 这类老编码，
                 * Exo 的提取器有时给不出 mime（日志实证：第一次 codec=msmpeg4v2，
                 * 第二次同一集变成 codec= 空）→ videoFormat=null → 判据全失效。
                 *
                 * 现在：只要这个轨道组有内容，就拿第 0 个格式，
                 * 不管 mime 有没有值。空 mime 本身就是一个「解不了」的信号。
                 */
                val videoFormat = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                    ?.let { g -> runCatching { g.getTrackFormat(0) }.getOrNull() }
                val codec = videoFormat?.codecs.orEmpty().lowercase()
                val mime = videoFormat?.sampleMimeType.orEmpty().lowercase()
                val dv5 = codec.startsWith("dvhe.05") || codec.startsWith("dvh1.05")
                val dv = dv5 || mime == "video/dolby-vision" ||
                    codec.startsWith("dvhe") || codec.startsWith("dvh1")
                val hdr = run {
                    val cs = videoFormat?.colorInfo?.colorSpace
                    val tr = videoFormat?.colorInfo?.colorTransfer
                    cs == C.COLOR_SPACE_BT2020 ||
                        tr == C.COLOR_TRANSFER_ST2084 ||
                        tr == C.COLOR_TRANSFER_HLG
                }
                if (dv5 != _isDvProfile5.value) {
                    android.util.Log.i(TAG, "DV profile5=$dv5（Exo 颜色正确 / mpv 偏绿）")
                    _isDvProfile5.value = dv5
                }
                if (dv != _isDolbyVision.value) {
                    android.util.Log.i(TAG, "dolby-vision=$dv → ${if (dv) "SurfaceView（优先出画）" else "TextureView"}")
                    _isDolbyVision.value = dv
                }
                if (hdr != _isHdr.value) {
                    android.util.Log.i(TAG, "hdr=$hdr（BT2020/PQ/HLG）")
                    _isHdr.value = hdr
                }
                /**
                 * 只有「设置=自动」且「本次没手动切过」才允许自动决策。
                 */
                /**
                 * 用户口径（2026-11-26）**「视频轨道解析不出来」必须交给 mpv**。
                 *
                 * 修的问题（日志实证 item-24861 热穴教师的合格贺礼）：
                 * ```
                 * 自动选核 → ExoPlayer（dv5=false hdr=false dv=false codec=）  ← codec 空
                 * ETKN-Player: audio id=1, mimeType=audio/mpeg              ← 只有音频！
                 * ready on ExoPlayer after 214 ms
                 * ```
                 * 这部是 msmpeg4v2 老编码，Exo 连视频轨道都没解析出来，
                 * 只认出了 mp3 音轨 → 画面全黑、进度条正常走。
                 * 之前的判断逻辑（dv5/hdr/dv）在 codec 为空时全部 false，
                 * 落到 else → 选了 Exo → 必然黑屏。
                 *
                 * 现在把「没有视频轨道」放在第一条判断：
                 *  · 有视频轨道但 codec 为空 → 同样是提取器不认识，交给 mpv
                 *  · mpv 内置 FFmpeg，msmpeg4v2 / wmv 这类老编码都能解
                 */
                val hasVideoTrack = tracks.groups.any { g ->
                    g.type == C.TRACK_TYPE_VIDEO && g.length > 0
                }
                if (!tracks.isEmpty && (!hasVideoTrack || (videoFormat != null && codec.isEmpty()))) {
                    android.util.Log.i(TAG, "无视频轨道/编码未知（hasVideo=$hasVideoTrack codec=$codec）→ 需要 mpv")
                }
                if (!tracks.isEmpty && autoSwitchAllowed && !userPickedEngineThisPlayback && !autoPickDone) {
                    /**
                     * 用户口径（2026-11-27）**Exo 能不能解这个编码，由设备能力决定，不是猜的**。
                     *
                     * 日志实证（这部 msmpeg4v2 的片子）：
                     * ```
                     * 15:55:54.292 自动选核 → ExoPlayer（codec=msmpeg4v2 hasVideo=true）
                     *              → 黑屏
                     * 15:55:58.992 手动切换内核 → mpv  → 出画
                     * ```
                     * 判据只看了「有没有视频轨道」，没看「这个编码 Exo 能不能解」，
                     * 所以 msmpeg4v2（视频轨道是有的）被判成 Exo，结果黑屏。
                     *
                     * 现在用 MediaCodecList 真实查询：设备解不了这个 mime → 直接 mpv。
                     * 这比任何白名单都准确（不同机器支持的编码不一样）。
                     */
                    val exoCanDecode = canDecode(mime)
                    /**
                     * 用户口径（2026-11-27）**轨道信息可能还没解析完，不要在第一次回调就定案**。
                     *
                     * 日志实证（同一部片，两次选核结果不同）：
                     * ```
                     * 04:03:18.260 自动选核 → mpv（hdr=true dv=false codec=hvc1.2.4.l153.90）
                     * 04:04:23.720 自动选核 → ExoPlayer（dv5=true codec=dvhe.05.08）
                     * ```
                     * 这是同一个文件（杜比视界 profile 5 的兼容层，同时带 HEVC 标识）。
                     * 第一次回调 Exo 只给出「普通 HEVC + HDR」，判成 hdr=true → 选 mpv；
                     * 第二次才拿到真正的 `dvhe.05` → 选 Exo。
                     *
                     * 后果很严重：mpv 硬解 4K HDR 时缓冲区吃满 92MB native + 216MB Java 堆
                     * → OOM 闪退（AidlBufferPool 11×97MB 从不释放）。
                     *
                     * 现在：如果这次识别出 HDR 但**还没看到 DV 标识**，
                     * 而且 codec 看起来像 HEVC/DV 兼容层（hvc1/hev1/dvhe/dvh1），
                     * 就先不定案，等下一次回调（那时 DV 元数据已经到了）。
                     * 最多等 2 次回调，之后不管怎样都定案，避免卡住不开播。
                     */
                    val looksLikeDvCompatible = codec.startsWith("hvc1") || codec.startsWith("hev1") ||
                        codec.startsWith("dvhe") || codec.startsWith("dvh1")
                    val shouldWaitForDvInfo = hdr && !dv && looksLikeDvCompatible && dvSettleTicks < 2
                    if (shouldWaitForDvInfo) {
                        dvSettleTicks++
                        android.util.Log.i(
                            TAG,
                            "自动选核暂缓（第 ${dvSettleTicks} 次）：hdr=true 但未见 DV 标识，" +
                                "codec=$codec，等轨道信息稳定",
                        )
                    } else {
                        /**
                         * 用户实测（2026-11-28，#206）**这条规则以前是反的**。
                         *
                         * ## 实证
                         *
                         * 同一部 MPEG-2 老片（version-312）：
                         * ```
                         * 自动选核 → mpv     → mpeg2_mediacodec failed → Could not open codec → 黑屏
                         * 手动切 Exo         → video decoder ffmpegLavc63.1.101-mpeg2video 5ms → 秒开
                         * ```
                         *
                         * ## 旧规则错在哪
                         *
                         * ```kotlin
                         * !exoCanDecode -> Engine.Mpv    // 「系统没硬解就交给 mpv」
                         * ```
                         * 前提是「mpv 能解 Exo 解不了的」，但事实相反：
                         * ```
                         * Exo  → 有 NextLib FFmpeg 软解兜底，MPEG-2/VC-1/WMV 全能解（实测 5ms）
                         * mpv  → 硬解这些老编码会失败，而且失败后不回退软解
                         * ```
                         * `canDecode()` 查的只是**系统硬解**，不代表 Exo 解不了。
                         *
                         * ## 新规则
                         *
                         * ```
                         * 视频轨道都没有（codec 空）  → mpv   （提取器不认，mpv 的 demuxer 更强）
                         * 杜比视界 P5                  → Exo   （mpv 偏绿）
                         * 杜比视界 其他                 → Exo
                         * HDR10 / HLG                 → mpv   （Exo 走纹理会发暗）
                         * 其余（含所有老编码）           → Exo   （有 FFmpeg 软解兜底）
                         * ```
                         * 注意：**删掉了 `!exoCanDecode -> Mpv` 这条**。
                         * 系统没硬解不再作为「换 mpv」的理由 —— Exo 自己会退到 FFmpeg 软解。
                         */
                        /**
                         * 用户口径（#211）**这里也走 CodecPolicy 同一张名单**。
                         *
                         * 之前这段和 `engineFromServerStreams` 各写一套判断，
                         * 一旦改一处忘另一处就会来回切内核。现在两处共用 `CodecPolicy.decide()`，
                         * 保证「起播前预判」和「起播后纠正」结论一致。
                         *
                         * 唯一例外：**视频轨道都没有**（提取器完全不认）时仍交给 mpv ——
                         * 那不是编码问题，是容器/封装问题，mpv 的 demuxer 更强。
                         */
                        val policy = CodecPolicy.decide(
                            codec = codec,
                            extendedType = if (dv) "DolbyVision" else null,
                            videoRange = if (hdr) "HDR" else null,
                            colorTransfer = videoFormat?.colorInfo?.colorTransfer?.let {
                                when (it) {
                                    C.COLOR_TRANSFER_ST2084 -> "smpte2084"
                                    C.COLOR_TRANSFER_HLG -> "arib-std-b67"
                                    else -> null
                                }
                            },
                        )
                        val want = when {
                            // ⓪ 视频轨道缺失 / 编码未知 → mpv（容器的锅，不是编码的锅）
                            !hasVideoTrack || (videoFormat != null && codec.isEmpty()) -> Engine.Mpv
                            policy.engine == CodecPolicy.Engine.Mpv -> Engine.Mpv
                            else -> Engine.Exo
                        }
                        autoPickDone = true
                        android.util.Log.i(
                            TAG,
                            "自动选核 → ${want.label}（dv5=$dv5 hdr=$hdr dv=$dv codec=$codec hasVideo=$hasVideoTrack）",
                        )
                        /**
                         * 记住结论：下次进这一集直接用对的内核起播，不再起播两次。
                         * （这是「走马上任起播十几秒」的根治办法）
                         */
                        item?.id?.let { EngineMemory.remember(context, it, want) }
                        if (engine != want) {
                            forcedEngine = want
                            val cur = source
                            val pos = player?.currentPosition ?: 0L
                        /**
                         * 用户口径（2026-11-27）**自动选核也要真的切过去**。
                         *
                         * 用户实证：「黑屏那个视频还是打不开，我手动切换了一下内核
                         * 才显示，自动的那个没生效」——
                         * 说明自动决策算对了（日志有「自动选核 → mpv」），
                         * 但那次切换没执行。
                         *
                         * 根因和之前手动切换那个 bug 完全一样：
                         * 切换动作被包在 main.post 里，投递没有真正跑（或跑之前
                         * source 已变），于是 forcedEngine 设了但播放器没重建。
                         *
                         * 现在：直接在回调线程调 playSource。
                         * onTracksChanged 本身就在主线程（Exo 的内部播放线程投递到
                         * 应用线程），不需要再 post 一次。
                         */
                            if (cur != null && !released) {
                                runCatching { playSource(cur, pos) }
                                    .onFailure { android.util.Log.e(TAG, "自动选核重建失败", it) }
                            } else {
                                android.util.Log.w(TAG, "自动选核跳过重建：source=${cur != null} released=$released")
                            }
                        }
                    }
                }
            }
            applyServerTracks(tracks)
            publishTracks(tracks)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            danmakuFeed?.tick()
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = source
            val position = player?.currentPosition ?: 0L
            // 用户口径（2026-11-27）：ISO 支持已移除，不再有「当成盘再试一次」的分支。
            /**
             * 2026-12-02（#345）**播放失败必须留证据**。
             *
             * 用户实测：Exo 偶发死锁（`QC2V4l2Decoder: Allocating output buffer timedout`），
             * 有时会自动切到 mpv、有时两个内核都失败，但 logcat 缓冲区一冲就没，
             * 事后完全查不到当时发生了什么。
             *
             * 这里把「哪个内核 / 什么错误码 / 卡在几分几秒 / 有无缓存」写进 logcat，
             * 用户导出日志（设置 → 关于 → 导出日志）后可以直接定位。
             */
            Log.e(
                TAG,
                "PLAYBACK_ERROR engine=${engine?.label} code=${error.errorCodeName} " +
                    "pos=${position / 1000}s dur=${(player?.duration ?: 0L) / 1000}s " +
                    "cached=${xyz.etkn.mobile.player.cache.VideoCache.usedBytes() / 1048576}MB " +
                    "item=${item?.id}",
                error,
            )
            runCatching {
                Diagnostics.record(
                    "ETKN-Audio",
                    "error engine=${engine?.label} code=${error.errorCodeName} msg=${error.message} cause=${error.cause}",
                )
            }
            Log.e(TAG, "playback error on ${engine?.label} ${error.errorCodeName}", error)
            if (engine == Engine.Exo && recoverAudio(error)) return
            /**
             * 2026-12-03（#369）**直链过期（403/410）→ 重新拉直链续播，不换内核**。
             *
             * `.strm` 播放的是 115 网盘的时效直链，长时间暂停 / 后台放很久之后
             * 再播就会过期。此时 Exo 报 `ERROR_CODE_IO_BAD_HTTP_STATUS`，
             * `cause` 是 `InvalidResponseCodeException(403/410)`。
             *
             * 换内核解决不了（mpv 拿同一串 URL 一样 403），唯一正解是
             * 重新向服务端要一次 `playbackInfo`，用新直链从当前进度接着播。
             */
            val httpCode = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)
                ?.responseCode
            val isExpiredUrl = !offline && current != null &&
                error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                (httpCode == 403 || httpCode == 410)
            /**
             * 2026-12-12 **上游提前断流（EOFException）也要先原地刷直链，别直接切核**。
             *
             * 日志实证（18:46:31~34）：快进到 pos=4330s（约 4.42GB / 总 9855MB）时，
             * 上游连续 3 次返回 `len=0 acceptRanges=null`，Exo 读 sample 抛
             * `EOFException` → `ERROR_CODE_IO_UNSPECIFIED`。
             *
             * 旧逻辑只认 403/410 才刷新直链，EOF 直接落到 `ENGINE_SWITCH` 切 mpv。
             * 但这种 EOF 多半是时效直链在长跳转位置失效，刷新一次就能续上；
             * 切内核反而丢掉当前进度、重建解码器。
             *
             * 复用 `urlRefreshAttempts`（现成的 2 次配额，`load()` 里随换集重置），
             * 不新增字段、不清缓存。真截断的文件第 3 次会自动跳过本分支，
             * 按原逻辑切核或报错。
             */
            val hasEofCause = generateSequence(error.cause) { it.cause }
                .take(6)
                .any { it is java.io.EOFException }
            val isUnexpectedEof = !offline && current != null &&
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED &&
                hasEofCause
            if ((isExpiredUrl || isUnexpectedEof) && urlRefreshAttempts < 2) {
                val activeItem = item
                if (activeItem != null) {
                    urlRefreshAttempts++
                    if (isUnexpectedEof) {
                        val sid = activeItem.id
                        if (sid.isNotBlank()) {
                            // 先停掉在跑的预加载线程，避免重试窗口写回错位分片；单次抖动走连续失败计数而非永久拉黑。
                            xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                            xyz.etkn.mobile.player.cache.VideoCache.remove(sid)
                            xyz.etkn.mobile.player.cache.VideoCache.recordPreloadFailure(sid)
                            xyz.etkn.mobile.player.cache.VideoCache.resetWrittenBytes()
                        }
                    }
                    val reason = if (isExpiredUrl) "直链过期(http=$httpCode)" else "上游提前断流(EOFException)"
                    Log.w(
                        TAG,
                        "$reason，${if (isUnexpectedEof) "已清除该集缓存并熔断预加载，" else ""}重新拉 playbackInfo 续播 " +
                            "attempt=$urlRefreshAttempts at ${position / 1000}s",
                    )
                    scope.launch {
                        val fresh = runCatching { api.playbackInfo(activeItem.id) }.getOrNull()
                        /** 优先选**同一个音视频流**（同 id），这样画质/音轨不跳。 */
                        val matched = fresh?.sources?.firstOrNull { it.id == current.id }
                            ?: fresh?.sources?.firstOrNull()
                        if (fresh != null && matched != null && !released && item?.id == activeItem.id) {
                            playSession = fresh.playSessionId
                            _ui.update { it.copy(sources = fresh.sources) }
                            playSource(matched, position)
                        } else if (!released && source === current) {
                            /** 两次都拿不到新链 → 老老实实报错，不再无限重试。 */
                            _ui.update { it.copy(loading = false, error = describe(error)) }
                        }
                    }
                    return
                }
            }
            /**
             * 2026-12-06（切 Exo 时直接失败）**缓存元数据长度异常的兜底**。
             *
             * SimpleCache 里某一集留了脏的长度元数据时，Exo 一 open 就报
             * `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE`，整集直接播放失败。
             * 这时不要急着换内核（换核也读同一份缓存），先清掉这集的缓存元数据
             * 再按当前进度重试一次；只重试一次，还失败就交给下面的换核逻辑。
             */
            if (engine == Engine.Exo &&
                error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE &&
                current != null && !rangeRepairAttempted
            ) {
                val sid = item?.id
                val cachedLen = if (!sid.isNullOrBlank()) {
                    xyz.etkn.mobile.player.cache.VideoCache.cachedContentLength(sid)
                } else {
                    -1L
                }
                if (!sid.isNullOrBlank() && currentLength > 0L && cachedLen in 1L until currentLength) {
                    rangeRepairAttempted = true
                    xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                    val repaired = xyz.etkn.mobile.player.cache.VideoCache.repairContentLength(sid, currentLength)
                    Log.w(
                        TAG,
                        "Exo 触发 IO_READ_POSITION_OUT_OF_RANGE，原地修复 exo_len 后保留缓存重试 " +
                            "item=$sid pos=${position / 1000}s oldLen=$cachedLen realLen=$currentLength repaired=$repaired",
                    )
                    val retrySource = current
                    main.post {
                        if (!released && source === retrySource) {
                            loadStartedAt = SystemClock.elapsedRealtime()
                            playSource(retrySource, position)
                        }
                    }
                    return
                }
            }

            if (engine == Engine.Exo &&
                error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE &&
                current != null && !rangeRetryAttempted
            ) {
                rangeRetryAttempted = true
                val sid = item?.id
                val cachedLen = if (!sid.isNullOrBlank()) {
                    runCatching { xyz.etkn.mobile.player.cache.VideoCache.cachedContentLength(sid) }.getOrDefault(-1L)
                } else {
                    -1L
                }
                val cachedBytes = if (!sid.isNullOrBlank()) {
                    runCatching { xyz.etkn.mobile.player.cache.VideoCache.totalCachedBytes(sid) }.getOrDefault(0L)
                } else {
                    0L
                }
                if (!sid.isNullOrBlank()) {
                    // 2026-12-19：PlayerFactory 已支持按 isPreloadDisabled(itemId) 自动旁路 SimpleCache 走 plainHttp。
                    // 触发 IO_READ_POSITION_OUT_OF_RANGE 后，立即停掉预加载并置该集旁路直连，
                    // 避免删掉几百 MB 有效缓存后又撞回同一份缓存元数据。
                    xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                    xyz.etkn.mobile.player.cache.VideoCache.disablePreloadFor(sid)
                    xyz.etkn.mobile.player.cache.VideoCache.resetWrittenBytes()
                }
                Log.w(
                    TAG,
                    "Exo 触发 IO_READ_POSITION_OUT_OF_RANGE，旁路缓存改走直连重试 " +
                        "item=$sid pos=${position / 1000}s cachedLen=$cachedLen cachedBytes=$cachedBytes",
                )
                val retrySource = current
                main.post {
                    if (!released && source === retrySource) {
                        // 2026-12-06：重试前重置计时起点
                        loadStartedAt = SystemClock.elapsedRealtime()
                        playSource(retrySource, position)
                    }
                }
                return
            }

            if (engine == Engine.Exo &&
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                rangeRetryAttempted && !rangeParseRetryAttempted &&
                current != null
            ) {
                rangeParseRetryAttempted = true
                Log.w(
                    TAG,
                    "Exo 清缓存直连重试后遇 PARSING_CONTAINER_UNSUPPORTED，延迟 800ms 再直连重试一次 " +
                        "pos=${position / 1000}s",
                )
                val retrySource = current
                main.postDelayed({
                    if (!released && source === retrySource) {
                        loadStartedAt = SystemClock.elapsedRealtime()
                        playSource(retrySource, position)
                    }
                }, 800L)
                return
            }

            // One core gave up: the other plays the same source from the same place.
            val failed = engine
            /**
             * 用户口径（2026-11-26）：手动选了内核就不许自动换。
             * 之前这里无条件换，会把用户选的 Exo/mpv 覆盖掉。
             */
            /**
             * 用户口径（2026-11-27）**这里保留 main.post，但修掉一个会吞掉切换的条件**。
             *
             * 为什么必须 post：回调返回后失败的内核才被 release，
             * 同步重建会和正在释放的实例打架。这一条是有意为之，不改。
             *
             * 但原来条件是 `forcedEngine == null`：
             *  · 自动选核已经把 forcedEngine 设成 mpv 了
             *  · 这时 Exo 报错想切 mpv → 条件不成立 → 不再动作（正确）
             *  · 但反过来说明：只要 forcedEngine 有值就完全不补救，
             *    万一 forcedEngine 指向的内核也失败，就永远不换
             *
             * 现在改成判断「failed 是否已经等于我想要的内核」：
             * 失败的就是目标内核 → 没得换（避免来回切）；
             * 失败的还不是目标 → 换过去。
             */
            val target = forcedEngine
            if (current != null && failed != null && failed != target && !discTried && autoSwitchAllowed) {
                /**
                 * 2026-12-07（mpv 报 moov atom not found）**换核前再清一次缓存元数据**。
                 *
                 * 第一次失败已经 clear 过一次，但那之后 playSource 重建了上游、
                 * SimpleCache 又把同一集写回了一份错位的长度元数据；第二次失败直接换核时
                 * mpv 走 LocalProxy 读到的还是同一份脏数据 → `moov atom not found`。
                 *
                 * 两个约束（用户审核 2026-12-07 提出）：
                 *  · sid 必须非空、且与第一次 remove 用的是同一个 key（item.id），
                 *    否则 remove("") 什么都删不到；
                 *  · 只有 IO_READ_POSITION_OUT_OF_RANGE 才清 —— 换核常见原因是解码器/格式
                 *    不支持，那种情况缓存本身是好的，删了等于白白丢进度。
                 */
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE || isUnexpectedEof) {
                    val sid = item?.id
                    if (!sid.isNullOrBlank()) {
                        xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                        xyz.etkn.mobile.player.cache.VideoCache.remove(sid)
                        xyz.etkn.mobile.player.cache.VideoCache.recordPreloadFailure(sid)
                        xyz.etkn.mobile.player.cache.VideoCache.resetWrittenBytes()
                        Log.w(TAG, "ENGINE_SWITCH 前停预载、清除错位/断流缓存元数据并记失败次数 sid=$sid eof=$isUnexpectedEof")
                    }
                }
                val other = if (failed == Engine.Exo) Engine.Mpv else Engine.Exo
                forcedEngine = other
                Log.i(
                    TAG,
                    "ENGINE_SWITCH ${failed.label} -> ${other.label} " +
                        "code=${error.errorCodeName} resumeAt=${position / 1000}s",
                )
                showNotice("已切换到 ${other.label} 内核")
                // After this callback returns: the failing core is released by the switch.
                main.post {
                    if (!released && source === current) {
                        // 2026-12-06：自动切核也算一次新的起播，重置计时起点
                        loadStartedAt = SystemClock.elapsedRealtime()
                        playSource(current, position)
                    }
                }
                return
            }
            _ui.update { it.copy(loading = false, error = describe(error)) }
        }
    }

    /**
     * 用户口径（2026-11-23）：**默认全走 ExoPlayer，播放失败才切 mpv。**
     *
     * 之前 Auto 是「HDR → Exo，其余 → mpv」，会在普通片源上直接给到 mpv。
     * 现在改成：Auto = 一律 ExoPlayer；Exo 起播失败/解码报错时，由
     * onPlayerError 里的自动换核逻辑切到 mpv（那段本来就是 Exo→Mpv，无需改）。
     * 手动在设置里选了内核仍然优先。
     */
    /**
     * 用户口径（2026-11-26）**识别到 HDR 后切到 mpv 做 tone-map**。
     *
     * 为什么不在 engineFor 里判断：那里还没解封装，拿不到 HDR 信息。
     * 所以在这里（轨道信息到位后）补一次切换。
     *
     * 安全约束：
     *  · 只在 Auto / Exo 时切（用户明确选了 mpv 就不用切，已经是了）
     *  · 防重入：切过一次就不再切，避免反复重建内核
     *  · 保留当前进度，切完从原位置继续
     */

    /**
     * 用户口径（2026-11-26）**在设置里换内核后立刻生效**。
     *
     * 之前 engineFor() 只在起播/换集时调用，设置改了当前这一集不会重选内核，
     * 用户改完回来看还是老样子 → 判定「设置压根不生效」。
     *
     * 这个方法供设置页在改完 engine 后调用：重选内核、从当前位置续播。
     */
    fun reloadEngineFromSettings() {
        if (released) return
        val cur = source ?: return
        val pos = player?.currentPosition ?: 0L
        forcedEngine = null          // 清掉自动切换留下的锁定，回到设置优先
        val wanted = engineFor(cur, disc = false)
        android.util.Log.i(TAG, "设置变更 → 重选内核=${wanted.label}（从 ${pos / 1000}s 续播）")
        main.post {
            if (!released && source === cur) playSource(cur, pos)
        }
    }

    /**
     * 用户口径（2026-11-26）**播放界面右上角「切换内核」按钮的执行入口**。
     *
     * 行为：在 ExoPlayer / mpv 之间切换，写回设置，立刻从当前位置续播。
     *
     * 为什么用「当前实际在跑的内核」判断方向，而不是读 settings.engine：
     * 设置是「自动」时，engine 字段是 Auto，按它判断会永远切到同一侧，
     * 按钮就变成只能切一次。按实际运行的内核翻转才符合直觉。
     *
     * @return 切换后要用的内核名（给 UI 立即显示，不等 Flow 回流）
     */
    fun toggleEngine(): String {
        val runningMpv = engine == Engine.Mpv
        val target = if (runningMpv) PlayerEngine.Exo else PlayerEngine.Mpv
        /**
         * 用户口径（2026-11-26）**按钮只影响当前这一集，绝不改全局设置**。
         *
         * 修的问题：用户按按钮切内核时，原实现会
         *   graph.settings.setEngine(target)
         * 直接写进 DataStore —— 于是「设置里的自动」被改成「mpv」，
         * 之后所有剧都按 mpv 走，用户再进去发现不是自动判定的了。
         *
         * 现在：
         *  · 不碰 settings（设置里仍是「自动」）
         *  · 只把本次播放锁定到目标内核
         *  · 标记 userPickedEngineThisPlayback，本次播放不再自动切
         *  · 换集/退出后自动失效，下次仍按片源类型自动判定
         */
        userPickedEngineThisPlayback = true
        autoPickDone = true
        forcedEngine = target.let { if (it == PlayerEngine.Exo) Engine.Exo else Engine.Mpv }
        /**
         * 2026-12-06：**全局设置是「自动」时，把用户这次的手动选择记进该集记忆**。
         *
         * 不记的话下次打开同一集又按 CodecPolicy 判回原内核，
         * 用户会觉得「我明明切过，怎么又变回去了」。
         * 只在 Auto 下写记忆 —— 全局锁定某个内核时，settings 本身就是权威，不需要额外记忆。
         */
        if (settings.engine == PlayerEngine.Auto) {
            val forced = forcedEngine
            item?.id?.let { id -> if (forced != null) EngineMemory.remember(context, id, forced) }
        }
        val cur = source
        val pos = player?.currentPosition ?: 0L
        android.util.Log.i(
            TAG,
            "手动切换内核 → ${target.label}（仅本次播放，从 ${pos / 1000}s 续播）" +
                " src=${cur != null} released=$released forced=$forcedEngine",
        )
        /**
         * 用户口径（2026-11-27）**切换必须真的生效（日志实证 1.5.0 点了 12 次都没切）**。
         *
         * 日志：
         * ```
         * 14:20:29.593 点击内核按钮（当前=Exo）
         * 14:20:29.593 手动切换内核 → mpv（仅本次播放，从 839s 续播）
         * 14:20:30.013 点击内核按钮（当前=Exo）   ← 还是 Exo，根本没切
         * ```
         * 打了日志但 engine 没变成 mpv，且全程没有 `ETKN-Mpv: load`
         * → 说明 main.post 里那次 playSource 没跑（被条件挡住或 post 被吞）。
         *
         * 现在改成：**主线程同步重建内核，不再包 post**。
         * 这里本来就在主线程（点击回调），不需要再 post 一次。
         */
        if (cur != null && !released) {
            // 2026-12-06：重置起播计时起点，让 `ready after Xms` 只统计这次内核的耗时
            loadStartedAt = SystemClock.elapsedRealtime()
            runCatching { playSource(cur, pos) }
                .onFailure { android.util.Log.e(TAG, "切换内核重建失败", it) }
        } else {
            android.util.Log.w(TAG, "切换内核被跳过：source=${cur != null} released=$released")
        }
        return if (target == PlayerEngine.Exo) "Exo" else "mpv"
    }

    /**
     * 用户口径（2026-11-27）**缓存上限：当前位置往后 min(字节阈值, 时长阈值)**。
     *
     * 这是「两个条件相辅相成、谁先到谁停」的唯一实现点。
     *
     * 参数都在实时变化（播放位置前进、时长要等解析），所以做成函数，
     * 每次算都用当下的真实值 —— 改设置里的 400/600/800MB 立刻生效。
     *
     * @return 允许缓存到的绝对字节位置；-1 = 目前算不出来（时长/总长未知）。
     */
    private fun computeCacheLimit(posMs: Long, durMs: Long, totalBytes: Long): Long {
        if (totalBytes <= 0) return -1L
        val bySize = settings.cacheMemoryMb.coerceIn(32, 8192).toLong() * 1024L * 1024L
        val seconds = settings.cacheMemorySeconds.coerceIn(30, 7200).toLong()

        /**
         * 用户口径（2026-11-27）**拿不到时长时也要能按字节阈值工作**。
         *
         * 日志实证：这一集 `tickCache 首次驱动 pos=562019ms dur=0ms` ——
         * Exo 对这个 strm 源一直给不出 duration。
         * 而旧实现 `if (durMs <= 0) return -1L` 直接放弃 → 阈值完全失效
         * → 缓存一路下到片尾（用户看到「根本不按 400MB 停」）。
         *
         * 现在三条路：
         *  · 有 duration → 两个阈值都参与，谁小谁生效（正常路径）
         *  · 无 duration → 只用**字节阈值**，并且按「已落盘量」估算位置偏移
         *    （字节阈值本身就是绝对量，不需要时长也能执行）
         */
        if (durMs <= 0) {
            /**
             * 无时长：位置换成字节只能用「已落盘到哪」来估。
             * 拿不到位置偏移时，就从 0 起算 —— 至少保证「整集最多缓存 bySize」，
             * 而不是完全不管。
             */
            val anchorBytes = currentCachedEndBytes()
            return (anchorBytes + bySize).coerceAtMost(totalBytes)
        }

        // 时长阈值换算成字节（按这一集的真实码率）
        val byTime = (totalBytes.toDouble() * seconds * 1000.0 / durMs.toDouble()).toLong()
        val span = minOf(bySize, byTime)            // 谁小谁生效
        // 起点 = 当前播放位置（换算成字节）
        val anchor = (totalBytes.toDouble() * posMs.coerceAtLeast(0L).toDouble() / durMs.toDouble()).toLong()
        return (anchor + span).coerceAtMost(totalBytes)
    }

    /**
     * 用户口径（2026-11-27）**无时长时的兜底：已落盘到哪个字节位置**。
     * 用 BlockStore 里真实连续的块长度反推，不依赖 duration。
     */
    private fun currentCachedEndBytes(): Long {
        val id = item?.id ?: return 0L
        if (currentLength <= 0) return 0L
        return runCatching {
            // 用官方 getCachedBytes（CacheWriter 自己统计进度用的就是它）
            xyz.etkn.mobile.player.cache.VideoCache.cachedBytesFrom(id, 0L, currentLength)
        }.getOrDefault(0L)
    }

    private fun engineFor(chosen: MediaSource, disc: Boolean): Engine {
        forcedEngine?.let { return it }
        // 用户口径（2026-11-27）：disc 恒为 false（ISO 已移除），这行留着只为兼容旧调用点。
        if (disc) return Engine.Exo
        return when (settings.engine) {
            PlayerEngine.Exo -> Engine.Exo
            PlayerEngine.Mpv -> Engine.Mpv
            /**
             * 用户口径（2026-11-26）**自动模式先查「这部片上次用的内核」**。
             *
             * 修的问题：「走马上任起播要十几二十秒」。
             *
             * 根因：起播时还没解封装，不知道片源是 HDR，
             * 所以只能先按默认给 Exo → 起播 → 识别到 HDR → 切 mpv → 再起播一次。
             * HDR 片源每次都要起播两次，两次加起来就是这个十几秒。
             *
             * 现在：上次已经识别出「这部片该用 mpv」，这次直接用 mpv 起播，
             * 一次到位，不用再切。第一次仍然会切（无法避免），之后都很快。
             */
            PlayerEngine.Auto -> {
                /**
                 * 用户口径（2026-11-28，#207）**用服务器给的编码信息在起播前就选对内核**。
                 *
                 * ## 现状（低效）
                 *
                 * ```
                 * 起播时拿不到编码 → 默认 Exo → 解析轨道 → 发现该用 mpv → 切 → 再起播
                 * ```
                 * 中间白白起了 1~2 秒，用户看到黑屏/转圈。代码注释里也承认了这点。
                 *
                 * ## 其实数据早就在手上
                 *
                 * 日志：`playback info after 128 ms` + `streams=Video:mpeg2video: Audio:ac3:`
                 * —— `playbackInfo` 的 `MediaStream` 里已经有
                 * `codec / videoRange / colorTransfer / extendedVideoType`，
                 * 只是选内核时没用它。
                 *
                 * ## 现在
                 *
                 * 优先用**上次记住的**（最准，Player 实测过）；
                 * 没有记忆就用服务器流信息预判一次，规则和 `onTracksChanged` 里的一致：
                 * ```
                 * DV profile5  → Exo
                 * HDR10 / HLG  → mpv
                 * 其余          → Exo（老编码靠 Exo 的 FFmpeg 软解）
                 * ```
                 * 这样第一次播放也能一次到位，不再「起了再切」。
                 */
                val remembered = item?.id?.let { EngineMemory.lookup(context, it) }
                val fromServer = engineFromServerStreams(chosen)
                android.util.Log.i(
                    TAG,
                    "engineFor: remembered=$remembered server=$fromServer streams=${chosen.streams.size} " +
                        "video=${chosen.streams.firstOrNull { it.type.equals("Video", true) }?.codec}",
                )
                remembered
                    ?: fromServer
                    ?: Engine.Exo
            }
        }
    }

    /**
     * 用**服务器返回的流信息**在起播前预判内核（#207）。
     *
     * 数据来源：`playbackInfo` 的 `MediaStream`（`codec / videoRange /
     * colorTransfer / extendedVideoType`），这些都是 mediainfo 已经算好的，
     * 不需要起播就能拿到。
     *
     * 规则与 `onTracksChanged` 里的一致性（两处必须同源，否则会来回切）：
     * ```
     * 杜比视界 profile 5 / 8 / 7  → Exo   （mpv 对 P5 偏绿）
     * HDR10 / HLG（PQ / arib-std-b67）→ mpv（Exo 走纹理会发暗）
     * 其余（含 mpeg2/wmv/vc1/rv40）→ Exo  （Exo 的 NextLib FFmpeg 能软解）
     * ```
     * 返回 null 表示「信息不足，别猜」—— 交给上层默认值。
     */
    private fun engineFromServerStreams(chosen: MediaSource): Engine? {
        val video = chosen.streams.firstOrNull { it.type.equals("Video", true) } ?: return null
        /**
         * 用户口径（#211）**统一走 CodecPolicy 名单**，不再各处各写一套 if。
         *
         * 名单在 `player/CodecPolicy.kt`，含 40+ 种编码（库里实有 15 种 + 预留），
         * 每条都标了数据来源。这里只负责把服务器字段喂进去。
         */
        val choice = CodecPolicy.decide(
            codec = video.codec,
            extendedType = video.extendedVideoType,
            videoRange = video.videoRange,
            colorTransfer = video.colorTransfer,
        )
        android.util.Log.i(
            TAG,
            "服务器预判 → ${choice.engine}（${choice.reason} codec=${video.codec} " +
                "dv=${video.extendedVideoType} range=${video.videoRange}）",
        )
        return when (choice.engine) {
            CodecPolicy.Engine.Exo -> Engine.Exo
            CodecPolicy.Engine.Mpv -> Engine.Mpv
        }
    }


    /** Swaps cores only when the wanted one differs; an mpv that cannot start falls back to ExoPlayer. */
    /**
     * 用户口径（2026-11-27）**统一创建 Exo 播放器，并把「当前这一集」的缓存上下文传下去**。
     *
     * 缓存数据源需要知道 itemId（决定读写哪个缓存目录）和总字节数
     * （决定最后一块多长）。这两个值会随换集变化，所以传回调而不是值。
     */
    private fun videoPlayer(): Player =
        PlayerFactory.video(
            context = context,
            client = graph.http.media,
            userAgent = graph.identity.userAgent,
            decoder = settings.decoder,
            settings = settings,
            cacheItemId = { item?.id ?: "" },
            cacheTotalBytes = { currentLength },
            cacheDurationMs = { player?.duration?.coerceAtLeast(0L) ?: 0L },
            cachePositionMs = { player?.currentPosition?.coerceAtLeast(0L) ?: 0L },
            // 2026-12-05：字幕偏移交给渲染层，下一帧立即生效，不再重载媒体
            subtitleOffsetMs = { _ui.value.subtitleOffset?.ms ?: 0 },
        )

    private fun ensurePlayer(wanted: Engine): Player {
        val existing = _player.value
        if (existing != null && engine == wanted) return existing
        // 2026-12-06：倍速以 UI 状态为准 —— 长按倍速期间切内核时，
        // 不能把上一刻的临时 2.0× 当成用户偏好带过来（会永久卡在倍速）。
        val speed = _ui.value.speed
        if (existing != null) {
            closeDanmaku()
            existing.removeListener(listener)
            existing.release()
        }
        val created: Pair<Engine, Player> = if (wanted == Engine.Mpv) {
            runCatching {
                /**
                 * 用户口径（2026-11-26）：**DV 标记必须走构造参数**。
                 *
                 * mpv 的 init 里会立刻 configure() 设置 hwdec，
                 * 而 DV 源必须软解（硬解拿不到杜比 RPU 元数据 → 偏色）。
                 * 事后赋值的话 configure 早就跑完，软解设置无效。
                 */
                Engine.Mpv to (
                    MpvPlayer(
                        context = context,
                        userAgent = graph.identity.userAgent,
                        decoder = settings.decoder,
                        languages = PlayerFactory.preferredLanguages().toList(),
                        isDolbyVisionSource = pendingDvSource,
                    ) as Player
                    )
            }
                .onFailure { Log.e(TAG, "mpv unavailable", it) }
                .getOrNull()
                ?: (Engine.Exo to videoPlayer())
        } else {
            Engine.Exo to videoPlayer()
        }
        engine = created.first
        val next = created.second
        // 2026-12-05（字幕大小 / 位置）：新建的 mpv 立即套用用户偏好，不用等下一次拖动
        if (next is MpvPlayer) {
            runCatching { next.setSubtitleStyle(_ui.value.subtitleScale, _ui.value.subtitleBottomPct) }
                .onFailure { Log.e(TAG, "应用字幕样式失败", it) }
        }
        next.setPlaybackSpeed(speed)
        next.addListener(listener)
        _player.value = next
        return next
    }

    init {
        /**
         * 2026-12-03（#364）**持续把最新设置缓存到内存**（见 `latestSettings` 的说明）。
         * 这里不加 `distinctUntilChanged` —— 任何字段变化都要更新，
         * 因为 `settings` 被十几处读取，不能只关心弹幕那一个字段。
         */
        scope.launch {
            graph.settings.flow.collect { latestSettings = it }
        }
        scope.launch {
            graph.settings.flow.map { it.danmaku }.distinctUntilChanged().collect { style ->
                _danmakuStyle.value = style
                applyDanmaku()
            }
        }
        /**
         * 2026-12-13 **跳过片头模式（SkipMode）实时跟随设置**。
         *
         * `_ui` 里的 skipMode 原来只在 `init` 里用一次快照写入，
         * 之后改设置（按钮 → 自动跳过）对正在播的这一集不生效，
         * 得退出播放器重进才认。
         *
         * 现在订阅 settings 流，值变了就同步进 `_ui`；
         * 相同则原样返回，避免无谓的状态发射触发重组。
         */
        scope.launch {
            graph.settings.flow.map { it.skipMode }.distinctUntilChanged().collect { mode ->
                _ui.update { if (it.skipMode == mode) it else it.copy(skipMode = mode) }
            }
        }
    }

    // ---------- Loading ----------

    /** Plays a finished download from disk with its saved tracks and chapters. */
    fun startOffline(entry: DownloadEntry, startMs: Long = 0L) {
        offline = true
        val source = entry.offlineSource()
        showItem(entry.offlineItem())
        _ui.update { it.copy(sources = listOf(source), sourceIndex = 0, sourcesItemId = item?.id, loading = true, error = null) }
        playSource(source, startMs)
    }

    fun start(itemId: String, type: String?, seriesId: String?, seasonId: String?, startMs: Long, resume: Boolean, sourceId: String?) {
        runCatching {
            Diagnostics.record(
                "ETKN-Audio",
                "start item=$itemId type=$type startMs=$startMs resume=$resume engine=${engine?.label ?: "?"}",
            )
        }
        loadJob?.cancel()
        loadJob = scope.launch {
            try {
                var targetId = itemId
                var position = startMs
                var known: Item? = null
                if ((type == "Series" || type == "Season") && seriesId != null) {
                    val target = api.playbackTarget(seriesId, if (type == "Season") seasonId ?: itemId else null)
                        ?: api.episodePage(seriesId, if (type == "Season") seasonId ?: itemId else null, start = 0, limit = 1).items.firstOrNull()
                        ?: throw IllegalStateException("没有可播放的剧集")
                    targetId = target.id
                    position = if (resume && !target.userData.played) target.positionMs else 0
                    known = target
                }
                load(targetId, position, sourceId, known)
            } catch (error: Exception) {
                _ui.update { it.copy(loading = false, error = error.message ?: "无法开始播放") }
            }
        }
    }

    /**
     * Playback starts as soon as PlaybackInfo is in (usually already requested when Play was
     * tapped); the full item only refines the title and chapters, so it never holds the stream.
     */
    private suspend fun load(itemId: String, startMs: Long, sourceId: String?, known: Item? = null) = coroutineScope {
        stopReporting()
        /** 2026-12-03（#369）换集/换源就重置直链刷新计数（每集独立配额）。 */
        urlRefreshAttempts = 0
        // 2026-12-06：换集/换源同样重置「越界重试」配额，避免上一集用掉后新集没机会重试
        rangeRetryAttempted = false
        rangeParseRetryAttempted = false
        rangeRepairAttempted = false
        xyz.etkn.mobile.player.cache.VideoCache.enablePreloadFor(itemId)
        loadStartedAt = SystemClock.elapsedRealtime()
        // 2026-12-15：换集先清掉上一集的 LiveChapters（广告段不能串集）
        stopLiveChaptersPolling()
        _ui.update { it.copy(loading = true, error = null, next = null, segments = emptyList()) }
        val handoff = PlaybackPrefetch.take(itemId)
        // Never fails the load: a missing detail only leaves the tapped item's fields on screen.
        val detail = async { runCatching { api.item(itemId, EtknApi.DETAIL_FIELDS) }.getOrNull() ?: runCatching { api.item(itemId) }.getOrNull() }

        /**
         * 用户口径（2026-11-23）起播提速：**有缓存就先播缓存，播放的同时再请求网络**。
         *
         * 缓存 key 已改成 itemId（不再依赖直链 URL），所以这里能纯本地判断：
         *  · 命中完整缓存 → 立刻用 file:// 起播，同时后台继续请求 PlaybackInfo
         *    （用于拿下一集、进度上报、断点续传；播完这段缓存还能无缝接网络）
         *  · 没命中 → 照原路径等接口
         */
        val localFile = PlaybackCache.localFileById(graph.app, itemId)
        /**
         * 2026-12-14 **续播优先读本地缓存（SimpleCache）**。
         *
         * ## 修的问题
         *
         * 缓存在 2026-12 已全量搬到 `SimpleCache`（`filesDir/videocache`），
         * 而这条起播路径只查老目录 `cacheDir/mediafiles/`（恒为空）——
         * 整集明明已缓存在本地，续播还是从头走网络。
         *
         * ## 现在
         *
         * 先确保缓存实例已初始化（`get` 幂等，只开一次），
         * 若整集完整则走「占位 URI + CacheDataSource」零网络起播：
         * ```text
         * https://cache.local/<itemId>  +  setCustomCacheKey(itemId)
         * ```
         * `CacheDataSource` 会 100% 命中 SimpleCache，一个字节都不出网；
         * 同时后台照旧拉 playbackInfo 与 loadNext，供进度上报与下一集用。
         */
        val cacheMaxForProbe = settings.cacheDiskGb.coerceIn(0, 200).toLong() * 1024L * 1024L * 1024L
        if (cacheMaxForProbe > 0L) {
            runCatching { xyz.etkn.mobile.player.cache.VideoCache.get(graph.app, cacheMaxForProbe) }
        }
        val simpleComplete = cacheMaxForProbe > 0L && runCatching {
            xyz.etkn.mobile.player.cache.VideoCache.isCompleteCached(itemId)
        }.getOrDefault(false)
        // 2026-12-17：只要最终内核是 MPV（手动选 MPV、继承上一集 forcedEngine=Mpv、
        // 或 Auto 模式下 EngineMemory 记住了 MPV），都不能走 Exo 专用的占位 URI
        // （https://cache.local/<id>，MPV/libcurl 不认，会报 Could not resolve hostname）。
        // 直接跳过 simple-cache 分支，走正常 playSource 用真实直链起播 MPV。
        val rememberedMpv = settings.engine == PlayerEngine.Auto &&
            EngineMemory.lookup(context, itemId) == Engine.Mpv
        val simpleEngine = engineForLocal()
        if (simpleComplete && !offline && localFile == null && !rememberedMpv && simpleEngine == Engine.Exo) {
            val baseItem = (handoff?.item ?: known ?: detail.await())?.takeIf { it.id == itemId }
            if (baseItem != null) {
                android.util.Log.i(
                    TAG,
                    "cache-first(simple) after ${SystemClock.elapsedRealtime() - loadStartedAt} ms " +
                        "bytes=${xyz.etkn.mobile.player.cache.VideoCache.totalCachedBytes(itemId)}",
                )
                showItem(baseItem)
                playFromSimpleCache(baseItem, startMs)
                applyDanmaku()
                scope.launch {
                    runCatching {
                        val late = handoff?.info?.let { it.await() } ?: api.playbackInfo(itemId)
                        /**
                         * 2026-12-14 后台补请求可能在**切集之后**才返回：
                         * 若当前已经播到别的集，这份 sources 属于旧集，绝不能写回
                         * （否则 `server-size` 会按旧集尺寸改方向）。
                         */
                        if (item?.id != itemId) {
                            android.util.Log.i(
                                "ETKN-Rotate",
                                "late sources 丢弃：属于 $itemId，当前已切到 ${item?.id}",
                            )
                        } else if (late.sources.isNotEmpty()) {
                            val firstSource = late.sources.first()
                            playSession = late.playSessionId
                            danmakuAvailable = late.danmakuAvailable
                            val url = runCatching {
                                PlaybackAddress.resolve(firstSource, session.server, session.token, session.userId)
                            }.getOrNull()
                            if (url != null) PlaybackCache.rememberUrl(itemId, url)
                            // 2026-12-16：后台补拉到的源写回 this.source，
                            // 否则 seekTo 里 cur 恒为 null，Exo 不可拖动时自动切 MPV 的分支永远进不去。
                            if (source == null) source = firstSource
                            _ui.update { it.copy(sources = late.sources, sourceIndex = 0, sourcesItemId = itemId) }

                            // 2026-12-19：补齐 currentUrl / currentLength / serverDurationMs 并登记 upstream，
                            // 否则 tickCache() 会因 currentUrl == null 一直提前返回，导致网速为 0、缓冲条不涨。
                            if (url != null) {
                                currentUrl = url
                                val realSize = firstSource.size ?: -1L
                                if (realSize > 0L) currentLength = realSize
                                val durMs = firstSource.runTimeTicks.takeIf { it > 0L }?.div(TICKS_PER_MS) ?: 0L
                                if (durMs > 0L) serverDurationMs = durMs
                                if (cacheMaxForProbe > 0L) {
                                    xyz.etkn.mobile.player.cache.VideoCache.rememberUpstream(
                                        ResolvedRedirects(
                                            xyz.etkn.mobile.player.cache.httpFactory(
                                                graph.http.media,
                                                graph.identity.userAgent,
                                            ),
                                        ),
                                    )
                                }
                                // 2026-12-19：若服务端真实长度大于 SimpleCache 当前已缓存字节数，说明磁盘里
                                // 存的是旧版本残缺元数据（误判为 isCompleteCached）。此时不能继续死守
                                // https://cache.local/<itemId> 占位地址，否则拖动越界会触发
                                // ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE 并清空已缓存的数百 MB。
                                // 直接切回 playSource() 保留现有分片并续下缺失部分。
                                val cachedBytesNow = runCatching {
                                    xyz.etkn.mobile.player.cache.VideoCache.totalCachedBytes(itemId)
                                }.getOrDefault(0L)
                                if (realSize > 0L && cachedBytesNow < realSize) {
                                    val resumePos = (player?.currentPosition ?: startMs).coerceAtLeast(0L)
                                    android.util.Log.w(
                                        TAG,
                                        "simple-cache 实测不完整：item=$itemId cached=$cachedBytesNow real=$realSize，切回真实地址续传 pos=${resumePos}ms",
                                    )
                                    playSource(firstSource, resumePos)
                                }
                            }
                        }
                        runCatching { loadNext(baseItem.id) }
                    }
                }
                return@coroutineScope
            }
        }
        if (localFile != null && !offline) {
            val baseItem = (handoff?.item ?: known ?: detail.await())?.takeIf { it.id == itemId }
            if (baseItem != null) {
                android.util.Log.i(
                    TAG,
                    "cache-first after ${SystemClock.elapsedRealtime() - loadStartedAt} ms " +
                        "size=${localFile.length()}",
                )
                showItem(baseItem)
                // 本地起播：不需要 PlaybackInfo
                playLocalFile(baseItem, localFile, startMs)
                applyDanmaku()
                // 后台补请求：拿下一集 + 记住直链，供续传与预加载
                scope.launch {
                    runCatching {
                        val late = handoff?.info?.let { it.await() } ?: api.playbackInfo(itemId)
                        /**
                         * 2026-12-14 后台补请求可能在**切集之后**才返回：
                         * 若当前已经播到别的集，这份 sources 属于旧集，绝不能写回
                         * （否则 `server-size` 会按旧集尺寸改方向）。
                         */
                        if (item?.id != itemId) {
                            android.util.Log.i(
                                "ETKN-Rotate",
                                "late sources 丢弃：属于 $itemId，当前已切到 ${item?.id}",
                            )
                        } else if (late.sources.isNotEmpty()) {
                            playSession = late.playSessionId
                            danmakuAvailable = late.danmakuAvailable
                            val url = runCatching {
                                PlaybackAddress.resolve(late.sources.first(), session.server, session.token, session.userId)
                            }.getOrNull()
                            if (url != null) PlaybackCache.rememberUrl(itemId, url)
                            // 2026-12-16：后台补拉到的源写回 this.source，
                            // 否则 seekTo 里 cur 恒为 null，Exo 不可拖动时自动切 MPV 的分支永远进不去。
                            if (source == null) source = late.sources.first()
                            _ui.update { it.copy(sources = late.sources, sourceIndex = 0, sourcesItemId = itemId) }
                        }
                        runCatching { loadNext(baseItem.id) }
                    }
                }
                return@coroutineScope
            }
        }

        val info = handoff?.info?.let { runCatching { it.await() }.getOrNull() } ?: api.playbackInfo(itemId)
        if (info.sources.isEmpty()) throw IllegalStateException("暂无可播放版本")
        val index = sourceId?.let { id -> info.sources.indexOfFirst { it.id == id }.takeIf { it >= 0 } } ?: 0
        val base = (handoff?.item ?: known)?.takeIf { it.id == itemId } ?: detail.await() ?: throw IllegalStateException("无法读取条目")
        Log.i(TAG, "playback info after ${SystemClock.elapsedRealtime() - loadStartedAt} ms (prefetched=${handoff != null})")
        playSession = info.playSessionId
        closeDanmaku()
        danmakuAvailable = info.danmakuAvailable
        showItem(base)
        _ui.update { it.copy(sources = info.sources, sourceIndex = index, sourcesItemId = itemId) }
        playSource(info.sources[index], startMs)
        applyDanmaku()
        /**
         * 用户口径（2026-11-27）**不管什么类型都试着取下一集**。
         *
         * 修的 bug（日志实证：103 条 isNextReady 全是 next=null，预加载从没启动）：
         * 原来只在 `base.isEpisode` 时才调 loadNext。
         * 但通过 strm / version 形式进入播放时，base 可能是 Series 或 Movie，
         * 于是 loadNext 从不调用 → next 永远 null → startNextIfIdle 第一行就 return
         * → 预加载和小气泡永远不会出现。
         *
         * 现在：无条件尝试。nextEpisode 接口本身就是「有下一集就返回，没有就 null」，
         * 所以对电影调用也无害（返回 null，什么都不做）。
         */
        loadNext(base.id)
        val full = detail.await()
        if (full != null && item?.id == full.id && full !== base) {
            showItem(full)
            source?.let { src ->
                // 2026-12-15：把 LiveChapters 已拿到的章节也合并进来（否则 detail 晚到会把广告段盖掉）
                val merged = (src.chapters.ifEmpty { full.chapters } + liveChapters)
                    .distinctBy { it.markerType to it.startTicks }
                val segs = segments(merged, src.runTimeTicks / TICKS_PER_MS)
                // 用户口径（2026-11-23）：续播点已经越过片头结束点才标记「已跳过」，
                // 落在片头内部时仍然要跳。
                val introEnd = segs.firstOrNull { it.kind == SkipSegment.Kind.Intro }?.endMs
                if (introEnd != null && startMs >= introEnd) autoSkippedIntro = true
                _ui.update { it.copy(segments = segs) }
            }
        }
    }

    private fun showItem(value: Item) {
        item = value
        _ui.update {
            it.copy(
                item = value,
                title = if (value.isEpisode) value.seriesName ?: value.name else value.name,
                subtitle = if (value.isEpisode) listOfNotNull(value.episodeCode, value.name).joinToString("  ") else value.productionYear?.toString().orEmpty(),
            )
        }
    }

    /**
     * 用户口径（2026-11-27）**不再支持 ISO 蓝光盘播放**。
     *
     * 用户明确表示没有 ISO 片源，且盘播放牵扯 libbluray、盘内标题/章节、
     * DV p7→p8.1 蓝光路径，会让缓存代理多一条完全不同的分支。
     * 去掉之后所有片源只剩「普通视频流」一种形态，缓存数据源只处理 Range 请求。
     *
     * [disc] 参数保留但恒为 false（外部还有调用点），蓝光相关类文件不删，
     * 万一以后要用重新接回来即可。
     */
    private fun playSource(chosen: MediaSource, startMs: Long, disc: Boolean = false) {
        val current = item ?: return
        if (source !== chosen) {
            /**
             * 2026-12-03（#362）**切集时必须先停掉上一集的缓存任务**。
             *
             * 两个问题：
             * ```text
             * ① VideoCache 的 preloadLoop 是按 itemId 跑的独立协程，
             *    PlaybackCache.stopAll() 停不掉它 → 切集后上一集还在后台下。
             * ② 上一集的「下一集预加载」协程如果还活着，
             *    可能和新一集同时对同一个 itemId 写 SimpleCache → 双写报错。
             * ```
             * 顺序：先停预载，再停 PlaybackCache，最后才动播放器。
             */
            runCatching {
                xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                PlaybackCache.stopAll()
            }
            discTried = false
            failedFormats.clear()
            lastTracks = Tracks.EMPTY
            /**
             * 用户口径（2026-11-26）**这里不能无条件清 forcedEngine**。
             *
             * 修的问题：「点切换内核没反应」（老片黑屏时尤其明显）。
             *
             * 根因：toggleEngine() 先设 forcedEngine=目标内核，再调 playSource()；
             * 而 playSource 进来第一件事就是把 forcedEngine 清成 null
             * → 目标内核设置当场被抹掉 → ensurePlayer 又按 engineFor 选回原来那个
             * → 用户看到的就是「点了没反应」。
             *
             * 现在：只有在「不是用户手动切换」的情况下才清
             * （用户手动切换时 userPickedEngineThisPlayback=true，保留 forcedEngine）。
             */
            if (!userPickedEngineThisPlayback) {
                // 非手动切换（自动决策 / 换集）→ 清掉上一轮的锁定
                forcedEngine = null
            }
            /**
             * 用户口径（2026-11-26）**换片源 = 重新按片源类型自动判定内核**。
             *
             * 这里重置两个标记，语义是「新的一集/新的一部，重新决策」：
             *  · autoPickDone：允许 onTracksChanged 再决策一次
             *  · userPickedEngineThisPlayback：
             *    上一集手动切过 mpv，不代表这一集也要 mpv。
             *    用户要的是「自动模式下每部剧都自动选最合适的」，
             *    所以手动选择的作用域就是「当前这一集」。
             */
            autoPickDone = false
            dvSettleTicks = 0
            userPickedEngineThisPlayback = false
        }
        // New media in the player (new source or the other core): its tracks start from the server's defaults again.
        pendingDefaults = setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)
        source = chosen
        discTried = discTried || disc
        /**
         * **判定只做一次**（2026-12-01 重做）。
         *
         * ## 日志证据（用户实测，同一集 80ms 内被判了两次）
         * ```
         * 12:18:16.864  playback info after 57 ms
         * 12:18:16.864  服务器预判 → Mpv（HDR10）      ← engineFor 内部判第 1 次
         * 12:18:16.873  engine=mpv proxy ...           ← 起了 mpv
         * 12:18:16.944  服务器预判 → Mpv（HDR10）      ← engineFromServerStreams 又判
         * 12:18:16.948  engine=ExoPlayer direct url    ← 结果用了 Exo，mpv 白起
         * 12:18:18.332  ready on ExoPlayer after 1525 ms
         * ```
         *
         * ## 根因
         * 这里有两处各自调用了 `engineFromServerStreams(chosen)`：
         * ```
         * ① engineFor(chosen, disc)              → 内部调一次
         * ② autoPickDone = engineFromServerStreams(chosen) != null  → 又调一次
         * ```
         * 两次结果本该一样，但中间夹着 `ensurePlayer` 引发的一系列状态变化，
         * 最终出现「先按 MPV 建好播放器，紧接着又按 Exo 重建」。
         *
         * ## 现在
         * 只判一次，结果同时用于「选内核」和「是否已定稿」。
         */
        val serverGuess = if (disc) null else engineFromServerStreams(chosen)
        val rememberedNow = item?.id?.let { EngineMemory.lookup(context, it) }
        /**
         * 2026-12-03（#362）**用户手动选的内核必须优先于 CodecPolicy 预判**。
         *
         * ## 原来的 bug
         * ```kotlin
         * val pickedEngine = forcedEngine ?: serverGuess ?: settings.engine.let { ... }
         * ```
         * `serverGuess`（CodecPolicy 按片源猜的）排在 `settings.engine` **前面** ——
         * 用户在设置里明确选了「仅 Exo」或「仅 MPV」，只要 CodecPolicy 能猜出结果，
         * 用户的选择就被无条件覆盖。表现为「设置里选了 MPV，播出来还是 Exo」。
         *
         * ## 而且 `rememberedNow` 当时没参与选择
         * 上面只把它用来置 `autoPickDone`，从没用它决定 `pickedEngine` ——
         * 「上次这部片用 mpv 播得好」这个记忆等于白记。
         *
         * ## 现在的优先级（与 `engineFor()` 对齐）
         * ```text
         * ① forcedEngine          片内手动切换，最高优先
         * ② settings.engine != Auto 用户设置（Exo / Mpv），压过预判
         * ③ Auto → rememberedNow ?: serverGuess ?: Exo
         * ```
         */
        val pickedEngine: Engine = when {
            forcedEngine != null -> forcedEngine!!
            settings.engine == PlayerEngine.Exo -> Engine.Exo
            settings.engine == PlayerEngine.Mpv -> Engine.Mpv
            else -> rememberedNow ?: serverGuess ?: Engine.Exo
        }
        autoPickDone = (forcedEngine != null) || (rememberedNow != null) || (serverGuess != null)
        android.util.Log.i(
            TAG,
            "playSource: 判定=$pickedEngine 已定稿=$autoPickDone " +
                "(remembered=$rememberedNow server=$serverGuess forced=$forcedEngine)",
        )
        /**
         * 用户实测（2026-11-28，#214）**起播慢：先选 mpv 再切 Exo，多起了一次**。
         *
         * ## 日志时序
         *
         * ```
         * 20:15:10.766  自动选核 → mpv            ← 第一次起播（错）
         * 20:15:11.772  手动切换 → ExoPlayer      ← 1 秒后用户手动切的
         * 20:15:13.412  video decoder 就绪        ← 才出画
         * ```
         *
         * ## 根因
         *
         * `engineFor()` 里已经用**服务器给的编码信息**预判出该用 Exo
         * （`engineFromServerStreams`），但紧接着这里：
         * ```kotlin
         * autoPickDone = false   // 允许 onTracksChanged 再决策一次
         * ```
         * 于是 `onTracksChanged` 又按老逻辑判了一遍，**把预判结果覆盖成 mpv**。
         *
         * ## 现在
         *
         * 如果这次引擎是**从服务器信息推出来的**（不是"没有信息、默认 Exo"），
         * 就直接把 `autoPickDone` 置 true —— 告诉后面的 `onTracksChanged`
         * 「已经定过了，别再改」。这样只起一次播放器，省掉一次重建。
         *
         * 只有服务器信息确实不足（`engineFromServerStreams` 返回 null）时，
         * 才保留 `autoPickDone = false`，让轨道解析后再判一次。
         */
        val player = ensurePlayer(pickedEngine)
        // 2026-12-06：切集/切内核后显式回到用户设定的倍速，避免把长按中的临时倍速带过去
        runCatching { player.setPlaybackSpeed(_ui.value.speed) }
        started = false
        stopped = false
        completedBySkip = false
        trimmedThisItem = false
        // 用户口径（2026-11-23）：原来是 startMs > 0 就标记「已跳过」，
        // 结果续播点落在片头内部时永远不跳。改成「续播点已越过片头结束点」才算跳过。
        // 注意此时 segments 还没算出来，先置 false，等 segments 生成后再判断。
        autoSkippedIntro = false
        autoSkippedCredits = false
        autoSkippedAds.clear()
        val url = PlaybackAddress.resolve(chosen, session.server, session.token, session.userId)
        /**
         * 用户口径（2026-11-23）：mpv 走本地文件缓存。
         *
         * mpv 不认 Media3 的 CacheDataSource，所以给它一个真实的本地文件：
         *  · 这一集已经完整缓存过 → 直接把本地路径交给 mpv，完全不发网络请求
         *  · 没缓存过 → 保持走网络（边播边缓存由 Exo 那边负责；mpv 只能靠预加载写文件）
         *
         * 只有普通视频走这条路；蓝光 ISO（disc）必须走 libbluray，不能替换成本地文件。
         */
        // 用户口径（2026-11-23）：记下当前集地址与总长，供缓存流水线使用。
        // 换集时把「下一集直链」清掉，避免沿用上一集的。
        currentUrl = url
        currentLength = chosen.size ?: -1L
        // 服务端时长：Exo 拿不到 duration 时用它兜底（见 serverDurationMs 说明）
        serverDurationMs = chosen.runTimeTicks.takeIf { it > 0 }?.div(TICKS_PER_MS) ?: 0L
        nextUrl = null
        /** 2026-12-14 换集：下一集的解析结果作废，重新等 loadNext。 */
        nextResolved = false
        /** 2026-12-14 换集：清掉预加载的实时写入位置，否则缓冲条会读到上一集的字节数。 */
        xyz.etkn.mobile.player.cache.VideoCache.resetWrittenBytes()
        PlaybackCache.clearReady()
        /**
         * 2026-12-13 **气泡状态按 itemId 隔离**。
         *
         * clearReady() 只清三个全局标志，但不记录「这些标志属于哪一集」。
         * 同页切集时 Exo 的 IO 线程仍可能把上一集算出的 nextComplete=true 写回来，
         * 新集缓冲条还在开头、气泡却已亮。
         *
         * bindItem 记下当前集身份并清空标志，isNextReadyFor() 会校验归属，
         * 残留值一律不算数。
         */
        PlaybackCache.bindItem(current.id)
        /**
         * 用户口径（2026-11-26）：换集时清掉上一集的窗口记录。
         * 窗口是「滑动区间」，换集后必须重算，否则缓冲条会沿用上一集的区间。
         */
        PlaybackCache.clearWindow(current.id)
        /**
         * 用户口径（2026-11-23）：**部分缓存也要立刻用上，别再请求服务器**。
         *
         * ⚠️ 用户口径（2026-11-23）修正 —— 上一版这里是个严重 bug：
         *  我把 .part（半截文件）也交给播放器当 file:// 播，结果 ExoPlayer 报
         *  「Caused by: Malformed URL / ERROR_CODE_FAILED_RUNTIME_CHECK」每次都崩，
         *  然后被自动换核到 mpv（日志里 mpv 的 host= 还是空的），用户看到的现象就是
         *  「谷雨每集都切 mpv」「起播极慢」。
         *
         *  根因：MKV/MP4 的索引在文件末尾，半截文件根本不是一个合法可播文件，
         *  拿它当播放源必然解析失败。
         *
         *  正确规则（现在这样）：
         *   · 整集已缓存完成 → 用 file:// 播，零网络（这才是真秒播）
         *   · 只是部分缓存     → **不用它当播放源**，照常走网络 URL；
         *                        .part 继续作为续传底子，攒满后自动转正，
         *                        下次进来才是真命中
         */
        // 用户口径（2026-11-23）：缓存文件按 itemId 命名，这里也按 id 查
        val cachedLocal = PlaybackCache.localFileById(context, current.id)
        val cacheComplete = cachedLocal != null
        val subtitles = chosen.subtitles.filter { it.isExternal && it.deliveryUrl != null && !offline }.mapNotNull { stream ->
            val address = PlaybackAddress.subtitle(stream.deliveryUrl!!, session.server, session.token) ?: return@mapNotNull null
            val mime = subtitleMime(stream.codec) ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(address))
                .setMimeType(mime)
                .setLanguage(stream.language.ifEmpty { null })
                .setLabel(stream.label)
                .setId("ext-${stream.index}")
                .setSelectionFlags(if (stream.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        /**
         * 2026-12-05（在线字幕）**本机已下载的外挂字幕也要挂上**。
         *
         * 从网上搜来的字幕存在 filesDir/subtitles/<itemId>/，它们不在服务端，
         * 所以不能混进上面那一段（那段只处理服务端返回的外挂轨）。
         * 每次起播都扫一遍目录：既让「刚下载完就切集再回来」还能选中，也让重进 App 后仍在。
         */
        val localSubtitles = SubtitleSearch.listLocalSubtitles(context, current.id).mapNotNull { file ->
            val mime = subtitleMimeByName(file.name) ?: return@mapNotNull null
            // 2026-12-05：只有记忆命中/刚下载的那条才标 DEFAULT，否则多条本地字幕互相抢焦点
            val isPicked = savedSubtitlePick() == "local:${file.name}"
            // 2026-12-05：偏移改由渲染层实时处理，这里直接用原文件，不再生成平移副本
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                .setMimeType(mime)
                .setLanguage("zh")
                .setLabel("本地 · ${file.nameWithoutExtension}")
                .setId("local-${file.name}")
                .setSelectionFlags(if (isPicked) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        /**
         * 用户口径（2026-11-23）日志已确认的真相：
         *   version-35806 cache hit=true 完成=true → Malformed URL → 切 mpv
         *   version-35138 cache hit=false          → ExoPlayer 721ms 正常起播
         * 凡是「命中缓存用 file://」就崩，「走网络」就正常 —— 所以坏在本地 URI 这条路上。
         *
         * 这里改成两步：① 先算出一个合法的播放 URI，② 打日志把真实值记下来。
         */
        /**
         * 用户口径（2026-11-27）**两个内核统一走本机缓存代理**。
         *
         * 之前：Exo 有数据源缓存，mpv 只能等「整集下完的旧文件」——
         * 两套缓存互不相通，mpv 下永远半截不能用。
         *
         * 现在：
         *  · 启动本机代理（127.0.0.1 随机端口，只服务 /item/<id>）
         *  · 把这一集的上游地址登记进去
         *  · Exo 和 mpv 都播 http://127.0.0.1:<port>/item/<id>
         *    → 谁都能「本地有就读本地、没有就边拉边存」
         *
         * 代理起不来（极罕见）→ 退回直连上游，功能不受影响，只是没缓存加速。
         */
        /**
         * 用户口径（2026-11-27）**播放地址直连上游，缓存由官方 CacheDataSource 在数据源层处理**。
         *
         * 这里不再需要本机代理、不再手工选 file:// 还是 http://：
         * 播放器始终请求上游 URL，CacheDataSource 在它下面自动
         * 命中就读本地、未命中就边下边写。
         *
         * 唯一的例外是「旧版遗留的整集文件」——那种情况仍可直读（省一次解封装），
         * 但新缓存不走这条路。
         */
        /**
         * 用户口径（2026-11-27）**mpv 走本机代理（底层是同一个 SimpleCache）**。
         *
         * Exo 直接用 CacheDataSource；mpv 没有数据源概念，只能给 HTTP 地址，
         * 所以起一个只绑 127.0.0.1 的极薄代理，它内部用官方 CacheDataSource 读。
         * 两个内核共用同一份缓存文件，谁缓存的另一方都能秒开。
         */
        /**
         * 用户口径（2026-11-27）**Exo 直连上游，只有 mpv 走本机代理**。
         *
         * 修的 bug（日志实证）：
         * 上一版不管什么内核都用代理地址（playUri=http://127.0.0.1:39741/...），
         * 而 Exo 的数据源遇到回环地址是「透传不缓存」——
         * 于是 Exo 播放全程不往 SimpleCache 写任何东西，
         * 缓冲条自然一点不动。
         *
         * 现在按内核分流：
         *  · Exo → 直连上游 URL，CacheDataSource 自动边播边写缓存（正常路径）
         *  · mpv → 走代理，代理内部用同一个 CacheDataSource 读写缓存
         *
         * 两边共用同一个 SimpleCache 和同一个 cache key（itemId），
         * 所以谁缓存的另一方都能命中。
         */
        val engineNow = engine
        val cacheMaxBytes = settings.cacheDiskGb.coerceIn(0, 200).toLong() * 1024L * 1024L * 1024L
        /**
         * 2026-12-13 **不管这次走 mpv 还是 Exo，只要开了磁盘缓存就先登记上游工厂**。
         *
         * ## 问题（日志实证：exo_log_26-12-13_13-59-08.txt）
         *
         * `VideoCache.preloadAhead` 依赖 `preloadUpstream != null`，否则直接静默 return。
         * 但 `rememberUpstream` 原来只在 `PlayerFactory.kt` 建 ExoPlayer 时调用一次。
         *
         * 于是直接选 mpv 内核播放时，`preloadUpstream` 恒为 null，
         * `tickCache` 每秒调 `preloadAhead` 全部秒返回 ——
         * 表现就是日志里 `aheadB=0MB`、`disk` 占用全程不变，后台磁盘缓存根本没启动。
         *
         * 这里在决定内核之前先无条件登记一次，两种内核都能写缓存。
         * 外面包一层 `ResolvedRedirects`：复用已解析的 302 目标，避免每次分片重走源站跳转。
         */
        if (cacheMaxBytes > 0L) {
            xyz.etkn.mobile.player.cache.VideoCache.get(context, cacheMaxBytes)
            xyz.etkn.mobile.player.cache.VideoCache.rememberUpstream(resolvedHttpUpstream)
        }
        /**
         * 2026-12-09 **mpv 只有「非 AVI 且本地已有缓存分片」时才走 LocalProxy**。
         *
         * ## 为什么
         * `.avi` 容器的索引 `idx1` 在文件末尾，`avidec` 解封装探测时会高频前后随机
         * Range seek。而 `LocalProxy` 每次请求都 `Connection: close`，未命中缓存时
         * 每次都要重新打上游 emby → 302 → 115cdn，几十次 `Broken pipe` /
         * `Connection reset`，mpv 在 `MPV_EVENT_FILE_LOADED` 之前就卡死超时。
         *
         * 且当本地根本没写过任何分片时，只读代理既不能写缓存也没有命中收益，
         * 纯属额外损耗 —— 不如直连上游，让 mpv 自己复用 HTTP/1.1 长连接。
         *
         * 判定「已有分片」用 `SimpleCache.getCachedBytes(key, 0, MAX) > 0`：
         * `VideoCache` 里没有 `getCachedSpans`，这是 SimpleCache 自带的连续区间统计。
         * 缓存 key 就是 DataSpec.key = itemId（见 VideoCache.keyFactory）。
         */
        val hasCachedSpans = cacheMaxBytes > 0L && runCatching {
            xyz.etkn.mobile.player.cache.VideoCache
                .cacheForProxy(context, cacheMaxBytes)
                ?.getCachedBytes(current.id, 0L, Long.MAX_VALUE)
                ?.let { it > 0L } == true
        }.getOrDefault(false)
        val isAvi = chosen.container.equals("avi", ignoreCase = true)
        /**
         * 2026-12-14 **完整命中时 mpv 也走本地只读数据源**，不必等网络直链。
         *
         * `hasCachedSpans` 本来就是「SimpleCache 里已有该集分片」，
         * 这里把「完整命中」显式并进来 —— 完整命中一定有 span，
         * 但读者一眼能看清语义：完整缓存 → 零网络起播。
         */
        val simpleCacheComplete = runCatching {
            xyz.etkn.mobile.player.cache.VideoCache.isCompleteCached(current.id)
        }.getOrDefault(false)
        val playUri: android.net.Uri = if (
            cacheMaxBytes > 0 && engineNow == Engine.Mpv &&
            (hasCachedSpans || simpleCacheComplete) && !isAvi
        ) {
            /**
             * 用户口径（2026-11-27）**代理用只读数据源**（修 502）。
             * 写入只由 preloadAhead 一条流负责，见 VideoCache.readOnlyDataSource 的说明。
             */
            val port = xyz.etkn.mobile.player.cache.LocalProxy.start(
                xyz.etkn.mobile.player.cache.VideoCache.readOnlyDataSource(
                    context = context,
                    /**
                     * 2026-12-06：**外面再包一层 ResolvedRedirects**（与 PlayerFactory 对齐）。
                     * 不包的话 mpv 每次 Range 请求都要重新走一遍源站 302，
                     * 起播和 seek 都白白多等几百毫秒。
                     */
                    upstream = ResolvedRedirects(
                        xyz.etkn.mobile.player.cache.httpFactory(
                            graph.http.media, graph.identity.userAgent,
                        ),
                    ),
                    maxBytes = cacheMaxBytes,
                ),
            )
            if (port > 0) {
                // 2026-12-06：把真实总字节数登记进去，供 LocalProxy 生成正确的 Content-Range
                // 2026-12-06：用已解析出的真实总长度登记，缓存命中时 LocalProxy 靠它算 Content-Length
                xyz.etkn.mobile.player.cache.LocalProxy.register(current.id, url, currentLength)
                val proxied = xyz.etkn.mobile.player.cache.LocalProxy.urlFor(current.id)
                android.util.Log.i(TAG, "engine=mpv proxy uri=${proxied ?: url}")
                if (proxied != null) android.net.Uri.parse(proxied) else android.net.Uri.parse(url)
            } else {
                android.net.Uri.parse(url)
            }
        } else {
            android.util.Log.i(TAG, "engine=${engineNow?.label} direct url (CacheDataSource 负责缓存)")
            android.net.Uri.parse(url)
        }

        /**
         * 用户口径（2026-11-26）**这一行是「退出再进有没有命中缓存」的唯一判据**。
         *
         * 用户报的现象：看完退出、再点同一集，明显还在走网络（网速跑起来）才出画面，
         * 应该立刻读本地缓存秒播。
         *
         * 这里把三件事一次打全，便于一眼判断卡在哪一环：
         *  · 缓存目录里到底有没有这一集的文件（有没有写过）
         *  · 文件多大（写了多少）
         *  · 最终播放 URI 是 file:// 还是 http(s)://（有没有真的用上）
         */
        /**
         * 用户口径（2026-11-26）**同时打出缓存目录总览**。
         *
         * 因为缓存写在 `cacheDir`（系统可随时清理），如果整个目录是空的，
         * 说明不是「查不到这一集」而是「根本没写进去 / 被系统清了」——两者的修法完全不同。
         */
        run {
            val dir = PlaybackCache.partFileById(context, current.id).parentFile
            val all = dir?.listFiles()
            android.util.Log.i(
                TAG,
                "cache-dir path=${dir?.absolutePath ?: "none"} " +
                    "exists=${dir?.exists() ?: false} " +
                    "files=${all?.size ?: 0} " +
                    "bytes=${all?.sumOf { it.length() } ?: 0} " +
                    "hasThisEpisode=${all?.any { it.name.startsWith(current.id.replace(Regex("[^A-Za-z0-9_-]"), "_")) } ?: false}",
            )
        }

        /**
         * 2026-12-14 **cache-probe 必须报 SimpleCache 的真实占用**。
         *
         * 原来只报老路径 `cacheDir/mediafiles/`（那个目录早已废弃，恒为 0），
         * 于是日志一直是 `hit=false size=0` —— 明明 SimpleCache 里已有几百 MB，
         * 排查时会误判成「根本没缓存」。
         */
        val scBytes = xyz.etkn.mobile.player.cache.VideoCache.totalCachedBytes(current.id)
        val scComplete = xyz.etkn.mobile.player.cache.VideoCache.isCompleteCached(current.id)
        android.util.Log.i(
            TAG,
            "cache-probe item=${current.id} " +
                "file=${PlaybackCache.partFileById(context, current.id).parentFile?.path}/" +
                "${current.id.replace(Regex("[^A-Za-z0-9_-]"), "_")} " +
                "hit=${cachedLocal != null} " +
                "size=${cachedLocal?.length() ?: 0} " +
                "simpleCacheBytes=$scBytes " +
                "simpleCacheComplete=$scComplete " +
                "scheme=${playUri.scheme} " +
                "localPath=${cachedLocal?.absolutePath ?: "none"}",
        )

        android.util.Log.i(TAG, "playUri=${playUri} (local=${cachedLocal?.absolutePath ?: "none"})")
        val media = MediaItem.Builder()
            .setUri(playUri)
            .setMediaId(current.id)
            /**
             * 用户口径（2026-11-27）**缓存 key 必须固定为 itemId**。
             *
             * 这是「SimpleCache 的 key 带 token 命中不了」这个历史问题的解法：
             * 默认 key 取完整 URL（含 token/UserId 查询参数），token 一刷新就换 key
             * → 上次缓存的永远命中不了。
             * 这里显式指定 customCacheKey = itemId，同一集永远同一个 key。
             */
            .setCustomCacheKey(current.id)
            .setSubtitleConfigurations(subtitles + localSubtitles)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(_ui.value.title).setSubtitle(_ui.value.subtitle).build())
            // Full-disc ISO: libbluray opens the server's probed main playlist when it sent one.
            .setTag(BlurayTag(disc, chosen.raw.int("BlurayPlaylist", -1), discHints(chosen)))
            .build()
        Log.i(TAG, "play ${chosen.id} on ${engine?.label} container=${chosen.container} disc=$disc playlist=${chosen.raw.int("BlurayPlaylist", -1)} " +
            "host=${Uri.parse(url).host} streams=" + chosen.streams.filterNot { it.isExternal }.joinToString(" ") {
                "${it.type}:${it.codec}${if (it.transportStreamId > 0) "@" + it.transportStreamId else ""}:${it.language}"
            })
        /**
         * 2026-12-06（续播起播慢 2 秒）**续播必须走 setMediaItem + seekTo 才吃 SeekParameters**。
         *
         * 1.86.39 只设了 SeekParameters 却仍用 `setMediaItem(media, startMs)` ——
         * 实测日志（《尚公主》item-23685）续播仍有 `discardFps=204/218/125`、
         * 耗时 2784/2750/1457ms。原因是 Media3 里 `setSeekParameters` **只对 seekTo() 生效**，
         * `setMediaItem(media, startMs)` 走的是 prepare() 的初始定位路径，不经过它对齐。
         *
         * 现在改成：设 PREVIOUS_SYNC → setMediaItem(media) → seekTo(startMs) → prepare()，
         * 起播就能真正落到前一个关键帧。startMs<=0 或非 Exo 内核保持原逻辑。
         */
        if (player is ExoPlayer && startMs > 0L) {
            player.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            player.setMediaItem(media)
            player.seekTo(startMs)
        } else {
            (player as? ExoPlayer)?.setSeekParameters(SeekParameters.EXACT)
            player.setMediaItem(media, startMs.coerceAtLeast(0))
        }
        player.prepare()
        player.playWhenReady = true
        android.util.Log.i(
            TAG,
            "cache hit=${cachedLocal != null} complete=$cacheComplete " +
                "bytes=${cachedLocal?.length() ?: 0} url=${Uri.parse(url).host}",
        )
        /**
         * 用户口径（2026-11-23）：边播边缓存。
         *
         * 用户要的是「看一半退出，下次进来直接读本地，不再请求网络」。
         * 所以只要是在线播放（不是本地文件、不是蓝光 ISO），就在后台把这一集整段写进
         * 本地缓存文件；下次 playSource 时 PlaybackCache.localFile 命中，
         * 直接把 file:// 交给内核 → 一个网络请求都不发。
         */
        // 缓存写入不在这里启动：由 PlayerScreen 每 5 秒调 tickCache 驱动滑动窗口，
        // 只有当前集窗口完成后才会去预加载下一集（串行流水线）。
        // A new player starts unshifted: the selected subtitle's calibration is applied again.
        val baseChapters = chosen.chapters.ifEmpty { current.chapters }
        resetLiveChaptersForItem()
        val mergedChapters = (baseChapters + liveChapters).distinctBy { it.markerType to it.startTicks }
        _ui.update { it.copy(segments = segments(mergedChapters, chosen.runTimeTicks / TICKS_PER_MS), subtitleOffset = null) }
        startProgressLoop()
        // 2026-12-15：内网 + 在线播放才起 LiveChapters 轮询（外网/离线不轮询）
        if (!offline) startLiveChaptersPolling() else stopLiveChaptersPolling()
        // A core switch closed the feed bound to the previous player.
        applyDanmaku()
        if (!offline) loadPreviews(current.id, chosen.id)
    }

    /** Seek thumbnails for this version; none (HTTP 204) until the server has extracted them. */
    private fun loadPreviews(itemId: String, sourceId: String) {
        if (_ui.value.previews != null && previewKey == "$itemId/$sourceId") return
        previewKey = "$itemId/$sourceId"
        previewJob?.cancel()
        _ui.update { it.copy(previews = null) }
        previewJob = scope.launch {
            val manifest = runCatching { api.previewThumbnails(itemId, sourceId) }.getOrNull() ?: return@launch
            _ui.update { it.copy(previews = SeekPreviews.from(session.server, itemId, manifest)) }
        }
    }

    fun selectSource(index: Int) {
        val sources = _ui.value.sources
        val chosen = sources.getOrNull(index) ?: return
        val position = player?.currentPosition ?: 0L
        stopReporting()
        _ui.update { it.copy(sourceIndex = index, loading = true) }
        playSource(chosen, position)
    }

    private fun loadNext(itemId: String) {
        scope.launch {
            /**
             * 用户口径（2026-11-27）**家庭视频库（homevideos）的剧集也要能找到下一集**。
             *
             * 修的 bug（用户实测）：家庭视频库里的剧集播完不触发下一集预加载。
             *
             * 根因（服务端实测）：`/api/tv/Items/{id}/NextEpisode` 对这类条目返回 0 条 ——
             * 它们的 `SeriesId` 是 null（item_type=episode 但挂在 season 下，
             * 没有 series 层），服务端不知道「下一集」是谁。
             * ```
             * item-53236 390JAC-095 妄想酱 19  Type=Video  SeriesId=None → NextEpisode 0 条
             * ```
             *
             * 兜底：拿当前集的**父容器（季/文件夹）**下的兄弟条目，
             * 按服务端返回顺序找到当前集的下一个。这条路对 episode 和 Video 都成立。
             */
            var next = runCatching { api.nextEpisode(itemId) }.getOrNull()
            if (next == null) {
                next = runCatching { siblingNext(itemId) }.getOrNull()
                if (next != null) {
                    android.util.Log.i(TAG, "next 兜底命中（同父级兄弟集）: ${next.name}")
                }
            }
            if (item?.id != itemId) return@launch
            _ui.update { it.copy(next = next) }
            /** 2026-12-14 标记「下一集已问过服务端」，供 preload 日志判断用。 */
            nextResolved = true
            // 预加载不在这里触发：由 tickCache 在当前集缓存完成后串行推进（一环套一环）。
        }
    }

    /**
     * 用户口径（2026-11-27）**同父级兄弟集兜底**。
     *
     * `NextEpisode` 对「没有 series 层」的家庭视频剧集返回空，
     * 这类条目挂在 season（或文件夹）下，直接列父容器的子项按顺序取下一个即可。
     *
     * 顺序口径：服务端 Items 默认按 SortName；这里用 `ParentIndexNumber/IndexNumber`
     * 排序（取不到时退回服务端原顺序），避免 S01E10 排到 S01E9 前面。
     */
    private suspend fun siblingNext(itemId: String): Item? {
        val current = item?.takeIf { it.id == itemId }
            ?: runCatching { api.item(itemId) }.getOrNull()
            ?: return null
        /**
         * 用户口径（2026-11-28，#143）**家庭视频（Type=Video）也要能算「下一集」**。
         *
         * 用户反馈：「我播放家庭视频里面的剧集形式的视频，也不会触发下一集」。
         *
         * adb 日志：
         * ```
         * isNextReady=false currentComplete=true nextComplete=false next=null
         * ```
         * `next=null` = 下一集根本没取到。
         *
         * ## 原来的 bug
         *
         * ```kotlin
         * val parentId = current.seasonId ?: current.seriesId ?: return null
         * ```
         * 只认 `SeasonId` / `SeriesId`。这是**剧集（Episode）**的字段。
         * 而家庭视频库里的条目是 `Type=Video`：
         * ```
         * SeriesId = null
         * SeasonId = null
         * ParentId = <所属文件夹>     ← 它只有这个
         * ```
         * 于是直接 `return null` → 永远没有下一集 → 预加载从不发生。
         *
         * ## 现在：三级回退
         * ```
         * ① SeasonId（剧集挂在季下）
         * ② SeriesId（老结构直接挂剧下）
         * ③ ParentId（家庭视频/普通文件夹，兄弟条目就是同一父目录下的其它视频）
         * ```
         * 用 `ParentId` 时还要过滤掉非视频条目（文件夹、图片），
         * 否则「下一个」可能是个子目录。
         */
        val parentId = current.seasonId ?: current.seriesId ?: current.parentId ?: return null
        val siblings = runCatching { api.children(parentId) }.getOrDefault(emptyList())
            /** 家庭视频场景：父目录下可能混着文件夹/图片，只留可播放的视频。 */
            .filter { it.isAudio.not() && (it.type == "Episode" || it.type == "Video" || it.type == "Movie") }
        if (siblings.size < 2) return null
        val idx = siblings.indexOfFirst { it.id == itemId }
        if (idx < 0) return null
        return siblings.getOrNull(idx + 1)
    }

    /**
     * 用户口径（2026-11-23）缓存流水线：一环套一环，由播放进度驱动。
     *
     * 每 5 秒被 PlayerScreen 调一次，传当前进度：
     *  ① 当前集：从进度往后开窗口缓存（受最大缓存大小/时长双阈值约束，达阈值即停）
     *  ② 当前集窗口跑完 → 才去取下一集直链
     *  ③ 下一集同样跑窗口缓存
     *  ④ 两边都完成 → 气泡亮（下一集可秒播）
     *
     * 只在「预加载」开着时做；关着就什么也不做。
     */
    /** 只在本集第一次 tick 时做一次磁盘收敛，避免每 5 秒扫全目录。 */
    private var trimmedThisItem = false

    fun tickCache(positionMs: Long, durationMs: Long) {
        /**
         * 用户口径（2026-11-23）：进播放器第一次 tick 时先收敛一次磁盘
         * （老版本堆的超额缓存不会自己变小）。
         */
        if (!trimmedThisItem) {
            trimmedThisItem = true
            PlaybackCache.trimNow(graph.app, settings)
        }
        // 两个阈值都是 0 = 不做缓存
        val cacheWindowOn = settings.cacheMemoryMb > 0 || settings.cacheMemorySeconds > 0
        if (!cacheWindowOn) return
        val cur = currentUrl ?: return
        val currentItem = item ?: return

        /**
         * 用户口径（2026-11-27）**持续播放时也要持续淘汰**，不能只在进播放器时查一次。
         *
         * 用户原话：
         *  「持续播放，你那边持续缓存，当达到阈值之后，
         *    就自动把最开始的那个数据一点点往下挤」
         *
         * 每次 tick 都按「最大磁盘缓存」检查一次。
         * trim 内部先算总量、没超就直接返回，开销很小（只 stat 目录）。
         * 传入当前 itemId 作为保护，绝不删正在播的这一集。
         */
        /**
         * 用户口径（2026-11-27）**淘汰交给官方 LRU 淘汰器**。
         *
         * 之前手写的 trim 需要每次 tick 扫描目录，官方
         * LeastRecentlyUsedCacheEvictor 在写入时就按上限自动挤掉最旧的，
         * 不需要我们再管。这里只记一下占用，方便日志排查。
         */
        if (!cacheUsageLogged) {
            cacheUsageLogged = true
            android.util.Log.i(
                "ETKN-Cache",
                "disk usage=${xyz.etkn.mobile.player.cache.VideoCache.usedBytes() / 1048576}MB " +
                    "cap=${settings.cacheDiskGb}GB",
            )
        }

        /**
         * 用户口径（2026-11-24）**缓冲窗口是滑动窗口，必须紧跟播放位置**。
         *
         * 之前有两个前置条件（播放 >15s、内核前向缓冲 >30s）会直接 return，
         * 导致起播后一大段时间完全不缓冲、缓冲条不动 → 用户看到的「逻辑很乱」。
         * 现在去掉这两个门槛：只要开播就推进窗口。
         * 带宽冲突由「每次 tick 只拉一个 chunk」自然缓解（见 pullWindow）。
         */
        if (positionMs <= 0) return
        /**
         * 用户口径（2026-11-26）：确认 tickCache 真的被驱动。
         * 之前日志里 ETKN-Cache 一条都没有，无法判断是「没被调用」还是「调了但没下载」。
         */
        if (!tickLogged) {
            tickLogged = true
            android.util.Log.i(TAG, "tickCache 首次驱动 pos=${positionMs}ms dur=${durationMs}ms len=$currentLength")
        }

        /**
         * 用户口径（2026-11-26）**修「下一集预加载永远不发生」的另一半原因**。
         *
         * `startNextIfIdle` 这个函数在整个工程里**零调用**（死代码），
         * 而下一集的直链 `nextUrl` 只在它里面被设置。
         * 于是 nextUrl 永远是 null → 传给 pipeline 的 next 恒为 null →
         * pipeline 里 `val n = next ?: return@launch` 直接返回 →
         * 预加载根本不会发生。
         *
         * 这里在每次 tick 时确保 nextUrl 已经取到（取过一次就不重复取）。
         */
        if (settings.preloadNext && nextUrl == null) {
            startNextIfIdle(currentItem)
        }

        /**
         * 用户口径（2026-11-27）**预加载的触发条件：当前集快播完了才开始铺下一集**。
         *
         * 修的问题（用户原话）：「我这都已经片尾了，它还不触发下一集预加载，
         * 难道我要等拉到最后吗」
         *
         * 原来没有任何位置条件，靠 currentComplete（缓冲条铺到片尾）来卡，
         * 但缓冲条常常到不了片尾（Exo 上限 + 缓存阈值），于是永远不触发。
         *
         * 现在用两个条件里任意一个成立就开始：
         *  ① 当前集已缓冲到片尾（最快路径，缓冲够大时成立）
         *  ② 剩余时长不足 [PRELOAD_LEAD_MS]（兜底，保证临到片尾一定开始）
         * 并且加防重入：本轮已经在铺就不再发起。
         */
        /**
         * 用户口径（2026-11-27）**每 5 秒按当前位置重算缓存上限并重新登记**。
         *
         * 这是「窗口跟着播放前移」和「改设置立刻生效」的实现点：
         *  · 播放位置前进 → 上限右移 → 继续往后下
         *  · 设置里 400 改 600 → 下一次 tick 就用新值
         *  · 起播时 duration 还是 0 算不出来 → 等这里第一次拿到就补上
         *
         * 不做这一步的话，起播那一次登记的值（可能是 -1 或不含位置偏移）
         * 会一直用下去 —— 这正是之前「阈值完全不生效」的原因。
         */
        // Exo 给不出时长时用服务端的（日志实证 strm 源 dur 恒为 0）
        val effDurMs = if (durationMs > 0) durationMs else serverDurationMs

        /**
         * 用户口径（2026-11-27）**磁盘预缓存：把「播放位置往后」写到设定量**。
         *
         * 内存缓冲已在 PlayerFactory 固定 32MB（不跟设置走，避免 OOM）；
         * 这里负责的是磁盘：主动下载到 400MB，写入 SimpleCache，内存占用恒定。
         */
        /**
         * 2026-12-03（#345）**磁盘预缓存延后启动，别和起播抢带宽**。
         *
         * ## 问题（日志实证）
         * ```
         * 07:58:45.549  起播（播放器 CacheDataSource 开始拉这一集）
         * 07:58:47.585  preload start item=item-53610 target=400MB   ← 同一集！
         * 07:58:47.239  ready after 1797ms
         * ```
         * 播放器的 `CacheDataSource` 已经在拉这一集，`preloadAhead` 又对**同一个 URL**
         * 起一条独立写入流（每轮 8MB），两条流分带宽。
         * 出首帧那段（`engine=` 到 `video decoder` 之间空 1.5~2.3 秒）正好是它们在抢。
         *
         * ## 现在
         * 起播后 [PRELOAD_DELAY_MS] 内不启动磁盘预缓存；之后按原逻辑铺到设定量。
         * 缓存总量和拖动体验不变，只是不在最需要带宽的时候插一脚。
         */
        val readyElapsed = android.os.SystemClock.elapsedRealtime() - loadStartedAt
        val cacheUrlNow = currentUrl
        if (cacheUrlNow != null && currentLength > 0 && effDurMs > 0 &&
            readyElapsed >= PRELOAD_DELAY_MS &&
            // 2026-12-11 熔断：已判定上游不支持 Range / 分片异常的这一集不再写缓存，
            // 否则清完元数据又被写回错位分片，双核连环卡死。
            !xyz.etkn.mobile.player.cache.VideoCache.isPreloadDisabled(currentItem.id)
        ) {
            xyz.etkn.mobile.player.cache.VideoCache.preloadAhead(
                itemId = currentItem.id,
                url = cacheUrlNow,
                positionMs = positionMs,
                durationMs = effDurMs,
                totalBytes = currentLength,
                limitBytes = settings.cacheMemoryMb.coerceIn(50, 4096).toLong() * 1024L * 1024L,
                limitMs = settings.cacheMemorySeconds.coerceIn(30, 7200).toLong() * 1000L,
            )
        }

        /**
         * 用户口径（2026-11-27）**主动缓存窗口：从当前播放位置往后写到阈值**。
         *
         * 这是这轮重构的核心 —— 之前一直靠调 Exo 的 LoadControl，
         * 但那只决定「播放器自己拉多少」，播放器觉得够就停，
         * 所以永远到不了用户设的 400MB（日志实证峰值 141MB）。
         *
         * 现在用官方 CacheWriter 主动下载：
         *  · 目标 = 播放位置 + min(字节阈值, 时长阈值换算字节)
         *  · 播放前进 → 窗口前移（旧数据保留，可回拖）
         *  · 改设置 400→800MB → 目标跟着变，立刻补下
         */
        /**
         * 用户口径（2026-11-27）**这里不再主动下载，缓存完全交给 Exo**。
         *
         * 删掉的原因（日志实证 OOM 闪退）：
         * 我原来在这里起一个 CacheWriter 循环主动下 400MB，结果是
         *  · 和播放器的 CacheDataSource 抢同一段（SimpleCache 不允许双写）
         *  · 每 64MB 重建一次数据源，对象堆积把 256MB 的 Java 堆撑满 → OOM
         *
         * 而 1.8.4 的日志已经证明：只要在 DefaultLoadControl 里设好
         * `targetBufferBytes = 用户阈值`，Exo 自己就会稳定往下缓冲：
         * ```
         * 22:39:52  aheadB=61MB   disk=64MB
         * 22:39:55  aheadB=119MB  disk=128MB
         * 22:39:57  aheadB=179MB  disk=192MB
         * ```
         * 所以正确的做法是**配好参数让 Exo 干**，不要自己再起一条下载流。
         */

        /**
         * 用户口径（2026-11-27）**duration=0 时也要能触发预加载**。
         *
         * 日志实证这一集 `dur=0ms` 全程如此（strm 源给不出时长），
         * 而 old 判据是 `durationMs > 0 && 剩余 < 5分钟` —— 永远不成立
         * → 预加载永远不触发。
         *
         * 现在：duration 未知时，用「已播放时长」兜底 ——
         * 播到 20 分钟以上就认为「够久了，该铺下一集了」。
         */
        /**
         * 用户口径（2026-11-27，#25）**只按「当前集缓冲到底」触发，不再用 nearEnd 提前放行**。
         *
         * 需求原文：
         *  「我要的是缓冲条要到头，也就是这一集从当前播放位置到最后，
         *    没有再需要缓存的了……按照咱们设定的那个两个缓存规则来讲，
         *    已经没有可以缓存的余地了，这个时候才触发下一集的预加载」
         *
         * 原来这里有 `|| nearEnd`（剩余不足 5 分钟就算），会导致：
         * 缓冲条离片尾还差一大截，但时间上「快播完了」，于是提前开始铺下一集。
         * 用户的感受就是「缓存条还没到头呢，它就把预加载亮起来了」。
         *
         * 现在只有一条路径：`currentComplete`（tickCache 按真实落盘位置算出来的
         * 「从播放点往后到片尾全部在本地」）为真，才开始铺下一集。
         */
        /**
         * 2026-12-03（#362）**加一条兜底触发：临近片尾 3 分钟内**。
         *
         * ## 为什么需要
         * 只靠 `currentCompleteFlag()`（当前集从播放点到片尾全部落盘）太严格：
         * 长视频（如 2 小时电影，20GB）在用户设置的缓存阈值（默认几百 MB / 1200 秒）
         * 下，**永远到不了片尾** → 下一集预加载永远不触发 → 播完干等。
         *
         * ## 兜底条件（两条同时满足）
         * ```
         * ① 剩余播放时间 <= 3 分钟（durMs > 0 且 durMs - positionMs <= 180_000）
         * ② 当前集的缓存窗口已经达到设定上限（cachedPosition 不再增长，说明保不住更多了）
         * ```
         * ② 是为了避免「还没保住当前集流畅就去抢下一集带宽」。
         *
         * 气泡高亮条件（`PlaybackCache.isNextReady()`）不变 ——
         * 只有下一集真正落盘达标才亮，这里只决定「什么时候开始铺」。
         */
        /**
         * 条件 ②「缓存窗口已到上限」怎么判：
         * `cachedPosition`（磁盘连续缓存的播放位置）已经逼近当前集能缓的上限。
         * 简化判据：`cachedPosition > positionMs`（磁盘确实在往前铺）
         * **且** `cachedPosition` 距离片尾仍 > 3 分钟（说明是「配额用完了」而不是「真的快到头」）。
         * 如果 `currentCompleteFlag()` 已经为真，走条件 A，不依赖这里。
         */
        val cachedAhead = _ui.value.cachedPosition
        /**
         * 2026-12-03（#363）**修正数学笔误**。
         *
         * 上一版写的是：
         * ```kotlin
         * (effDurMs - positionMs) <= 180_000L &&
         * cachedAhead > positionMs &&
         * (effDurMs - cachedAhead) > 180_000L     // ← 恒为假
         * ```
         * 既然 `cachedAhead > positionMs` 且 `effDurMs - positionMs <= 180_000`，
         * 那么 `effDurMs - cachedAhead` **必然更小**，不可能 `> 180_000`。
         * 整个条件永远为 false，等于没加这条兜底。
         *
         * 现在：剩余不足 3 分钟，且当前集往后还有至少 30 秒的本地连续缓冲
         * （说明当前集不会立刻卡，可以分带宽给下一集了）。
         */
        /**
         * 2026-12-14 **片尾 3 分钟内，三条任一成立就允许铺下一集**。
         *
         * ## 修的 bug
         *
         * 原来只认 `cachedAhead >= positionMs + 30s`（缓冲已越过片尾 30 秒）。
         * 但如果这一集被熔断（`isPreloadDisabled`）或走长连接直连，
         * 磁盘缓存的 `cachedAhead` 永远不长 —— 于是最后 3 分钟一直死等，
         * 直到播完才铺下一集，点「下一集」还是干净等加载。
         *
         * 现在补两条兜底：
         * ```text
         * ② 这一集已经被判定不预缓存（再怎么等也不会有进度）
         * ③ 播放器自己的前向内存缓冲已经过了 15 秒（用户点下一集能立刻接上）
         * ```
         */
        val nearEnd = effDurMs > 0 && (effDurMs - positionMs) <= 180_000L
        val bufferedAheadEnough = cachedAhead >= positionMs + 30_000L
        val preloadDisabled = runCatching {
            xyz.etkn.mobile.player.cache.VideoCache.isPreloadDisabled(currentItem.id)
        }.getOrDefault(false)
        val playerBufferedEnough = (player?.bufferedPosition ?: 0L) >= positionMs + 15_000L
        val nearEndNoRoom = nearEnd &&
            (bufferedAheadEnough || preloadDisabled || playerBufferedEnough)
        val shouldPreload = settings.preloadNext &&
            (PlaybackCache.currentCompleteFlag() || nearEndNoRoom)
        if (settings.preloadNext && !shouldPreload) {
            android.util.Log.i(
                TAG,
                "preload wait: pos=${positionMs / 1000}s dur=${effDurMs / 1000}s " +
                    "complete=${PlaybackCache.currentCompleteFlag()}（缓冲未到片尾，不铺下一集）",
            )
        }

        val length = currentLength
        scope.launch {
            /**
             * 下一集信息（含片头结束位置和总时长）——
             * 供「片头优先」的预加载量计算使用。
             */
            val nextInfo = PlaybackCache.NextEpisode(
                itemId = nextUrl?.first ?: "",
                url = nextUrl?.second ?: "",
                introEndMs = nextIntroEndMs,
                durationMs = nextDurationMs,
                lengthBytes = nextLength,
            ).takeIf { it.itemId.isNotEmpty() && it.url.isNotEmpty() }

            /**
             * 用户口径（2026-11-27）**旧的「另起一条流写整文件」已停用**。
             *
             * 停用原因：现在缓存由 CachedDataSource 负责（播放器要什么就拉什么、顺手写块），
             * 如果再让旧流水线同时下当前集，就是两条流抢带宽、重复下载，
             * 还会把 .part 文件写乱。
             *
             * 所以这里只保留「下一集预加载」这一个能力（它仍然有用：
             * 提前把下一集头部铺好，点下一集能秒开）。
             */
            /**
             * 用户口径（2026-11-27）**必须是 `if (shouldPreload)` 才铺**。
             *
             * 修的 bug（用户截图实证）：「刚播放就把下一集给预加载出来了？」
             * 1:52 / 33:04 才刚开始播，下一集就已经在下。
             *
             * 根因：这里漏了判断条件 —— 无条件调用 preloadNextOnly，
             * 而 tickCache 每秒跑一次，所以起播第一秒就开始铺下一集。
             * shouldPreload 明明算出来了却没用上。
             *
             * 现在：缓冲到片尾 或 剩余不足 5 分钟 才铺。
             */
            val job = if (shouldPreload) {
                PlaybackCache.preloadNextOnly(
                    client = graph.http.media,
                    context = graph.app,
                    settings = settings,
                    currentEpisodeId = currentItem.id,
                    next = nextInfo,
                    // 预加载也走同一个官方缓存数据源 → 写进同一份 SimpleCache
                    dataSourceFactory = xyz.etkn.mobile.player.cache.VideoCache.dataSource(
                        context = graph.app,
                        upstream = xyz.etkn.mobile.player.cache.httpFactory(
                            graph.http.media, graph.identity.userAgent,
                        ),
                        maxBytes = settings.cacheDiskGb.coerceIn(0, 200).toLong() * 1024L * 1024L * 1024L,
                    ),
                )
            } else null
            /**
             * 2026-12-14 **删掉 `job?.join()`**。
             *
             * ## 修的 bug
             *
             * 进入片尾触发下一集预加载后，`join()` 会把当前集 `cachedMs` 的计算
             * 和 `_ui.update { cachedPosition = ... }` 一起卡住 ——
             * 直到下一集预加载**完全结束**才刷新。
             * 表现就是「快播完时缓冲条不动了」。
             *
             * 预加载本来就是后台的活，没人等它的结果：
             * 让它自己在 `PlaybackCache` 的 scope 里跑，
             * 当前集每次 tickCache 都无阻塞算出 cachedMs 并刷新 UI。
             */
            job?.let { if (!it.isActive) it.cancel() }
            /**
             * 用户口径（2026-11-24）**缓冲条数据源**。
             *
             * ui.cachedPosition 这个字段之前只声明、从未计算 —— 永远是 0，
             * 所以进度条上的缓冲段只能退回 player.bufferedPosition（内核几秒前向缓冲），
             * 用户看到的就是「缓冲条逻辑很乱」。
             *
             * 现在按真实落盘文件换算：当前集缓存到第几毫秒。
             * 这是滑动窗口的结果，所以会随播放位置一起前进 —— 单集内缓冲条恒长。
             */
            /**
             * 用户口径（2026-11-27）**缓冲条改用播放器自己的 bufferedPosition**。
             *
             * 这是本次重构最关键的一处改动。
             *
             * 之前：`PlaybackCache.cachedPositionMs` 是我们自己按字节区间算的，
             * 跟播放器实际能播到哪毫无关系 → 用户看到「越来越少，然后突然变长」。
             * 改过 4 次（12MB 分片 → 1MB → 窗口平移 → 连续区间）都是在这个数上打转。
             *
             * 现在：缓存已经是播放器的数据源（CachedDataSource），
             * 所以 bufferedPosition 就是「真实能播到哪」——
             * 本地有块就是满的，缺的会边拉边补，天然不会出现
             * 「进度追上缓冲」这种矛盾。
             */
            /**
             * 用户口径（2026-11-27）**缓冲条 = 真实落盘量，不是播放器请求水位**。
             *
             * 这是第 N 次修正，也是唯一正确的数据源。
             *
             * 用户原话：
             *  「这个缓冲条是因为我只能通过缓冲条来判断它是不是真正的已经缓存到本地了……
             *    你现在光给我瞎画这个小动画，那你不掩耳盗铃吗」
             *
             * 之前用的 bufferedPosition 是「已经请求进内存的水位」，
             * 而真实落盘可能只到一半 —— 两者差值就是虚假区间：
             * 条上看着有、拖过去却卡。
             *
             * 现在：
             *  · 从播放位置换算成字节偏移
             *  · 查 BlockStore 里「从这个偏移往后连续有多少完整块」
             *  · 换算回毫秒 → 这才是能秒开的真实范围
             *  · 一段都没有（0）就返回当前位置，条不画
             */
            /**
             * 用户口径（2026-11-27）**缓冲条 = SimpleCache 里真实落盘的 span 范围**。
             *
             * 数据源是官方缓存的 getCachedSpans（真实写进磁盘的区间），
             * 不是播放器请求水位，也不是我们估算的量。
             * 所以：条画到哪，那里就一定有数据，拖过去必然秒开。
             */
            val cachedMs = run {
                val posMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                /**
                 * 用户口径（2026-11-27）**durMs 必须多路兜底，缺一路就画不出条**。
                 *
                 * 日志实证：`dur=0ms` 贯穿全程，于是缓存条恒为 0（用户看到的「没有条」）。
                 * 四条来源依次尝试，任何一条有值都能算：
                 *  ① tick 参数（PlayerScreen 每秒刷新，最常用）
                 *  ② 服务端 runTimeTicks
                 *  ③ 播放器实时值
                 */
                val durMs = when {
                    durationMs > 0 -> durationMs
                    serverDurationMs > 0 -> serverDurationMs
                    (player?.duration ?: 0L) > 0 -> player!!.duration
                    else -> 0L
                }
                val totalB = currentLength
                /**
                 * 用户口径（2026-11-27）**算不出来时必须留证据**。
                 *
                 * 用户实测：「缓冲条要么没有，要么一丢丢，绝对达不到设定的量」。
                 * 日志里 disk usage 一直在涨（791→1425→1573MB），说明缓存在写，
                 * 但条画不出来 —— 只可能是这里的换算断了。
                 *
                 * 每秒打一行（只在前 60 次，避免刷屏），把四个输入全打出来：
                 *  · durMs 是哪来的（argument / server / player）
                 *  · totalB 有没有值
                 *  · posBytes 算出多少
                 *  · ahead 查到多少
                 */
                if (cacheCalcLogged < 60) {
                    cacheCalcLogged++
                    val pb = if (durMs > 0 && totalB > 0) {
                        (totalB.toDouble() * posMs.toDouble() / durMs.toDouble()).toLong()
                    } else 0L
                    val aheadB = if (totalB > 0 && pb < totalB) {
                        xyz.etkn.mobile.player.cache.VideoCache
                            .cachedBytesFrom(currentItem.id, pb, totalB - pb)
                    } else 0L
                    android.util.Log.i(
                        "ETKN-Cache",
                        "calc pos=${posMs / 1000}s dur=${durMs / 1000}s(arg=${durationMs / 1000}/srv=${serverDurationMs / 1000}/ply=${(player?.duration ?: 0L) / 1000}) " +
                            "total=${totalB / 1048576}MB posB=${pb / 1048576}MB aheadB=${aheadB / 1048576}MB " +
                            "disk=${xyz.etkn.mobile.player.cache.VideoCache.usedBytes() / 1048576}MB",
                    )
                }
                /**
                 * 用户口径（2026-11-27）**拿不到时长也要能画条（用字节比例反推）**。
                 *
                 * 日志实证：strm 源 `dur=0ms` 贯穿全程，player.duration 也是 0，
                 * 服务端 runTimeTicks 同样是 0 —— 三条路全断。
                 * 但总字节数（len=5771688235）一直有值。
                 *
                 * 所以时长缺失时，改用「字节进度」反推：
                 *  · 用 positionBytes / totalBytes 当播放进度比例
                 *  · 但 positionBytes 需要 duration 换算……还是没有
                 *
                 * 最终方案：时长缺失时，条按「已缓存字节 / 总字节」画，
                 * 从播放点开始画到（播放点 + 连续缓存字节）对应比例。
                 * 因为我们只知道字节，就退化成「条的位置 = 字节比例」，
                 * 视觉上略有偏差（编码可变码率），但至少真实反映缓存进度。
                 */
                if (durMs <= 0 || totalB <= 0) {
                    posMs
                } else {
                    /**
                     * 2026-12-14 **posBytes 必须立刻夹到 [0, totalB]**。
                     *
                     * 用户拖到片尾时 `posMs` 可能已略超 `durMs`，算出
                     * `posBytes > totalB`（真机崩溃日志：
                     * `Cannot coerce value to an empty range:
                     *  maximum 287610053 is less than minimum 287610329`）。
                     * 后面任何 `coerceIn(posBytes, totalB)` 都会因为下界 > 上界抛
                     * `IllegalArgumentException`，而且是主线程，直接闪退。
                     */
                    val posBytes = (totalB.toDouble() * posMs.toDouble() / durMs.toDouble())
                        .toLong()
                        .coerceIn(0L, totalB)
                    /**
                     * 用户口径（2026-11-27）**官方 getCachedBytes**（CacheWriter 自己就用这个）。
                     * 语义 = 从播放位置往后，本地真实可读的字节数。
                     */
                    val landed = xyz.etkn.mobile.player.cache.VideoCache
                        .cachedBytesFrom(currentItem.id, posBytes, (totalB - posBytes).coerceAtLeast(0L))
                    /**
                     * 2026-12-14 **把「正在写但还没落盘」的进度也算进去**。
                     *
                     * `cachedBytesFrom` 只认 SimpleCache 已提交的 span；
                     * 后台预加载 1MB 分片写完才提交，慢网时缓冲条就一格一格跳。
                     * `preloadWrittenBytes` 是 CacheWriter 的 ProgressListener
                     * 每 250ms 更新的实时位置 —— 取两者较大值，条才能连续走。
                     *
                     * 上限必须夹到 [posBytes, totalB]：写入进度是绝对字节位置，
                     * 夹一下防止它跑到播放点之前（换集瞬间可能读到旧值）。
                     */
                    val inflight = xyz.etkn.mobile.player.cache.VideoCache.preloadWrittenBytes()
                        /** 2026-12-14 双重兜底：上界自己也保证不小于下界。 */
                        .coerceIn(posBytes, totalB.coerceAtLeast(posBytes))
                    val ahead = maxOf(landed, inflight - posBytes).coerceAtLeast(0L)
                    if (ahead <= 0) {
                        posMs
                    } else {
                        val aheadMs = (durMs.toDouble() * ahead.toDouble() / totalB.toDouble()).toLong()
                        posMs + aheadMs
                    }
                }
            }
            /**
             * 用户口径（2026-11-24）**气泡不亮的根因就在这里**。
             *
             * currentComplete 原来只由 pullWindow 的返回值决定，
             * 而 pullWindow 在「窗口已够、本轮没下载」时返回 false ——
             * 缓冲条都铺到片尾了，currentComplete 还是 false，气泡永远不亮。
             *
             * 现在按真实缓冲位置直接判定：
             * 当前集已缓冲到的毫秒数，是否已经到（或非常接近）片尾。
             * 阈值 2 秒：留一点余量，避免因字节换算误差永远差几百毫秒。
             */
            /**
             * 2026-12-03（#362）**这里原来错用了入参 `durationMs`**。
             *
             * 上面（约 2038 行）已经算出四路兜底的 `durMs`：
             * `tick 参数 → 服务端 runTimeTicks → 播放器实时值`。
             * 但这一行判的是**入参** `durationMs` —— 而 `.strm` 这类片源
             * 该参数恒为 0，条件永远不成立 → `markCurrentComplete(true)` 从不触发
             * → 下一集预加载永远不启动。
             */
            val tickDurMs = when {
                durationMs > 0 -> durationMs
                serverDurationMs > 0 -> serverDurationMs
                (player?.duration ?: 0L) > 0 -> player!!.duration
                else -> 0L
            }
            if (tickDurMs > 0 && cachedMs >= tickDurMs - 2_000) {
                PlaybackCache.markCurrentComplete(true)
            }
            _ui.update {
                it.copy(
                    cachedPosition = cachedMs,
                    /**
                     * 2026-12-13 气泡改为**按 itemId 校验**，不再直接读全局标志。
                     *
                     * 三个条件全部满足才为 true：归属是当前集、
                     * 当前集已缓冲到片尾、下一集确实已铺好且就是当前集的下一集。
                     * 切集瞬间任何残留状态都会被这里挡掉。
                     */
                    nextPreloaded = PlaybackCache.isNextReadyFor(
                        itemId = item?.id,
                        nextItemId = nextUrl?.first,
                    ),
                )
            }
        }
    }


    /**
     * 用户口径（2026-11-23）：直接用本地缓存文件起播（零网络）。
     *
     * 不经过 PlaybackInfo —— 命中完整缓存时直链根本用不上。
     * 播放器内核仍然按设置选（默认 Exo），数据源已按 scheme 分发，
     * file:// 会走 FileDataSource。
     */
    /**
     * 2026-12-14 **整集已完整落到 SimpleCache 时，从缓存零网络起播**。
     *
     * 用占位 URI `https://cache.local/<itemId>` + `setCustomCacheKey(itemId)`：
     * `CacheDataSource` 的 `CacheKeyFactory` 直接拿 key 去 SimpleCache 查 span，
     * 全部命中 → 整段读取不发任何请求。
     *
     * 为什么不复用 [playLocalFile]：那是老路径（`cacheDir/mediafiles/`）的真实文件，
     * 已经废弃；SimpleCache 的分片不是单文件，只能由 CacheDataSource 拼。
     *
     * 字幕/音轨偏好与 [playSource] 保持一致（本地字幕优先挂上）。
     */
    private fun playFromSimpleCache(base: Item, startMs: Long) {
        /**
         * 2026-12-17：占位 URI `https://cache.local/<itemId>` 只能由 ExoPlayer 的
         * CacheDataSource 拦截；mpv 底层走 libcurl，不认 cache.local。
         * 此分支固定使用 Engine.Exo（需要 MPV 的情况已在调用前跳过）。
         */
        val engineWant = Engine.Exo
        val p = runCatching { ensurePlayer(engineWant) }.getOrNull() ?: return
        val savedPick = subPrefs.getString("pick_${base.id}", null)
        val localSubtitles = SubtitleSearch.listLocalSubtitles(context, base.id).mapNotNull { subFile ->
            val mime = subtitleMimeByName(subFile.name) ?: return@mapNotNull null
            val isPicked = savedPick == "local:${subFile.name}"
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                .setMimeType(mime)
                .setLanguage("zh")
                .setLabel("本地 · ${subFile.nameWithoutExtension}")
                .setId("local-${subFile.name}")
                .setSelectionFlags(if (isPicked) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        val media = MediaItem.Builder()
            .setUri(Uri.parse("https://cache.local/${base.id}"))
            .setCustomCacheKey(base.id)
            .setMediaId(base.id)
            .apply { if (localSubtitles.isNotEmpty()) setSubtitleConfigurations(localSubtitles) }
            .build()
        /**
         * ★ 不需要再挂数据源工厂。
         *
         * ExoPlayer 是 `PlayerFactory` 建的，那边已经在 `ExoPlayer.Builder`
         * 上 `setMediaSourceFactory(videoSources(...))`，内部就是 CacheDataSource；
         * 这里只给 MediaItem 一个「占位 URI + customCacheKey」，
         * 缓存 key 命中就整段从 SimpleCache 读。
         *
         * （`setMediaSourceFactory` 只在 Builder 上有，ExoPlayer 接口没有 ——
         *   直接对实例调是 `Unresolved reference`，CI 已实测。）
         */
        if (p is ExoPlayer && startMs > 0L) {
            p.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            p.setMediaItem(media)
            p.seekTo(startMs)
        } else {
            (p as? ExoPlayer)?.setSeekParameters(SeekParameters.EXACT)
            p.setMediaItem(media, startMs.coerceAtLeast(0L))
        }
        p.prepare()
        p.playWhenReady = true
        startProgressLoop()
        android.util.Log.i(TAG, "simple-cache play item=${base.id} at=${startMs}ms engine=$engineWant")
    }

    private fun playLocalFile(base: Item, file: java.io.File, startMs: Long) {
        val uri = Uri.fromFile(file)
        val engineWant = engineForLocal()
        val p = runCatching { ensurePlayer(engineWant) }.getOrNull() ?: return
        /**
         * 2026-12-05（本地缓存播本地字幕）**走本地文件这条路时也要挂字幕**。
         *
         * 原来这里只 `setUri`，压根没带 SubtitleConfiguration ——
         * 于是「整集已缓存、播的是本地文件」这种情况下，本地下载的字幕完全不出现，
         * 用户看到的就是「字幕明明下载了，播起来还是没有」。
         */
        val savedPick = subPrefs.getString("pick_${base.id}", null)
        val localSubtitles = SubtitleSearch.listLocalSubtitles(context, base.id).mapNotNull { subFile ->
            val mime = subtitleMimeByName(subFile.name) ?: return@mapNotNull null
            val isPicked = savedPick == "local:${subFile.name}"
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                .setMimeType(mime)
                .setLanguage("zh")
                .setLabel("本地 · ${subFile.nameWithoutExtension}")
                .setId("local-${subFile.name}")
                .setSelectionFlags(if (isPicked) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        android.util.Log.i("ETKN-Sub", "playLocalFile id=${base.id} saved=$savedPick localSubs=${localSubtitles.size}")
        if (savedPick == "off") {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } else if (savedPick?.startsWith("local:") == true) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
        val media = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(base.id)
            .setSubtitleConfigurations(localSubtitles)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(_ui.value.title)
                    .setSubtitle(_ui.value.subtitle)
                    .build(),
            )
            .build()
        android.util.Log.i(TAG, "playLocal uri=$uri on ${engine?.label}")
        /**
         * 2026-12-06：本地文件起播同样要「先 setMediaItem 再 seekTo」，
         * 理由同在线起播那处 —— setMediaItem(media, startMs) 不吃 SeekParameters。
         */
        if (p is ExoPlayer && startMs > 0L) {
            p.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
            p.setMediaItem(media)
            p.seekTo(startMs)
        } else {
            (p as? ExoPlayer)?.setSeekParameters(SeekParameters.EXACT)
            p.setMediaItem(media, startMs.coerceAtLeast(0))
        }
        p.prepare()
        p.playWhenReady = true
        startProgressLoop()
    }

    /** 本地文件起播时内核选择：尊重 forcedEngine（拖动触发自动切 MPV 后不再被拉回 Exo）。 */
    private fun engineForLocal(): Engine {
        forcedEngine?.let { return it }
        return when (settings.engine) {
            PlayerEngine.Exo -> Engine.Exo
            PlayerEngine.Mpv -> Engine.Mpv
            PlayerEngine.Auto -> Engine.Exo
        }
    }

    /** 当前集缓存完成后，取下一集直链并交给流水线。 */
    private fun startNextIfIdle(current: Item) {
        // 「预加载下一集」开关：只管下一集，和当前集的缓存窗口无关
        if (!settings.preloadNext) {
            android.util.Log.i(TAG, "preload skip: 开关关闭")
            return
        }
        /**
         * 用户口径（2026-11-27）**每一步都要有日志**，否则「气泡不亮」无法定位。
         * 之前日志里只有 next=null，看不出是「没取到下一集」还是「取了但没预加载」。
         */
        val nextItem = _ui.value.next
        if (nextItem == null) {
            // 只在请求确实完成、且服务端确认没有下一集时才报，避免误导。
            if (nextResolved && !nextFetching) {
                android.util.Log.i(TAG, "preload skip: next 为空（nextEpisode 返回无下一集）")
            }
            return
        }
        // 已经取过这一集的直链就不再重复取
        if (nextUrl?.first == nextItem.id) return
        if (nextFetching) return
        nextFetching = true
        scope.launch {
            runCatching {
                val info = api.playbackInfo(nextItem.id)
                val source = info.sources.firstOrNull() ?: return@runCatching
                val url = PlaybackAddress.resolve(source, session.server, session.token, session.userId)
                nextUrl = nextItem.id to url
                /**
                 * 用户口径（2026-11-24）：把下一集的片头结束位置和总时长记下来，
                 * 供「片头优先」的预加载量计算（片头后 1 分钟不受配额限制）。
                 */
                // chapters / runTimeTicks 都在 MediaSource 上，不在 PlaybackInfo
                nextIntroEndMs = source.chapters
                    .firstOrNull { it.markerType == "IntroEnd" }
                    ?.startTicks?.div(TICKS_PER_MS) ?: -1L
                nextDurationMs = source.runTimeTicks.takeIf { it > 0 }?.div(TICKS_PER_MS) ?: 0L
                /**
                 * 用户口径（2026-11-27）**这里只负责「取下一集直链」，绝不在这里开始预加载**。
                 *
                 * 修的 bug（用户截图实证）：「刚播放就把下一集给预加载出来了？」
                 * —— 1:52 / 33:04 刚开始播，下一集就已经在下了。
                 *
                 * 根因：这里原来直接调 PlaybackCache.pipeline(...)，
                 * 而 tickCache 是每秒调一次、只要 nextUrl==null 就会进来，
                 * 于是起播那一秒就绕过了 shouldPreload 判断，立刻开始铺下一集。
                 *
                 * 现在：本函数只取直链 + 片头/时长信息，写进 nextUrl / nextIntroEndMs。
                 * 真正什么时候铺，由 tickCache 里的 shouldPreload 统一决定
                 * （缓冲到片尾 或 剩余不足 5 分钟）。
                 */
            }
            nextFetching = false
        }
    }

    /**
     * 用户口径（2026-11-23）：播放器底部要有「上一集」。
     * ETKN 没有 /PreviousEpisode（404），所以用 EpisodePage 拉整季列表，
     * 找到当前集在列表里的位置，取前一个。
     */
    fun playPrevious() {
        val current = item ?: return
        if (!current.isEpisode) return
        val seriesId = current.seriesId ?: return
        stopReporting()
        loadJob?.cancel()
        /** 2026-12-03（#364）切集不再沿用上一集在详情页手选的音轨/字幕索引。 */
        audioPreference = null
        subtitlePreference = null
        loadJob = scope.launch {
            try {
                val page = api.episodePage(seriesId, current.seasonId, anchorId = current.id, limit = 200)
                val list = page.items
                val index = list.indexOfFirst { it.id == current.id }
                val prev = when {
                    index > 0 -> list[index - 1]
                    index == 0 && page.startIndex > 0 -> {
                        val backStart = (page.startIndex - 1).coerceAtLeast(0)
                        val backLimit = 1
                        api.episodePage(seriesId, current.seasonId, start = backStart, limit = backLimit).items.lastOrNull()
                    }
                    else -> null
                }
                if (prev == null) {
                    val msg = if (index < 0) "未在剧集列表中找到当前集" else "已经是第一集"
                    Log.w(TAG, "playPrevious no prev: item=${current.id} season=${current.seasonId} start=${page.startIndex} size=${list.size} total=${page.total} index=$index")
                    _ui.update { it.copy(error = msg) }
                    return@launch
                }
                Log.i(
                    TAG,
                    "playPrevious cur=${current.id}(ep=${current.indexNumber},name=${current.name}) " +
                        "-> prev=${prev.id}(ep=${prev.indexNumber},name=${prev.name}) " +
                        "index=$index size=${list.size} startIndex=${page.startIndex}",
                )
                load(prev.id, if (prev.userData.played) 0 else prev.positionMs, null, prev)
            } catch (error: Exception) {
                _ui.update { it.copy(loading = false, error = error.message ?: "无法播放上一集") }
            }
        }
    }

    fun playNext(completed: Boolean = false) {
        val next = _ui.value.next ?: return
        /**
         * 用户口径（2026-11-26）：顺序很重要 ——
         * 先把「是否播完」写进去，再 stopReporting() 让 report("Stopped") 立刻读到；
         * report 内部已经把值快照成局部变量，所以后面 playSource 重置这个标志也不会影响已发出的请求。
         */
        completedBySkip = completed
        stopReporting()
        loadJob?.cancel()
        /** 2026-12-03（#364）同上：换集就回到服务端默认音轨/字幕。 */
        audioPreference = null
        subtitlePreference = null
        loadJob = scope.launch {
            try {
                load(next.id, if (next.userData.played) 0 else next.positionMs, null, next)
            } catch (error: Exception) {
                _ui.update { it.copy(loading = false, error = error.message ?: "无法播放下一集") }
            }
        }
    }

    fun playEpisode(episode: Item) {
        if (episode.id == item?.id) return
        stopReporting()
        loadJob?.cancel()
        /** 2026-12-03（#364）同上。 */
        audioPreference = null
        subtitlePreference = null
        loadJob = scope.launch {
            try {
                load(episode.id, if (episode.userData.played) 0 else episode.positionMs, null, episode)
            } catch (error: Exception) {
                _ui.update { it.copy(loading = false, error = error.message ?: "无法播放") }
            }
        }
    }

    private fun onEnded() {
        completedBySkip = true
        /**
         * 用户口径（2026-11-23）：**「播完清掉该集缓存」之前是摆设**。
         *
         * PlaybackCache.afterEpisodeFinished() 全工程零调用，
         * 所以设置里的开关打开也不会删任何文件。
         * 现在在看完整集（或自动跳下一集）时真正调一次。
         */
        runCatching {
            // PlaybackCache 是 object（单例），这里直接走静态调用
            PlaybackCache.afterEpisodeFinished(context, settings, _ui.value.item?.id)
        }
        /**
         * 2026-12-03（#362）**「播完清掉该集缓存」开关真正生效**。
         *
         * 之前设置里 `cacheClearOnFinish` 打开也不会删任何文件 —— 没人调用 `VideoCache.remove`。
         * 顺序必须是「先停预载 → 再删」，否则 preloadLoop 还在往这个 itemId 写，
         * `removeResource` 会立刻被下一块数据重新建出来。
         */
        if (settings.cacheClearOnFinish) {
            _ui.value.item?.id?.let { id ->
                runCatching {
                    xyz.etkn.mobile.player.cache.VideoCache.stopPreload()
                    xyz.etkn.mobile.player.cache.VideoCache.remove(id)
                    android.util.Log.i("ETKN-Cache", "播完清理本集缓存 item=$id")
                }
            }
        }
        val sleeping = _ui.value.sleep == SleepTimer.EndOfItem
        if (sleeping) setSleepTimer(null)
        if (!sleeping && settings.autoPlayNext && _ui.value.next != null) playNext(completed = true)
        else {
            stopReporting()
            _ui.update { it.copy(finished = true) }
        }
    }

    // ---------- Skip segments ----------

    /**
     * 2026-12-15 **内网判断**：只有连的是内网地址（192.168.x.x / 10.x / 172.16-31.x /
     * localhost / *.local）时才轮询 `LiveChapters`。
     *
     * 用户口径（2026-12-15 原话）：
     * 「他这个跳广告，是只在内网的时候，因为源头是在 115 网盘，然后如果客户端本地播放，
     *   服务端那边会判断你是不是本地播放，如果是本地播放的话，他就把 115 网盘的本级数据
     *   或者这个正在观看的电影，这一集直接就全部缓存到本地，然后同时缓存下一集，
     *   这个时候它就有可以计算的东西了……在外网的时候，因为它服务端就不触发这个跳广告
     *   这个计算，所以说咱们要区分一下子内网和外网。如果要是内网播放的话，就正常轮询
     *   15 秒那个，如果要是外网播放，就不用」
     *
     * 判断只看 server 地址的字面量：解析成 host 后是私有网段/本机/`.local` 就算内网。
     * 不要去 resolve DNS（外网域名也可能解析到内网 IP 的假象、且会卡解析）。
     */
    private fun isLanServer(server: String): Boolean {
        val host = runCatching {
            val h = Uri.parse(server).host ?: server
            h.removePrefix("[").removeSuffix("]")
        }.getOrNull().orEmpty().lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        if (host.endsWith(".local")) return true
        // IPv4 私有段
        val p = host.split(".")
        if (p.size == 4 && p.all { it.toIntOrNull() != null }) {
            val a = p[0].toInt(); val b = p[1].toInt()
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || a == 127
        }
        return false
    }

    /**
     * 2026-12-15 **LiveChapters 轮询**（对齐 TV 端 0.1.140 `pollLiveChapters`）。
     *
     * 只在**内网** + 在线播放 + 前台时轮询，间隔 15 秒（TV 端就是这个值；
     * 失败时下一次也按 15 秒再试，TV 端失败是 20 秒，用户要求「正常轮询 15 秒」）。
     *
     * 必须带 `rev`：服务端返回 `Revision` 单调递增，`Changed=true` 才带新 `Chapters`。
     * 新章节进来后合并进 segments（保留原有的 Intro/Credits），并立即刷新 UI。
     */
    /** 2026-12-15：集变了就清空 LiveChapters 状态（避免上一集广告段串到新集）。 */
    private fun resetLiveChaptersForItem() {
        val cur = item?.id
        if (liveChaptersItemId != cur) {
            liveChapters = emptyList()
            liveChaptersRev = 0L
            liveChaptersItemId = cur
        }
    }

    private fun startLiveChaptersPolling() {
        liveChaptersJob?.cancel()
        resetLiveChaptersForItem()
        liveChaptersJob = scope.launch {
            var failures = 0
            while (isActive) {
                // 集/源在本轮循环中变了 → 交给新的 playSource 重启轮询
                if (item?.id != liveChaptersItemId) break
                val cur = item ?: break
                val src = source ?: break
                val ui = _ui.value
                if (ui.error != null) break
                try {
                    val live = api.liveChapters(cur.id, src.id, liveChaptersRev)
                    failures = 0
                    if (item?.id != liveChaptersItemId) break
                    if (live.revision > liveChaptersRev) liveChaptersRev = live.revision
                    if (live.changed && live.chapters.isNotEmpty()) {
                        liveChapters = live.chapters
                        val merged = (src.chapters + live.chapters)
                            .distinctBy { it.markerType to it.startTicks }
                        _ui.update {
                            it.copy(
                                segments = segments(
                                    merged,
                                    if (src.runTimeTicks > 0) src.runTimeTicks / TICKS_PER_MS else 0L,
                                ),
                            )
                        }
                        android.util.Log.i(
                            "ETKN-Skip",
                            "LiveChapters 更新 rev=${live.revision} chapters=${live.chapters.size}",
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failures++
                    android.util.Log.d("ETKN-Skip", "LiveChapters 轮询失败#$failures: ${e.message}")
                }
                delay(if (failures > 0) 20_000L else 15_000L)
            }
        }
    }

    private fun stopLiveChaptersPolling() {
        liveChaptersJob?.cancel()
        liveChaptersJob = null
        liveChapters = emptyList()
        liveChaptersRev = 0L
        liveChaptersItemId = null
    }

    /**
     * 2026-12-15：切后台暂停轮询（只取消协程，**不清空** liveChapters/rev/itemId，
     * 否则切回前台会丢失已拿到的广告段或重复拉全量）。
     */
    fun pauseLiveChaptersPolling() {
        liveChaptersJob?.cancel()
        liveChaptersJob = null
    }

    /** 2026-12-15：回前台恢复轮询。 */
    fun resumeLiveChaptersPolling() {
        if (released || offline) return
        if (item == null || source == null) return
        if (liveChaptersJob?.isActive == true) return
        startLiveChaptersPolling()
    }

    private fun segments(chapters: List<xyz.etkn.mobile.data.model.Chapter>, durationMs: Long): List<SkipSegment> {
        val out = ArrayList<SkipSegment>(3)
        val introStart = chapters.firstOrNull { it.markerType == "IntroStart" }?.startTicks?.div(TICKS_PER_MS)
        val introEnd = chapters.firstOrNull { it.markerType == "IntroEnd" }?.startTicks?.div(TICKS_PER_MS)
        var intro: SkipSegment? = if (introEnd != null && introEnd > (introStart ?: 0)) {
            SkipSegment(SkipSegment.Kind.Intro, introStart ?: 0, introEnd)
        } else {
            null
        }
        val creditsStart = chapters.firstOrNull { it.markerType == "CreditsStart" }?.startTicks?.div(TICKS_PER_MS)
            ?.takeIf { it > 0 }
        val creditsEnd = if (durationMs > 0) durationMs else Long.MAX_VALUE
        var credits: SkipSegment? = creditsStart?.let { SkipSegment(SkipSegment.Kind.Credits, it, creditsEnd) }

        val adRegions = ArrayList<SkipSegment>(2)
        var adStart: Long? = null
        for (c in chapters.sortedBy { it.startTicks }) {
            when (c.markerType) {
                "CommercialStart" -> if (adStart == null) adStart = c.startTicks.div(TICKS_PER_MS)
                "CommercialEnd" -> {
                    val s = adStart
                    if (s != null) {
                        val e = c.startTicks.div(TICKS_PER_MS)
                        if (e > s) adRegions += SkipSegment(SkipSegment.Kind.Ad, s, e)
                        adStart = null
                    }
                }
            }
        }
        adStart?.let { s ->
            val e = if (durationMs > 0) durationMs else Long.MAX_VALUE
            if (e > s) adRegions += SkipSegment(SkipSegment.Kind.Ad, s, e)
        }

        val remainingAds = ArrayList<SkipSegment>(adRegions.size)
        if (adRegions.isNotEmpty()) {
            // 1) 相邻广告段间隔 ≤ 5000ms 合并（对齐 TV ADJACENT_MERGE_GAP_MS）
            val merged = ArrayList<SkipSegment>(adRegions.size)
            merged += adRegions[0]
            for (i in 1 until adRegions.size) {
                val prev = merged[merged.size - 1]
                val cur = adRegions[i]
                if (cur.startMs - prev.endMs <= 5_000L) {
                    merged[merged.size - 1] = SkipSegment(SkipSegment.Kind.Ad, prev.startMs, maxOf(prev.endMs, cur.endMs))
                } else merged += cur
            }

            // 2) 片头前后 ≤ 5000ms 的广告直接并入片头
            for (ad in merged) {
                val curIntro = intro
                val nearIntro = curIntro != null &&
                    ad.startMs <= curIntro.endMs + 5_000L &&
                    ad.endMs >= curIntro.startMs - 5_000L
                if (nearIntro && curIntro != null) {
                    intro = SkipSegment(
                        SkipSegment.Kind.Intro,
                        minOf(curIntro.startMs, ad.startMs),
                        maxOf(curIntro.endMs, ad.endMs),
                    )
                } else {
                    remainingAds += ad
                }
            }

            // 3) 尾部广告链并入片尾（对齐 TV SkipSegments.java）：
            //    位于总时长 ≥ 55%（且片头结束 30s 后）、距 CreditsStart ≤ 150000ms 的广告，
            //    及其前方间隔 ≤ 20000ms 的链式广告，统一合并进 Credits 拉到末尾。
            val curCredits = credits
            if (curCredits != null && durationMs > 0L && remainingAds.isNotEmpty()) {
                val minStartByRatio = (durationMs * 55L) / 100L
                val minStartByIntro = (intro?.endMs ?: 0L) + 30_000L
                val tailMinStart = maxOf(minStartByRatio, minStartByIntro)
                var mergedStart = curCredits.startMs
                var changed = false
                for (i in remainingAds.indices.reversed()) {
                    val ad = remainingAds[i]
                    val gapLimit = if (changed) 20_000L else 150_000L
                    if (ad.startMs >= tailMinStart && ad.endMs >= mergedStart - gapLimit) {
                        mergedStart = minOf(mergedStart, ad.startMs)
                        changed = true
                        remainingAds.removeAt(i)
                    } else if (changed) {
                        break
                    }
                }
                if (changed) {
                    credits = SkipSegment(SkipSegment.Kind.Credits, mergedStart, creditsEnd)
                }
            }
        }

        intro?.let { out += it }
        out += remainingAds
        credits?.let { out += it }
        return out
    }

    /** Segment active at [positionMs] (pure; safe to call during composition). */
    fun segmentAt(positionMs: Long): SkipSegment? {
        val ui = _ui.value
        if (ui.skipMode == SkipMode.Off) return null
        // 用户口径（2026-11-23）：原来要求「距结束至少 1 秒」才算在段内，
        // 结果续播点恰好落在最后 1 秒时不显示按钮、也不跳。容差收到 300ms，
        // 并且允许当前位置正好等于结束点之前一点点就算命中。
        return ui.segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 300 }
    }

    /**
     * Auto mode：片头、片尾都自动跳（用户口径 2026-11-23）。
     * 原来只处理 Intro，所以片尾永远只显按钮不跳。
     * Credits 自动跳同样只触发一次，避免播完又回跳。
     * 2026-12-15：广告 Ad（可多段）每段只自动跳一次。
     */
    fun autoSkip(segment: SkipSegment): Boolean {
        if (_ui.value.skipMode != SkipMode.Auto) return false
        return when (segment.kind) {
            SkipSegment.Kind.Intro -> {
                if (autoSkippedIntro) return false
                autoSkippedIntro = true
                android.util.Log.i(
                    "ETKN-Skip",
                    "autoSkip Intro start=${segment.startMs}ms end=${segment.endMs}ms",
                )
                player?.seekTo(segment.endMs)
                true
            }
            SkipSegment.Kind.Ad -> {
                val key = "${segment.startMs}-${segment.endMs}"
                if (!autoSkippedAds.add(key)) return false
                android.util.Log.i(
                    "ETKN-Skip",
                    "autoSkip Ad start=${segment.startMs}ms end=${segment.endMs}ms",
                )
                player?.seekTo(segment.endMs)
                true
            }
            SkipSegment.Kind.Credits -> {
                if (autoSkippedCredits) return false
                autoSkippedCredits = true
                skip(segment)
                true
            }
        }
    }

    /**
     * 用户口径（2026-11-23）：用户在 5 秒倒计时期间点了「取消」。
     * 表示这一段这次不要自动跳 —— 把已跳标记置上，倒计时就不会再触发。
     * 拖动进度回到片头之前会由 resetAutoSkipIfBefore 复位，之后仍然能自动跳。
     */
    fun cancelAutoSkip(segment: SkipSegment) {
        when (segment.kind) {
            SkipSegment.Kind.Intro -> autoSkippedIntro = true
            SkipSegment.Kind.Ad -> autoSkippedAds.add("${segment.startMs}-${segment.endMs}")
            SkipSegment.Kind.Credits -> autoSkippedCredits = true
        }
    }

    /**
     * 统一用户 seek 入口：
     * 当 ExoPlayer 解析出该片源为不可拖动（isCurrentMediaItemSeekable=false，例如缺少 sidx 的 fMP4）时，
     * Auto 模式下自动切到 MPV 并直接从 targetMs 起播，避免 Exo 将 seek 强制归零回弹到 0:00。
     */
    fun seekTo(targetMs: Long) {
        val p = player ?: return
        val safeTarget = targetMs.coerceAtLeast(0L)
        val canSwitch = engine == Engine.Exo &&
            settings.engine == PlayerEngine.Auto &&
            !p.isCurrentMediaItemSeekable &&
            p.duration > 0L &&
            !released
        // 2026-12-16：simple-cache 起播时 source 一直是 null → 自动切 MPV 分支进不去。
        // 先兜底从 _ui.sources 取当前源；仍取不到就按下面第 3 种情况后台补拉。
        val cur = source ?: _ui.value.sources.getOrNull(_ui.value.sourceIndex)
        if (canSwitch) {
            Log.i(TAG, "Exo 不可拖动(seekable=false dur=${p.duration}ms)，自动切换 MPV 并跳转至 ${safeTarget}ms")
            forcedEngine = Engine.Mpv
            item?.id?.let { EngineMemory.remember(context, it, Engine.Mpv) }
            showNotice("当前片源已切换 MPV 以支持拖动")
            val curItem = item
            val localFile = curItem?.let { PlaybackCache.localFileById(context, it.id) }
            when {
                cur != null -> runCatching { playSource(cur, safeTarget) }
                    .onFailure { Log.e(TAG, "seek 自动切 MPV 失败", it) }
                localFile != null && curItem != null ->
                    runCatching { playLocalFile(curItem, localFile, safeTarget) }
                        .onFailure { Log.e(TAG, "seek 自动切 MPV(本地文件) 失败", it) }
                curItem != null -> scope.launch {
                    runCatching {
                        val info = api.playbackInfo(curItem.id)
                        if (info.sources.isNotEmpty() && item?.id == curItem.id) {
                            source = info.sources.first()
                            _ui.update { it.copy(sources = info.sources, sourceIndex = 0, sourcesItemId = curItem.id) }
                            playSource(info.sources.first(), safeTarget)
                        }
                    }.onFailure { Log.e(TAG, "seek 自动切 MPV(补拉片源) 失败", it) }
                }
            }
            return
        }
        if (engine == Engine.Exo && !p.isCurrentMediaItemSeekable && p.duration > 0L) {
            showNotice("当前片源不支持 Exo 拖动，请切到 MPV")
        }
        p.seekTo(safeTarget)
    }

    /**
     * 2026-12-05（在线字幕）**挂载刚下载到本机的字幕**。
     *
     * 外挂字幕在 Media3 里只能随 MediaItem 一起设置，不能单条热插 ——
     * 所以这里是「带着当前位置重开一次播放源」，新字幕就跟着新 MediaItem 上去了。
     * 重开很快（同 URL、同缓存 key），不会从头起播。
     */
    fun attachLocalSubtitle(file: File, diffHint: String? = null) {
        val cur = source ?: return
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        /**
         * 2026-12-05（本地字幕不生效）**先把「关闭字幕」的旧意图清掉**。
         *
         * 用户先前点过「关闭」时 `subtitlePreference == -1`，同时播放器上
         * `C.TRACK_TYPE_TEXT` 是 disabled 状态。这两样都会把刚下载的本地字幕
         * 挡在门外 —— 表现就是「点了下载、提示已加载，画面上什么都没有」。
         */
        subtitlePreference = null
        item?.id?.let { subPrefs.edit().putString("pick_$it", "local:" + file.name).apply() }
        player?.let { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
        if (!released) {
            runCatching { playSource(cur, pos) }
                .onFailure { Log.e(TAG, "挂载本地字幕失败", it) }
            showNotice(if (diffHint.isNullOrBlank()) "已应用本地字幕" else "已应用字幕（$diffHint）")
        }
    }

    /** 当前视频总时长（毫秒），字幕搜索用来做时长匹配。 */
    fun currentDurationMs(): Long {
        val p = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
        return p.takeIf { it > 0 } ?: serverDurationMs
    }

    /**
     * 用户口径（2026-11-23）：手动拖回片头前（或重播）时，重置「已自动跳过」标记，
     * 这样再进片头还会自动跳一次。原来该标记一旦置 true 本视频内永不复位。
     */
    fun resetAutoSkipIfBefore(positionMs: Long) {
        _ui.value.segments.firstOrNull { it.kind == SkipSegment.Kind.Intro }?.startMs?.let { introStart ->
            if (positionMs <= introStart + 1_000) autoSkippedIntro = false
        }
        _ui.value.segments.firstOrNull { it.kind == SkipSegment.Kind.Credits }?.startMs?.let { creditsStart ->
            if (positionMs <= creditsStart + 1_000) autoSkippedCredits = false
        }
        // 2026-12-15：拖回广告段起点之前，把该段的「已自动跳过」也复位
        _ui.value.segments.filter { it.kind == SkipSegment.Kind.Ad }
            .filter { positionMs <= it.startMs + 1_000 }
            .forEach { autoSkippedAds.remove("${it.startMs}-${it.endMs}") }
    }

    fun skip(segment: SkipSegment) {
        val player = player ?: return
        when (segment.kind) {
            SkipSegment.Kind.Intro -> {
                android.util.Log.i(
                    "ETKN-Skip",
                    "manualSkip Intro start=${segment.startMs}ms end=${segment.endMs}ms",
                )
                player.seekTo(segment.endMs)
            }
            SkipSegment.Kind.Ad -> {
                android.util.Log.i(
                    "ETKN-Skip",
                    "manualSkip Ad start=${segment.startMs}ms end=${segment.endMs}ms",
                )
                player.seekTo(segment.endMs)
            }
            SkipSegment.Kind.Credits -> if (_ui.value.next != null) playNext(completed = true) else player.seekTo(player.duration.coerceAtLeast(0))
        }
    }

    // ---------- Tracks ----------

    private fun publishTracks(tracks: Tracks) {
        val src = source
        val audioStreams = src?.audio.orEmpty()
        val textStreams = src?.subtitles?.filterNot { it.isExternal }.orEmpty()
        val audio = ArrayList<TrackOption>()
        val text = ArrayList<TrackOption>()
        var audioOrdinal = 0
        var textOrdinal = 0
        tracks.groups.forEachIndexed { g, group ->
            for (t in 0 until group.length) {
                if (!group.isTrackSupported(t, true)) continue
                val format = group.getTrackFormat(t)
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> {
                        if (format.id in failedFormats) continue
                        val stream = discStream(format, audioStreams) ?: audioStreams.getOrNull(audioOrdinal++)
                        audio += TrackOption(g, t, audioLabel(format, stream), group.isTrackSelected(t))
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val external = format.id?.contains("ext-") == true
                        val stream = if (external) null else discStream(format, textStreams) ?: textStreams.getOrNull(textOrdinal++)
                        val server = stream ?: src?.subtitles?.firstOrNull { external && format.id?.endsWith("ext-${it.index}") == true }
                        text += TrackOption(g, t, textLabel(format, stream), group.isTrackSelected(t), server, format.id)
                    }
                }
            }
        }
        val textDisabled = player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        _ui.update { it.copy(audio = audio, text = text, textEnabled = !textDisabled && text.any { o -> o.selected }) }
        followSubtitleOffset(text.firstOrNull { it.selected }?.takeUnless { textDisabled })
    }

    /**
     * Disc tracks carry their PID (`etkn-ts-<pid>-<mime>`); the server's disc probe reports the same
     * PID as `TransportStreamId`, so labels never depend on track order. TrueHD and its AC3 core
     * share a PID, so the codec family must agree too.
     */
    private fun discStream(format: Format, streams: List<MediaStream>): MediaStream? {
        val pid = BlurayMediaSourceFactory.discPid(format.id).takeIf { it > 0 } ?: return null
        val matches = streams.filter { it.transportStreamId == pid }
        if (matches.size <= 1) return matches.firstOrNull()
        return matches.firstOrNull { sameCodec(it.codec, format.sampleMimeType) }
    }

    /**
     * 用户口径（2026-11-27）**设备到底能不能解这个视频编码**（真实查询，不猜）。
     *
     * 为什么不能靠编码白名单：
     *  · 不同机器支持的编码不一样（这台能解 msmpeg4v2，那台可能不能）
     *  · 系统还分硬解/软解/FFmpeg 扩展，硬编码名单必然漏
     *
     * 用 Android 官方的 MediaCodecList 查：有任何一个解码器支持这个 mime 就算能解。
     * 查不到 → 交给 mpv（它自带完整的 FFmpeg 解码器集合）。
     */
    private fun canDecode(mimeType: String): Boolean {
        if (mimeType.isBlank()) return false
        return runCatching {
            val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
        }.getOrDefault(true)   // 查询本身失败时假定能解（不因此误切内核）
    }

    private fun sameCodec(codec: String, mime: String?): Boolean = when (codec.lowercase(Locale.ROOT)) {
        "truehd", "mlp" -> mime == MimeTypes.AUDIO_TRUEHD
        "ac3" -> mime == MimeTypes.AUDIO_AC3
        "eac3" -> mime == MimeTypes.AUDIO_E_AC3
        else -> codec.lowercase(Locale.ROOT).startsWith("dts") && mime == MimeTypes.AUDIO_DTS_HD
    }

    /** Per-PID facts from the server's disc probe (size, channels) for gaps the demuxer leaves. */
    private fun discHints(chosen: MediaSource): Map<Int, DiscHint> =
        chosen.streams.filter { it.transportStreamId > 0 }
            .associate { it.transportStreamId to DiscHint(it.width, it.height, it.channels) }

    /**
     * Starts on the server's default audio and subtitle, which follow the account's language
     * priority (默认音轨 / 默认字幕); without one, the subtitle the source marks as default. Disc
     * tracks are matched by PID, external subtitles by their sideloaded id, the rest by their
     * order among the file's own streams; `-1` turns subtitles off.
     *
     * Each type is settled once its track exists: mpv adds external subtitles only after the file
     * has loaded, so the first track list may not have them yet. A pick by the user settles it too.
     */
    private fun applyServerTracks(tracks: Tracks) {
        if (pendingDefaults.isEmpty() || tracks.isEmpty) return
        val src = source ?: return
        val player = player ?: return
        val params = player.trackSelectionParameters.buildUpon()
        var changed = false
        fun settle(type: Int, wanted: MediaStream?, streams: List<MediaStream>) {
            if (type !in pendingDefaults) return
            if (wanted == null) {
                pendingDefaults -= type
                return
            }
            val (group, index) = findTrack(tracks, type, streams, wanted) ?: return // not in the player yet
            pendingDefaults -= type
            if (!group.isTrackSupported(index) || group.isTrackSelected(index)) return
            params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).setTrackTypeDisabled(type, false)
            changed = true
        }
        /**
         * 用户口径（2026-11-27，#16）**详情页选过的音轨/字幕优先，其次才用服务端默认**。
         *
         * 修的 bug：详情页的音轨/字幕选项点了只是收起菜单（`onSelected = { }` 空函数），
         * 播放时也完全不看用户选了什么 —— 永远按服务端的 `DefaultAudioStreamIndex` 走。
         *
         * 现在取值优先级：
         *  ① 用户在详情页明确选的索引（`audioPreference` / `subtitlePreference`）
         *  ② 服务端 DefaultAudioStreamIndex / DefaultSubtitleStreamIndex
         *  ③ 第一条 / 标了 isDefault 的那条
         * `subtitlePreference == -1` 表示用户选了「关闭字幕」。
         */
        val wantedAudioIndex = audioPreference ?: src.defaultAudioIndex
        settle(C.TRACK_TYPE_AUDIO, src.audio.firstOrNull { it.index == wantedAudioIndex }
            ?: src.audio.firstOrNull(), src.audio)
        /**
         * 2026-12-05（字幕记忆）**优先级：详情页本次传入 > 本集记忆 > 服务端默认**。
         *
         * 用户手选过一条字幕，换集回来、退出重进都不该被打回默认。
         * 只有这三层都没有时才落到 `isDefault`。
         */
        val savedPick = savedSubtitlePick()
        /**
         * 详情页点「本地字幕」时传的是 `Int.MIN_VALUE` 这个哨兵值（服务端没有对应索引）。
         * 直接拿它当 subtitlePreference 会把记忆读取整段跳过，这里必须先剔掉。
         */
        var subtitle = subtitlePreference?.takeIf { it != Int.MIN_VALUE }
        var localPickName: String? = null
        if (subtitle == null && savedPick != null) {
            when {
                savedPick == "off" -> subtitle = -1
                savedPick.startsWith("local:") -> localPickName = savedPick.removePrefix("local:")
                savedPick.startsWith("server:") ->
                    subtitle = savedPick.removePrefix("server:").toIntOrNull()
            }
        }
        /**
         * 2026-12-05（本地字幕被 -1 顶掉，日志实锤）
         *
         * `savedPick = "local:xxx"` 时只给 `localPickName` 赋了值，`subtitle` 还是 null。
         * 这里没判断 `localPickName`，就把 `subtitle` 覆盖成服务端默认值；
         * 本片默认是 `-1`（默认关闭）→ 紧接着的路由把 `TRACK_TYPE_TEXT` 置为禁用。
         * 于是下面「按 id 匹配本地轨」那段条件不成立，整段被跳过。
         * 日志原样：`pending=[] ... localPick=xxx` / `apply changed=true disabled=[3]`。
         * 所以：本地记忆命中时**不回落**，也不许走 -1 关字幕这条。
         */
        if (subtitle == null && localPickName == null) {
            subtitle = src.defaultSubtitleIndex
                ?: src.subtitles.firstOrNull { it.isDefault }?.index
        }
        if (localPickName == null && subtitle == -1 && C.TRACK_TYPE_TEXT in pendingDefaults) {
            pendingDefaults -= C.TRACK_TYPE_TEXT
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            changed = true
        }
        android.util.Log.i("ETKN-Sub",
            "applyServerTracks pending=$pendingDefaults pref=$subtitlePreference saved=$savedPick " +
                "localPick=$localPickName groups=${tracks.groups.count { it.type == C.TRACK_TYPE_TEXT }}")
        /**
         * 记忆命中本地字幕：按轨道 id 精确选中（它不在服务端的 subtitles 列表里）。
         *
         * 2026-12-05（本地字幕永远选不上，真根因）
         * `tracks` 第一次回调时外挂字幕轨常常还没解析出来（MergingMediaSource 要多轮），
         * 这一轮循环匹配不到 → 进到下面 `settle(..., null, ...)`。
         * 而 `settle` 一看到 `wanted == null` 就会把 `C.TRACK_TYPE_TEXT` 从 `pendingDefaults`
         * 里删掉，于是后续那一轮真正有 `local-...` 轨的回调直接被 `pendingDefaults.isEmpty()` 挡在门口，
         * 永远选不上 —— 表现就是「提示已加载，画面上没字幕」。
         * 所以：只要用户明确记了本地字幕，就必须**一直等到它出现**，绝不提前清 pending。
         */
        var localSettled = false
        if (localPickName != null && C.TRACK_TYPE_TEXT in pendingDefaults) {
            val target = "local-" + localPickName
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_TEXT) continue
                for (t in 0 until group.length) {
                    val fmt = group.getTrackFormat(t)
                    android.util.Log.i("ETKN-Sub",
                        "textTrack id=${fmt.id} supported=${group.isTrackSupported(t)} " +
                            "selected=${group.isTrackSelected(t)} target=$target")
                    // 兼容 MPV 的 `local-xxx.srt` 与 Exo MergingMediaSource 的 `1:local-xxx.srt`
                    if (fmt.id?.endsWith(target) == true && group.isTrackSupported(t)) {
                        pendingDefaults -= C.TRACK_TYPE_TEXT
                        /**
                         * 2026-12-05：已选中但整类被禁用的情况也要重设一次。
                         * `isTrackSelected` 在「类型被 disabled」时可能仍返回 true，
                         * 只看它就会漏掉「选上了却不显示」这一态。
                         */
                        if (!group.isTrackSelected(t) ||
                            C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
                        ) {
                            params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, t))
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            changed = true
                        }
                        localSettled = true
                        break
                    }
                }
                if (localSettled) break
            }
        }
        // 关键：记了本地字幕但这一轮还没等到该轨时，不能 settle(null) 把 pending 清掉
        if (!localSettled && localPickName == null) {
            settle(C.TRACK_TYPE_TEXT, src.subtitles.firstOrNull { it.index == subtitle }, src.subtitles)
        }
        if (changed) {
            android.util.Log.i("ETKN-Sub",
                "apply changed=true disabled=${params.build().disabledTrackTypes}")
            player.trackSelectionParameters = params.build()
        }
    }

    /** The player's track for server stream [wanted] (one of [streams], the source's streams of that type). */
    private fun findTrack(tracks: Tracks, type: Int, streams: List<MediaStream>, wanted: MediaStream): Pair<Tracks.Group, Int>? {
        val ordinal = streams.filterNot { it.isExternal }.indexOf(wanted)
        var seen = 0
        for (group in tracks.groups) {
            if (group.type != type) continue
            for (t in 0 until group.length) {
                val format = group.getTrackFormat(t)
                val external = format.id?.contains("ext-") == true
                when {
                    wanted.isExternal -> if (format.id?.endsWith("ext-${wanted.index}") == true) return group to t
                    external -> Unit
                    BlurayMediaSourceFactory.discPid(format.id) > 0 -> if (discStream(format, listOf(wanted)) != null) return group to t
                    seen++ == ordinal -> return group to t
                }
            }
        }
        return null
    }

    /**
     * An audio decoder that cannot start (or decode) should not cost the whole film: move to the
     * next playable audio track — same language first — and resume where playback stopped.
     */
    private fun recoverAudio(error: PlaybackException): Boolean {
        val failure = error as? ExoPlaybackException ?: return false
        if (failure.type != ExoPlaybackException.TYPE_RENDERER) return false
        val format = failure.rendererFormat ?: return false
        if (MimeTypes.getTrackType(format.sampleMimeType) != C.TRACK_TYPE_AUDIO) return false
        failedFormats += format.id ?: return false
        val candidates = lastTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) && group.getTrackFormat(it).id !in failedFormats }.map { group to it }
        }
        val (group, index) = candidates.firstOrNull { (g, t) -> g.getTrackFormat(t).language == format.language }
            ?: candidates.firstOrNull() ?: return false
        val player = player ?: return false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
        player.prepare()
        showNotice("${codecName(format.sampleMimeType) ?: "该"}音轨无法解码，已切换音轨")
        return true
    }

    /** 把「这次选中的字幕」写成记忆；识别不出来就什么都不写（保持上一次）。 */
    private fun rememberSubtitlePick(option: TrackOption) {
        val id = item?.id ?: return
        val formatId = option.formatId
        /**
         * 2026-12-05（字幕记忆失效）**必须用 contains 而不是 startsWith**。
         *
         * ExoPlayer 的 MergingMediaSource 会把轨道 id 改写成 `1:local-xxx.srt` 这种带前缀的形式，
         * MPV 那边则是原样的 `local-xxx.srt`。用 startsWith 判断时 Exo 侧永远匹配不上，
         * 记忆根本没被写进去 —— 表现就是「选了本地字幕，换集回来又打回默认」。
         */
        val saved = when {
            formatId != null && formatId.contains("local-") -> "local:" + formatId.substringAfter("local-")
            option.stream != null -> "server:" + option.stream.index
            formatId != null && formatId.contains("ext-") -> "server:" + formatId.substringAfter("ext-")
            else -> null
        } ?: return
        subPrefs.edit().putString("pick_$id", saved).apply()
        android.util.Log.i("ETKN-Sub", "remember id=$id saved=$saved formatId=$formatId")
    }

    /** 读这集记住的字幕选择（"off" / "local:<文件名>" / "server:<index>"）。 */
    private fun savedSubtitlePick(): String? = item?.id?.let { subPrefs.getString("pick_$it", null) }

    fun selectTrack(option: TrackOption) {
        val player = player ?: return
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        pendingDefaults -= group.type
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .setTrackTypeDisabled(group.type, false)
            .build()
        /**
         * 2026-12-05（字幕记忆）**记住这次手动选的字幕**。
         *
         * 之前每集都是「服务端默认优先」，用户手选一条之后换集/重进又被打回默认，
         * 每次都得重选一遍。这里按轨道 id 分类存三种记忆：
         *  · `local:<文件名>`  本机下载的字幕（id 形如 `local-xxx.srt`）
         *  · `server:<index>`  服务端字幕（外挂 id 形如 `ext-3`，内嵌走 stream.index）
         *  · `off`             用户主动关了字幕
         */
        if (group.type == C.TRACK_TYPE_TEXT) rememberSubtitlePick(option)
    }

    fun disableSubtitles() {
        val player = player ?: return
        pendingDefaults -= C.TRACK_TYPE_TEXT
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        item?.id?.let { subPrefs.edit().putString("pick_$it", "off").apply() }
        android.util.Log.i("ETKN-Sub", "disableSubtitles id=${item?.id}")
    }

    // ---------- Hand-off ----------

    /** The playing version as a self-contained URL with its title, for another player or device. */
    fun portableStream(): Pair<String, String>? {
        val chosen = source ?: return null
        val url = runCatching { PlaybackAddress.portable(chosen, session.server, session.token, session.userId) }.getOrNull() ?: return null
        return url to listOf(_ui.value.title, _ui.value.subtitle).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    // ---------- Cast ----------

    private var castDevice: CastDevice? = null

    /** Hands the playing version to a renderer at the current position and pauses here. */
    fun castTo(device: CastDevice) {
        val (url, title) = portableStream() ?: return
        val position = player?.currentPosition ?: 0L
        scope.launch {
            runCatching { graph.cast.play(device, url, title, position) }
                .onSuccess {
                    castDevice = device
                    player?.pause()
                    _ui.update { it.copy(castingTo = device.name) }
                    showNotice("已投屏到 ${device.name}")
                }
                .onFailure { showNotice(it.message ?: "投屏失败") }
        }
    }

    fun stopCast() {
        val device = castDevice ?: return
        castDevice = null
        _ui.update { it.copy(castingTo = null) }
        graph.scope.launch { graph.cast.stop(device) }
    }

    // ---------- Sleep timer ----------

    private var sleepJob: Job? = null

    /** Pauses after the chosen time, or lets the current title end without moving on; null cancels. */
    fun setSleepTimer(timer: SleepTimer?) {
        sleepJob?.cancel()
        _ui.update { it.copy(sleep = timer) }
        if (timer == null || timer.minutes == 0) return
        sleepJob = scope.launch {
            delay(timer.minutes * 60_000L)
            player?.pause()
            _ui.update { it.copy(sleep = null) }
            showNotice("定时已到，已暂停")
        }
    }

    // ---------- Subtitle offset ----------

    /** Offsets chosen this session, by key: re-selecting a subtitle keeps its calibration. */
    private val offsets = HashMap<String, Int>()

    /**
     * Applies the selected subtitle's calibration (session pick, else the server's saved value).
     *
     * 2026-12-05（字幕偏移扩展）：原来只在「MPV + 服务端字幕轨带 offsetKey」时才给偏移控件，
     * 于是 Exo 内核、以及从网上搜来存到本机的字幕，都没有偏移入口。
     * 现在只要字幕开着、不是烧录字幕，就都给一份 offset 状态：
     *  · key 优先用服务端 offsetKey，本地字幕用 `local:<文件名>`
     *  · MPV 直接把毫秒交给 `sub-delay`
     *  · Exo 走 [shiftSubtitles] 里重写字幕副本的办法（Exo 没有运行时延迟接口）
     */
    private fun followSubtitleOffset(selected: TrackOption?) {
        /**
         * 2026-12-05（服务端字幕偶尔没偏移栏）**offsetKey 为空不等于「不能调」**。
         *
         * ETKN 只有一部分字幕流会下发 `SubtitleOffsetKey`，其余是空字符串。
         * 上一版在这里直接 return 把整行藏了 —— 用户看到的就是「有的片有偏移、有的没有」。
         * 现在空的用 `server:<index>` 兜底 key，值存在本机 sprefs，
         * 能力上与本机字幕一致（只是不往服务端写）。
         */
        if (selected == null || selected.stream?.burnedIn == true || !_ui.value.textEnabled) {
            _ui.update { it.copy(subtitleOffset = null) }
            return
        }
        val itemId = item?.id
        val formatId = selected.formatId
        val key: String
        val savedMs: Int
        if (formatId != null && formatId.contains("local-")) {
            val localName = formatId.substringAfter("local-")
            key = "local:$localName"
            savedMs = itemId?.let { subPrefs.getInt("offset_${it}_$localName", 0) } ?: 0
        } else {
            val stream = selected.stream ?: run {
                _ui.update { it.copy(subtitleOffset = null) }
                return
            }
            if (stream.offsetKey.isNotEmpty()) {
                key = stream.offsetKey
                savedMs = stream.offsetMs
            } else {
                key = "server:${stream.index}"
                savedMs = itemId?.let { subPrefs.getInt("offset_${it}_server_${stream.index}", 0) } ?: 0
            }
        }
        val shown = _ui.value.subtitleOffset
        if (shown?.key == key) return
        val ms = offsets[key] ?: savedMs
        offsets[key] = ms
        (player as? MpvPlayer)?.setSubtitleDelay(ms)
        _ui.update { it.copy(subtitleOffset = SubtitleOffset(key, ms, savedMs)) }
    }

    /** 当前选中本地字幕的稳定 key（没有本地字幕返回 null）。 */
    private fun localSubtitleKey(): String? {
        val id = item?.id ?: return null
        val first = SubtitleSearch.listLocalSubtitles(context, id).firstOrNull() ?: return null
        return "local:" + first.name
    }

    /**
     * 2026-12-05（零重载）**统一下设偏移，不再动媒体**。
     *
     * 上一版在 Exo 下靠「重写字幕副本 + 重开播放源」实现，整条视频要重新缓冲，
     * 表现为明显卡顿。现在 Exo 侧由 [PlayerFactory.OffsetTextRenderer] 接管：
     * 它只把喂给 TextRenderer 的时间戳平移，媒体本身原地不动，下一帧就生效。
     *
     * MPV 有自己的运行时 `sub-delay`，直接给。
     */
    fun setSubtitleOffset(targetMs: Int) {
        val current = _ui.value.subtitleOffset ?: return
        val ms = targetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        offsets[current.key] = ms
        _ui.update { it.copy(subtitleOffset = current.copy(ms = ms)) }
        (player as? MpvPlayer)?.setSubtitleDelay(ms)
    }

    fun shiftSubtitles(deltaMs: Int) {
        val current = _ui.value.subtitleOffset ?: return
        setSubtitleOffset(current.ms + deltaMs)
    }

    /** Stores the current calibration on the server for this version (only on the user's word). */
    fun saveSubtitleOffset() {
        val current = _ui.value.subtitleOffset ?: return
        val itemId = item?.id ?: return
        /**
         * 2026-12-05：本地字幕不归服务端管，调 API 只会被拒。
         * 它的校准存在本机 `etkn_sub_prefs` 的 `offset_<itemId>_<文件名>`，
         * 键必须与 followSubtitleOffset / playSource 读取时完全一致。
         */
        if (current.key.startsWith("local:") || current.key.startsWith("server:")) {
            val tail = current.key.removePrefix("local:").removePrefix("server:")
            val prefKey = if (current.key.startsWith("local:")) {
                "offset_${itemId}_$tail"
            } else {
                "offset_${itemId}_server_$tail"
            }
            subPrefs.edit().putInt(prefKey, current.ms).apply()
            _ui.update { ui ->
                ui.copy(subtitleOffset = ui.subtitleOffset?.takeIf { it.key == current.key }?.copy(saved = current.ms))
            }
            showNotice("字幕偏移已保存")
            return
        }
        val sourceId = source?.id ?: return
        scope.launch {
            runCatching { api.saveSubtitleOffset(itemId, sourceId, current.key, current.ms) }
                .onSuccess {
                    _ui.update { ui -> ui.copy(subtitleOffset = ui.subtitleOffset?.takeIf { it.key == current.key }?.copy(saved = current.ms)) }
                    showNotice("字幕偏移已保存")
                }
                .onFailure { showNotice(it.userMessage()) }
        }
    }

    /**
     * 2026-12-05（字幕大小 / 位置）**实时改字幕样式并持久化**。
     *
     * 两个值都不是「本集专用」而是全局偏好：用户调过一次，
     * 之后每部片都应该按这个来。MPV 有运行时属性直接改；
     * Exo 的改动由 PlayerScreen 的 `update` 读 `ui.subtitleScale/BottomPct` 跟着变。
     */
    fun setSubtitleStyle(scale: Float, bottomPct: Int) {
        val s = scale.coerceIn(0.6f, 1.8f)
        val b = bottomPct.coerceIn(0, 35)
        _ui.update { it.copy(subtitleScale = s, subtitleBottomPct = b) }
        prefs.edit().putFloat(PREF_SUB_SCALE, s).putInt(PREF_SUB_BOTTOM, b).apply()
        (player as? MpvPlayer)?.setSubtitleStyle(s, b)
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
        _ui.update { it.copy(speed = speed) }
    }

    // ---------- Danmaku ----------

    /** Starts or stops the feed to match server availability and the local switch. */
    private fun applyDanmaku() {
        val available = danmakuAvailable
        val wanted = available == true && _danmakuStyle.value.enabled && playSession.isNotEmpty() && item != null
        if (!wanted) closeDanmaku()
        val player = player
        if (wanted && danmakuFeed == null && player != null) {
            val current = item!!
            danmakuFeed = DanmakuFeed(
                api = api, scope = scope, player = player, itemId = current.id, playSession = playSession,
                onCues = { _danmakuCues.value = it },
                onNotice = ::showNotice,
                onServiceOff = { danmakuAvailable = false; applyDanmaku() },
            )
        }
        _ui.update { it.copy(danmakuSupported = available != null, danmakuOn = danmakuFeed != null) }
    }

    private fun closeDanmaku() {
        danmakuFeed?.close()
        danmakuFeed = null
        _danmakuCues.value = emptyList()
    }

    /** Persists the style; switching on re-checks the server when it last said the service was off. */
    fun setDanmakuStyle(style: DanmakuStyle) {
        val turningOn = style.enabled && !_danmakuStyle.value.enabled
        _danmakuStyle.value = style
        graph.scope.launch { graph.settings.setDanmaku(style) }
        if (turningOn && danmakuAvailable != true) {
            val expected = playSession
            scope.launch {
                val available = runCatching { api.danmakuAvailable() }.getOrDefault(false)
                if (expected != playSession) return@launch
                danmakuAvailable = available
                if (!available) showNotice("请在服务端增强功能中启用弹幕服务")
                applyDanmaku()
            }
        } else {
            applyDanmaku()
        }
    }

    private fun showNotice(message: String) = _ui.update { it.copy(notice = message) }

    fun clearNotice(message: String) = _ui.update { if (it.notice == message) it.copy(notice = null) else it }

    // ---------- Reporting ----------

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                delay(10_000)
                if (started) {
                    /**
                     * #378：**本地进度**先记（离线也记），再走服务端上报。
                     *
                     * `report()` 开头有 `if (offline) return` —— 下载内容播放时
                     * 完全不会上报，所以本地进度必须在这儿记，不能塞进 report() 里。
                     */
                    saveLocalProgress()
                    if (player?.isPlaying == true) report("Progress")
                }
            }
        }
    }

    /**
     * 把当前播放位置写进 [xyz.etkn.mobile.data.downloads.LocalProgress]。
     *
     * 只记本地，不碰网络。播放器每 10 秒调用一次；退出/切集时 `stopReporting` 也调一次，
     * 保证"最后看的位置"不会丢。
     */
    private fun saveLocalProgress() {
        val current = item ?: return
        val core = player ?: return
        val pos = runCatching { core.currentPosition }.getOrNull()?.coerceAtLeast(0) ?: return
        val dur = runCatching { core.duration }.getOrNull()
            ?.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
        if (pos <= 0L && dur <= 0L) return
        runCatching {
            xyz.etkn.mobile.data.downloads.LocalProgress.record(
                context = graph.app,
                itemId = current.id,
                positionMs = pos,
                durationMs = dur,
            )
        }
    }

    private fun stopReporting() {
        progressJob?.cancel()
        /**
         * 用户口径（2026-11-26）：只要已经起播过（started），退出/切集就要发一次 Stopped，
         * 把当前进度落到服务端。这样「播了几集后退出」每一集都有各自的记录。
         */
        if (source != null && !stopped && started) {
            // #378：退出/切集时把最后位置落到本地（离线同样生效）
            saveLocalProgress()
            report("Stopped")
        }
        stopped = true
    }

    /**
     * 用户口径（2026-11-26）**修「退出后进度不同步 / 播了好几集还停在旧集」**。
     *
     * 问题在这两处：
     *  ① `report()` 内部异步（graph.scope）执行，但 payload 是在调用时同步构造的，
     *     这一层没问题；真正的问题是下面第 ② 点会让「播完」标记丢失。
     *  ② `positionMs` / `durationMs` 在**切集瞬间**读 —— 此时 player 可能已经绑到新集，
     *     读出来是新集的 0 秒，于是上一集被上报成「播到 0 秒」，
     *     记录看起来就像「停在很早的位置」。
     *
     * 现在：把这一刻的位置/时长/播完标记全部**先快照**成局部变量，
     * 后续异步协程只用快照，不再回头读可能已经变了的 player / 标志位。
     */
    private fun report(event: String) {
        if (offline) return
        val current = item ?: return
        val src = source ?: return
        val player = player ?: return
        // 快照：位置、时长、播完标记（切集时这些都会被改掉）
        val positionMs = player.currentPosition.coerceAtLeast(0)
        val durationMs = player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
        val playedToEnd = event == "Stopped" && completedBySkip
        val payload = buildJsonObject {
            put("ItemId", current.id)
            put("UserId", session.userId)
            put("MediaSourceId", src.id)
            put("PlaySessionId", playSession)
            put("PositionTicks", positionMs * TICKS_PER_MS)
            put("RunTimeTicks", durationMs?.times(TICKS_PER_MS) ?: src.runTimeTicks)
            put("IsPaused", !player.isPlaying)
            put("CanSeek", true)
            put("PlayMethod", "DirectStream")
            put("Client", AppGraph.CLIENT_NAME)
            put("TranscodeSessionId", "")
            if (playedToEnd) put("PlayedToCompletion", true)
            if (event != "Stopped" && danmakuAvailable == true && _danmakuStyle.value.enabled) put("DanmakuActive", true)
        }
        val expected = playSession
        // Application scope: the Stopped report must outlive the player screen.
        graph.scope.launch {
            /**
             * 用户口径（2026-11-26）**上报成功后立刻通知首页刷新续播**。
             *
             * 首页原来只在 onResume 里刷续播，还有 60 秒节流 ——
             * 播完一集马上回来时窗口经常没过，于是「继续观看」还是旧的，
             * 必须手动下拉整页才变。
             *
             * 这里在 Stopped 真正发出去之后发一个事件，
             * 首页收到就无条件刷续播（不再看节流窗口）。
             */
            val replied = runCatching { api.report(event, payload, session) }.getOrNull()
            if (event == "Stopped" && replied != null) {
                runCatching { graph.playbackChanged.tryEmit(Unit) }
            }
            val state = replied?.obj("Danmaku") ?: return@launch
            if (event != "Stopped" && expected == playSession && !released) {
                danmakuAvailable = state.bool("Available")
                applyDanmaku()
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        stopLiveChaptersPolling()
        scope.cancel()
        closeDanmaku()
        stopReporting()
        val core = player
        _player.value = null
        core?.removeListener(listener)
        // Stop before release: playback must end with the screen even if a core's release fails.
        runCatching { core?.stop() }.onFailure { Log.e(TAG, "stop on release", it) }
        runCatching { core?.release() }.onFailure { Log.e(TAG, "release", it) }
    }

    /**
     * Media3's code alone hides the reason; the disc reader and transports throw IOExceptions
     * with a user-facing message (Range unsupported, encrypted disc, no main title …).
     */
    private fun describe(error: PlaybackException): String {
        var cause: Throwable? = error.cause
        var detail: String? = null
        while (cause != null && detail == null) {
            detail = cause.message?.takeIf { message -> message.any { it.code > 0x2E7F } }
            cause = cause.cause
        }
        if (detail != null) return "播放失败：$detail"
        // Renderer failures name the stream and the decoder, so a report says what the device lacks.
        val renderer = error as? ExoPlaybackException
        val format = renderer?.rendererFormat
        if (renderer?.type == ExoPlaybackException.TYPE_RENDERER && format != null) {
            val decoder = generateSequence(error.cause) { it.cause }
                .filterIsInstance<MediaCodecRenderer.DecoderInitializationException>().firstOrNull()?.codecInfo?.name
                ?: renderer.rendererName
            val stream = listOfNotNull(
                format.sampleMimeType,
                format.codecs,
                "${format.width}×${format.height}".takeIf { format.width > 0 },
                "${format.channelCount}ch".takeIf { format.channelCount > 0 },
            ).joinToString(" ")
            return "播放失败：$stream 无法解码（${listOfNotNull(decoder, error.errorCodeName).joinToString(" · ")}）"
        }
        return "播放失败（${error.errorCodeName}）"
    }

    // ---------- Labels ----------

    private fun audioLabel(format: Format, stream: MediaStream?): String {
        stream?.previewLabel?.takeIf { it.isNotBlank() }?.let { return it }
        val parts = listOfNotNull(
            format.label ?: format.language?.let { Locale.forLanguageTag(it).displayLanguage.ifEmpty { it } },
            codecName(format.sampleMimeType),
            format.channelCount.takeIf { it > 0 }?.let { if (it > 2) "${it - 1}.1" else if (it == 2) "立体声" else "单声道" },
        )
        return parts.joinToString(" · ").ifEmpty { "音轨" }
    }

    private fun textLabel(format: Format, stream: MediaStream?): String {
        stream?.let { s -> s.title.ifEmpty { s.displayTitle }.takeIf { it.isNotBlank() }?.let { return it } }
        return format.label ?: format.language?.let { Locale.forLanguageTag(it).displayLanguage.ifEmpty { it } } ?: "字幕"
    }

    private fun codecName(mime: String?): String? = when (mime) {
        MimeTypes.AUDIO_AC3 -> "DD"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "DD+"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        else -> null
    }

    /** 按文件名判字幕 MIME（`.srt` / `.ass` 这类扩展名不是 codec 名，不能直接喂 subtitleMime）。 */
    private fun subtitleMimeByName(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml" -> MimeTypes.APPLICATION_TTML
            else -> null
        }
    }

    private fun subtitleMime(codec: String): String? = when (codec.lowercase()) {
        "srt", "subrip" -> MimeTypes.APPLICATION_SUBRIP
        "vtt", "webvtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "ttml" -> MimeTypes.APPLICATION_TTML
        else -> null
    }
}
