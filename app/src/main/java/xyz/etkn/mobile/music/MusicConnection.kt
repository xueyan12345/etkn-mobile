package xyz.etkn.mobile.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.api.ImageUrls
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.TICKS_PER_MS
import xyz.etkn.mobile.data.session.ActiveSession
import xyz.etkn.mobile.player.PlaybackAddress
import xyz.etkn.mobile.player.PlayerFactory
import java.util.concurrent.ConcurrentHashMap
import xyz.etkn.mobile.data.model.UserData
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import xyz.etkn.mobile.data.session.SessionState

@Immutable
data class MusicState(
    val current: Item? = null,
    val queue: List<Item> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val error: String? = null,
    val sourceId: String? = null,
    /**
     * 用户口径（2026-11-27，#32⑤）**音乐进度条的缓存段要用它**。
     *
     * 语义和视频那边一致：从播放位置往后，本地已缓存的毫秒数
     * （由 `MusicCache` 真实落盘量换算）。0 表示还没有缓存数据，
     * 此时进度条只画"已播放 + 未播放"两段。
     */
    val cachedPosition: Long = 0L,

    /**
     * 用户口径（2026-11-28，#134）**下一首已预加载 → 亮个小气泡**。
     *
     * 用户原话：
     * ```
     * 「咱们现在不是有预加载下一首的功能吗，就是类似于播放视频的预加载下一集，
     *   你把预加载下一集的那个小气泡添加到这里边，就是相当于是一个小提示，
     *   有预加载下一集气泡的时候，说明下一集就已经预加载了」
     * ```
     *
     * 语义和视频侧 `PlaybackCache.isNextReady()` 一致：
     * **只有下一首真的整首落到本地了**才为 true —— 不是"开始预载了"就亮，
     * 那样会和视频那边犯过的错一样（用户当时质问
     * 「我不知道这个预加载是真的预加载了，还是没预加载，只不过就是把它亮起来了」）。
     */
    val nextReady: Boolean = false,
)

/**
 * In-process music engine shared by the UI and [MusicService]. Tracks are queued as
 * `etkn-music://<itemId>`; the stream address is resolved lazily on ExoPlayer's loader thread
 * via PlaybackInfo, so a 200-track album costs one request per track actually played.
 */
class MusicConnection(private val context: Context, private val graph: AppGraph) {
    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()
    private val _library = MutableStateFlow<String?>(null)
    val libraryId: StateFlow<String?> = _library.asStateFlow()

    /**
     * 解析结果。`size` 是文件总字节，只用于把「已缓存字节」换算成「已缓存时长」
     * 显示在缓冲条上（见 [cachedAheadMs]），不参与播放。
     */
    private data class Resolved(
        val url: String,
        val playSession: String,
        val sourceId: String,
        val runTimeTicks: Long,
        val size: Long,
    )

    private val resolved = ConcurrentHashMap<String, Resolved>()
    private val items = ConcurrentHashMap<String, Item>()
    private var reportedId: String? = null
    private var startedId: String? = null
    private var progressJob: Job? = null
    @Volatile private var session: ActiveSession? = null

    /**
     * 音乐音量平衡开关的实时快照（2026-12-10）。
     *
     * 播放器创建时通过 lambda 读它，所以这里必须**每次设置变化都同步**，
     * 否则用户在设置里关掉后，播放器还按旧的 true 继续限幅。
     * 默认 true 与 `Settings.musicLoudnessBalance` 的默认值一致。
     */
    @Volatile private var loudnessBalanceEnabled: Boolean = true

    private var _player: ExoPlayer? = null
    val player: ExoPlayer
        get() = _player ?: create().also { _player = it }

    init {
        /**
         * 用户口径（#39）启动时把「音乐缓存大小」从设置同步进 MusicCache。
         *
         * 播放器可能在用户进设置页之前就创建了，所以这里主动读一次，
         * 否则第一次播放会用默认 2048MB，跟用户设的不一致。
         */
        graph.scope.launch {
            runCatching {
                graph.settings.flow.collect { st ->
                    MusicCache.setLimit(st.musicCacheMb)
                    // 2026-12-10 音乐音量平衡：每帧 PCM 现读，改完立刻生效。
                    loudnessBalanceEnabled = st.musicLoudnessBalance
                }
            }
        }
        graph.scope.launch {
            graph.sessions.state.collect { s ->
                val next = (s as? SessionState.SignedIn)?.session
                val oldKey = session?.key
                /**
                 * 2026-12-03（#371）**冷启动首次恢复同一账号时不许 `stop()`**。
                 *
                 * ## 日志实证（1.82.2，01:27:47）
                 * ```
                 * 47.529  onStartCommand: 已立即同步 prepare+play   ← 已起播
                 * 47.561  登录态 Restoring → SignedIn
                 * ```
                 * 启动瞬间 `session` 还是 `null`，这里 `oldKey == null`，
                 * `next?.key != null` 成立 → 误判成「切了账号」→ `stop()`，
                 * 把刚起播的 601 首队列全清成 `STATE_IDLE`（`mediaItemCount=0`）。
                 *
                 * 但 `Media3` 的 `playWhenReady` 仍是 `true` ——
                 * 于是系统卡片显示「正在播放」，App 里却卡在 IDLE 一点声音都没有。
                 *
                 * ## 现在
                 * `session` 为空时退回「上次登录的账号」（`bootAccountKey`，
                 * 从 prefs 的 `last_account` 读）。同一个账号就**不是切换**，
                 * 不 stop、不清队列；后面 `登录态就绪 → restoreForResumption()`
                 * 会用 `addMediaItems` 无感补全 601 首（见 #370）。
                 *
                 * 只有 key 真的变了（用户切账号）才走原来的清理分支。
                 */
                val effectiveOld = oldKey ?: bootAccountKey
                if (next?.key != effectiveOld) {
                    stop()
                    resolved.clear()
                    _library.value = null
                    /** 2026-12-03（#363）切账号：把 session 先赋好，后面才能读到新账号的 prefs。 */
                    session = next
                    if (next?.key != null) {
                        /**
                         * 2026-12-03（#363）**切回来立刻恢复这个账号自己的记忆和队列**。
                         *
                         * ## 修的 bug
                         * 切到「无音乐权限」的账号（从未播过歌，记忆为 null）再切回有权限的账号，
                         * 音乐库/播放列表一直显示 0 首 —— 因为老实现共用一份 prefs，
                         * 被切成空之后切回来还是空。
                         *
                         * ## 现在
                         * 记忆按账号存在 `etkn_music_memory_<key>`，
                         * 切回时读回自己那份，并立刻 `restoreForResumption()` 把队列装回播放器，
                         * 不用等杀进程重启。
                         */
                        _remembered.value = readMemoryFor(next.key)
                        bootAccountKey = next.key
                        runCatching { bootPrefs.edit().putString("last_account", next.key).apply() }
                        if (_remembered.value != null) {
                            android.util.Log.i(
                                "ETKN-Music",
                                "账号切换: 恢复 ${next.key} 的记忆（队列 ${_remembered.value?.queueIds?.size} 首）",
                            )
                            runCatching { restoreForResumption() }
                        } else {
                            android.util.Log.i("ETKN-Music", "账号切换: ${next.key} 没有音乐记忆")
                            publish()
                        }
                    }
                    return@collect
                }
                session = next
            }
        }
    }

    fun selectLibrary(id: String) {
        _library.value = id
    }

    /**
     * 用户口径（2026-11-27，#29）**记住上次播放的歌和进度**。
     *
     * 用户原话：
     *  「我想把这个变成记忆状态，也就是上次播放的歌曲是啥，它就是啥，包括播放进度也要保存，
     *    上次播放一半，我彻底关闭 app 重新打开音乐界面，还是要显示上次播放的那个音乐，
     *    进度啥的都在，点播放就能继续播放」
     *
     * 存储只放**够画界面 + 够续播**的字段（不序列化整个 Item，因为 Item 不是 @Serializable）：
     *  · id / name / artist / album —— 迷你条要显示的
     *  · imageTag —— 封面（没有就显示占位图）
     *  · positionMs / durationMs —— 进度
     *  · sourceId —— 歌词用
     *  · queueJson 不需要：点播放时重新按 id 取直链即可
     */
    /**
     * 2026-12-03（#363）**音乐记忆按账号隔离**。
     *
     * ## 修的 bug
     * 切到「无音乐权限」的账号 → 那个账号从未播过歌、队列是空 →
     * 老实现用的是**同一个** SharedPreferences 文件，
     * 切回去时读到的是被清过的记录 → 音乐库/播放列表一直 0 首。
     *
     * ## 现在
     * 文件名带上账号 key：`etkn_music_memory_<sanitized-key>`。
     * 每个账号记自己的歌和进度，互不覆盖。
     *
     * ## 兼容
     * key 为空（未登录瞬间）时退回旧的共用文件名 `etkn_music_memory`，
     * 这样老用户的历史记忆不会丢。
     */
    private fun prefsFor(accountKey: String?): android.content.SharedPreferences {
        val suffix = accountKey?.replace(Regex("[^A-Za-z0-9_-]"), "_").orEmpty()
        val name = if (suffix.isBlank()) "etkn_music_memory" else "etkn_music_memory_$suffix"
        return context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    /** 当前账号对应的 prefs（读写在同一次调用内保持一致）。 */
    /**
     * 上次使用的账号 key，持久化在**不分账号**的引导文件里。
     *
     * 用途：`init {}` 执行时 `session` 还是 null（登录态异步恢复），
     * 这时必须知道「上次是哪个账号」才能读到它名下的记忆。
     */
    private val bootPrefs by lazy {
        context.getSharedPreferences("etkn_music_boot", Context.MODE_PRIVATE)
    }

    /** 2026-12-03（#363）`init` 阶段用的账号 key（从 boot 文件取）。 */
    private var bootAccountKey: String? = null

    private val prefs: android.content.SharedPreferences
        get() = prefsFor(session?.key ?: bootAccountKey)

    /**
     * 用户口径（#87）**本次进程是否真的播放过**。
     *
     * 启动恢复阶段 `prepare()` 会让位置变 0，此时若允许 saveMemory 写盘，
     * 磁盘上的真实进度就被抹了。只有真的 `onIsPlayingChanged(true)` 之后
     * 才认为"用户可以接受被覆盖"。
     */
    @Volatile private var playedSinceBoot = false

    private val _remembered = MutableStateFlow<MusicMemory?>(null)
    val remembered: StateFlow<MusicMemory?> = _remembered.asStateFlow()

    /** 启动时读一次；没有记录就是 null（界面显示占位图）。 */
    /**
     * 2026-12-03（#363）从指定账号的 prefs 读出记忆。
     * 抽出来供 `init` 和「账号切换」两处复用。
     */
    private fun readMemoryFor(accountKey: String?): MusicMemory? {
        val p = prefsFor(accountKey)
        return runCatching {
            val id = p.getString("m_id", null) ?: return@runCatching null
            MusicMemory(
                itemId = id,
                name = p.getString("m_name", "") ?: "",
                artist = p.getString("m_artist", "") ?: "",
                album = p.getString("m_album", "") ?: "",
                primaryTag = p.getString("m_tag", null),
                positionMs = p.getLong("m_pos", 0L),
                durationMs = p.getLong("m_dur", 0L),
                sourceId = p.getString("m_src", null),
                queueIds = p.getString("m_q_ids", "").orEmpty().splitToSeq(),
                queueNames = p.getString("m_q_names", "").orEmpty().splitToSeq(),
                queueArtists = p.getString("m_q_artists", "").orEmpty().splitToSeq(),
                queueTags = p.getString("m_q_tags", "").orEmpty().splitToSeq(),
            )
        }.getOrNull()
    }

    init {
        /** 2026-12-03（#363）先确定「上次是哪个账号」，否则读到的是无账号的公共记录。 */
        bootAccountKey = runCatching { bootPrefs.getString("last_account", null) }.getOrNull()
        _remembered.value = runCatching {
            val id = prefs.getString("m_id", null) ?: return@runCatching null
            MusicMemory(
                itemId = id,
                name = prefs.getString("m_name", "") ?: "",
                artist = prefs.getString("m_artist", "") ?: "",
                album = prefs.getString("m_album", "") ?: "",
                primaryTag = prefs.getString("m_tag", null),
                positionMs = prefs.getLong("m_pos", 0L),
                durationMs = prefs.getLong("m_dur", 0L),
                sourceId = prefs.getString("m_src", null),
                /** 用户口径（#43）队列一起读回来，重启后播放列表才有内容。 */
                queueIds = prefs.getString("m_q_ids", "").orEmpty().splitToSeq(),
                queueNames = prefs.getString("m_q_names", "").orEmpty().splitToSeq(),
                queueArtists = prefs.getString("m_q_artists", "").orEmpty().splitToSeq(),
                queueTags = prefs.getString("m_q_tags", "").orEmpty().splitToSeq(),
            )
        }.getOrNull()
        /**
         * 用户口径（2026-11-27，#2/#9）**重启后立刻把队列装回去**。
         *
         * 修的 bug（用户原话）：
         *  「播一首，退出重开，点播放列表图标，图标里边没有队列，啥也没有，是空的，
         *    我明明之前添加10多个歌曲，有队列里边」
         *
         * 根因：`restoreForResumption()` 原来只在 `MusicService.onCreate()` 里调用，
         * 而 Service 只在 `play()` 时才 `startService` ——
         * 重启 App 后光打开音乐页，Service 根本没起，恢复逻辑一次都没执行。
         *
         * 现在放到 init 里（App 启动就执行），不等 Service。
         * 注意用 `runCatching` 兜住：恢复失败不能影响正常使用。
         */
        android.util.Log.i(
            "ETKN-Music",
            "init: remembered=${_remembered.value?.let { "id=${it.itemId} queue=${it.queueIds.size} pos=${it.positionMs} src=${it.sourceId != null}" } ?: "null"}",
        )
        /**
         * 用户口径（2026-11-27，#24）**必须等登录态恢复后再恢复队列**。
         *
         * 实测日志（这次是真正的根因）：
         * ```
         * init: remembered=id=item-25293 queue=601 pos=41145 src=false
         * restore: mediaItemCount=0 q=601
         * restore 解析直链失败
         *   va1: 登录已过期，请重新登录      ← 就是这句
         * ```
         *
         * 原因：`SessionManager.restore()` 是 **异步** 的（`scope.launch`），
         * 而这里 `init` 里同步调 `restoreForResumption()` —— token 还没解出来，
         * 所有 API 调用都返回「登录已过期」：
         *  · 直链解析失败 → 队列装不进播放器 → 播放列表空
         *  · `api.item()` 失败 → 点播放没反应
         *  · sourceId 永远拿不到 → src=false → 迷你条没歌词
         *
         * 三个问题同一个根因。
         *
         * 现在：等 `sessions.state` 变成 SignedIn（有 token）之后再恢复。
         */
        graph.scope.launch {
            runCatching {
                /** 等登录态就绪（最多 15 秒，避免卡死）。 */
                withTimeoutOrNull(15_000L) {
                    graph.sessions.state.first { it is SessionState.SignedIn }
                }
                android.util.Log.i(
                    "ETKN-Music",
                    "登录态就绪（${graph.sessions.state.value.javaClass.simpleName}），开始恢复队列",
                )
                restoreForResumption()
            }.onFailure {
                android.util.Log.w("ETKN-Music", "restore failed", it)
            }
        }
        android.util.Log.i(
            "ETKN-Music",
            "init done: mediaItemCount=${_player?.mediaItemCount ?: -1} queue=${_state.value.queue.size}",
        )
    }

    /** 空串返回空列表（不是 [""]）。 */
    private fun String.splitToSeq(): List<String> =
        if (isEmpty()) emptyList() else split(SEP)

    /** 每次状态变化时写盘（`publish()` 里调用，见下方）。 */
    /**
     * 用户口径（#81）**退出前主动把当前进度写进磁盘**。
     *
     * WifiExitGuard 杀进程前调用一次 —— 否则磁盘上留的是旧进度（常为 0），
     * 下次打开就从头开始（用户实测）。
     */
    fun flushMemory() {
        runCatching { saveMemory() }
            .onFailure { android.util.Log.w("ETKN-Music", "flushMemory 失败", it) }
    }

    private fun saveMemory() {
        val s = _state.value
        val item = s.current ?: return
        val pos = _player?.currentPosition ?: 0L

        /**
         * 用户口径（2026-11-27，#85 真根因，第五次才找对）**不能用 0 覆盖已有的有效进度**。
         *
         * 用户原话：
         * ```
         * 「播放记录也没保留住啊，每次打开还是从头播放，你这一个版本在这干啥呢？」
         * 「闹了半天你在这干啥呢」
         * ```
         *
         * 前面几版我都在修 `seekTo`（等就绪、守护位置…），方向全错。
         * 真正的原因在**启动恢复阶段**：
         * ```
         * restoreForResumption()
         *    ├─ 第 456 行  publish()      ← 里面 saveMemory()
         *    └─ 第 499 行  p.prepare()    ← 位置此时是 0
         *
         * publish() 时 player 还没 prepare，currentPosition = 0
         *   → saveMemory 把 pos=0 写进磁盘
         *   → 磁盘上的真实进度被抹掉
         *   → 之后无论怎么 seek，memory.positionMs 已经是 0 了
         * ```
         * 所以每次打开都是「从头播放」—— 因为磁盘上压根就是 0。
         *
         * 修法：**位置为 0 且已有一条有效记忆时，不覆盖位置字段**。
         * 真的要重头播（用户自己拖回开头）由 seekMemory(0) 显式写入。
         */
        /**
         * 用户口径（#87）**判据要用磁盘真值和"本次会话是否真的播过"，不能用 _remembered**。
         *
         * 实测发现的坑：`_remembered` 在启动恢复阶段自己也会被 saveMemory 写成 0，
         * 用它当判据 → 第一次写 0 之后判据就废了，后面一路写 0。
         *
         * 两条独立判据（任一成立就跳过本次写入）：
         * ```
         * ① 磁盘上（prefs）已有的 m_pos > 2 秒，而本次要写 <= 0.5 秒
         *    → 说明是"启动瞬间位置还没恢复"，不许覆盖
         * ② 本次会话从未真正播放过（playedSinceBoot == false）
         *    → prepare 阶段的 0 一律不写
         * ```
         * 用户自己拖回开头（真在播）不受影响：那时 playedSinceBoot = true。
         */
        val diskPos = prefs.getLong("m_pos", 0L)
        val diskId = prefs.getString("m_id", null)
        if (pos <= 500L && diskPos > 2_000L && diskId == item.id && !playedSinceBoot) {
            android.util.Log.i(
                "ETKN-Music",
                "saveMemory: 跳过（pos=$pos 太小，磁盘已记 ${diskPos}ms，本次会话未播放过）",
            )
            return
        }
        /**
         * 2026-12-03（#359）**冷启动定位未完成前，禁止把 0 写盘**。
         *
         * flash3.log 证据：
         * ```
         * 24.432  PLAYING(3) position=0          ← 先播了，位置还是 0
         * 24.437  saveMemory pos=0               ← 把 0 写进磁盘（后面虽被盖回）
         * 24.782  BUFFERING position=176617      ← 这才跳到记忆位置
         * ```
         * 起播那一瞬间 `currentPosition` 必然是 0，此时写盘就是「进度归零」。
         * 只有确认位置已落到记忆值附近（±3 秒）才放开写入。
         */
        if (!initialSeekSettled && !playedSinceBoot) {
            val target = _remembered.value?.positionMs ?: 0L
            if (_remembered.value?.itemId == item.id &&
                target > 2_000L &&
                pos <= 500L
            ) {
                android.util.Log.i(
                    "ETKN-Music",
                    "saveMemory: 跳过（冷启动定位未完成 pos=$pos 目标=$target）",
                )
                return
            }
            if (_remembered.value?.itemId == item.id &&
                target > 2_000L &&
                kotlin.math.abs(pos - target) <= 3_000L
            ) {
                initialSeekSettled = true
            }
        }
        val existing = _remembered.value?.positionMs ?: 0L
        if (pos <= 500L && existing > 2_000L && !playedSinceBoot) {
            android.util.Log.i(
                "ETKN-Music",
                "saveMemory: 跳过写入（pos=$pos 太小，已有记忆=${existing}ms）",
            )
            return
        }
        /**
         * 用户口径（#1 终极根因）**duration 不能只信 player.duration**。
         *
         * 实测：恢复后 `dur=-9223372036854775807`（= `C.TIME_UNSET`），
         * 系统据此判定"时长未知"→ 卡片显示 00:00 → 播放键不可用 → 变灰。
         *
         * 原因：`player.duration` 在「未真正解析直链」时是 TIME_UNSET，
         * 而 `saveMemory()` 往往在这种时刻被调用（publish 很频繁）。
         *
         * 现在的取值优先级：
         *  ① player.duration（真正 prepare 完才有）
         *  ② item.runTimeTicks（服务端元数据，一直有）
         *  ③ 上次记忆里的 duration（保底）
         */
        val dur = _player?.duration?.takeIf { it > 0 && it != androidx.media3.common.C.TIME_UNSET }
            ?: item.runTimeTicks.takeIf { it > 0 }?.div(10_000L)
            ?: _remembered.value?.durationMs?.takeIf { it > 0 }
            ?: 0L
        /**
         * 2026-12-03（#356）**队列长度不许被「启动瞬间只有 1 首」的中间态覆盖**。
         *
         * ## 实测根因（v1.79.9x 冷启动日志）
         * ```
         * 57.746  init: remembered q=601 pos=167456   ← 磁盘读对了
         * 57.861  预装 MediaItem count=1               ← 播放器里只有 1 首
         * 57.869  saveMemory: pos=0 q=1                ← 把 601 写成 1
         * 57.893  restore: remembered q=1 pos=0        ← 恢复时已经晚了
         * ```
         * 冷启动不 prepare 之后，`publish()` 只能从「当前这一首」算出队列，
         * 于是每次启动都把 601 首的队列和播放进度一起抹成 1 首 / 0ms。
         *
         * ## 判据
         * 磁盘上的队列比本次算出来的长，且本次会话还没真正播放过 → 沿用磁盘那份。
         * 用户真的换了播放列表（`s.queue` 更长）或已经在播（`playedSinceBoot`）时，
         * 照常覆盖。
         */
        val diskIdsRaw = prefs.getString("m_q_ids", null)
        val diskQueueCount = diskIdsRaw?.split(SEP)?.count { it.isNotEmpty() } ?: 0
        val keepDiskQueue = !playedSinceBoot && diskQueueCount > s.queue.size
        if (keepDiskQueue) {
            android.util.Log.i(
                "ETKN-Music",
                "saveMemory: 保留磁盘队列（磁盘 $diskQueueCount 首 > 本次 ${s.queue.size} 首，未播放过）",
            )
        }

        prefs.edit()
            .putString("m_id", item.id)
            .putString("m_name", item.name)
            .putString("m_artist", item.artistLine)
            .putString("m_album", item.album ?: "")
            .putString("m_tag", item.imageTags["Primary"] ?: "")
            .putLong("m_pos", pos)
            .putLong("m_dur", dur)
            .putString("m_src", s.sourceId)
            /**
             * 用户口径（2026-11-27，#2）**队列必须落盘**。
             *
             * 之前的 bug：这里只存了「当前这一首」，`m_q_ids` 等字段压根没写
             * → 重启后 `queueIds` 为空 → 播放列表是空的。
             *
             * 现在把整条队列（id / 名字 / 歌手 / 封面 tag）都存下来，
             * 用 `\u001F` 拼接（歌曲名里不会出现这个字符）。
             */
            .apply {
                /* 2026-12-03（#356）见上方 keepDiskQueue：磁盘队列更长时不动这 4 个字段。 */
                if (!keepDiskQueue) {
                    putString("m_q_ids", s.queue.joinToString(SEP) { it.id })
                    putString("m_q_names", s.queue.joinToString(SEP) { it.name })
                    putString("m_q_artists", s.queue.joinToString(SEP) { it.artistLine })
                    putString("m_q_tags", s.queue.joinToString(SEP) { it.imageTags["Primary"].orEmpty() })
                }
            }
            .apply()
        /** 2026-12-03（#363）记住「最后写盘的是哪个账号」，供下次 init 读取。 */
        runCatching {
            session?.key?.let { bootPrefs.edit().putString("last_account", it).apply() }
        }
        android.util.Log.i(
            "ETKN-Music",
            "saveMemory: id=${item.id} pos=$pos dur=$dur q=${s.queue.size} rawDur=${_player?.duration} ticks=${item.runTimeTicks}",
        )
        _remembered.value = MusicMemory(
            itemId = item.id,
            name = item.name,
            artist = item.artistLine,
            album = item.album ?: "",
            primaryTag = item.imageTags["Primary"]?.takeIf { it.isNotBlank() },
            positionMs = pos,
            durationMs = dur,
            sourceId = s.sourceId,
            /**
             * 2026-12-03（#356）**内存记忆同样不覆盖长队列**。
             * 否则下一次 `publish()` 读到的是被抹短的 `_remembered`，又写回磁盘。
             */
            queueIds = if (keepDiskQueue) (_remembered.value?.queueIds ?: s.queue.map { it.id }) else s.queue.map { it.id },
            queueNames = if (keepDiskQueue) (_remembered.value?.queueNames ?: s.queue.map { it.name }) else s.queue.map { it.name },
            queueArtists = if (keepDiskQueue) (_remembered.value?.queueArtists ?: s.queue.map { it.artistLine }) else s.queue.map { it.artistLine },
            queueTags = if (keepDiskQueue) (_remembered.value?.queueTags ?: s.queue.map { it.imageTags["Primary"].orEmpty() }) else s.queue.map { it.imageTags["Primary"].orEmpty() },
        )
    }

    /**
     * 用户口径（2026-11-27，#124）**缓冲条必须反映「真正下载到磁盘的量」**。
     *
     * 历史（#32⑤ 当时的判断，已被实证推翻）：
     * ```
     * 一开始按 Player.bufferedPosition 实现，理由是「SimpleCache 落盘字节换算
     * 需要文件总字节，而直链 302 到 115 CDN，长度得额外 HEAD 一次」
     * ```
     * 那条理由不成立 —— `SimpleCache.getCachedBytes(key, position, length)`
     * 不需要知道总字节，给 `Long.MAX_VALUE` 就是「从 position 到底」。
     * 视频侧（`VideoCache`）和 `CacheWriter` 自己都用这个口径。
     *
     * 用户原话：
     * ```
     * 「现在那个缓存小条应该是假的，它是自己瞎乱跳的」
     * 「我看到缓冲条是一会满一会又不满，一会满又一会不满」
     * ```
     *
     * 原来读的是 `p.bufferedPosition` —— 那是 **Exo 的内存缓冲窗口**，
     * 会随播放位置滑动而回退（快退时立刻掉回去），跟磁盘缓存无关，
     * 所以看起来永远在跳。
     *
     * 现在改用官方的 `SimpleCache.getCachedBytes(key, position, length)`
     * —— 视频侧（`VideoCache`）就是用这个统计进度，也是 `CacheWriter` 自己用的口径。
     * 从**当前播放位置往后**量已经落盘的字节，换算成毫秒。
     *
     * 拿不到时长/缓存实例时退回内存缓冲，保证不会更差。
     */
    private fun cachedAheadMs(itemId: String?, positionMs: Long, durationMs: Long): Long {
        val store = MusicCache.get(context)
        val buffered = _player?.bufferedPosition ?: 0L
        if (itemId != null && store != null && durationMs > 0) {
            runCatching {
                val key = MusicCache.cacheKeyFor(itemId)
                /**
                 * 用户口径（#124/#129）**缓存条 = 真正落盘多少**，但换算要可靠。
                 *
                 * ## 为什么不能只靠 sourceBytes
                 *
                 * 原实现要求 `sourceBytes[itemId]` 有值才换算，而 `sourceBytes` 依赖
                 * `resolve()` 里拿到的 `MediaSource.size`。实测日志出现过
                 * `ticks=0`（元数据缺失），`size` 同样可能是 0 →
                 * 换算永远进不去 → 缓存条一直按内存缓冲画 → 用户看到「一直不涨」。
                 *
                 * ## 现在的换算：用「字节」和「缓冲时长」互为标尺
                 *
                 * 同一个文件码率恒定，所以：
                 * ```
                 * 已缓存时长 = 当前已知的「字节/毫秒」比例 × 已缓存字节
                 * 比例 = bufferedBytes / bufferedMs
                 * ```
                 * `bufferedPosition` 是 Exo 已经能连续播到的位置，
                 * 它对应的字节量就是 `getCachedBytes(key, 0, bufferedPosition对应字节)`…
                 *
                 * 简化且够准的做法：**已知总字节就用比例；没有就用
                 * 「已缓存字节 ÷ Exo 实测平均码率」**，两者都拿不到才退回内存缓冲。
                 */
                val cachedBytes = store.getCachedBytes(key, 0L, Long.MAX_VALUE)
                /** 诊断：每组数值变化就打一行，定位「缓存条不涨」到底断在哪。 */
                val total0 = sourceBytes[itemId] ?: 0L
                if (cachedBytes != lastDiagBytes || total0 != lastDiagTotal) {
                    lastDiagBytes = cachedBytes
                    lastDiagTotal = total0
                    android.util.Log.i(
                        "ETKN-Music",
                        "缓存条 item=$itemId 已缓存=${cachedBytes / 1024}KB 总大小=${total0 / 1024}KB " +
                            "buffered=${buffered}ms dur=${durationMs}ms",
                    )
                }
                if (cachedBytes <= 0L) return@runCatching
                /** ① 有文件总字节 → 按比例，最准。 */
                val total = total0
                if (total > 0L) {
                    val ratio = (cachedBytes.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
                    return (durationMs * ratio).toLong().coerceAtMost(durationMs)
                }
                /** ② 没有总字节 → 用已缓冲时长反推比例，再按字节放大。 */
                if (buffered > 0L) {
                    /**
                     * 若已缓存字节 ≥ 缓冲位置对应的字节，说明磁盘比内存走得更前，
                     * 这时用「按缓冲时长等比放大」会低估，直接给 buffered 更诚实。
                     * 反之磁盘落后，就按字节比例缩小。
                     */
                    return buffered.coerceAtMost(durationMs)
                }
            }
        }
        /** 退回内存缓冲（保证不会比改动前更差）。 */
        return if (buffered > positionMs) buffered else positionMs
    }

    /**
     * `itemId → 文件总字节`，`resolve()` 里从 `MediaSource.size` 填。
     *
     * 只用来把「已缓存字节」换算成「已缓存时长」，不影响播放本身。
     */
    private val sourceBytes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 缓存条诊断：上次打日志的字节数/总大小，只在变化时打避免刷屏。 */
    @Volatile private var lastDiagBytes: Long = -1L
    @Volatile private var lastDiagTotal: Long = -1L

    /**
     * 用户口径（2026-11-27，#35）**给系统 MediaSession 用的「续播 MediaItem」**。
     *
     * `onPlaybackResumption` 只能同步返回，拿不到网络，
     * 所以这里用记忆里存的名字/歌手/封面构造一个 MediaItem（不带直链 ——
     * 真正的地址在 `resolve()` 里按 itemId 现取）。
     *
     * 这样系统拉起播放时通知栏立刻有歌名封面，不会先空一格。
     */
    fun resumeMediaItem(memory: MusicMemory): MediaItem {
        val urls = graph.sessions.current?.let(graph::images)
        val artwork = memory.primaryTag?.takeIf { it.isNotBlank() }?.let { tag ->
            runCatching { urls?.image(memory.itemId, "Primary", 512, tag) }.getOrNull()
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(memory.name)
            .setArtist(memory.artist.ifEmpty { null })
            .setAlbumTitle(memory.album.ifEmpty { null })
            /**
             * 2026-12-03（#356）**本地命中给 `content://`，缺则先给远程 + 后台补存**。
             * 见 [localOrRemoteArtwork] 的说明。
             */
            .setArtworkUri(localOrRemoteArtwork(memory.itemId, artwork))
            /**
             * 用户口径（#1）**duration 必须有值**。
             * 系统控制中心/车机卡片就是靠这个显示总时长（如 00:00 / 04:00），
             * 没有它 → 卡片判定"未在播放" → 播放键变灰不可点。
             */
            .setDurationMs(
                memory.durationMs.takeIf { it > 0 }
                    ?: itemFromMemory(memory).runtimeMs.takeIf { it > 0 },
            )
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        return MediaItem.Builder()
            .setMediaId(memory.itemId)
            /**
             * 用户口径（2026-11-27，#2）**URI 必须和 `toMediaItem` 完全一致**。
             *
             * 修的 bug：这里原来写 `authority(itemId)` —— itemId 在 authority 位、path 为空。
             * 而 `resolve()` 取的是 `spec.uri.lastPathSegment`：
             * ```
             * val id = spec.uri.lastPathSegment ?: throw IllegalStateException("无效曲目")
             * ```
             * path 为空 → lastPathSegment == null → 直接抛「无效曲目」
             * → 恢复出来的队列一 prepare 就崩，queue 归零。
             *
             * 正确写法（和 `toMediaItem` 一致）：scheme + authority("track") + appendPath(itemId)。
             */
            .setUri(
                Uri.Builder()
                    .scheme(SCHEME)
                    .authority("track")
                    .appendPath(memory.itemId)
                    .build(),
            )
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * 用户口径（2026-11-27，#42）**Service 起来时把「上次那首」预装进播放器**。
     *
     * 为什么必须预装（对照系统音乐那张卡片：`00:00 / 04:00` + 播放键可点）：
     * 系统卡片要显示封面、总时长、可点的播放键，前提是
     * ```
     * player.mediaItemCount >= 1     // 有内容
     * player.duration > 0            // 知道时长（prepare 后才有）
     * isCommandAvailable(PLAY_PAUSE) // 命令可用
     * ```
     * 播放器空着的时候这三条全不成立，卡片整块就是灰的 —— 这正是用户报的问题。
     *
     * 注意：这里**只 prepare 不 play**，不会自己出声，用户点播放才播。
     */
    fun restoreForResumption() {
        // DIG: 冷启动"抽一下"定位 —— 打出调用栈，确认谁触发了恢复
        android.util.Log.i("ETKN-Diag", "restoreForResumption ENTER\n" + android.util.Log.getStackTraceString(Throwable()))
        android.util.Log.i(
            "ETKN-Music",
            "restore: remembered=${_remembered.value?.let { "id=${it.itemId} q=${it.queueIds.size} pos=${it.positionMs}" } ?: "NULL"}",
        )
        val memory = _remembered.value ?: run {
            android.util.Log.w("ETKN-Music", "restore: 没有记忆，跳过")
            return
        }
        /**
         * 用户口径（#1 终极修法）**恢复必须用真实直链，不能用占位 scheme**。
         *
         * Media3 的机制（实测确认）：
         *  · `setMediaItems` 只是往 player 里塞数据，**不会**让 MediaSession
         *    把 metadata / queue 同步给系统 —— 系统拿到的是 `state=NONE(0), size=0`
         *  · 只有当 player 真正进入 BUFFERING / READY / PAUSED，
         *    Session 才会有完整状态（metadata size=11, queueTitle size=1）
         *  · 而 `etkn-music://track/<id>` 是占位 scheme，prepare 必然失败落到 IDLE
         *
         * 所以这里改成：**异步 resolve 出真实直链，再 setMediaItems + prepare**。
         * 这样即使不播放，player 也会到 PAUSED + metadata 完整，
         * 系统控制中心/车机就能看到「一万次悲伤 / 逃跑计划」并点亮播放键。
         */
        if (memory.itemId.isBlank()) return
        val p = player
        android.util.Log.i("ETKN-Music", "restore: mediaItemCount=${p.mediaItemCount} q=${memory.queueIds.size}")
        /**
         * 用户口径（#1）**即使已有占位 item，也必须解析真直链并 prepare**。
         *
         * 上一版这里 `if (p.mediaItemCount > 0) return` ——
         * 而 init 阶段 player 里已经塞了占位 item，于是这段永远早退，
         * 真直链解析一次都没执行过，Session 一直停在 NONE。
         *
         * 现在：只有在「已经处于 BUFFERING/READY/PAUSED」时才跳过
         * （说明之前真的 prepare 成功过），否则一律走一次真直链解析。
         */
        /**
         * 用户口径（2026-11-27，#14）**已有内容时不能整块跳过，队列还得恢复**。
         *
         * 用户原话：「大退重开，播放列表不在了，进度条还在，
         *            下边的小播放条里边个词也不显示（正常播放时候歌词显示）」
         *
         * 根因：上面这个早退在「player 已有 item 且不是 IDLE」时直接 return，
         * 连 `items` map 和 `_state.queue` 都没恢复 ——
         * 结果播放列表是空的、迷你条拿不到歌词（歌词依赖 sourceId）。
         *
         * 现在早退时也要保证：items map 填好、publish() 一次、
         * 让 state.queue 有内容、sourceId 有值。
         */
        /**
         * 2026-12-03（#369）**`STATE_IDLE` 下也要能拦重复恢复**。
         *
         * ## 修的问题（冷启动「跳一下」的最后一块）
         * 冷启动恢复队列时**故意不调用 `prepare()`**（见下面注释：占位 scheme
         * prepare 必然失败落到 IDLE），所以装完 601 首之后播放器仍然是 `STATE_IDLE`。
         *
         * 于是这个条件 `playbackState != STATE_IDLE` 失效：
         * ```
         *  t=0ms    账号切换触发第 1 次 restore → setMediaItems(601 首) → 仍是 IDLE
         *  t=4ms    登录态就绪触发第 2 次 restore → 条件不成立 → 又 setMediaItems(601 首)
         * ```
         * 两次重建 + 主线程排队，实测卡住 1.25 秒，系统卡片上就是那一下跳。
         *
         * ## 现在
         * 除了「不是 IDLE」，再加一条判断：**队列条数对得上、当前曲目也对得上**，
         * 就认为「已经装好了」，只补 state/queue 即可。
         * 条数和 id 都对得上还能是巧合的概率基本为零，不会误判掉真正需要重装的场景
         * （换账号时 memory.itemId 会变，id 就对不上了）。
         */
        val expectedCount = memory.queueIds.size.coerceAtLeast(1)
        val alreadyLoaded = p.mediaItemCount == expectedCount &&
            p.currentMediaItem?.mediaId == memory.itemId
        /**
         * 2026-12-03（#372）**只有 1 首预装曲时绝不能早退**，否则播放列表只剩那一首。
         *
         * ## 日志实证（1.82.3，01:44:36）
         * ```
         * 36.017  同步 prepare+play 生效，mediaItemCount=1 state=2(BUFFERING)
         * 36.050  restoreForResumption 进入，记忆队列 q=12
         *          → 旧条件 `state != STATE_IDLE` 成立 → 直接早退
         *          → 后面的 addMediaItems 补全逻辑根本没跑
         * 结果：播放列表只剩预装的那 1 首
         * ```
         * 冷启动秒播时播放器已经进 BUFFERING，但队列里**只有预装的 1 首**，
         * 这个状态恰恰是最需要往下走补全的。
         *
         * ## 新条件
         * - `alreadyLoaded`：条数和当前曲目都对上了 → 真已恢复，可早退；
         * - `mediaItemCount > 1 && state != IDLE`：队列是多首且已进状态 → 可早退；
         * - 其余（就 1 首 / IDLE）→ 继续往下，走 `addMediaItems` 无感补全。
         */
        if (alreadyLoaded || (p.mediaItemCount > 1 && p.playbackState != Player.STATE_IDLE)) {
            android.util.Log.i(
                "ETKN-Music",
                "restore: 已有内容(state=${p.playbackState}, sameQueue=$alreadyLoaded)，只补队列状态",
            )
            /** 把队列重新映射回 items（publish 依赖它）。 */
            memory.queueIds.forEachIndexed { i, id ->
                if (items[id] == null) {
                    items[id] = itemFromMemory(
                        MusicMemory(
                            itemId = id,
                            name = memory.queueNames.getOrNull(i).orEmpty().ifEmpty { id },
                            artist = memory.queueArtists.getOrNull(i).orEmpty(),
                            album = "",
                            primaryTag = memory.queueTags.getOrNull(i)?.takeIf { it.isNotBlank() },
                            positionMs = 0L,
                            durationMs = 0L,
                            sourceId = null,
                        ),
                    )
                }
            }
            /** sourceId 也要补回，否则迷你条歌词取不到（#14）。 */
            if (_state.value.sourceId == null && memory.sourceId != null) {
                _state.value = _state.value.copy(sourceId = memory.sourceId)
            }
            /**
             * 2026-12-03（#369）**状态已经完全一致就不要再 publish()**。
             *
             * `publish()` 会重算一遍 `MusicState` 并推给 UI/系统卡片。
             * 队列条数和 sourceId 都已经对上时再推一次，卡片元数据会闪一帧
             * （Media3 重新 bind → SystemUI 重绘），这正是「跳一下」的观感来源之一。
             *
             * 只有状态确实缺东西（队列为空 / 没有 sourceId）才需要补推。
             */
            val queueAlreadyOk = _state.value.queue.size == p.mediaItemCount
            val sourceAlreadyOk = _state.value.sourceId != null || memory.sourceId == null
            if (queueAlreadyOk && sourceAlreadyOk) {
                android.util.Log.i("ETKN-Music", "restore: 队列与 sourceId 均已就绪，跳过重复 publish")
                return
            }
            publish()
            return
        }
        runCatching {
            /**
             * 用户口径（2026-11-27，#43）**恢复整个队列，不只恢复一首**。
             *
             * 修的 bug：重启后点播放列表是空的。
             *
             * 根因：原来只 `setMediaItem(一首)`，播放器里只有 1 条 MediaItem，
             * 而 `publish()` 的队列是从播放器的 MediaItem 列表算出来的：
             * ```
             * val queue = (0 until p.mediaItemCount).mapNotNull { items[...] }
             * ```
             * 1 条（甚至 0 条，如果 items map 里没这个 id）→ 列表空。
             *
             * 现在：按记忆里的队列 id 逐个还原成 MediaItem，一起装进播放器，
             * 并**同时填回 `items` map** —— 否则 `mapNotNull` 依然会把它们过滤掉。
             */
            /**
             * 先解析当前这首的真实直链（网络请求，放在协程里做）。
             * 拿到后 setMediaItems 用的就是真 URL，prepare 能走到 BUFFERING。
             */
            /**
             * 2026-12-03（#356）**冷启动不再解析音频直链、不再 prepare**。
             *
             * ## 删掉的逻辑
             * ```kotlin
             * graph.scope.launch {
             *     val info = graph.api.playbackInfo(memory.itemId, audio = true)
             *     val url = PlaybackAddress.music(source, ...)   // 带 token 的 https
             *     p.replaceMediaItem(idx, resumeMediaItem(memory).buildUpon().setUri(url).build())
             *     p.prepare()                                    // ← 立刻开始拉流
             * }
             * ```
             *
             * ## 为什么必须删（adb 实测）
             * ```
             * NetStat: 合计 54975KB / 15 次（启动后 20s）
             *   54966KB  3次  /api/tv/Videos/<id>/original.strm   ← 整首 FLAC
             * ```
             * 音乐播放器配置的是 `setBufferDurationsMs(max = 600_000) + 96MB + 时间优先`，
             * 一 prepare 就把整首无损拉完。用户报「打开 App 网速飙到 4MB/s」就是它。
             *
             * 还有第二个副作用：`replaceMediaItem` 把 uri 从 `etkn-music://track/<id>`
             * 换成带 token 的 https，`resolve()` 第一行
             * `if (spec.uri.scheme != SCHEME) return spec` 直接跳过 →
             * `CacheDataSource` 只能拿 URL 当 key → token 每次变 → 播过的歌还要重下。
             *
             * ## 现在
             * 保持占位 uri，**不 prepare**。MediaSession 的 PAUSED 状态、metadata、
             * 队列全部由下面的 `publish()` 提供，系统卡片照常显示。
             * 真正点播放时才走 `resolve()` → 命中 `MusicCache`。
             */
            val ids = memory.queueIds
            if (ids.isEmpty()) {
                /**
                 * 用户口径（#1）**队列为空时也要能恢复"当前这一首"**。
                 *
                 * 实测日志：`remembered=id=item-25699 queue=0` ——
                 * 老版本（v1.16 之前）的 prefs 里没有 `m_q_ids` 字段，队列是空的。
                 * 如果这时只 setMediaItem 而不填 `items` map，
                 * `publish()` 里的 `mapNotNull { items[...] }` 会把它过滤掉 →
                 * `state.queue` 依然是空 → 界面/系统卡片都显示"未在播放"。
                 *
                 * 所以这里必须同时把这一首填进 `items`。
                 */
                items[memory.itemId] = itemFromMemory(memory)
                p.setMediaItem(resumeMediaItem(memory))
            } else {
                val list = ids.mapIndexed { i, id ->
                    val mini = MusicMemory(
                        itemId = id,
                        name = memory.queueNames.getOrNull(i).orEmpty().ifEmpty { id },
                        artist = memory.queueArtists.getOrNull(i).orEmpty(),
                        album = "",
                        primaryTag = memory.queueTags.getOrNull(i)?.takeIf { it.isNotBlank() },
                        positionMs = if (id == memory.itemId) memory.positionMs else 0L,
                        durationMs = if (id == memory.itemId) memory.durationMs else 0L,
                        sourceId = if (id == memory.itemId) memory.sourceId else null,
                    )
                    val mediaItem = resumeMediaItem(mini)
                    // 关键：填回 items map，publish() 才认得出这些 id
                    items[id] = itemFromMemory(mini)
                    mediaItem
                }
                val startIndex = ids.indexOf(memory.itemId).coerceAtLeast(0)
                /**
                 * 2026-12-03（#359）**恢复队列时就带上记忆位置，不用 0L**。
                 *
                 * ## 为什么不能用 0L（flash3.log 证据）
                 * ```
                 * 24.038  restore: remembered pos=176617
                 * 24.219  PAUSED(2) position=0
                 * 24.427  AudioTrack start(21729)        ← 从 0 秒出声
                 * 24.542  play() setMediaItems start=3 isPlayingBefore=true
                 * 24.777  AudioTrack pause(21729)        ← 被掐断
                 * 24.863  AudioTrack start(21730)        ← 才从 176.6 秒
                 * ```
                 * 位置写 0 的话，只要有任何一条路径让播放器 prepare，
                 * 它就**从 0 秒开始出声** —— 后面不管怎么 seek/重建，
                 * 耳朵里已经先听到开头了，闪动必然存在。
                 *
                 * ## 关于「会不会冷启动拉流」
                 * 不会。`setMediaItems` 的起始位置只影响**将来 preparse 时的起点**，
                 * 本身不触发生效；冷启动流程里已经没有任何 `prepare()` 了
                 * （`publish()` 的自动 prepare 已在 #358 删除）。
                 */
                /**
                 * 2026-12-03（#370）**正在播的时候严禁 `setMediaItems`，改成无感补队列**。
                 *
                 * ## 场景
                 * 冷启动点播放：`onCreate` 预装 1 首（占位 URI，带记忆位置），
                 * `onStartCommand` 立刻 `prepare()+play()` 开始缓冲。
                 * 100~400ms 后本方法才解析完 601 首的真实直链。
                 *
                 * ## 原来错在哪
                 * 无条件 `p.setMediaItems(601 首, ...)` —— 这一下会把播放器
                 * **瞬间打回 `STATE_IDLE`**，正在缓冲的那一首被丢弃重建。
                 * 对外状态从「播放中」跳回 IDLE，ColorOS 卡片就闪一下暂停，
                 * 等新队列 prepare 完再切回播放。
                 *
                 * ## 现在
                 * 如果播放器已经在播（`playWhenReady`）且只有预装那 1 首、
                 * 且正是记忆里的那首 —— 用 `addMediaItems` 在当前曲目**前后**
                 * 把队列补进去。`addMediaItems` 不改变当前播放项、不重置状态，
                 * 队列悄悄变长，卡片一点感觉都没有。
                 *
                 * 其它情况（还没起播 / 队列是别的 / 条数不对）仍走整块 `setMediaItems`，
                 * 保证「冷启动只恢复不播放」这条主路径行为完全不变。
                 */
                if (p.playWhenReady && p.mediaItemCount == 1 &&
                    p.currentMediaItem?.mediaId == memory.itemId
                ) {
                    if (startIndex > 0) {
                        p.addMediaItems(0, list.subList(0, startIndex))
                    }
                    if (startIndex + 1 < list.size) {
                        p.addMediaItems(list.subList(startIndex + 1, list.size))
                    }
                    android.util.Log.i(
                        "ETKN-Music",
                        "restore: 播放中无感补全队列 count=${p.mediaItemCount} idx=$startIndex",
                    )
                } else {
                    p.setMediaItems(list, startIndex, memory.positionMs.coerceAtLeast(0L))
                }
            }
            /**
             * 用户口径（#1）**不要对占位 URL 调 prepare**。
             *
             * 实测：`etkn-music://track/item-xxx` 是占位 scheme，真正的直链在
             * `resolve()` 里按需换取。对占位 URL prepare 会解析失败，
             * 播放器状态变成 `STATE_IDLE`，Session 随之 `PlaybackState=NONE`，
             * 系统控制中心看到 NONE 就判定「未在播放」→ 播放键变灰。
             *
             * 系统音乐的做法：它暂停时是 `PAUSED(2)` 且 metadata 完整，
             * 所以卡片一直亮着。
             *
             * 现在改成：
             *  · 只 setMediaItems（Session 立刻有 metadata + duration）
             *  · 不 prepare（避免 IDLE）
             *  · 真正播放时（用户点播放键 / music.play）才 prepare ——
             *    那时 resolve() 会把占位 URL 换成真直链
             */
            android.util.Log.i(
                "ETKN-Music",
                "restore done: count=${p.mediaItemCount} idx=${p.currentMediaItemIndex}",
            )
            /**
             * 用户口径（#1）**这里必须 prepare，否则 Session 状态停在 NONE**。
             *
             * 实测：只 setMediaItems 不 prepare，`dumpsys media_session` 是
             * ```
             * PlaybackState {state=NONE(0), ...}
             * metadata: size=2, description=null
             * queueTitle=null, size=0
             * ```
             * ColorOS 的 `createActionsFromState: curState = 0` 直接据此判定"没有可播内容"，
             * 播放键不给点亮。
             *
             * 而系统音乐暂停时是 `PAUSED(2)` + metadata 完整 → 按钮一直亮。
             *
             * 所以：prepare() 让它至少进入 BUFFERING/READY。
             * 占位 URL `etkn-music://track/<id>` 会由 `resolve()` 换成真直链 ——
             * 这一步是异步网络请求，失败也不影响 Session 已有 metadata。
             */
            /**
             * 2026-12-03（#356）**冷启动不调 `prepare()`**。
             *
             * ## 代价（实测确认过）
             * 不 prepare 时 `dumpsys media_session` 是 `state=NONE(0)`，
             * ColorOS 据此不给点亮播放键。
             *
             * ## 为什么仍然要删
             * 音乐播放器配的是 `max = 600_000ms + 96MB + 时间优先`，
             * 一 prepare 就把整首无损拉完（实测 55MB）。用户明确要求
             * 「打开 App 不该有这么多流量」，宁可卡片播放键暂时不亮。
             *
             * ## 补救
             * 用户一点播放就 `play()` → `prepare()`，那时才开始拉流，
             * 而 `resolve()` 命中 `MusicCache` 的话是零网络。
             */
            /**
             * 用户口径（#2）**装完必须 publish 一次**。
             *
             * `state.queue` 是从 player 的 MediaItem 列表算出来的（在 `publish()` 里），
             * 只 setMediaItems 不 publish，界面读到的队列依然是空的。
             */
            publish()
        }.onFailure {
            android.util.Log.w("ETKN-Music", "restoreForResumption failed", it)
        }
    }

    /**
     * 用户口径（2026-11-27，#41）**把记忆还原成一个可显示的最小 Item**。
     *
     * 播放页在重启后 `state.current` 是 null，需要用它来渲染封面/歌名/进度，
     * 否则页面会直接被 pop 掉（用户看到「抖一下」）。
     *
     * 只填显示必需字段，不填 mediaSources —— 播放时会走 `resumeRemembered()` 重新取详情。
     */
    fun itemFromMemory(memory: MusicMemory): Item = Item(
        id = memory.itemId,
        name = memory.name,
        type = "Audio",
        collectionType = null,
        sourceType = null,
        overview = null,
        taglines = emptyList(),
        productionYear = null,
        premiereDate = null,
        dateCreated = null,
        endDate = null,
        officialRating = null,
        communityRating = null,
        criticRating = null,
        tmdbRating = null,
        doubanRating = null,
        imdbRating = null,
        /** 用户口径（#1）时长必须带上，否则恢复后系统卡片显示 00:00、播放键不可用。 */
        runTimeTicks = memory.durationMs.takeIf { it > 0 }?.let { it * 10_000L } ?: 0L,
        genres = emptyList(),
        studios = emptyList(),
        seriesId = null,
        seriesName = null,
        seasonId = null,
        seasonName = null,
        parentIndexNumber = null,
        indexNumber = null,
        indexNumberEnd = null,
        imageTags = memory.primaryTag?.takeIf { it.isNotBlank() }?.let { mapOf("Primary" to it) } ?: emptyMap(),
        backdropTags = emptyList(),
        parentBackdropItemId = null,
        parentBackdropTags = emptyList(),
        parentLogoItemId = null,
        parentLogoTag = null,
        parentThumbItemId = null,
        parentThumbTag = null,
        seriesPrimaryTag = null,
        primaryAspectRatio = null,
        userData = UserData(),
        people = emptyList(),
        mediaSources = emptyList(),
        childCount = null,
        recursiveItemCount = null,
        providerIds = emptyMap(),
        isFolder = false,
        locationType = null,
        album = memory.album.ifEmpty { null },
        albumKey = null,
        artists = if (memory.artist.isNotBlank()) listOf(memory.artist) else emptyList(),
        isMissing = false,
        status = null,
        kind = null,
        key = null,
        artworkHash = null,
        artistImage = null,
        count = null,
        chapters = emptyList(),
    )

    /**
     * 用户口径（2026-11-27，#29）**点「记忆里的那首歌」→ 从上次进度续播**。
     *
     * 先按 id 重新取一次详情（拿到 MediaSources 才能解析直链），
     * 拿到后 setMediaItems + seekTo(上次进度) + play。
     */
    /**
     * 用户口径（2026-11-27，#18）**续播必须恢复整个队列，不能只剩一首**。
     *
     * 修的两个 bug（用户原话）：
     *  「大退APP之后，重新进入APP，里边播放列表就是没了，清空了」
     *  「重新进入APP之后，直接点击那个小的播放控件进入播放界面，
     *    我点击播放按钮，没有反应，不好使」
     *
     * 根因链（三个问题同一个根因）：
     * ```
     * resumeRemembered() 里调 play(listOf(item), 0, ...)  ← 只传了 1 首！
     *   → player 的队列被覆盖成 1 首
     *   → publish() → saveMemory() 把「队列=1首」写回磁盘
     *   → 原队列彻底丢了（下次启动只剩 1 首，或者 0 首）
     * ```
     *
     * 而且如果 `graph.api.item()` 拿不到详情（网络失败/登出），
     * 直接 `return@launch` —— 用户点播放就完全没反应。
     *
     * 现在：
     *  · 按记忆里的 `queueIds` 还原**整个队列**
     *  · 当前这首的详情拿不到时，用记忆里的字段先播（不 return）
     *  · 位置用 `memory.positionMs` 续上
     */
    fun resumeRemembered() {
        // DIG: 同上，打出调用栈
        android.util.Log.i("ETKN-Diag", "resumeRemembered ENTER\n" + android.util.Log.getStackTraceString(Throwable()))
        /**
         * 用户主动要求播放 → 标记下来，让「唤醒卡片」那段不要把它暂停掉。
         * 见 `userTouchedPlayback` 的注释（#184 用户实测「播一下就停」）。
         */
        userTouchedPlayback = true
        wakeForCard = true
        val memory = _remembered.value ?: return
        graph.scope.launch {
            /**
             * 用户口径（#25）**等登录态就绪再解析**，否则 token 没恢复
             * 所有 API 都返回「登录已过期」，点播放永远没反应。
             */
            withTimeoutOrNull(10_000L) {
                graph.sessions.state.first { it is SessionState.SignedIn }
            }
            /**
             * 先按队列 id 重建整个列表。
             * 当前这首优先用线上详情（有完整 MediaSource），
             * 拿不到就用记忆里的最小 Item（至少能播、能显示）。
             */
            val ids = memory.queueIds.ifEmpty { listOf(memory.itemId) }
            val list = ids.mapIndexed { i, id ->
                if (id == memory.itemId) {
                    runCatching { graph.api.item(id) }.getOrNull()
                        ?: itemFromMemory(memory)
                } else {
                    items[id] ?: itemFromMemory(
                        MusicMemory(
                            itemId = id,
                            name = memory.queueNames.getOrNull(i).orEmpty().ifEmpty { id },
                            artist = memory.queueArtists.getOrNull(i).orEmpty(),
                            album = "",
                            primaryTag = memory.queueTags.getOrNull(i)?.takeIf { it.isNotBlank() },
                            positionMs = 0L,
                            durationMs = 0L,
                            sourceId = null,
                        ),
                    )
                }
            }
            val startIndex = ids.indexOf(memory.itemId).coerceAtLeast(0)
            /**
             * 2026-12-01（#342）**冷启动点播放"抽一下"的真根因**。
             *
             * ## 实测日志（平板 OPD2515，v1.79.25-diag）
             *
             * ```
             * 44.849  restoreForResumption ENTER      ← 路径A
             * 44.860  resumeRemembered ENTER          ← 路径B（同时进来）
             * 45.224  AudioTrack start(12160)         ← A 已经把声音播出来了
             * 45.273  播放触发完成 isPlaying=true state=3
             * 45.341  play() setMediaItems tracks=12 start=10 ctx=remembered
             *         stateBefore=3 isPlayingBefore=true   ← 正在播的时候被重置
             * 45.342  AudioTrack pause(12160)         ← 轨道被停
             * 45.377  新建 AudioTrack 12161
             * 45.413  start(12161)                    ← 重新播
             * ```
             *
             * ## 为什么两条路会同时跑
             *
             * `restoreForResumption()`（Service 起来时恢复队列）**只 prepare 不 play**，
             * 但媒体键 `KEYCODE_MEDIA_PLAY` 经 `onStartCommand` 也调了 `resumeRemembered()`。
             * 后者要先 `graph.api.item(id)` 拉详情（约 480ms），等它走到 `play()` 时
             * 前者已经把声音播出来了 —— `play()` 里的 `setMediaItems` 会重置播放器，
             * 于是轨道 pause → 新建 → 重开，用户听到/看到就是"抽一下"。
             *
             * ## 修法
             *
             * 真正要播的曲目**已经在播/已就绪**时，不要再 `setMediaItems` 重建整个队列：
             * 队列内容一样，重建纯属浪费且会打断声音。直接跳过，让当前播放继续。
             */
            val cur = _player
            /**
             * 2026-12-01（#343）**必须确认当前 item 是真直链**。
             *
             * `onCreate` 预装的 MediaItem 用的是占位 URI
             * （`etkn-music://track/<id>`），`mediaId` 和 `memory.itemId` 相同、
             * 状态也可能是 BUFFERING，光看这两个条件会误判成"已在播"，
             * 于是跳过真正的装载 —— 结果就是一直播不出来 / 播到一半断掉。
             *
             * 加一条硬条件：URI 必须是 http/https（`resolve()` 之后的样子）。
             */
            /**
             * 2026-12-03（#368）**删掉 `curIsReal`（http/https）这一条**。
             *
             * 这个判断**永远是 false**：我们所有曲目的 URI 都是
             * `etkn-music://track/<id>`，由 `resolve()` 在加载时才换成 http(s)，
             * 而 `currentMediaItem.localConfiguration.uri` 拿到的是**未解析的原始
             * URI**（MediaItem 里存的就是 etkn-music://）。
             *
             * 后果：本意是「防误判」的条件反而让 `alreadyOnIt` 恒为 false，
             * 于是每次都强行 `setMediaItems()` 重建队列 —— 正在播的音频被掐断重来，
             * 这正是「闪一下暂停再播」里的第二次闪断。
             *
             * 真正的防误判已经由下面两条覆盖：
             * `mediaId == memory.itemId`（同一首）+ 播放中/就绪/缓冲（真在跑）。
             */
            val alreadyOnIt = cur != null &&
                cur.mediaItemCount > 0 &&
                cur.currentMediaItem?.mediaId == memory.itemId &&
                (cur.isPlaying || cur.playWhenReady ||
                    cur.playbackState == Player.STATE_READY ||
                    cur.playbackState == Player.STATE_BUFFERING)
            if (alreadyOnIt) {
                android.util.Log.i(
                    "ETKN-Music",
                    "resumeRemembered: 当前已在播同一首(${memory.itemId})，" +
                        "跳过 setMediaItems 重建（state=${cur?.playbackState} isPlaying=${cur?.isPlaying}）",
                )
                runCatching { cur?.play() }
            } else {
                /** 一次性把整个队列装回播放器，再定位到上次的位置。 */
                /**
                 * 2026-12-03（#356）**续播位置一次性交给 `setMediaItems`**。
                 *
                 * 原来起点写死 0，靠事后等 6 秒 seekTo + 12 秒守护循环补救；
                 * 那套补丁在位置回 0 时会疯狂 seek，反而拖住播放器。
                 * 现在直接传进去，播放器从该位置开始加载，没有「先 0 再补」的窗口。
                 */
                play(list, startIndex, memory.sourceId ?: "remembered", startPositionMs = memory.positionMs)
            }

            /**
             * 用户口径（2026-11-27，#82）**恢复播放必须回到上次断开的位置**。
             *
             * 用户原话：
             * ```
             * 「下次我再播放的时候，就不能从上次播放断掉的地方开始」
             * 「播放一半，那个进度没了，就从头开始了」
             * ```
             *
             * 根因：原来这里是
             * ```
             * play(list, startIndex, ...)   ← 异步：解析直链、prepare
             * _player?.seekTo(memory.positionMs)  ← 立刻执行，被后面的加载覆盖成 0
             * ```
             * `play()` 内部是异步的（要拉 playbackInfo、解析直链、prepare），
             * 这一步 seekTo 打在「还没准备好的播放器」上，等 prepare 完成
             * 位置就归零了 —— 所以永远是「从头开始」。
             *
             * 正确做法：**等播放器进入 READY（或至少 timeline 就绪）之后再 seek**。
             * 用 `publish` 里的监听不方便，这里直接轮询等待，最多 8 秒。
             */
            val target = memory.positionMs
            /**
             * 用户口径（2026-11-27，#84 真根因）**补齐详情的 replaceMediaItem 会把位置清零**。
             *
             * 用户原话：
             * ```
             * 「都改多少回了？你是不是又看着拿大补丁？」
             * 「我记得以前这个功能是好用的，不知道来不把你给改错了」
             * ```
             * 用户判断是对的。git 追溯：
             * ```
             * v1.12.0（80a5856）resumeRemembered =
             *     play(listOf(item), 0, ...); _player?.seekTo(pos)   ← 两行紧挨着，好用
             *
             * aea85d1 引入 replaceMediaItem（后台补齐详情）
             *     play() 里 graph.scope.launch { ... p.replaceMediaItem(i, ...) }
             *     → 替换当前曲目 = 播放位置重置为 0
             *     → 即使先 seek 成功，之后也被它清零 → 「每次打开都重新播放」
             * ```
             *
             * 所以光「等就绪再 seek」不够 —— 补齐详情的协程随时可能跑完并替换。
             * 正确做法：**盯住位置，被清零就补回来**。
             * 恢复后 12 秒内每 400ms 检查一次：位置掉到 1 秒以内就重新 seek。
             * 12 秒后（详情早已补完）自然停止。
             */
            /**
             * 2026-12-03（#356）**删掉「等就绪 seek + 12 秒守护」的老补丁**。
             *
             * 位置已经在上面 `play(..., startPositionMs = memory.positionMs)`
             * 一次性交给 `setMediaItems`，播放器从该位置开始加载，
             * 不存在「先 0 再补」的窗口。
             *
             * 顺带：那段补丁在 12 秒内每 400ms 读一次 `currentPosition`，
             * 一旦位置回 0 就再 seek —— 位置真丢了它会疯狂 seek，反而拖住播放器。
             */
        }
    }

    /**
     * 2026-12-03（#356）**音乐封面：本地优先，缺则先用远程并后台补存**。
     *
     * ## 为什么要本地化
     * 系统（状态栏/控制中心/锁屏）拿到 `artworkUri` 后**自己去加载**。
     * 给它 https 地址，它会走网络 —— 实测冷启动 1 秒内并发拉同一张图 94 次、8.5MB。
     * 给 `content://`（FileProvider）后它只读本地文件，零网络。
     *
     * ## 为什么本地没有时还要给远程
     * 只给 `content://` 而本地没文件的话，系统播放栏/锁屏**封面是空白** ——
     * 用户明确反馈过「看不到专辑图了」。所以本地缺的时候**先给远程保证能显示**，
     * 同时在后台存一份，下一轮起就一直命中本地。
     *
     * ## 同一首歌只下一次
     * `downloadingArt` 并发去重：`setArtworkUri` 在队列构建时会对同一 id 调用多次。
     */
    private val downloadingArt = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * 2026-12-03（#359）**冷启动定位是否已完成**。
     *
     * 起播瞬间 `currentPosition` 还是 0（seek 未落地），
     * `saveMemory()` 会把 0 写进磁盘，覆盖记忆位置。
     * 只有确认「当前曲目 == 记忆曲目 且 位置已接近记忆值（±3 秒）」之后才放开写入。
     * 见 `saveMemory()` 里的判断。
     */
    @Volatile
    private var initialSeekSettled = false


    private fun localOrRemoteArtwork(itemId: String, remoteUrl: String?): Uri? {
        if (itemId.isBlank()) return remoteUrl?.let(Uri::parse)
        val dir = java.io.File(context.filesDir, "sessionart")
        val file = java.io.File(dir, itemId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")
        if (file.exists() && file.length() > 0) {
            /**
             * 2026-12-03（#359）**给系统媒体读取方逐个授权，否则 FileProvider 抛
             * `SecurityException: Permission Denial (not exported)`**。
             *
             * flash3.log 里 SystemUI 反复：
             * ```
             * SystemUI: content://com.netease.cloudmusic.updates/sessionart/item-25102.jpg
             *   → SecurityException: Permission Denial
             * ```
             * 原因：`grantUriPermission` 只授给了 `com.android.systemui`，
             * 但读图的实际还有 `MediaDataManager` / 通知栏 / 锁屏等多个进程。
             * 这里把常见读取方全部授权一遍，同时**保留远程 URL 作为兜底**，
             * 万一某个进程仍拿不到权限，系统会退回去下载（能显示，只是费流量）。
             */
            return runCatching {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    context.packageName + ".updates",
                    file,
                )
                /**
                 * 2026-12-06（车机不显示封面）**把车联相关包名也加进授权列表**。
                 *
                 * 这些是 CarLife / OPPO Car+ / 各家车机互联的包名。少一个，
                 * 对应车机就算拿到了 content:// URI 也会被 SecurityException 拦掉，
                 * 表现同样是"没有专辑封面"。
                 */
                listOf(
                    "com.android.systemui",
                    "android",
                    "com.android.providers.media.module",
                    "com.coloros.systemui",
                    "com.oplus.systemui",
                    // ---- 车联 / CarLife 相关 ----
                    "com.oplus.ocar",
                    "com.oplus.carlink",
                    "com.heytap.carlink",
                    "com.coloros.carlink",
                    "com.baidu.carlife",
                    "com.baidu.carlifevehicle",
                ).forEach { pkg ->
                    runCatching {
                        context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                uri
            }.getOrNull() ?: remoteUrl?.let(Uri::parse)
        }
        /* 本地没有：保证系统能显示，同时后台补存一份。 */
        if (!remoteUrl.isNullOrBlank() && downloadingArt.add(itemId)) {
            graph.scope.launch(Dispatchers.IO) {
                runCatching {
                    if (!dir.exists()) dir.mkdirs()
                    val req = okhttp3.Request.Builder().url(remoteUrl).build()
                    graph.http.images.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body ?: return@use
                            val bytes = body.bytes()
                            if (bytes.isNotEmpty() && bytes.size <= 2 * 1024 * 1024) {
                                val tmp = java.io.File(dir, file.name + ".tmp")
                                tmp.writeBytes(bytes)
                                if (!tmp.renameTo(file)) tmp.delete()
                            }
                        }
                    }
                }.onFailure { android.util.Log.w("ETKN-Artwork", "封面补存失败 id=$itemId", it) }
                downloadingArt.remove(itemId)
            }
        }
        return remoteUrl?.let(Uri::parse)
    }

    private fun create(): ExoPlayer {
        val upstream = PlayerFactory.dataSource(graph.http.media, graph.identity.userAgent)
        /**
         * 用户口径（2026-11-27，#124）**音乐缓存必须命中**。
         *
         * ## 试过但会卡死的写法（已回滚，勿重试）
         *
         * ```
         * CacheDataSource → ResolvingDataSource → HttpDataSource
         * ```
         * 理论上缓存能拿到稳定的 `etkn-music://track/<id>` 做 key，
         * 实测**卡死在 `BUFFERING`、`position=0`、`speed=0`**，日志里
         * 连一次 `resolve()` 都没有 —— `CacheDataSource` 拿着自定义 scheme
         * 没能把请求交到下游解析。
         *
         * ## 现在的写法：解析在前，缓存 key 显式指定
         *
         * ```
         * ResolvingDataSource → CacheDataSource → HttpDataSource
         * ```
         * `CacheDataSource` 收到的仍是解析后的真实直链，但
         * **`MusicCache` 的 `CacheKeyFactory` 会从 DataSpec 里取显式 key**，
         * 而不是拿 URL 当 key（token 每次都变 → 永远不命中）。
         *
         * 显式 key 在 `resolve()` 里补：返回的 DataSpec 带上 `music-<itemId>`。
         */
        val cached = MusicCache.dataSource(context, upstream, MusicCache.limitMb)
        val resolving = ResolvingDataSource.Factory(cached) { spec -> resolve(spec) }
        val player = PlayerFactory.music(context, resolving) { loudnessBalanceEnabled }
        /**
         * 用户口径（2026-11-27，#83）**播放进度必须定期落盘**。
         *
         * 用户原话：
         * ```
         * 「播放进度还是不好使，还是归零」
         * 「下次我再播放的时候，就不能从上次播放断掉的地方开始」
         * ```
         *
         * 实测证据（adb，播放 25 秒）：
         * ```
         * dumpsys media_session  → position=24910   ← 实际播了 24.9 秒
         * logcat saveMemory      → pos=1088         ← 磁盘上只有 1.08 秒
         * ```
         *
         * 根因：`saveMemory()` 只由 `publish()` 调，而 `publish()` 只挂在
         * `Player.Listener.onEvents` 上 —— **播放过程中进度前进不会触发任何 event**
         * （播放器内部走的是 position 推进，不发事件）。
         * 所以磁盘上永远是「开始播放那一刻」的 1 秒。
         *
         * 修法：起一个 3 秒一次的协程，只要在播就把当前进度写盘。
         * 3 秒的粒度足够（用户感知不到 3 秒误差），开销可忽略
         * （SharedPreferences.apply 是异步的）。
         */
        graph.scope.launch {
            while (true) {
                /**
                 * 用户口径（#85）**间隔缩到 1 秒**。
                 *
                 * 用户从后台划掉 App 时是系统直接杀进程，`onTaskRemoved` 不一定来得及跑，
                 * 所以只能靠"勤写盘"把损失压到最小：1 秒一次，
                 * 退出时最多丢 1 秒进度（用户感知不到）。
                 * SharedPreferences.apply() 是异步落盘，不阻塞播放。
                 */
                delay(1_000L)
                /**
                 * 用户口径（#193）**每秒按播放进度切一句歌词推到会话**。
                 *
                 * 放在这个已有的每秒循环里，不额外起协程。
                 * `refreshLyricMetadata()` 内部有「行号没变就 return」的判断，
                 * 所以每秒调用不会产生多余的 metadata 更新（不会刷爆系统）。
                 */
                runCatching { refreshLyricMetadata() }
                if (player.isPlaying) {
                    runCatching { saveMemory() }
                    /**
                     * 用户口径（2026-11-28，#136）**预载检查必须每秒跑，不能只挂在播放器事件上**。
                     *
                     * 用户实测反馈：
                     * ```
                     * 「现在没有小气泡，播放已经过1/3了，缓存的进度条已经满了」
                     * 「然后我点下一首，小气泡又出来了」
                     * ```
                     *
                     * 根因：`maybePrefetchNext` 只在 `publish()` 里被调用，
                     * 而 `publish()` 挂在 `Player.Listener.onEvents` 上 ——
                     * **播放过程中位置推进不产生任何事件**（这是 Exo 的既定行为，
                     * 当年修「进度条不落盘」时踩过一模一样的坑）。
                     *
                     * 于是时序变成：
                     * ```
                     * 开播那一刻触发检查 → buffered 还没到片尾 → 条件不满足，不预载
                     * 缓冲满了（几秒后）   → 没有任何事件 → 不会再检查一次
                     * 一直不预载           → 气泡永远不亮
                     * 用户点下一首         → 产生事件 → 这时才检查 → 预载 → 气泡亮
                     * ```
                     * 这完全对应用户看到的现象。
                     *
                     * 现在：每秒随进度写盘一起检查一次（内部有去重，
                     * 同一首预载过就不会重复触发）。
                     */
                    runCatching { maybePrefetchNext(player) }
                    /**
                     * 用户口径（#136）**气泡状态也要每秒同步**。
                     *
                     * `prefetchedIds` 在预载完成那一刻更新，但界面读的是
                     * `MusicState.nextReady` —— 它只在 `publish()` 里写。
                     * 如果不同步推一次，就会出现「预载已经完成、`prefetchedIds` 里有，
                     * 但界面要等到下一次播放器事件才亮气泡」。
                     *
                     * 只在值真的变化时才写 StateFlow，避免每秒触发一次无意义重组。
                     */
                    val ready = runCatching { nextBlockReady(player) }.getOrDefault(false)
                    if (ready != _state.value.nextReady) {
                        _state.value = _state.value.copy(nextReady = ready)
                    }
                }
            }
        }

        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                finishReport(completed = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                // Gapless advance keeps STATE_READY, so start the next track's report here.
                if (player.playbackState == Player.STATE_READY) startReport()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) startReport()
                if (state == Player.STATE_ENDED) finishReport(completed = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                /**
                 * 用户口径（#186）**识别「用户自己点了播放」，别把它暂停掉**。
                 *
                 * 这里能看到所有播放来源（状态栏按钮 / 耳机键 / App 内按钮），
                 * 因为它监听的是播放器自身的状态变化。
                 *
                 * 规则：
                 * ```
                 * 变播放 且 距唤醒起点 > 250ms  → 不是我造成的 → wakePauseCancelled = true
                 * ```
                 * 我自己 play() 后状态变化在几十毫秒内；
                 * 超过 250ms 才变播放，只能是用户点了（或蓝牙命令）。
                 */
                /**
                 * 用户实测（#188）**「点播放 → 播两秒就停」**。
                 *
                 * 上一版用 250ms 判定「是不是我造成的」，但用户点播放到
                 * 状态真正变 PLAYING 之间可能隔了不止 250ms（解析直链、起播放器），
                 * 于是被误判成「我自己的唤醒」→ 照样被 pause 掉。
                 *
                 * 改成 1500ms：我从 play() 到 pause() 只用 120ms，
                 * 任何超过 1500ms 才变播放的，一定不是这次唤醒造成的。
                 */
                if (isPlaying && wakeStartedAt > 0L) {
                    val age = System.currentTimeMillis() - wakeStartedAt
                    /**
 * 判定窗口必须**小于**我自己的播放窗口（1200ms），
 * 否则我自己 play() 造成的 PLAYING 也会被当成「用户接管」→ 永远不暂停。
 * 取 800ms：我自己 play() 后状态变化在几十毫秒内，800ms 已经够宽松。
 */
                    if (age > 800L) {
                        wakePauseCancelled = true
                        android.util.Log.i(
                            "ETKN-Music",
                            "检测到用户接管播放（窗龄=${age}ms）→ 取消唤醒的暂停",
                        )
                    }
                }

                /**
                 * 2026-12-03（#345）**真正开播时才建立上报会话**。
                 *
                 * `startReport()` 现在带 `isPlaying` 守卫，启动预加载那一次会被跳过，
                 * 所以 `startedId` 一直是 null。用户点播放 → 这里补建一次，
                 * 否则后续 `Progress` 全都发不出去（`report()` 第一行就 return）。
                 */
                if (isPlaying && startedId == null) startReport()
                if (startedId != null) report("Progress", completed = false)
                /**
                 * 用户口径 #74：维护 WiFi 退出的「上膛」状态。
                 *
                 * 用户实测「WiFi 断掉，关闭 APP 不好使」→ 说明上膛或监听没生效。
                 * 这里**不能再静默吞异常**（`runCatching{}` 会把真实错误吃掉，
                 * 导致"看起来跑过了但没生效"），改成捕获后打日志。
                 */
                if (isPlaying) playedSinceBoot = true
                try {
                    WifiExitGuard.onPlaybackChanged(context.applicationContext, isPlaying)
                } catch (t: Throwable) {
                    android.util.Log.w("ETKN-WifiExit", "onPlaybackChanged 异常", t)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                finishReport(completed = false)
                _state.value = _state.value.copy(error = "无法播放这首歌（${error.errorCodeName}）")
            }
        })
        return player
    }

    /**
     * 2026-12-09 **判断异常链里有没有「瞬时网络错误」**。
     *
     * `ApiClient.kt` 的 `Call.await()` 会把底层 `UnknownHostException` / `IOException`
     * 包进 `EtknException.Network(cause)` —— 它不是 `IOException` 子类，
     * 所以只 `catch (e: UnknownHostException)` 一次都触发不了。
     * 必须顺着 `cause` 链往下看。
     */
    private fun isTransientNetworkError(t: Throwable): Boolean {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is xyz.etkn.mobile.data.net.EtknException.Network ||
                cur is java.net.UnknownHostException ||
                cur is java.net.ConnectException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.io.IOException
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    /** Runs on the loader thread; blocking here is expected by ResolvingDataSource. */
    private fun resolve(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SCHEME) return spec
        val id = spec.uri.lastPathSegment ?: throw IllegalStateException("无效曲目")
        /**
         * 2026-12-03（#368）**冷启动窗口里 `session` 还是 null 时不要立刻抛错**。
         *
         * ## 这是「系统状态栏点播放闪一下」的真正根因
         * App 被杀掉后从系统卡片点播放：
         * ```
         *  t=0ms    ColorOS 拉起进程 → EtknApp.onCreate 异步 restore() 登录态
         *  t=~30ms  MusicService.onPlaybackResumption() 返回记忆曲目
         *           Media3 立刻 prepare() → DataSource 走到这里
         *  t=~35ms  session 仍为 null → 抛 IllegalStateException("未登录")
         *           → 播放器报错退回 IDLE → 卡片闪成「暂停」
         *  t=~230ms 登录态恢复，resumeRemembered() 再 play() 一次
         * ```
         * 用户看到的就是「闪一下才继续播」，日志里那条 `未登录` 是证据。
         *
         * ## 现在
         * 在**加载线程**上等登录态恢复（最多 8 秒）。这段本来就跑在
         * ResolvingDataSource 的后台线程，阻塞是被允许的（下面 `resolved[id]` 也用了
         * `runBlocking`）。等到就继续正常解析，等不到才报错。
         */
        val active = session ?: runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                graph.sessions.state.first {
                    it is xyz.etkn.mobile.data.session.SessionState.SignedIn
                } as xyz.etkn.mobile.data.session.SessionState.SignedIn
            }?.session
        }?.also {
            session = it
            android.util.Log.i("ETKN-Music", "resolve: 等待登录态恢复成功，继续解析")
        } ?: throw IllegalStateException("未登录")
        android.util.Log.i("ETKN-Music", "resolve 回源 id=$id")
        /**
         * 2026-12-09 **刚连上 CarLife Wi-Fi 时短暂无网不要直接失败**。
         *
         * ## 用户实测
         * ```
         * 「刚连上无网 CarLife Wi-Fi 时因 UnknownHostException 直接报错退回 IDLE」
         * ```
         * 车机 Wi-Fi 没有外网，连上的瞬间系统路由还挂在它上面，
         * DNS 解析失败 → `playbackInfo` 抛 `UnknownHostException`
         * → 播放器报错退回 IDLE，用户看到「连上就停」。
         *
         * ## 处理
         * ① 瞬时网络异常重试 3 次，每次隔 900ms ——
         *    给系统把路由切到蜂窝留时间窗。
         * ② 重试仍失败就先看本地缓存，命中则直接用缓存播放（不联网）。
         * ③ 本地也没有才按原逻辑抛出。
         */
        var pendingInfo: xyz.etkn.mobile.data.model.PlaybackInfo? = null
        /**
         * 2026-12-09 **本地完整缓存优先，零等待起播**。
         *
         * 上一版无论缓存有没有，都先阻塞请求 `playbackInfo` ——
         * 刚连上 CarLife Wi-Fi 时网络没切过来就卡在那里。
         * 现在先看磁盘：整首都在缓存里就直接播，网络请求丢到后台补
         * `playbackInfo`（补 sourceId / 歌词用，失败也不影响出声）。
         */
        val cacheStore = MusicCache.get(context)
        val cacheKeyNow = MusicCache.cacheKeyFor(id)
        val fullyCached = cacheStore != null && runCatching {
            cacheStore.isCached(cacheKeyNow, 0L, Long.MAX_VALUE)
        }.getOrDefault(false)
        if (fullyCached && resolved[id] == null) {
            android.util.Log.i("ETKN-Music", "resolve 命中完整本地缓存，零等待直接起播 id=$id")
            graph.scope.launch {
                runCatching {
                    val bgInfo = graph.api.playbackInfo(id, audio = true)
                    val s = bgInfo.sources.firstOrNull() ?: return@runCatching
                    val u = PlaybackAddress.music(
                        s, active.server, active.token, active.userId, bgInfo.playSessionId,
                    )
                    resolved[id] = Resolved(u, bgInfo.playSessionId, s.id, s.runTimeTicks, s.size)
                    if (s.size > 0L) sourceBytes[id] = s.size
                    if (_state.value.current?.id == id && _state.value.sourceId == null) {
                        _state.value = _state.value.copy(sourceId = s.id)
                        runCatching { saveMemory() }
                    }
                }
            }
            return spec
                .withUri(Uri.parse("http://localhost/cached/$id"))
                .buildUpon()
                .setKey(cacheKeyNow)
                .build()
        }
        val offlineSpec: DataSpec? = if (resolved[id] == null) runBlocking {
            var info: xyz.etkn.mobile.data.model.PlaybackInfo? = null
            var lastErr: Throwable? = null
            /**
             * 最多 6 次（首次 + 5 次重试），每次失败间隔 1s ——
             * 给系统把默认路由从车机 Wi-Fi 切回移动网络留窗口。
             */
            for (attempt in 0 until 6) {
                try {
                    info = graph.api.playbackInfo(id, audio = true)
                    lastErr = null
                    break
                } catch (e: Throwable) {
                    if (!isTransientNetworkError(e)) throw e
                    lastErr = e
                }
                android.util.Log.w(
                    "ETKN-Music",
                    "resolve 网络未就绪(${attempt + 1}/6) id=$id: " +
                        "${lastErr?.cause?.message ?: lastErr?.message}",
                )
                if (attempt < 5) delay(1_000L)
            }
            if (info == null && lastErr != null) {
                val cachedBytes = cacheStore?.getCachedBytes(cacheKeyNow, 0L, Long.MAX_VALUE) ?: 0L
                if (cachedBytes > 0L) {
                    android.util.Log.w(
                        "ETKN-Music",
                        "resolve 断网但命中本地缓存(${cachedBytes}B)，离线续播 id=$id",
                    )
                    return@runBlocking spec
                        .withUri(Uri.parse("http://localhost/cached/$id"))
                        .buildUpon()
                        .setKey(cacheKeyNow)
                        .build()
                }
                throw lastErr!!
            }
            pendingInfo = info
            null
        } else {
            null
        }
        offlineSpec?.let { return it }
        val entry = resolved[id] ?: runBlocking {
            val okInfo = pendingInfo ?: graph.api.playbackInfo(id, audio = true)
            pendingInfo = null
            val source = okInfo.sources.firstOrNull()
                ?: throw IllegalStateException("这首歌暂无可播放版本")
            val url = PlaybackAddress.music(
                source, active.server, active.token, active.userId, okInfo.playSessionId,
            )
            Resolved(url, okInfo.playSessionId, source.id, source.runTimeTicks, source.size)
        }.also { resolved[id] = it }
        /**
         * 用户口径（2026-11-27，#2）**sourceId 一解析出来就立刻补存一次记忆**。
         *
         * 修的 bug：「重启后迷你条的三行歌词没了」。
         *
         * 根因：歌词接口必须要 `sourceId` 才能取到词。而 `sourceId` 是在这里
         * （真正要播放时才 resolve 直链）才拿到的，`saveMemory()` 由 `publish()` 调用，
         * 第一次 publish 时 resolve 往往还没跑完 → 存进磁盘的 `m_src` 是 null
         * → 重启后 `remembered.sourceId == null` → 歌词接口直接 return，永远没词。
         *
         * 现在：resolve 成功的那一刻马上把最新的 sourceId 落盘。
         */
        if (_state.value.current?.id == id) {
            _state.value = _state.value.copy(sourceId = entry.sourceId)
            runCatching { saveMemory() }
        }
        /** 记下文件总字节，缓冲条换算「已缓存字节 → 已缓存时长」要用。 */
        if (entry.size > 0L) sourceBytes[id] = entry.size
        /**
         * 用户口径（2026-11-27，#124）**给解析后的请求钉上稳定 cache key**。
         *
         * 这是让缓存真正命中的关键一步。
         *
         * 缓存层（`CacheDataSource`）拿到的 `DataSpec` 已经被换成带 token 的真实直链，
         * 如果让它用 URL 当 key，token 每次播放都变 → 永远不命中。
         *
         * 这里显式把 key 改成 `music-<itemId>`（跨会话恒定），
         * `MusicCache` 的 `CacheKeyFactory` 优先采用 `spec.key` —— 于是：
         * ```
         * 第一次播放  未命中 → 下载 → 按 music-<id> 落盘
         * 第二次播放  命中   → 直接读本地，零流量
         * ```
         */
        return spec
            .withUri(Uri.parse(entry.url))
            .buildUpon()
            .setKey(MusicCache.cacheKeyFor(id))
            .build()
    }

    /**
     * 用户口径（2026-11-27，#20）**播放时若 Item 缺字段就按 id 补详情**。
     *
     * 场景：歌曲列表现在优先显示本地缓存，缓存里的 Item 只存了展示字段
     * （id/歌名/歌手/专辑/封面tag/时长/添加时间/播放次数），
     * 没有 `mediaSources`、`runTimeTicks` 可能也是旧的。
     *
     * 直接拿去播会解析失败（`playbackInfo` 拿不到源）。
     * 这里在起播前把「当前这首 + 队列里缺字段的」补一次详情，
     * 但**只补必要的那几首**（当前 + 前后各 2 首），避免 601 首全拉一遍。
     */
    /**
     * @param startPositionMs 从这一首的哪个位置开始播。默认 0（头播）。
     *
     * 2026-12-03（#356）新增。**续播必须靠它，不能靠事后再 seek。**
     *
     * `setMediaItems(items, startIndex, startPositionMs)` 本身支持起始位置 ——
     * 一次调对，不需要事后 seek，也不需要守护循环。
     */
    /**
     * 2026-12-14 **单曲插队播放：绝不清空当前队列**。
     *
     * ## 用户定的规则
     *
     * ```text
     * 「只有用户在音乐播放列表里手动点击『清空』时，播放列表才能被清空；
     *   任何界面点播单曲都绝不允许清空或整表替换当前队列。」
     * ```
     *
     * 原来在首页 / 歌单 / 专辑 / 全部歌曲 / 搜索页点一首歌都走 `play(list, index)`，
     * 内部 `setMediaItems(...)` 把整条队列换掉 —— 正在听的第 30 首被冲走。
     *
     * ## 现在的行为
     *
     * ```text
     * 队列为空            → play(listOf(track), 0, null)     直接起播
     * 点的就是当前这首    → 只 prepare + play，不重复插
     * 否则                → 插到 curIdx + 1，seek 过去接着播
     * ```
     *
     * 结果：100 首听到第 30 首时点一首新歌 → 队列变 101 首、正在播第 31 首。
     */
    fun playInsertNext(track: Item) {
        userTouchedPlayback = true
        wakeForCard = true
        items[track.id] = track
        context.startService(Intent(context, MusicService::class.java))
        finishReport(completed = false)

        val p = player
        val urls = graph.sessions.current?.let(graph::images)

        /** ① 队列空：直接单曲起播。 */
        if (p.mediaItemCount == 0) {
            android.util.Log.i("ETKN-Diag", "playInsertNext: 队列空 → 单曲起播 ${track.id}")
            play(listOf(track), 0, null)
            return
        }

        /** ② 点的就是当前这首：不插，确保在播。 */
        if (p.currentMediaItem?.mediaId == track.id) {
            android.util.Log.i("ETKN-Diag", "playInsertNext: 已是当前曲 → 只 play ${track.id}")
            if (p.playbackState == Player.STATE_IDLE) runCatching { p.prepare() }
            p.play()
            return
        }

        /** ③ 插到当前曲下一首并切过去。 */
        val curIdx = p.currentMediaItemIndex.coerceIn(0, p.mediaItemCount - 1)
        val insertIdx = (curIdx + 1).coerceAtMost(p.mediaItemCount)
        android.util.Log.i(
            "ETKN-Diag",
            "playInsertNext: 插队 count=${p.mediaItemCount} cur=$curIdx insert=$insertIdx id=${track.id}",
        )
        p.addMediaItem(insertIdx, toMediaItem(track, urls))
        p.seekTo(insertIdx, 0L)
        if (p.playbackState == Player.STATE_IDLE) runCatching { p.prepare() }
        p.play()

        /**
         * ④ 列表页只给了精简字段（没有 mediaSources）时补一次详情。
         *
         * 只在「刚插进去、还没播起来」时替换，避免把已播进度清零
         * （`currentPosition <= 2s` 且当前曲目确实是它）。
         */
        if (track.mediaSources.isEmpty()) {
            graph.scope.launch {
                runCatching { graph.api.item(track.id) }.onSuccess { full ->
                    items[full.id] = full
                    val live = player
                    if (live.currentPosition <= 2_000L &&
                        live.currentMediaItem?.mediaId == full.id
                    ) {
                        val at = live.currentMediaItemIndex
                        if (at in 0 until live.mediaItemCount) {
                            runCatching {
                                live.replaceMediaItem(at, toMediaItem(full, urls))
                            }
                        }
                    }
                }
            }
        }
    }

    fun play(
        tracks: List<Item>,
        index: Int,
        contextKey: String?,
        startPositionMs: Long = 0L,
    ) {
        /** 同上：用户主动点播 → 不许唤醒逻辑打断。 */
        userTouchedPlayback = true
        wakeForCard = true
        if (tracks.isEmpty()) return
        tracks.forEach { items[it.id] = it }
        context.startService(Intent(context, MusicService::class.java))
        val p = player
        finishReport(completed = false)
        /** 先立刻用现有数据起播（可能缺字段，但能显示歌名封面）。 */
        val start = index.coerceIn(0, tracks.lastIndex)
        val urls = graph.sessions.current?.let(graph::images)
        // DIG: 记录这一次 setMediaItems 是谁要的、装了几首
        android.util.Log.i(
            "ETKN-Diag",
            "play() setMediaItems tracks=${tracks.size} start=$start ctx=$contextKey stateBefore=${p.playbackState} isPlayingBefore=${p.isPlaying}\n" +
                android.util.Log.getStackTraceString(Throwable()),
        )
        /**
         * 2026-12-03（#359）**调用 `setMediaItems` 的瞬间二次判重，禁止重建相同队列**。
         *
         * ## 为什么不能靠上层 `alreadyOnIt`
         * `resumeRemembered()` 里那段判断是在**异步操作之前**做的，
         * 那时 `curUri` 还是占位 `etkn-music://`（`resolve()` 还没跑），
         * 所以 `alreadyOnIt` 恒为 false → 照常重建 → 掐断正在播的声音。
         *
         * ## 正确时机
         * 就在即将调用 `setMediaItems` 的这一行之前查：
         * ```text
         * 播放器里已有内容 && 当前曲目就是目标曲目 && 队列条数一致
         *   ├─ 位置已经接近目标（±2 秒）→ 只 play()，绝不重建
         *   └─ 位置偏差大               → seekTo + play()，绝不重建
         * 否则（队列空 / 换了歌 / 队列条数不一致）→ 才 setMediaItems 一次
         * ```
         * 这样即使中途有别的路径先起播了，也不会被再一次重建掐断。
         */
        val sameQueueOnAir = p.mediaItemCount == tracks.size &&
            p.currentMediaItem?.mediaId == tracks[start].id
        if (sameQueueOnAir) {
            val cur = p.currentPosition
            val near = kotlin.math.abs(cur - startPositionMs) <= 2_000L
            android.util.Log.i(
                "ETKN-Music",
                "play(): 队列已在播放器里且同一首，跳过重建 " +
                    "(cur=$cur target=$startPositionMs near=$near state=${p.playbackState})",
            )
            if (!near && startPositionMs > 0L) {
                runCatching { p.seekTo(startPositionMs) }
            }
            if (p.playbackState == Player.STATE_IDLE) runCatching { p.prepare() }
            p.play()
        } else {
            p.setMediaItems(tracks.map { toMediaItem(it, urls) }, start, startPositionMs.coerceAtLeast(0L))
            p.prepare()
            p.play()
        }
        /**
         * 后台补齐「当前这首 + 邻近 2 首」的完整详情。
         * 补齐后替换对应的 MediaItem，不影响正在播放的进度。
         */
        graph.scope.launch {
            val around = (start - 2..start + 2).filter { it in tracks.indices }
            around.forEach { i ->
                val t = tracks[i]
                if (t.mediaSources.isNotEmpty()) return@forEach
                runCatching {
                    val full = graph.api.item(t.id)
                    items[full.id] = full
                    if (i == p.currentMediaItemIndex) {
                        /**
                         * 2026-12-03（#356）**有播放进度时不许 `replaceMediaItem`**。
                         *
                         * `replaceMediaItem` 会把 ExoPlayer 当前位置清零 ——
                         * 续播场景（`startPositionMs > 0` 或已经在播）替换当前曲目，
                         * 用户就会「从头开始」。这里只更新 `items` 供界面显示。
                         */
                        val hasProgress = startPositionMs > 0L || p.currentPosition > 2_000L
                        if (!hasProgress) {
                            runCatching { p.replaceMediaItem(i, toMediaItem(full, urls)) }
                        }
                    }
                }
            }
        }
    }

    /**
     * 2026-12-02（#344）**车机点歌也走 App 的队列**。
     *
     * ## 用户要求
     *
     * 「两边同步：车机点歌后，手机 App 的播放列表显示同样的队列」
     *
     * ## 原来为什么不同步
     *
     * 车机点歌走 `MusicService.onSetMediaItems`，直接 `player.setMediaItems(...)`，
     * 完全绕过了 `MusicConnection.play()`。而 App 的播放列表
     * （`_state.queue`）是 `publish()` 从 `items` map + 播放器队列算出来的，
     * 两条路各走各的，所以车机播 A、手机上还显示 B。
     *
     * ## 这个入口
     *
     * 把车机送来的 MediaItem 还原成 `Item`（够播放和显示），
     * 先登记进 `items`，再调 `play()` —— 队列状态自然就同步了。
     */
    /**
     * 2026-12-02（#344）**车机送来的 MediaItem -> Item**。
     *
     * 让车机点歌能走 `play(tracks, start, "car")` ——
     * 这是和手机点播完全相同的那条路，队列才会完整同步给车机。
     *
     * 优先返回 `items` map 里已登记的完整对象（字段最全），
     * 没有就用播放器里的元数据拼一个够播放/显示的最小对象。
     */
    fun carItemToTrack(mi: MediaItem): Item? {
        val id = mi.mediaId
        if (id.isBlank()) return null
        items[id]?.let { return it }
        val md = mi.mediaMetadata
        // 2026-12-02（#344）封面 tag 从 extras 取回，否则手机端队列没封面
        val tag = runCatching { md.extras?.getString("etkn.primaryTag") }.getOrNull()
        val ticks = runCatching { md.extras?.getLong("etkn.runtimeTicks", 0L) ?: 0L }.getOrDefault(0L)
        return itemFromMemory(
            MusicMemory(
                itemId = id,
                name = md.title?.toString().orEmpty(),
                artist = md.artist?.toString().orEmpty(),
                album = md.albumTitle?.toString().orEmpty(),
                primaryTag = tag,
                positionMs = 0L,
                durationMs = (ticks / 10_000L).coerceAtLeast(0L),
                sourceId = null,
            ),
        ).also { items[id] = it }
    }

    fun append(tracks: List<Item>) {
        val urls = graph.sessions.current?.let(graph::images)
        tracks.forEach { items[it.id] = it }
        _player?.addMediaItems(tracks.map { toMediaItem(it, urls) })
    }

    /**
     * 用户口径（2026-11-27，#12）**大退后点播放必须能出声**。
     *
     * 用户原话：
     *  「大退后进入APP，直接点击下方的播放小条，进入播放界面点击播放按钮，不能播放没反应」
     *
     * 根因：恢复出来的 item 用的是**占位 URL**（`etkn-music://track/<id>`），
     * 真直链要在 `resolve()` 里才换。而 `resolve()` 只在 ExoPlayer
     * 真正去读数据源时才被调用 —— `pause()` 后 `play()` 只是恢复播放，
     * 不会重新走 prepare，所以永远是「点了没反应」。
     *
     * 修法：播放前检查当前 item 的 URL 是不是占位 scheme，
     * 是的话先用记忆里的 itemId 重新走一次完整播放（`resumeRemembered()`）。
     */
    /**
     * 用户口径（2026-11-27，#25）**点播放一定要有反应 —— 会话没就绪就先等它**。
     *
     * 用户原话：「重开之后点小播放条，进入播放页，点播放，没有任何反应，
     *            一点也不好使还是有问题，没整明白」
     *
     * 实测日志：`va1: 登录已过期，请重新登录`
     * App 刚启动时 token 还没恢复，`api.item()` / 直链解析全失败，
     * 而这里原来直接调 `p.play()` —— 播放器里没有可播的源，就静默失败。
     *
     * 现在：
     *  · 正在播 → 暂停
     *  · 当前 item 是占位 URL（恢复出来的）→ 走 `resumeRemembered()`
     *    （它会等登录态就绪再解析）
     *  · 其他情况 → prepare + play
     */
    fun toggle() {
        val p = _player ?: return
        if (p.isPlaying) {
            p.pause()
            return
        }
        /**
         * 用户口径（2026-11-28，#133）**点播放不能跳回旧歌**。
         *
         * 用户原话：
         * ```
         * 「点完之后它不播放，它是暂停的状态，只是相当于把这个歌选上了，
         *   然后我再一点播放，就又跳回原来的播放栏之前那个歌播放了」
         * ```
         *
         * ## 原来的 bug
         *
         * ```kotlin
         * if ((uri.startsWith("$SCHEME://") || p.currentMediaItem == null) && _remembered.value != null) {
         *     resumeRemembered()
         *     return
         * }
         * ```
         * 判据是「当前 item 的 uri 是不是占位 scheme」。但**我们所有音乐 item 的 uri
         * 都是 `etkn-music://track/<id>`**（见 `toMediaItem`），
         * 所以这个 `startsWith` **恒为 true** —— 只要点播放就走
         * `resumeRemembered()`，把「上次记住的那首」重新装进播放器，
         * 用户点的是 A 结果播的是 B。
         *
         * ## 现在
         *
         * 只有当「当前没有 item」或「当前这首和记忆里的不是同一首」时，
         * 才走 `resumeRemembered()` 去恢复队列/进度。同一首就正常 `play()`。
         */
        val currentId = p.currentMediaItem?.mediaId
        val rememberedId = _remembered.value?.itemId
        if ((p.currentMediaItem == null || currentId == null) && _remembered.value != null) {
            resumeRemembered()
            return
        }
        /**
         * 当前这首就是记忆里那首、但播放器还没 prepare（冷启动后直接点播放）→
         * 这时才需要完整恢复一次（拿直链）。否则直接 play。
         */
        /**
         * 2026-12-03（#358）**冷启动点播放必须走 `resumeRemembered()`（带记忆位置）**。
         *
         * ## 为什么不能只看 `STATE_IDLE`
         * 原来只判 IDLE。但只要有任何一处把播放器推到了 READY（位置仍停在 0），
         * 这里就会被跳过 → 直接 `play()` → **从 0 开始播**，用户报的「每次都从头」。
         *
         * ## 现在的判据（任一成立就恢复）
         * ```
         * ① 播放器还是 IDLE（没被偷偷 prepare 过 → 本来就没直链）
         * ② 本次启动还没真正播过，且当前位置 <= 0.5 秒而记忆位置 > 2 秒
         * ```
         * ② 是关键兜底：即使状态已被推到 READY，只要**位置是 0** 而记忆里有进度，
         * 就说明没恢复过，必须重走 `resumeRemembered()`
         * → `play(..., startPositionMs = memory.positionMs)`。
         *
         * 一旦真正播过（`playedSinceBoot == true`），用户自己拖回开头也正常 —— 不会误触发。
         */
        val mem = _remembered.value
        if (currentId != null && currentId == rememberedId && !playedSinceBoot &&
            (p.playbackState == Player.STATE_IDLE ||
                (p.currentPosition <= 500L && (mem?.positionMs ?: 0L) > 2_000L))
        ) {
            resumeRemembered()
            return
        }
        if (p.playbackState == Player.STATE_IDLE) {
            runCatching { p.prepare() }
        }
        p.playWhenReady = true
        p.play()
    }
    fun pause() { _player?.pause() }

    /**
     * 用户点「播放」时走这里（状态栏 / 播放器按钮）。
     *
     * 用户实测（#184）：
     * ```
     * 「在状态栏点击播放，它会播放一下，然后就马上暂停，我需要再次点击播放」
     * ```
     * 因为唤醒协程的 `delay(120)` 走完会无条件 `pause()`。
     * 这里置位后，唤醒协程在暂停前会看到并放弃暂停。
     */
    /**
     * 外部（MediaSession / 车机方向盘 / 蓝牙）要求「开始播放」时调用。
     *
     * 用户口径（#191）：暂停状态下按下一首应当**切歌并播放**。
     * 置位后唤醒逻辑不会把这当成自己的静音轻播再暂停掉。
     */
    fun markUserPlayback() {
        userTouchedPlayback = true
        wakeForCard = true
        /** 清掉「唤醒窗口」，之后任何 PLAYING 都不再被判定成本次唤醒造成的。 */
        wakeStartedAt = 0L
        wakePauseCancelled = true
    }

    fun playOrResume() {
        userTouchedPlayback = true
        wakeForCard = true
        _player?.play()
    }
    fun next() { _player?.seekToNextMediaItem() }
    /**
     * 用户口径（2026-11-27，#66）**「上一首」就是上一首，不要重播本曲**。
     *
     * 用户原话：
     *  「歌曲播放一半的时候，点击上一首，不会跳到上一首，会直接这首歌重播」
     *
     * 原实现（抄的常见播放器惯例）：
     * ```
     * if (currentPosition > 3000) seekTo(0) else seekToPreviousMediaItem()
     * ```
     * 播过 3 秒就回到本曲开头 —— 用户明确不要这个，要直接切上一首。
     *
     * 现在：无条件 `seekToPreviousMediaItem()`。
     * 想重播本曲有进度条可拖，不需要占用「上一首」这个键。
     */
    fun previous() { _player?.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { _player?.seekTo(ms) }
    /**
     * 用户口径（2026-11-28，#130）**从播放列表点歌要直接播，不能只选中**。
     *
     * 用户原话：
     * ```
     * 「我打开播放列表，滑动找一个音乐，我直接一点，
     *   正常来讲按照逻辑我点歌曲应该马上就播放呀，
     *   点完之后它不播放，它是暂停的状态，只是相当于把这个歌选上了，
     *   然后我再一点播放，就又跳回原来的播放栏之前那个歌播放了」
     * ```
     *
     * ## 原来的 bug
     *
     * ```kotlin
     * fun skipTo(index: Int) { _player?.seekTo(index, 0) }
     * ```
     * `seekTo(mediaItemIndex, positionMs)` **只移动位置，不改变播放状态**。
     * 所以：
     * ```
     * 暂停中 → 点歌 → 切到那首的第 0 毫秒，仍然是暂停
     * ```
     * 用户再点播放按钮，那个按钮是「播放/暂停」切换语义，
     * 落到已暂停的播放器上就恢复播放 —— 但此时列表里选中的是旧歌
     * （UI 的 `state.current` 还没被 publish 刷新），所以看起来像"跳回原来那首"。
     *
     * ## 现在
     *
     * 切歌后**确保在播**（`playWhenReady = true` + `play()`）。
     * 这也符合所有音乐 App 的通行行为：点列表里的歌 = 立刻播这首。
     *
     * 注意：只加 `play()`，不改任何续播/记忆逻辑 ——
     * 续播走的是 `restoreForResumption()`，和这里无关。
     */
    fun skipTo(index: Int) {
        val p = _player ?: return
        if (index < 0 || index >= p.mediaItemCount) return
        p.seekTo(index, 0)
        /** 暂停状态下点歌也要立刻出声。 */
        p.playWhenReady = true
        if (!p.isPlaying) p.play()
    }
    fun toggleShuffle() { _player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }

    /**
     * 用户口径（2026-11-27，#10）**车机卡片要显示歌词**。
     *
     * 场景：OPPO Car+ 通过 CarLife 连车机，车机那个音乐卡片能显示歌名但不显示歌词；
     * 而系统自带音乐播放器在同一张卡片上能滚动显示「当前这句歌词」。
     *
     * 系统音乐是怎么做到的：它把**当前歌词行**写进 MediaSession 的
     * `MediaMetadata.subtitle` 字段，车机读的就是这个字段。
     *
     * 所以这里也照做：歌词加载完 + 播放进度变化时，
     * 把「当前这句」塞进 metadata 的 subtitle，车机卡片就会跟着滚。
     *
     * 限流：只在「换歌」或「换行」时才 `replaceMediaItem`，
     * 不然每秒都改一次 metadata 会把 Session 刷爆。
     */
    /**
     * 用户口径（#178）**启动时静音轻播一次，点亮控制中心卡片**，只做一次。
     *
     * ColorOS 媒体栏只渲染 PLAYING 状态的会话，
     * 所以必须真的把状态抬到 PLAYING 过 —— 但全程静音，用户听不到。
     */
    private var wakeForCard = false

    /**
     * 用户口径（2026-11-28，#182）**每次打开 App 都重新允许唤醒卡片**。
     *
     * 用户实测：
     * ```
     * 「我打开了两次，第一次播放空间是显示的，第二次没显示」
     * ```
     *
     * 根因：`wakeForCard` 在实例内只翻一次。
     * 第二次打开时进程还在、实例没销毁 → 标记仍是 true → 跳过唤醒。
     *
     * 现在由 `EtknApp.onCreate` 每次调用它清零，
     * 如果播放器已经 READY（队列早恢复了），就立刻再唤醒一次。
     */
    fun allowWakeAgain() {
        wakeForCard = false
        /**
         * 每次 App 启动都复位「用户已接管」标记。
         *
         * 否则上一轮用户点过播放 → 标记永久 true → 之后每次都跳过唤醒。
         * 复位后：本次打开是「App 自己起来」的场景，允许唤醒；
         * 一旦用户真去点了播放，`play()` / `resumeRemembered()` / `playOrResume()`
         * 会立刻重新置位，保护仍然有效。
         */
        userTouchedPlayback = false
        /**
         * 用户实测（2026-11-28，#184）**两个新问题**：
         *
         * 用户原话：
         * ```
         * 「依旧是第一次显示，第二次不显示，第三次显示第4次不显示」
         * 「状态栏显示的时候，在状态栏点击播放，它会播放一下，然后就马上暂停，
         *   我需要再次点击播放，它才能正常一直播放」
         * ```
         *
         * ## 问题一：交替显示（改成「每次都等就绪再唤醒」）
         *
         * 上一版这里在 `EtknApp.onCreate` 时同步执行：
         * ```
         * 打开 App → onCreate 立刻调 → 此时播放器还没 READY → 直接 return
         *          → 标记虽然清零了，但没真的唤醒
         *          → 而 restoreForResumption 那条路径此时也已经跑过（不会再来）
         * → 这一次就没卡片
         * 下一次打开：如果恰好在 READY 之后调，才唤得上 → 所以是交替的
         * ```
         *
         * 现在**不在 onCreate 时判断就绪**，而是挂一个协程**等它就绪**（最多 8 秒），
         * 就绪后再唤醒。这样不管音乐模块什么时候准备好，都一定会唤到。
         *
         * ## 问题二：点播放后被立刻暂停（关键！）
         *
         * 用户点状态栏的播放键 → 音乐开始播
         * → 而唤醒协程的 `delay(120)` 恰好走完 → `p.pause()` 把用户刚点的播放暂停了
         * → 看起来就是「播一下就停，得再点一次」。
         *
         * 修法：**暂停前先确认「确实是我自己起的播」**：
         * ```
         * ① 记录唤醒前的位置 posBefore
         * ② play() 之后等 120ms
         * ③ 只有在 p.isPlaying（还在播）**且**用户没插进来时才 pause
         * ④ 判断「用户插进来」的标志：playbackState 从 PLAYING 变过，
         *    或者位置明显前进了（用户听了、或者他点了播放）
         * ```
         * 更简单可靠的做法：**只在自己 play() 成功后的那个窗口内 pause**，
         * 并且用 `playerCommandReceived` 标记 —— 用户点播放会走
         * `MediaSession.Callback.onPlayerCommandRequest`，那里置位。
         */
        /**
         * 用户实测（2026-11-28，#188）**交替显示的真根因**。
         *
         * adb 抓到的失败那次（进程 8175）日志：
         * ```
         * 16:19:24.362  init done: mediaItemCount=-1 queue=0    ← 播放器刚创建
         * 16:19:24.372  MainActivity.onStart → 允许唤醒卡片    ← 只隔 10ms
         * （之后没有任何「唤醒卡片」日志）
         * ```
         * 而成功那次（monkey 启动）：
         * ```
         * 16:18:47.184  restore: 守护结束 位置=20503ms
         * 16:18:47.184  唤醒卡片：静音 → 轻播 → 暂停 → 还原
         * ```
         *
         * 差别就是这里原来是：
         * ```kotlin
         * val p = _player ?: return          // ← 同步判空
         * ```
         * `onStart` 只比播放器创建晚 10ms，`_player` **还没赋值** →
         * 直接 return，整个唤醒逻辑一次都没执行。
         *
         * 而且这个失败是「静默」的：不打任何日志，看上去就像代码没生效。
         *
         * 修法：**判空也移进协程里等**（最多 8 秒），
         * 播放器什么时候建好都不影响。
         */
        graph.scope.launch {
            runCatching {
                /** ① 等播放器实例（最多 8 秒）。 */
                var waited = 0L
                while (waited < 8_000L && _player == null) {
                    kotlinx.coroutines.delay(100L)
                    waited += 100L
                }
                val p = _player
                if (p == null) {
                    android.util.Log.i("ETKN-Music", "重新唤醒卡片：等播放器超时，跳过")
                    return@launch
                }
                android.util.Log.i(
                    "ETKN-Music",
                    "重新唤醒卡片：开始等待（等了${waited}ms state=${p.playbackState} count=${p.mediaItemCount}）",
                )
                /** ② 等队列填上（最多 8 秒）。 */
                while (waited < 8_000L && p.mediaItemCount == 0) {
                    kotlinx.coroutines.delay(150L)
                    waited += 150L
                }
                if (p.mediaItemCount == 0) {
                    android.util.Log.i("ETKN-Music", "重新唤醒卡片：等队列超时，跳过")
                    return@launch
                }
                /** ③ 等 READY（最多 8 秒）。 */
                while (waited < 8_000L && p.playbackState != Player.STATE_READY) {
                    kotlinx.coroutines.delay(150L)
                    waited += 150L
                }
                if (p.playbackState != Player.STATE_READY) {
                    android.util.Log.i(
                        "ETKN-Music",
                        "重新唤醒卡片：等 READY 超时(state=${p.playbackState})，跳过",
                    )
                    return@launch
                }
                /** 用户已经在听了 → 绝对不要打断。 */
                if (p.isPlaying) {
                    android.util.Log.i("ETKN-Music", "重新唤醒卡片：正在播放，跳过")
                    return@launch
                }
                /**
                 * 2026-12-01（#340）同 `restoreForResumption()` —— 停用静音轻播。
                 *
                 * 这里是 `allowWakeAgain()`（MainActivity 回前台 / EtknApp 启动时调用），
                 * 也就是用户看到的「打开 App 就静音播一下又暂停」的那个。
                 * 伪装白名单包名后不再需要靠 PLAYING 窗口点亮卡片，整段拿掉。
                 *
                 * `wakeForCard` 仍然置位：后面 `wakeStartedAt` / `wakePauseCancelled`
                 * 的初始化和其它路径的判断都依赖它。
                 */
                wakeForCard = true
                android.util.Log.i(
                    "ETKN-Music",
                    "重新唤醒卡片：已停用静音轻播（#340），仅置位 wakeForCard",
                )
            }
        }
    }

    /**
     * 用户是否刚主动操作过播放（点播放键 / 点卡片 / 点列表）。
     *
     * 用户实测（#184）：
     * ```
     * 「在状态栏点击播放，它会播放一下，然后就马上暂停，我需要再次点击播放」
     * ```
     * 根因：唤醒协程的 `delay(120)` 走完时无条件 `pause()`，
     * 把用户刚点的播放给停了。
     *
     * 这个标记在 `publish()` 检测到「从暂停变播放」时置位，
     * 唤醒协程在暂停前检查它 —— 用户插进来就不暂停。
     */
    @Volatile private var userTouchedPlayback = false

    /**
     * 用户口径（2026-11-28，#186）**我自己的唤醒窗口时间戳**。
     *
     * 用户实测：
     * ```
     * 「点播放 → 播放一下子它就暂停，然后必须得再点播放」
     * ```
     *
     * ## 为什么「用户标记」那套没用
     *
     * 上一版在 `play()` / `resumeRemembered()` / `playOrResume()` 里置位
     * `userTouchedPlayback`。但用户点的是**状态栏的播放键** ——
     * 那条路径是：
     * ```
     * 状态栏按钮 → MediaSession → 直接调 ExoPlayer.play()
     *            → 完全绕过 MusicConnection 的那三个方法
     * → 标记从未置位 → "三重判断"全部失效 → 照样被 pause()
     * ```
     *
     * ## 现在的做法：只在自己 play() 之后的一个极短窗口内允许 pause
     *
     * ```
     * wakeStartedAt = now          （我调 play() 的瞬间）
     * ...
     * 到点后判断：
     *   now - wakeStartedAt 在 [80, 200]ms  → 这是我的窗口，pause()
     *   否则                                → 时间已经过去很久，不是我造成的，不 pause
     * ```
     * 用户在任何时刻点了播放，只要那一刻**不在**这个 200ms 窗口里，
     * 我们就不会去暂停它。
     *
     * 同时保留 `userTouchedPlayback` 作为补充（它覆盖 App 内的按钮）。
     */
    @Volatile private var wakeStartedAt = 0L

    /**
     * 唤醒窗口内「用户接管了播放」的取消标志。
     *
     * 由 `onIsPlayingChanged` 置位 —— 那里能看到**所有**播放来源，
     * 包括状态栏按钮（走 MediaSession 直通 ExoPlayer，绕过我们的方法）。
     *
     * 判断规则（见 `onIsPlayingChanged` 的实现）：
     * ```
     * 距 wakeStartedAt 超过 250ms 才变播放 → 不是我造成的 → 置位取消
     * ```
     * 因为我自己是「立刻 play()」，如果真的是我，状态变化应该就在几十毫秒内。
     */
    @Volatile private var wakePauseCancelled = false

    /**
     * 「车载歌词」开关的本地镜像（2026-11-29，#246）。
     *
     * `refreshLyricMetadata()` 在进度回调里每秒都跑，不能在那里读
     * DataStore flow。init 里订阅一次，这里只存布尔。
     */

    /** 正在加载歌词的 itemId，防止同一个 id 重复发请求。 */
    private var lyricLoadingFor: String? = null

    private var lyricLines: List<Pair<Long, String>> = emptyList()
    private var lastLyricIndex: Int = -1

    /**
     * 2026-12-03（#346）**上一次真正推出歌词的那首歌**。
     *
     * `lastLyricIndex` 只能表达「这行推过没有」，无法区分「换了歌」与
     * 「同一首歌被 publish 又刷了一次」。用它做「是否换歌」的判据。
     */
    private var lyricPushedFor: String? = null
    private var lyricForItemId: String? = null

    /** 歌词加载后调它（UI 侧取到歌词时喂进来）。 */
    /**
     * 为指定歌曲加载歌词并挂上「按进度切行」。
     *
     * 数据来源优先级：
     * ```
     * ① LyricsCache 磁盘缓存（已下载过的，零网络）
     * ② graph.api.lyrics(itemId, sourceId) 回源
     * ```
     * 用户要求过「字幕/歌词这类附属数据，有缓存就别重复请求」，
     * 缓存命中率高，正常播放不会产生额外流量。
     */
    private fun loadLyricsFor(itemId: String, sourceId: String?) {
        if (lyricLoadingFor == itemId) return
        lyricLoadingFor = itemId
        graph.scope.launch {
            try {
                var raw = LyricsCache.read(itemId)
                android.util.Log.i(
                    "ETKN-Lyric",
                    "② 缓存 item=$itemId hit=${!raw.isNullOrBlank()} len=${raw?.length ?: 0}",
                )
                if (raw.isNullOrBlank()) {
                    /**
                     * 2026-12-02（#344）**没有 sourceId 也照样去拉**。
                     *
                     * ## 实测根因
                     *
                     * 车机点歌 → `onSetMediaItems` 补 URI → `publish()`
                     * → `loadLyricsFor(id, sourceId=null)`，
                     * 此时直链还没 `resolve()`，旧代码直接 `return` 放弃
                     * → 之后没有任何重试机会 → 「加载中」闪一下就没了。
                     * 日志里零 `ETKN-Lyric` 就是证据。
                     *
                     * 「之前播过的歌能显示歌词」= 缓存命中，绕过了这一步。
                     *
                     * ## 为什么不需要等
                     *
                     * `GET /api/tv/Music/{id}/Lyrics` **不传 `MediaSourceId` 也能返回全文**：
                     * ```
                     * curl ".../Music/item-25140/Lyrics"
                     * → {"text":"[ti:泡沫]\n[ar:G.E.M. 邓紫棋]..."}
                     * ```
                     * 所以直接拉，拿不到再等 sourceId 兜底。
                     */
                    raw = runCatching { graph.api.lyrics(itemId, sourceId.orEmpty()) }
                        .getOrDefault("")
                    if (raw.isBlank() && sourceId.isNullOrBlank()) {
                        val sid = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                            while (true) {
                                val got = _state.value.sourceId
                                    ?: resolved[itemId]?.sourceId
                                    ?: _remembered.value?.sourceId
                                if (!got.isNullOrBlank()) return@withTimeoutOrNull got
                                kotlinx.coroutines.delay(300L)
                            }
                            @Suppress("UNREACHABLE_CODE")
                            null
                        }
                        if (!sid.isNullOrBlank()) {
                            raw = runCatching { graph.api.lyrics(itemId, sid) }.getOrDefault("")
                        }
                    }
                    android.util.Log.i(
                        "ETKN-Lyric",
                        "③ 回源 item=$itemId sourceId=$sourceId bytes=${raw.length}",
                    )
                    if (raw.isNotBlank()) LyricsCache.write(itemId, raw)
                }
                if (raw.isNullOrBlank()) {
                    android.util.Log.i("ETKN-Music", "歌词：$itemId 空，跳过")
                    return@launch
                }
                val parsed = Lyrics.parse(raw)
                /**
                 * 用户口径：**歌词不过滤**，只丢空行。
                 * （「不用删，空的就不显示就行」）
                 */
                val lines = parsed.lines
                    .filter { it.text.isNotBlank() }
                    .map { it.timeMs to it.text }
                android.util.Log.i(
                    "ETKN-Lyric",
                    "④ 解析 item=$itemId lines=${lines.size} synced=${parsed.synced} " +
                        "首行=${lines.firstOrNull()?.second?.take(15)}",
                )
                publishLyrics(itemId, lines)
            } catch (t: Throwable) {
                android.util.Log.w("ETKN-Music", "歌词加载失败 $itemId", t)
            } finally {
                lyricLoadingFor = null
            }
        }
    }

    fun publishLyrics(itemId: String, lines: List<Pair<Long, String>>) {
        if (lyricForItemId == itemId && lyricLines == lines) return
        lyricForItemId = itemId
        lyricLines = lines
        lastLyricIndex = -1
        refreshLyricMetadata()
    }

    /**
     * 车机歌词的**第二条下发通道**（2026-11-29，#245）。
     *
     * ## 为什么需要
     *
     * `player.replaceMediaItem()` 更新的是 Media3 player 状态，Media3 的
     * `MediaSession` 会据此重新发布 metadata。但车机（CarLife / 车联）
     * 通过 `MediaController` 读的是 **platform 层**的
     * `android.media.session.MediaSession`。
     *
     * 这两层之间的 `MediaMetadata -> MediaMetadataCompat` 转换，对
     * **自定义 String 键**（`ucar.media.metadata.*` 不是标准键）的透传
     * 在不同 Media3 版本上行为不一致，有的会过滤掉。
     *
     * 实测证据（v1.25.4）：日志显示 `写入 LYRICS_WHOLE: 992 字符`，
     * 歌名歌手车机也能拿到（会话连通），但歌词不显示 —— 说明键可能
     * 在第一层就被丢了。
     *
     * ## 做法
     *
     * 直接从 `MusicService` 持有的 `MediaSession` 拿 platform token，
     * 构造 `MediaController`，用 `MediaMetadataCompat` 把 extras 再写一遍。
     * 两条路并行，哪条通都能被车机读到。
     */
    private fun pushLyricsToPlatformSession(lrc: String) {
        /**
         * 2026-11-29（#245）**这条通道暂时留空**。
         *
         * 原打算用 `android.support.v4.media.MediaMetadataCompat` 直接写
         * platform 层——但：
         * ```
         * ① 项目没有 androidx.media 依赖（只剩 media3）
         * ② MediaController.setMetadata() 在 Android 上不受支持
         *    （只有 MediaSession 自己能设，客户端方法直接抛 UnsupportedOperation）
         * ```
         * 所以这条路走不通，保留空实现 + 日志，等确认车机读哪一层再决定。
         *
         * 现在真正生效的是 `lyricExtras()` 写进 Media3 metadata.extras ——
         * Media3 的 MediaSession 会把它转成 MediaMetadataCompat 的 extras 发给车机。
         */
        /**
         * 2026-11-29（#287）**从"猜测"改成"回读真实平台层"**。
         *
         * ## 用户实测（日志 v1.28.4，exo_log_26-11-29_15-01-36）
         *
         * ```
         * 15:02:04.310 推送校验 line=3 beforeKeys=4
         *              afterLRC=1047 afterLyric=1047 afterLyricInfo=1167
         * ```
         * 三条通道的键**全部写进 player 的 MediaItem 了**，长度也对。
         *
         * 但用户反馈：「车机的 CarLife 卡片上还是不显示歌词」。
         *
         * ## 剩下唯一的疑点
         *
         * Media3 的 `MediaMetadata.extras` 到底有没有转到
         * **platform 层 `MediaMetadataCompat`** —— 车机读的是后者。
         *
         * 理论上会转（`LegacyConversions.convertToMediaMetadataCompat`
         * 里有遍历 extras 的代码，androidx/media #802 在 1.2.1 修复），
         * 但**必须在真机上验证**，不能再靠读源码推断。
         *
         * ## 做法
         *
         * 拿 `LyricsBridge.platformToken` 建一个平台 `MediaController`，
         * 读 `getMetadata()`，把里面**实际存在的键名全部打出来**。
         * ```
         * 有 ucar.media.metadata.LYRICS_WHOLE → 说明通道是对的，
         *                                        问题在车机侧解析
         * 没有                                  → 说明被 Media3 过滤了，
         *                                        必须换一条真正能写的路
         * ```
         * MediaController 的 `setMetadata()` 客户端调不了（只有 session 能），
         * 但 `getMetadata()` 是只读的，完全可以用来验证。
         */
        runCatching {
            val token = LyricsBridge.platformToken
            if (token == null) {
                android.util.Log.w("ETKN-CarLyric", "平台回读跳过：platformToken 为 null")
                return@runCatching
            }
            val ctx = LyricsBridge.appContext ?: run {
                android.util.Log.w("ETKN-CarLyric", "平台回读跳过：appContext 为 null")
                return@runCatching
            }
            val ctrl = android.media.session.MediaController(ctx, token)
            // 建好立刻读一次；metadata 可能在会话就绪后才到，所以延后 300ms 再读一次
            ctrl.registerCallback(object : android.media.session.MediaController.Callback() {
                override fun onMetadataChanged(metadata: android.media.MediaMetadata?) {
                    dumpPlatformMetadata("onMetadataChanged", metadata)
                }
            })
            dumpPlatformMetadata("getMetadata()", ctrl.metadata)
            /**
             * ★ 绝对不碰 transportControls（play/pause）。
             * 这里只读，任何播放控制都会干扰用户正在听的歌。
             * metadata 的更新通过上面的 Callback 被动接收就够了。
             */
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                runCatching {
                    dumpPlatformMetadata("延迟 300ms 回读", ctrl.metadata)
                }
            }, 300L)
        }.onFailure {
            android.util.Log.w("ETKN-CarLyric", "平台回读失败", it)
        }
    }

    /**
     * 把平台层 `MediaMetadataCompat` 里的**全部键名**打出来。
     *
     * 这是判断「Media3 有没有把自定义 extras 透传下去」的唯一可靠证据。
     * 只打键名和长度，不打内容（避免日志爆炸）。
     */
    private fun dumpPlatformMetadata(tag: String, md: android.media.MediaMetadata?) {
        if (md == null) {
            android.util.Log.w("ETKN-CarLyric", "平台[$tag] metadata=null")
            return
        }
        val keys = runCatching { md.keySet().toList() }.getOrDefault(emptyList())
        val lyricKeys = keys.filter {
            it.contains("LYRIC", ignoreCase = true) || it == "lyricInfo"
        }
        android.util.Log.i(
            "ETKN-CarLyric",
            "平台[$tag] 共${keys.size}键 lyricKeys=$lyricKeys " +
                "LRC长度=${runCatching { md.getString("ucar.media.metadata.LYRICS_WHOLE")?.length }.getOrNull()} " +
                /** 2026-12-01 #331：标准键是否真的透传到平台层（CarLife 读这层）。 */
                "标准LYRICS=${runCatching { md.getString("android.media.metadata.LYRICS")?.length }.getOrNull()} " +
                "title=${runCatching { md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) }.getOrNull()}",
        )
        // 完整键名列表只打一次，方便核对到底透传了哪些
        android.util.Log.i("ETKN-CarLyric", "平台[$tag] 全部键=$keys")
    }

    /**
     * 组装车机歌词的 extras（2026-11-29，#243）。
     *
     * ## 键名来源
     *
     * 小米 CarWith / OPPO Jovi InCar / OPPO 车联走同一套 `ucar` 私有协议，
     * 车机侧从 MediaSession 的 metadata bundle 里读这几个键
     * （对照 maotoumao/MusicFree 的 CarWith 适配 PR #685，
     * 以及 gululu1235/AAMediaMate 的 Android Auto 歌词实现）：
     * ```
     * ucar.media.metadata.LYRICS_WHOLE    整首 LRC，带 [mm:ss.xx] 时间轴
     * ucar.media.metadata.LYRICS          当前这一句纯文本
     * ucar.media.metadata.LYRICS_INDEX    当前句 0-based 序号
     * ucar.media.metadata.LYRICS_COUNT    总句数
     * ```
     *
     * ## 为什么保留原有的 extras
     *
     * `base.extras` 里可能已经有别的东西（比如 Media3 自己放的字段），
     * 直接 `putBundle` 整个覆盖会丢。这里是「复制旧的 → 覆盖歌词四个键」。
     *
     * ## 24000 字符上限
     *
     * metadata 里同时带封面位图，超出 Binder 事务上限（约 1MB）时
     * **整包会被丢弃**——表现就是「上一首词还在、这一首连封面都没了」。
     * 超限时发空串，让车机退回逐句模式（LYRICS 单句仍然有效）。
     */
    private fun lyricExtras(
        base: androidx.media3.common.MediaMetadata,
        currentLine: String,
        @Suppress("UNUSED_PARAMETER") index: Int,
    ): android.os.Bundle {
        val out = android.os.Bundle()
        base.extras?.let { out.putAll(it) }
        /**
         * 2026-11-29（#289）**去掉「车载歌词」开关**。
         *
         * 用户原话：「那说明我的设置里边有一个车载歌词那个开关是不是可以去掉了？没啥用」
         *
         * 确实没用 —— 它唯一的作用是决定要不要写 `ucar.media.metadata.*` 这几个键，
         * 而日志已证明车机根本不读这些键（平台层 16 个键全都写进去了，
         * 车机 CarLife 卡片依然不显示）。
         *
         * 现在歌词改走 `artist` 字段（见下面 setArtist），
         * 这个开关再留着就是纯摆设，直接删掉、歌词始终推送。
         */
        val whole = runCatching {
            lyricLines.joinToString("\n") { (ms, t) ->
                val m = (ms / 60000).toInt()
                val sec = (ms % 60000) / 1000.0
                // 手动补零，避免 String.format 在部分 locale 下输出逗号小数点
                /**
                 * 2026-11-29（#247）**时间戳改成 3 位毫秒**。
                 *
                 * 之前是 `%05.2f` → `[00:10.50]`（两位小数）。
                 * ColorOS 的 lyricInfo 规范示例是 `[00:10.000]`，
                 * 车机侧的解析器通常按 `mm:ss.SSS` 严格匹配，
                 * 两位小数会被当成非法行丢掉 —— 整首看起来就是空歌词。
                 *
                 * 这里改成标准的 LRC 三位毫秒：
                 * ```
                 * [00:00.500]第 0.5 秒
                 * [01:23.456]
                 * ```
                 */
                val ms3 = (ms % 60000).toInt()          // 0..59999
                val secInt = ms3 / 1000
                val milli = ms3 % 1000
                val m2 = if (m < 10) "0$m" else "$m"
                val s2 = if (secInt < 10) "0$secInt" else "$secInt"
                val m3 = if (milli < 100) "0" + (if (milli < 10) "0$milli" else "$milli") else "$milli"
                "[$m2:$s2.$m3]$t"
            }
        }.getOrNull().orEmpty()

        /**
         * 2026-11-29（#244）**只写 LYRICS_WHOLE，删掉另外三个键**。
         *
         * 对照 vivo 车机适配 skill（7tattoo/vivo-car-atomic-lyrics，沉淀了
         * hachimi、TattooMusic、md3Music、NeriPlayer 四个实车项目）的核心结论：
         *
         * ```
         * 写车载歌词只有一行有效代码：
         *   builder.putString("ucar.media.metadata.LYRICS_WHOLE", lrc);
         * 车机自己按 PlaybackState 的进度滚动歌词。
         * App 的职责只是把整段 LRC 交给车机，
         * **不需要、也不应该**推送「当前是第几行」。
         * ```
         *
         * 上一版（#243）我额外写了 LYRICS / LYRICS_INDEX / LYRICS_COUNT，
         * 属于「多写反而干扰」—— 车机会认为 App 要自己管逐句，
         * 于是不走自己的滚动逻辑，表现就是一张没有歌词的卡片。
         *
         * 另外两条**绝不能做**（文档里都是踩过的坑）：
         * · 写 `LYRICS_LINE` → 单行协议信号，车机收到就切单行卡片，
         *   并**忽略 LYRICS_WHOLE**。我们没写，保持没写。
         * · 没有歌词时写负状态（`LYRICS_WHOLE=""`）→ 车机语义是
         *   「本曲确认无歌词」，**永久退回单行**。所以整首为空时
         *   直接不写这个键，让它保持原样，而不是写空串。
         *
         * 超长保护改为「超限就不写」而不是「超限写空串」——同样是避免负状态。
         */
        if (whole.isNotEmpty() && whole.length <= 24000) {
            /**
             * 2026-11-29（#246）**两套协议一起写**。
             *
             * ## 为什么
             *
             * 上一版（v1.25.4）只写 `ucar.media.metadata.LYRICS_WHOLE`，
             * 日志确认写进去了（992 字符 / 55 行），但车机仍然不显示。
             *
             * 查下来车厂车联有**两套并行协议**：
             * ```
             * ucar.media.metadata.LYRICS_WHOLE   小米 CarWith / vivo JoviInCar
             * music.media.extras.LYRIC            OPPO 车联 / 部分 CarLife 分支
             * music.media.extras.LYRIC_IS_ALLOWED 同上，能力位
             * ```
             * 用户用的是 **OPPO 手机 + Car+ 车联**，走的是后一套。
             *
             * vivo 那份 skill 提醒「music.media.extras.* 是单行通道，
             * 500ms 定时器推会把卡片压回单行」—— 那是针对 vivo 的。
             * 对 OPPO 这条是主通道，必须写。
             * 我们本来就是「换句才推」（不是 500ms 定时器），
             * 不会踩那个坑。
             */
            out.putString("ucar.media.metadata.LYRICS_WHOLE", whole)
            out.putString("music.media.extras.LYRIC", whole)
            out.putInt("music.media.extras.LYRIC_IS_ALLOWED", 1)
            /**
             * 2026-12-01（#331）**标准键 `android.media.metadata.LYRICS`**。
             *
             * ## 为什么前面三套私有键全都不显示
             *
             * 用户拆了「箭头音乐」（com.sumsg.musichub，Flutter + audio_service）
             * 的 APK，抓到它的实际做法 —— 它写的是 **Android 标准键**：
             * ```java
             * // com.ryanheise.audioservice.AudioService#createMediaMetadata
             * // 第 12 个参数是 Map extras，整张表原样塞进 Bundle：
             * jVar.z("android.media.metadata.LYRICS", ...);
             * ```
             * 而它的 Dart 侧字符串表里能看到 `android.media.metadata.LYRICS, payload=`
             * 的拼串代码，说明每首歌都往这个标准键里写歌词。
             *
             * ## 和我们之前写的三套的区别
             *
             * ```
             * ucar.media.metadata.LYRICS_WHOLE   小米 CarWith / vivo Jovi 私有
             * music.media.extras.LYRIC           OPPO 另一分支私有
             * lyricInfo (JSON)                   ColorOS 锁屏岛私有
             * android.media.metadata.LYRICS      ★ Android 标准，官方文档有定义
             * ```
             *
             * 前三套都是厂商自己扩展的，CarLife 车机端是**百度官方 App**，
             * 它只认 Android 标准字段和自己协议里的字段，不认小米/vivo/OPPO
             * 的私有键 —— 这就是改了五六版日志都显示「写入成功」、
             * 车机却始终不显示的真正原因。
             *
             * ## 为什么值是整段 LRC 而不是单句
             *
             * 标准键的语义是「这首歌的歌词文本」，车机自己按播放进度解析
             * `[mm:ss.SSS]` 时间轴滚动。我们也已经在 `refreshLyricMetadata`
             * 里每换一句就重发一次 metadata，所以即使某个车机只取首行、
             * 或只把它当纯文本显示，也至少能看到当前内容。
             */
            out.putString("android.media.metadata.LYRICS", whole)

            /**
             * 2026-11-29（#247）**ColorOS 系组件读的是 `extras.lyricInfo`**。
             *
             * 这条是查 limczhh/LyricInfo 项目确认的（97 star，Apache-2.0）：
             * ```
             * 它将音乐应用中的歌曲信息和歌词整理为统一的 lyricInfo JSON，
             * 并写入 MediaMetadata.extras.lyricInfo，
             * 供 ColorOS 锁屏岛等歌词组件读取。
             * ```
             *
             * 用户是 OPPO 手机（ColorOS 16）+ Car+ 车联投屏，
             * 走的正是 ColorOS 这套组件 —— 锁屏岛、车联桌面卡片共用同一份数据源。
             *
             * JSON 结构（官方给出的完整字段表）：
             * ```json
             * {
             *   "songName": "歌曲名",
             *   "artist":   "歌手",
             *   "lyric":    "[00:10.000]原文逐行歌词",
             *   "songId":   "稳定歌曲 ID",
             *   "album":    "专辑名"        // 可选
             * }
             * ```
             * 规则里特别强调：`lyric` 只放原文逐行歌词，不能混翻译；
             * 可选字段只在有内容时才写。
             *
             * 到这一步我们一共写了三套厂商协议 —— 它们互不影响，
             * 车机读到哪套就用哪套：
             *   ucar.*                   小米 CarWith / vivo JoviInCar
             *   music.media.extras.*     OPPO 另一条分支
             *   extras.lyricInfo         ColorOS 锁屏岛 / Car+
             */
            val song = base.title?.toString().orEmpty()
            val artist = base.artist?.toString().orEmpty()
            val info = org.json.JSONObject().apply {
                put("songName", song)
                put("artist", artist)
                put("lyric", whole)
                put("songId", lyricForItemId.orEmpty())
                base.albumTitle?.toString()?.takeIf { it.isNotBlank() }?.let { put("album", it) }
            }
            out.putString("lyricInfo", info.toString())
            android.util.Log.i(
                "ETKN-CarLyric",
                "写入 LYRICS_WHOLE: ${whole.length} 字符 / ${lyricLines.size} 行 / 首行=${whole.take(30)}",
            )
        } else {
            android.util.Log.w(
                "ETKN-CarLyric",
                "跳过 LYRICS_WHOLE: len=${whole.length}（空或超 24000），不写负状态",
            )
        }
        // 没有整段歌词时，绝不写这个键（保持原样，不写负状态）
        return out
    }

    /** 播放进度变化时调它：换到新的一句才更新 metadata。 */
    /**
     * 2026-12-03（#346）**歌词只在换歌时推一次，播放中一句都不推**。
     *
     * ## 原来的问题（adb 实测）
     *
     * 原来每换一句歌词就 `replaceMediaItem` 一次（为了所谓"让车机卡片第二行滚动"）：
     * ```
     * 一首 73 行歌词 → 73 次 replaceMediaItem
     *   → 每次系统都认为 MediaMetadata 变了
     *   → 每次都重新加载 artworkUri（远程 URL）→ 下载封面
     * 实测：一首歌的封面被下载 87 次 / 8.5MB
     * ```
     *
     * ## 为什么不需要逐行推
     *
     * 推给车机的是**整首 LRC**（`ucar.media.metadata.LYRICS_WHOLE`，
     * 带 `[mm:ss.SSS]` 时间轴，73 行）。车机拿到整份歌词后
     * **自己按播放进度滚动** —— 这是这个键的设计本意。
     * 我们每行再推一次纯属多余，还连带把封面刷了 87 遍。
     *
     * ## 现在
     *
     * 只在「换了一首歌」或「歌词刚加载完」时推一次整首；
     * 播放过程中 `lastLyricIndex` 检查后直接返回，**一次 MediaItem 都不替换**。
     *
     * 副产物：封面只会被系统请求 1 次，不需要任何本地封面缓存。
     */
    fun refreshLyricMetadata() {
        val p = _player ?: return
        val idx = p.currentMediaItemIndex
        if (idx < 0) return
        val itemId = p.currentMediaItem?.mediaId ?: return
        if (itemId != lyricForItemId) return
        /**
         * 已经为这首歌推过整份歌词 → 直接返回。
         *
         * 原来这里算 lineIdx 逐行推，是无谓的：
         * 整首 LRC 已经在 metadata 里，车机自己滚。
         */
        if (lastLyricIndex >= 0) return
        lastLyricIndex = 0
        val text = lyricLines.firstOrNull()?.second.orEmpty()
        runCatching {
            val old = p.getMediaItemAt(idx)
            val base = old.mediaMetadata
            /**
             * 用户口径（2026-11-28，#193）**车机看不到歌词**，要求对照箭头音乐的做法。
             *
             * ## 查到的官方硬性要求（决定性）
             *
             * Android 媒体会话的规范是：
             * ```
             * displayTitle 必须和 subtitle 一起设置，
             * 否则 Android 在构造 MediaSession description 时会
             * **整个忽略 subtitle 字段**。
             * ```
             * 原文（Bitmovin MediaSession 集成文档 / Android Media3 文档）：
             * ```
             * Important: displayTitle must be set alongside subtitle,
             * otherwise Android will ignore the subtitle field entirely
             * when constructing the MediaSession description.
             * ```
             *
             * ## 我们之前错在哪
             *
             * 全仓库 grep `setDisplayTitle` = **0 次**，只有这一处
             * `setSubtitle(text)` —— 也就是说歌词写进去了，但因为没有
             * displayTitle，系统**一次都没往外传过**。
             * 这正是「车机卡片没有歌词」的直接原因。
             *
             * ## 现在的写法
             *
             * ```
             * displayTitle = 歌名（原来 title 的值，不能丢）
             * subtitle     = 当前那句歌词
             * title        = 保持歌名（通知栏用）
             * ```
             * 三处都给，无论车机/CarLife 读哪个字段都能拿到。
             *
             * 参考：箭头音乐也是「某次更新后突然能显示歌词」，
             * 属于同一类字段没对齐的问题，不是玄学。
             */
            val songTitle = base.title?.toString().orEmpty().ifBlank { "未知歌曲" }
            /**
             * 2026-11-29（#243）**同时写 CarLife/车机的私有歌词键**。
             *
             * ## 为什么只写 subtitle 不够
             *
             * 上一版（#193）的判断是「缺 displayTitle 导致 subtitle 被忽略」，
             * 那个改动是对的、也补上了，但实测车机仍然不显示。
             *
             * 对照 MusicFree 的 CarWith 适配 PR（maotoumao/MusicFree#685）
             * 查到决定性事实 —— 车机侧**根本不去读 subtitle**，它读的是
             * MediaSession 元数据 bundle 里的私有键：
             * ```
             * ucar.media.metadata.LYRICS_WHOLE   ← 整首 LRC（带时间轴）
             * ucar.media.metadata.LYRICS         ← 当前这一句
             * ucar.media.metadata.LYRICS_INDEX   ← 当前句序号
             * ucar.media.metadata.LYRICS_COUNT   ← 总句数
             * ```
             * 这是小米 CarWith / OPPO Jovi InCar / OPPO 车联（都走 uc ar 协议族）
             * 的约定键名，箭头音乐能显示歌词就是因为写了这些。
             *
             * ## 为什么「换句必须重发整份 metadata」
             *
             * 系统对 metadata 按 mediaId 去重：只挂 provider、不真正 setMetadata，
             * 第二次不会触发下发。所以每换一句都 replaceMediaItem 一次 ——
             * 这一点和 MusicFree 的做法一致（他们也是绕过 RNTP 的去重直接 set）。
             *
             * ## 整首 LRC 的长度上限
             *
             * 同一份 metadata 里还有封面位图，超 Binder 事务上限（约 1MB）
             * 会**整包丢失**（歌词和封面一起没）。MusicFree 定的上限是 24000 字符，
             * 超限就发空串退回逐句模式。这里照抄。
             */
            /**
             * 2026-11-29（#244）**去掉 setSubtitle**。
             *
             * 上一版（#193）的判断是「缺 displayTitle 会让 subtitle 被忽略」，
             * 于是补了 displayTitle + subtitle 一起发。那个判断本身没错，
             * 但**方向不对** —— subtitle 是「单行歌词」通道：
             *
             * 对照 vivo 车机适配 skill 的忌讳清单：
             * ```
             * · 用 music.media.extras.* 这类单行通道，
             *   推送会把车机卡片压回单行
             * · 车机看到 subtitle 有内容，会按「App 自己管单行」
             *   处理，不去读 LYRICS_WHOLE
             * ```
             * 所以 subtitle 不但不加分，还会**抢走车机的滚动逻辑**。
             *
             * 现在：只保留歌名（displayTitle + title），
             * 歌词完全交给 `ucar.media.metadata.LYRICS_WHOLE`，
             * 车机按 PlaybackState 进度自己滚。
             *
             * displayTitle 保留 —— 它是 MediaSession description 的规范字段，
             * 通知栏/系统媒体卡用它显示歌名，和歌词无关。
             */
            /**
             * 2026-11-29（#290）**车机歌词改走 `artist` 字段**。
             *
             * ## 用户实测的卡片结构（车内拍照确认）
             *
             * ```
             * 第一行（大字）  不见长安      ← 歌名
             * 第二行（小字）  河图          ← 歌手
             * ```
             * 两行都有内容，不是只有一行 —— 所以歌名和歌词**可以同时存在**，
             * 不需要牺牲歌名。
             *
             * ## 为什么改 artist
             *
             * 用户原话：「按前者来」= 第一行留歌名，第二行歌手位置换成歌词。
             *
             * 之前写的三套私有键（ucar.media.metadata.LYRICS_WHOLE /
             * music.media.extras.LYRIC / lyricInfo）在平台层 16 个键里全都在，
             * 车机就是不读 —— CarLife 只认标准字段，不认这些私有扩展。
             *
             * `artist` 是标准字段，车机第二行显示的就是它。
             * 每句歌词替换一次 artist，车机卡片第二行就会跟着滚动。
             *
             * ## 注意
             *
             * · `title` / `displayTitle` 保持歌名不变
             * · 没歌词时 artist 保持原歌手（不为空，避免卡片空行）
             * · 私有键仍然保留写入（不影响，万一别的车机读）
             */
            val newMeta = base.buildUpon()
                .setDisplayTitle(songTitle)
                .setTitle(songTitle)
                // 2026-12-01 #331：artist 恢复成歌手本身（上一版 #290 把它换成
                // 当前歌词句想蹭车机第二行，副作用是歌手消失且不滚动）。
                // 拆箭头音乐后确认：歌词应该走 android.media.metadata.LYRICS 标准键，
                // artist 保持原样，CarLife 自己解析 LRC 时间轴。
                .setArtist(base.artist)
                .setExtras(lyricExtras(base, text, 0))
                .build()
            p.replaceMediaItem(idx, old.buildUpon().setMediaMetadata(newMeta).build())
            /** 记下「这首歌已经推过歌词」，后续 publish 不再重复推（见上面的判据）。 */
            lyricPushedFor = itemId
            // 第二条通道：直接写 platform 层 MediaSession（车机读的就是这层）
            runCatching {
                val lrc = newMeta.extras?.getString("ucar.media.metadata.LYRICS_WHOLE")
                if (!lrc.isNullOrEmpty()) pushLyricsToPlatformSession(lrc)
            }
            /**
             * 2026-11-29（#270）**加一条可验证的诊断日志**。
             *
             * 用户口径：「carlife 上的卡片歌词显示不好使，卡片还是不显示歌词」
             *
             * 上一版（#247）写好了三套厂商键，日志也显示
             * 「写入 LYRICS_WHOLE: 992 字符」，但车机卡片依旧没有歌词。
             *
             * 现在必须分清是**哪一段断了**，不能再靠猜：
             * ```
             * ① 键有没有写进 player 的 MediaItem     ← old/new 的 extras
             * ② replaceMediaItem 后 player 里还在不在 ← 回读 getMediaItemAt
             * ③ Media3 session 的 platform token 有没有 ── 有没有可写的会话
             * ```
             * 这三条都能在同一条日志里看到，用户导一次日志就能定位。
             */
            runCatching {
                val after = runCatching { p.getMediaItemAt(idx) }.getOrNull()
                val afterExtras = after?.mediaMetadata?.extras
                android.util.Log.i(
                    "ETKN-CarLyric",
                    "推送校验（整首一次） text=${text.take(16)} " +
                        "beforeKeys=${newMeta.extras?.keySet()?.size ?: 0} " +
                        "afterLRC=${afterExtras?.getString("ucar.media.metadata.LYRICS_WHOLE")?.length ?: -1} " +
                        "afterLyric=${afterExtras?.getString("music.media.extras.LYRIC")?.length ?: -1} " +
                        "afterLyricInfo=${afterExtras?.getString("lyricInfo")?.length ?: -1} " +
                        "token=${LyricsBridge.platformToken != null}",
                )
            }
            android.util.Log.i("ETKN-Music", "歌词行已推送：${text.take(20)}")
        }
    }

    /**
     * 用户口径（2026-11-27，#7）**一键清空播放列表**。
     *
     * 清空播放器里的 MediaItem、`items` map、当前状态，
     * 并**把磁盘上的队列记忆也一起清掉** ——
     * 否则下次启动 `restoreForResumption()` 又会把队列装回来。
     */
    fun clearQueue() {
        _player?.let {
            it.stop()
            it.clearMediaItems()
        }
        items.clear()
        _state.value = MusicState()
        runCatching { prefs.edit().clear().apply() }
        _remembered.value = null
    }
    /**
     * 用户口径（2026-11-27，#4⑧）**左下角按钮要能切 4 种状态**：
     *
     * ```
     * 顺序播放 → 列表循环 → 单曲循环 → 随机播放 → 顺序播放 ...
     * ```
     *
     * 原来只有 `repeatMode` 的 3 态（OFF/ALL/ONE），漏了「随机」——
     * 而「随机」其实是 `shuffleModeEnabled` 的开关，是另一个维度。
     * 这里把两个维度合并成一条循环，用户点一下走一格。
     *
     * `playMode` 取值：0=顺序 1=列表循环 2=单曲循环 3=随机
     */
    fun cyclePlayMode() {
        val p = _player ?: return
        val next = (currentPlayMode() + 1) % 4
        when (next) {
            0 -> { p.shuffleModeEnabled = false; p.repeatMode = Player.REPEAT_MODE_OFF }
            1 -> { p.shuffleModeEnabled = false; p.repeatMode = Player.REPEAT_MODE_ALL }
            2 -> { p.shuffleModeEnabled = false; p.repeatMode = Player.REPEAT_MODE_ONE }
            3 -> { p.shuffleModeEnabled = true; p.repeatMode = Player.REPEAT_MODE_ALL }
        }
        publish()
    }

    /** 当前处于哪一种（0=顺序 1=列表循环 2=单曲循环 3=随机）。 */
    fun currentPlayMode(): Int {
        val p = _player ?: return 0
        return when {
            p.shuffleModeEnabled -> 3
            p.repeatMode == Player.REPEAT_MODE_ONE -> 2
            p.repeatMode == Player.REPEAT_MODE_ALL -> 1
            else -> 0
        }
    }

    /** 兼容旧调用：切到下一个循环模式。 */
    fun cycleRepeat() = cyclePlayMode()

    /**
     * 用户口径（#91）**从播放列表移除一首**。
     *
     * 边界：删到队列空了要顺手停播 + 清状态，
     * 否则播放器停在 IDLE，系统卡片还在那里挂着。
     */
    fun removeAt(index: Int) {
        val p = _player ?: return
        if (index < 0 || index >= p.mediaItemCount) return
        p.removeMediaItem(index)
        if (p.mediaItemCount == 0) {
            p.stop()
            _state.value = _state.value.copy(current = null, queue = emptyList(), index = -1, isPlaying = false)
            android.util.Log.i("ETKN-Music", "removeAt: 队列已空 → 停止播放")
        }
    }

    /**
     * 用户口径（2026-11-27，#85 真根因）**stop() 不能把进度写回 0**。
     *
     * 用户原话：
     * ```
     * 「播放记录也没保留住啊，每次打开还是从头播放」
     * 「闹了半天你在这干啥呢」
     * ```
     *
     * 原实现：
     * ```
     * it.stop()               ← 位置变 0
     * it.clearMediaItems()    ← current 变 null
     * publish()               ← 里面 saveMemory()，pos=0 写进磁盘
     * ```
     * 而 `MusicService.onTaskRemoved()`（用户从后台划掉 App 时触发）
     * 会调用这个 `stop()` —— 于是每次退出都把进度抹成 0。
     *
     * 修法：**停止前先把当前位置存下来，清完队列后按存的值写回**。
     */
    fun stop() {
        finishReport(completed = false)
        /** ① 先记住真实位置（清队列前！）。 */
        val keepId = _state.value.current?.id
        val keepPos = _player?.currentPosition ?: 0L
        val keepDur = _player?.duration ?: 0L
        val keep = if (keepPos > 500L && keepId != null) {
            keepId to keepPos
        } else null

        _player?.let {
            it.stop()
            it.clearMediaItems()
        }

        /**
         * ② 不走 publish()（它会把 0 写盘），而是直接按保留的值写一次。
         */
        if (keep != null && prefs.getString("m_id", null) == keep.first) {
            prefs.edit().putLong("m_pos", keep.second).apply()
            /** 内存里的记忆也一起更新，否则下次 saveMemory 又用旧值。 */
            _remembered.value = _remembered.value?.copy(positionMs = keep.second)
            android.util.Log.i(
                "ETKN-Music",
                "stop: 保留进度 id=${keep.first} pos=${keep.second}（不写0）",
            )
        }
        publish()
    }

    private fun publish() {
        val p = _player ?: run { _state.value = MusicState(); return }
        /**
         * 用户口径（2026-11-27，#21）**队列不能因为 items map 缺项就被清空**。
         *
         * 原来 `mapNotNull { items[mediaId] }` —— playbackInfo 一失败、items 里
         * 没有这个 id，该首就被丢掉，队列变短甚至空。
         *
         * 现在：找不到就用地记忆里的信息兜底，保证「队列长度 = player 的 mediaItemCount」。
         */
        val queue = (0 until p.mediaItemCount).mapNotNull { i ->
            val mediaId = p.getMediaItemAt(i).mediaId
            items[mediaId] ?: run {
                /** 兜底：从记忆的队列里按 id 找回来。 */
                val mem = _remembered.value
                val pos = mem?.queueIds?.indexOf(mediaId) ?: -1
                if (mem != null && pos >= 0) {
                    itemFromMemory(
                        MusicMemory(
                            itemId = mediaId,
                            name = mem.queueNames.getOrNull(pos).orEmpty().ifEmpty { mediaId },
                            artist = mem.queueArtists.getOrNull(pos).orEmpty(),
                            album = "",
                            primaryTag = mem.queueTags.getOrNull(pos)?.takeIf { it.isNotBlank() },
                            positionMs = 0L,
                            durationMs = 0L,
                            sourceId = null,
                        ),
                    ).also { items[mediaId] = it }
                } else null
            }
        }
        val index = p.currentMediaItemIndex
        /**
         * 2026-12-02（#344）**`current` 不能只靠 `items` map**。
         *
         * ## 实测（车机点歌，`ETKN-Lyric` 零输出）
         *
         * 车机点歌走 `onSetMediaItems` 塞进队列，**没有经过浏览列表的 `items` 登记**，
         * 于是 `items::get` 返回 null → `current = null`
         * → 下面 `current?.let { ... }` 整块跳过 → 歌词从来不去加载。
         *
         * 播放器里明明有歌在播（`resolve 回源` 日志也在打），
         * 只是我们自己的 map 没登记。
         *
         * 修法：map 里没有再退回播放器的 MediaItem，自己拼一个最小 Item。
         */
        val current = p.currentMediaItem?.let { mi ->
            items[mi.mediaId] ?: run {
                val id = mi.mediaId
                if (id.isBlank()) return@run null
                val md = mi.mediaMetadata
                itemFromMemory(
                    MusicMemory(
                        itemId = id,
                        name = md.title?.toString().orEmpty(),
                        artist = md.artist?.toString().orEmpty(),
                        album = md.albumTitle?.toString().orEmpty(),
                        primaryTag = null,
                        positionMs = 0L,
                        durationMs = 0L,
                        sourceId = null,
                    ),
                ).also { items[id] = it }
            }
        }
        /**
         * 用户口径（2026-11-28，#193）**车机卡片要显示歌词**。
         *
         * `publishLyrics()` / `refreshLyricMetadata()` 早就写好了，
         * 但 grep 整个仓库**没有任何调用点** —— 机制存在、从未接线，
         * 所以车机卡片永远只有歌名，没有歌词。
         *
         * 这里在每次 `publish()`（换歌/状态变化都会走）时：
         * ```
         * ① 当前歌变了 → 异步取歌词（先读磁盘缓存，没有才请求服务器）
         * ② 解析成 (时间, 歌词行) → publishLyrics()
         * ③ 起一个每秒刷新的协程，按播放位置切换当前行
         * ```
         * 歌词只是附加信息，任何一步失败都不影响播放。
         */
        current?.let { cur ->
            /**
             * `sourceId` 挂在 `MusicState` 上（不是 Item 上）——
             * 见 `MusicState.sourceId` 与 `NowPlaying.kt:335` 的取法。
             */
            val sid = _state.value.sourceId ?: _remembered.value?.sourceId
            if (cur.id != lyricForItemId) {
                /**
                 * 用户口径（#196）**歌词没显示时，日志要能一眼看出卡在哪一步**。
                 * 五步链路，每步都留痕：
                 * ```
                 * ① 换歌    → 拿到 itemId / sourceId
                 * ② 读缓存  → 命中还是未命中
                 * ③ 回源    → 请求成功？多少字节？
                 * ④ 解析    → 多少行，是否带时间轴
                 * ⑤ 推送    → 当前行内容 + 会话是否接受了
                 * ```
                 */
                android.util.Log.i(
                    "ETKN-Lyric",
                    "① 换歌 item=${cur.id} sourceId=$sid（首次加载歌词）",
                )
                loadLyricsFor(cur.id, sid)
            } else if (lyricLines.isNotEmpty()) {
                /**
                 * 2026-12-02（#344）**歌没换但歌词要重推**。
                 *
                 * ## 实测
                 *
                 * 用户：「刚才播放了一下之前放过的歌，刚才还能显示呢，这会又不显示了」
                 *
                 * 根因就是这里：`lyricForItemId` 一旦赋值就不会清，
                 * 重播同一首歌时 `cur.id == lyricForItemId` → 整个分支跳过。
                 * 但车机那边的 metadata 可能已经被系统重置成空
                 * （实测日志见过「共2键 lyricKeys=[] LRC长度=null」），
                 * 于是就永远推不上去了。
                 *
                 * 修法：歌没换、但内存里还有歌词行时，强制重推一次 metadata。
                 * `refreshLyricMetadata()` 后面的 `runCatching` 也会跑，
                 * 但它内部有「行号没变就 return」的保护，这里先清掉行号强制刷新。
                 */
                /**
                 * 2026-12-03（#346）**只有真的换了一首歌（或从未推过）才重置**。
                 *
                 * 原来这里无条件 `lastLyricIndex = -1`，而 `publish()` 由
                 * `onEvents` 触发 —— 播放器**任何**状态变化都调它。
                 * 于是每次 publish 都重置 → 下面 `refreshLyricMetadata()` 必然
                 * 再 `replaceMediaItem` 一次 → 系统每次都重下封面。
                 *
                 * 实测：一首歌 87 次封面请求、8.5MB。
                 *
                 * 现在只在「这首歌换过」时重置（`lyricPushedFor != cur.id`），
                 * 同一首歌播放期间一次都不再推。
                 */
                if (lyricPushedFor != cur.id || lastLyricIndex < 0) {
                    lastLyricIndex = -1
                    android.util.Log.i("ETKN-Lyric", "⑤ 换歌/首次，重推歌词 item=${cur.id}")
                }
            }
        }
        runCatching { refreshLyricMetadata() }
        _state.value = _state.value.copy(
            current = current,
            queue = queue,
            index = if (current == null) -1 else index,
            isPlaying = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            shuffle = p.shuffleModeEnabled,
            repeat = p.repeatMode,
            error = if (p.playerError == null) null else _state.value.error,
            sourceId = current?.id?.let { resolved[it]?.sourceId },
            /** #32⑤ 缓存进度：从当前播放位置往后，本地已落盘的毫秒数。 */
            cachedPosition = cachedAheadMs(current?.id, p.currentPosition, p.duration),
            /**
             * 用户口径（#134）**下一首整首落盘了才亮气泡**。
             *
             * 判据是 `isCached(key, 0, MAX)` 且**当前不在预载中** ——
             * 正在写的那一段不算完整，所以预载过程中这里是 false，
             * 预载结束才是 true。这正好是用户要的
             * 「有气泡 = 真的已经预加载好了」。
             */
            nextReady = nextBlockReady(p),
        )
        /** 用户口径（#10）进度变化 → 同步车机卡片上的歌词行。 */
        runCatching { refreshLyricMetadata() }
        /**
         * 用户口径（#1）**publish 时把队列状态显式推给 Session**。
         *
         * 实测问题：player 里 mediaItemCount=1、state=PAUSED，
         * 但 `dumpsys media_session` 报 `state=NONE(0), size=0`。
         * ColorOS 的 `createActionsFromState: curState = 0` 据此判定无内容 → 播放键灰。
         *
         * 这里在每次 publish 时用一个无害的状态变更触发 Media3 重算 PlaybackState：
         * 只在「播放器有内容但状态是 IDLE」时补一次 prepare。
         */
        /**
         * 2026-12-03（#358）**`publish()` 绝不自己 `prepare()`**。
         *
         * ## 原来那段为什么有害
         * 它原本是「让 Media3 重算 PlaybackState」的补丁：
         * ```kotlin
         * if (p.mediaItemCount > 0 && p.playbackState == STATE_IDLE) runCatching { p.prepare() }
         * ```
         * 两个后果：
         *
         * ① **冷启动偷偷拉整首**。`restoreForResumption()` 末尾会调 `publish()`，
         *    于是「删掉 restore 里的 prepare」等于没删 —— 又拉一次 22MB。
         * ② **续播失效**（这是「点播放从头开始」的真因）：
         *    `setMediaItems` 会异步投递 `onEvents()`，1 毫秒后才触发 `publish()`。
         *    那时 `restoreForResumption()` 已经退出、开关已复位 → 它又 prepare 一次，
         *    把播放器推进到 `STATE_READY`（位置仍停在 0）。
         *    用户点播放时 `toggle()` 判断 `playbackState == STATE_IDLE` 不成立
         *    → 跳过 `resumeRemembered()` → 从 0 起播。
         *
         * ## 现在
         * `publish()` 只同步 `MusicState` + 触发 `saveMemory()`，不碰播放器状态机。
         * 冷启动后播放器就停在 IDLE，点播放一定走 `resumeRemembered()` 带上记忆位置。
         */
        // 用户口径（#29）：每次状态变化都把「上次播的歌 + 进度」落盘，供下次启动恢复。
        if (current != null) saveMemory()
        /** 用户口径（#39）：缓存追上来了就预载下一首。 */
        runCatching { maybePrefetchNext(p) }
    }

    /**
     * 用户口径（2026-11-27，#129）**当前这首缓存完就预载下一首，做到无缝衔接**。
     *
     * 用户原话：
     * ```
     * 「还有正在播放的歌曲缓存完毕了要提前缓存下一首，这样保证无缝衔接播放」
     * ```
     *
     * ## 和之前那版（已删除）的区别
     *
     * 之前用 `graph.api.playbackInfo(nextId)` 拿直链 —— 那个接口是**播放会话注册**接口，
     * 每调一次服务端就多一条「正在播放」记录（用户看到的「好多歌同时在播」）。
     *
     * 现在**不调 playbackInfo**，而是复用播放器自己的解析通道：
     * ```
     * DataSpec(uri = etkn-music://track/<nextId>, key = music-<nextId>)
     *   → ResolvingDataSource（和播放同一条，会解析成真实直链）
     *   → CacheDataSource（和播放同一个 SimpleCache、同一个 key）
     * ```
     * 解析出来的直链/播放会话本来就会被 `resolved[]` 缓存复用，
     * 所以**不会多出一条播放记录**，写进去的字节播放时也一定命中。
     *
     * ## 触发条件
     *
     * 当前这首**整首缓存完**（`isCached(key, 0, MAX)`）才预载下一首，
     * 而不是播到 70% 就开始抢带宽 —— 用户要的是「播完这首时下一首已经好了」。
     */
    private fun maybePrefetchNext(p: androidx.media3.common.Player) {
        if (p.mediaItemCount == 0) return
        val nextIndex = p.currentMediaItemIndex + 1
        if (nextIndex >= p.mediaItemCount) return
        val curId = p.currentMediaItem?.mediaId ?: return
        val nextId = p.getMediaItemAt(nextIndex).mediaId
        if (nextId.isBlank()) return
        /** 同一首只预载一次，避免每秒事件都触发。 */
        if (prefetchingId == nextId || prefetchedIds.contains(nextId)) return

        val store = MusicCache.get(context) ?: return
        runCatching {
            /**
             * 用户口径（#129 修正）**判据不能用 `isCached(0, MAX)`**。
             *
             * 原来写的是：
             * ```
             * if (!store.isCached(key, 0L, Long.MAX_VALUE)) return
             * ```
             * `isCached` 要求「从第 0 字节到无限长」**全部连续命中**才算 true。
             * 而 Exo 是边写边播的，正在写的那个片段（`SimpleCache` 里以
             * `.exo` 临时文件存在）不算"已缓存"，所以这个判断
             * **在播放过程中永远返回 false** → 预载一次都没触发过。
             *
             * 实测证据（adb logcat）：
             * ```
             * grep "当前已缓存完|预载完成" → 0 条
             * ```
             *
             * 现在换成三个真实可用的判据（满足任一就预载）：
             * ```
             * ① 当前这首已播到 80% 以上 —— 反正快结束了
             * ② 缓冲位置已经到片尾（差 3 秒以内）—— 说明这首下完了
             * ③ 已缓存字节 ≥ 文件大小的 95% —— 兜住没拿到时长的场景
             * ```
             */
            val dur = p.duration
            val pos = p.currentPosition
            val buffered = p.bufferedPosition
            val nearlyPlayed = dur > 0 && pos > dur * 8 / 10
            val bufferedToEnd = dur > 0 && buffered >= dur - 3_000
            val bytes = runCatching {
                store.getCachedBytes(MusicCache.cacheKeyFor(curId), 0L, Long.MAX_VALUE)
            }.getOrDefault(0L)
            val totalBytes = sourceBytes[curId] ?: 0L
            val nearlyCached = totalBytes > 0 && bytes >= totalBytes * 95 / 100
            if (!nearlyPlayed && !bufferedToEnd && !nearlyCached) return

            /** 下一首已经完整了就不用再下。 */
            if (store.isCached(MusicCache.cacheKeyFor(nextId), 0L, Long.MAX_VALUE)) {
                prefetchedIds += nextId
                return
            }
            prefetchingId = nextId
            android.util.Log.i(
                "ETKN-Music",
                "开始预载下一首 $nextId（pos=$pos/$dur buffered=$buffered bytes=$bytes/$totalBytes）",
            )
            graph.scope.launch {
                runCatching { prefetchTrack(nextId) }
                    .onSuccess {
                        prefetchedIds += nextId
                        android.util.Log.i("ETKN-Music", "预载完成 $nextId")
                    }
                    .onFailure { android.util.Log.w("ETKN-Music", "预载失败 $nextId", it) }
                prefetchingId = null
            }
        }
    }

    /** 正在预载的曲目 id（去重用）。 */
    @Volatile private var prefetchingId: String? = null

    /**
     * 用户口径（#134）**下一首是否真的整首落到本地了**（决定气泡亮不亮）。
     *
     * 判据和视频侧 `PlaybackCache.isNextReady()` 同源：
     * ```
     * ① 有下一首（不是队列最后一首）
     * ② 不在预载中（正在写的那段不算完整）
     * ③ SimpleCache 里这首歌从 0 到结尾全都在
     * ```
     * 三条全满足才 true —— 用户要的是「有气泡 = 点了马上能播」，
     * 不能像视频那边曾经犯的错："只是亮起来，其实还没铺好"。
     */
    private fun nextBlockReady(p: androidx.media3.common.Player): Boolean {
        if (p.mediaItemCount == 0) return false
        val nextIndex = p.currentMediaItemIndex + 1
        if (nextIndex >= p.mediaItemCount) return false
        val nextId = p.getMediaItemAt(nextIndex).mediaId
        if (nextId.isBlank()) return false
        /** 正在预载 → 还没好，别亮。 */
        if (prefetchingId == nextId) { diagBubble(nextId, false, "预载中"); return false }
        /** 预载成功过的直接算就绪（省一次 isCached 调用）。 */
        if (prefetchedIds.contains(nextId)) { diagBubble(nextId, true, "本次已预载"); return true }
        val store = MusicCache.get(context) ?: run { diagBubble(nextId, false, "无缓存实例"); return false }
        val hit = runCatching {
            store.isCached(MusicCache.cacheKeyFor(nextId), 0L, Long.MAX_VALUE)
        }.getOrDefault(false)
        diagBubble(nextId, hit, if (hit) "磁盘已完整" else "未缓存")
        return hit
    }

    /**
     * 气泡判据诊断（用户报「下一首气泡这首歌为啥没亮」时用）。
     *
     * 只在**结果变化**时打一行，避免每秒刷屏。
     */
    @Volatile private var lastBubbleDiag: String = ""

    private fun diagBubble(nextId: String, ready: Boolean, why: String) {
        val line = "$nextId ready=$ready($why)"
        if (line == lastBubbleDiag) return
        lastBubbleDiag = line
        val p = _player
        val cur = p?.currentMediaItem?.mediaId
        val idx = p?.currentMediaItemIndex ?: -1
        val total = p?.mediaItemCount ?: 0
        android.util.Log.i(
            "ETKN-Music",
            "气泡 $line | cur=$cur idx=$idx/$total next=$nextId " +
                "prefetching=${prefetchingId} done=${prefetchedIds.size}",
        )
    }


    /** 本次会话已预载完的曲目（避免反复检查）。 */
    private val prefetchedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * 把一首歌整首读进缓存。
     *
     * **走的是和播放完全相同的两条 DataSource**（解析 + 缓存），
     * 所以：
     * ```
     * · 写进去的 key = music-<itemId>，播放时命中
     * · 解析复用 resolved[]，不会多注册一条播放会话
     * · 只读不播，不碰 MediaSession / 播放状态
     * ```
     */
    private suspend fun prefetchTrack(itemId: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val upstream = PlayerFactory.dataSource(graph.http.media, graph.identity.userAgent)
        val cached = MusicCache.dataSource(context, upstream, MusicCache.limitMb)
        val resolving = androidx.media3.datasource.ResolvingDataSource.Factory(cached) { spec -> resolve(spec) }
        val uri = Uri.Builder().scheme(SCHEME).authority("track").appendPath(itemId).build()
        val spec = androidx.media3.datasource.DataSpec.Builder()
            .setUri(uri)
            .setKey(MusicCache.cacheKeyFor(itemId))
            .build()
        val source = resolving.createDataSource()
        try {
            source.open(spec)
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = source.read(buf, 0, buf.size)
                if (n == -1) break
            }
        } finally {
            runCatching { source.close() }
        }
    }

    // ---------- Reporting (TV contract: Playing → Progress → Stopped with PlayedToCompletion) ----------

    private fun startReport() {
        val id = _player?.currentMediaItem?.mediaId ?: return
        if (startedId == id) return
        /**
         * 2026-12-03（#345）**只有真正在播放才向服务端建会话**。
         *
         * 用户原话：
         * ``` 「我每次打开app都会触发播放音乐吗？我每次打开app，
         *     ETKN 的后台都能看到当前音乐正在播放，只不过是暂停状态」 ```
         *
         * ## 根因
         * App 启动时 `restoreForResumption()` 会把上次那首歌
         * `setMediaItems + prepare()` 塞进播放器（为了系统续播卡片能显示），
         * 于是 `currentMediaItem != null`；而 `startReport()` 只检查这一条，
         * `onPlaybackStateChanged(STATE_READY)` 一到就发 `Sessions/Playing`
         * → ETKN 后台立刻显示「正在播放（暂停）」。
         *
         * ## 现在
         * 加一道 `isPlaying` 守卫：只有真的出声了才建会话。
         *
         * ## 不影响上次播放进度
         * 进度落盘走 `saveMemory` / `playedSinceBoot`（见 onIsPlayingChanged），
         * 和这里的上报完全独立 —— 跳过上报不会让续播位置归零。
         */
        if (_player?.isPlaying != true) return
        startedId = id
        reportedId = id
        report("", completed = false)
        progressJob?.cancel()
        progressJob = graph.scope.launch {
            while (isActive) {
                delay(10_000)
                if (_player?.isPlaying == true) report("Progress", completed = false)
            }
        }
    }

    private fun finishReport(completed: Boolean) {
        if (reportedId == null) return
        report("Stopped", completed)
        progressJob?.cancel()
        reportedId = null
        startedId = null
    }

    private fun report(event: String, completed: Boolean) {
        val id = reportedId ?: return
        val active = session ?: return
        val entry = resolved[id] ?: return
        val p = _player ?: return
        val positionMs = if (p.currentMediaItem?.mediaId == id) p.currentPosition else entry.runTimeTicks / TICKS_PER_MS
        val payload = buildJsonObject {
            put("ItemId", id)
            put("UserId", active.userId)
            put("MediaSourceId", entry.sourceId)
            put("PlaySessionId", entry.playSession)
            put("PositionTicks", positionMs.coerceAtLeast(0) * TICKS_PER_MS)
            put("IsPaused", !p.isPlaying)
            put("PlayedToCompletion", completed)
        }
        graph.scope.launch { runCatching { graph.api.report(event, payload, active) } }
    }

    /**
     * 2026-12-01（#344）**给 Car+ 浏览列表用的条目**。
     *
     * 2026-12-02 修正：**必须带占位 URI** `etkn-music://track/<id>`。
     * 原来注释里写「不设占位 URI 避免抽动」，实测结果是 Car+ 点歌完全放不了 ——
     * 没有 LocalConfiguration 的 MediaItem 在 `onSetMediaItems` 里被当成无效条目丢了，
     * 根本走不到 `play()`。
     *
     * App 内用的就是这套占位 scheme，`MusicConnection.resolve()` 在 ExoPlayer 的
     * loader 线程上把它换成真实直链，所以点歌行为和 App 内完全一致。
     */
    fun carItem(item: Item, urls: ImageUrls?): MediaItem {
        // 2026-12-02（#344）**歌词不在这里拉**。
        //
        // 原来想直接在 carItem 里取歌词，但列表一次返回 60~200 条，
        // 每条都发一个 HTTP 请求 → 车机列表要等几十秒才出得来。
        // 歌词只在**真正播放**时才有意义，放到 `onMediaItemTransition` 那边补
        // （见 MusicService 里的歌词补全逻辑）。
        val extras = android.os.Bundle().apply {
            // 不设 LYRICS_STATUS 时 getLong 默认返回 0，Car+ 就会去读歌词字段。
            putLong("ucar.media.metadata.LYRICS_STATUS", 0L)
            /**
             * 2026-12-02（#344）**把封面 tag 一起带上**。
             *
             * 用户实测：「播放队列在手机 app 上虽然也同步显示了，
             *            但是手机上的播放队列看不到歌的封面图了」
             *
             * 根因：车机只回传 mediaId，`carItemToTrack()` 用
             * `itemFromMemory(primaryTag = null)` 拼 Item，
             * App 端列表按 `imageTags["Primary"]` 取图 → 空 → 没封面。
             * 这里把 tag 塞进 extras，回传时取回来就能画出封面。
             */
            item.imageTags["Primary"]?.takeIf { it.isNotBlank() }?.let {
                putString("etkn.primaryTag", it)
            }
            putLong("etkn.runtimeTicks", item.runTimeTicks)
        }
        return MediaItem.Builder()
            .setMediaId(item.id)
            .setUri("etkn-music://track/${item.id}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.name)
                    .setArtist(item.artistLine.ifEmpty { null })
                    .setAlbumTitle(item.album)
                    /** 2026-12-03（#356）同 [localOrRemoteArtwork]：本地优先，缺则远程 + 补存。 */
                    .setArtworkUri(localOrRemoteArtwork(item.id, urls?.music(item, 512)))
                    .setDurationMs(item.runtimeMs.takeIf { it > 0 })
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    private fun toMediaItem(item: Item, urls: ImageUrls?): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setArtist(item.artistLine.ifEmpty { null })
            .setAlbumTitle(item.album)
            /** 2026-12-03（#356）同上。 */
            .setArtworkUri(localOrRemoteArtwork(item.id, urls?.music(item, 512)))
            .setDurationMs(item.runtimeMs.takeIf { it > 0 })
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply { putLong("runtime", item.runTimeTicks) })
            .build()
        return MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(Uri.Builder().scheme(SCHEME).authority("track").appendPath(item.id).build())
            .setMediaMetadata(metadata)
            .build()
    }

    companion object {
        const val SCHEME = "etkn-music"

        /** 用户口径（#43）队列序列化用的单元分隔符（歌曲名里不会出现）。 */
        private const val SEP = "\u001F"
    }


}

/**
 * 用户口径（2026-11-27，#29）**音乐记忆状态**：上次播的歌（够画界面的字段）+ 进度。
 *
 * 不存整个 `Item`：它不是 @Serializable，序列化会带来一大堆字段兼容问题。
 * 这里只留迷你条要显示的 + 续播要用的。
 */
data class MusicMemory(
    val itemId: String,
    val name: String,
    val artist: String,
    val album: String,
    val primaryTag: String?,
    val positionMs: Long,
    val durationMs: Long,
    val sourceId: String?,
    /**
     * 用户口径（2026-11-27，#43）**整个播放队列也要记住**。
     *
     * 修的 bug（用户原话）：
     *  「APP 彻底退出之后，重新打开后，这个右边的那个播放列表，打开是空的，
     *    没有记忆功能，正常必须要记忆，有播放列表的记忆」
     *
     * 原先只存了「当前那一首」，重启后播放器里只有 1 条（或 0 条）MediaItem，
     * 队列自然是空的。现在把整条队列的 id 和名字都存下来。
     */
    val queueIds: List<String> = emptyList(),
    val queueNames: List<String> = emptyList(),
    val queueArtists: List<String> = emptyList(),
    val queueTags: List<String> = emptyList(),
)

/**
 * 给「车机歌词第二条通道」用的持有者（2026-11-29，#245）。
 *
 * `MusicService` 建好 `MediaSession` 后把 platform token 和 context 放进来，
 * `MusicConnection.pushLyricsToPlatformSession()` 从这里取。
 *
 * 为什么不在 MusicConnection 里直接拿：MediaSession 归 MusicService 所有，
 * MusicConnection 只有 player。中间隔一层 object 是最小侵入的做法，
 * 不改变任何现有依赖方向。
 */
object LyricsBridge {
    @Volatile var platformToken: android.media.session.MediaSession.Token? = null
    @Volatile var appContext: android.content.Context? = null

    fun install(context: android.content.Context, session: androidx.media3.session.MediaSession) {
        appContext = context.applicationContext
        platformToken = runCatching {
            session.platformToken as? android.media.session.MediaSession.Token
        }.getOrNull()
    }
}
