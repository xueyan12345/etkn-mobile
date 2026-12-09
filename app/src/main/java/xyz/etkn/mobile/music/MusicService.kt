package xyz.etkn.mobile.music

import android.app.PendingIntent
import android.content.Intent
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.LibraryResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.etkn.mobile.MainActivity
import xyz.etkn.mobile.graph
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import xyz.etkn.mobile.R

/**
 * 音乐播放服务：托管一个 MediaSession，让播放能在后台继续，
 * 并提供系统通知、锁屏和蓝牙/耳机按键控制。
 *
 * ## 用户口径汇总
 *
 * ```
 * #60 删掉为"App 关闭时点亮系统卡片"加的一大堆补丁（MediaLibraryService +
 *     320 行 Callback），回到 MediaSessionService
 * #69 蓝牙耳机按下一首要能唤醒并播放（当时删过头了）
 * #27 没在播时，「播放」和「下一首」都等于「开始播放」；
 *     只有正在播放时，下一首才是真的下一首
 * #70 正在播放时按下一首只能跳 1 首，不能跳 2 首
 * ```
 *
 * ## 这台机器上必须自己接媒体键（adb 实测结论）
 *
 * 试过只靠 Media3 默认处理，结果：
 * ```
 * MediaSessionStack: getMediaButtonSession() mMediaButtonSession=xyz.etkn.mobile/.../572
 * onSessionPlaybackStateChanged: playbackState=PAUSED(2)
 * ```
 * Session 建起来了、按键也路由到我们，但**没有一个人去执行"播放"** ——
 * `onPlayerCommandRequest` 和 `onPlaybackResumption` 都没被调用。
 * 所以媒体键必须由我们自己的 Receiver 接住并处理。
 *
 * ## 防重复执行（关键设计）
 *
 * 之前"点一次跳两首"的原因是**两个入口同时动手**：
 * ```
 * ✗ onPlayerCommandRequest → systemNext()
 * ✗ onStartCommand         → systemNext()
 * ```
 * 现在**只留一个入口**，并且在它开头做一次硬判断：
 * ```
 * 正在播放（isPlaying && 队列非空）→ 立刻 return，一个字都不做
 *                                    → 交给 Media3 默认逻辑（切歌只切 1 首）
 * 没在播                          → 接管，把 remembered 播起来
 * ```
 * 两个场景互斥，不可能同时执行，所以不存在跳两首。
 * 不用时间窗去重（那个会因 await 登录态而失效，已被证明不可靠）。
 *
 * 另：`onPlayerCommandRequest` 完全不再实现 —— 下一首/上一首一行都不拦。
 */
class MusicService : androidx.media3.session.MediaLibraryService() {
    private var session: androidx.media3.session.MediaLibraryService.MediaLibrarySession? = null

    companion object {
        /**
         * 2026-12-01（#344）**Car+ 浏览节点 id**。
         *
         * 这些 id 只在「车机通过 MediaBrowser 来浏览」这条链路上使用，
         * 和 ETKN 服务端的真实 item id 不冲突：
         * 节点 id 是固定字符串，歌曲 id 才是 `item-xxxxx`。
         */
        private const val ROOT_ID = "osm_root"
        // 2026-12-02（#344）**id 用 Car+ 配置里的关键字**：
        // 网易云那套 mapOf(MediaHomeTabSlot.RECOMMEND to "recommend")，
        // 它按这个关键字在 childrenTabs 里找第一格。原来叫 osm_recommended 匹配不上。
        private const val NODE_RECOMMENDED = "recommend"
        private const val NODE_SONGS = "osm_songs"
        private const val NODE_ARTISTS = "osm_artists"
        private const val NODE_PLAYLISTS = "osm_playlists"
        /** 2026-12-02（#344）第 4 格「排行榜」：按歌名排序的全库歌曲。 */
        private const val NODE_RANK = "osm_rank"

        /**
         * 服务实例是否存活。
         *
         * 用户实测（2026-11-28，#192）**卡片一次显示一次不显示**，
         * adb 抓到故障态的真实状态是：
         * ```
         * 进程活着，但 ccc=0（MusicService 不在）、会话空、通知无
         * ```
         * 也就是说**服务实例本身没能起来**，而它的创建/销毁时刻
         * 受 ColorOS 各种策略影响，我们在代码里堵不住每一条路径。
         *
         * 所以改成「自我修复」：前台 Activity 每次 onStart 都检查这个标记，
         * 没起来就重新拉一次。不依赖「谁杀了它」，只看「它现在在不在」。
         */
        @Volatile var alive = false

        /** 上次「媒体键启动」的时间戳，用于 onStartCommand 防抖（#204）。 */
        @Volatile private var lastKeyStartAt = 0L

        /** 自动重建的次数与时间窗，用于限流（#199）。 */
        @Volatile private var rebuildCount = 0
        @Volatile private var lastRebuildAt = 0L
        /**
         * 媒体卡片用的通知 id / 渠道。
         *
         * 用一个固定的 id：每次 `startForeground` 都更新同一条，
         * 不会堆积成一串通知。
         */
        /**
         * 2026-12-03（#360）**通知 ID 改成 1001，与 Media3 默认通知同号**。
         *
         * 之前是 4211，而 Media3 的 `MediaNotificationManager` 用默认 1001。
         * 两个 ID 都在调 `startForeground` → 互顶：
         * ```
         * 09.927  4211 建卡
         * 10.090  Media3 用 1001 接管 → 4211 被移除 → SystemUI unBindMediaData（拆卡 1）
         * 10.25x  4211 抢回 → 1001 被移除 → 又 unBindMediaData（拆卡 2）
         * 10.27x  Media3 再顶回 → 第 3 次 createMediaClient
         * ```
         * 用同一个 ID 就不会互相顶掉，系统卡片只建一次。
         */
        const val CARD_ID = 1001
        const val CARD_CHANNEL = "etkn_now_playing"
    }

    override fun onCreate() {
        /** 标记实例存活 —— 用于诊断「服务是否真的起来了」。 */
        alive = true
        super.onCreate()

        val graph = applicationContext.graph
        /**
         * 用户口径（#224）**点系统播放卡片直达音乐播放页**。
         *
         * 原来的 Intent 只带 `MainActivity`，点卡片就落在首页。
         * 这里补上 `EXTRA_PAGE = now_playing`，MainActivity → MainShell 会把它
         * 翻译成 `OpenRequest.NowPlaying` 并跳 `NowPlayingRoute`。
         */
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_NOW_PLAYING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        /**
         * 通知栏 / 系统 Session 封面。
         *
         * 2026-12-06（车机不显示封面）**必须用 DefaultDataSource 包一层**。
         *
         * 为了省流量，MusicConnection.localOrRemoteArtwork 会把 artworkUri 换成
         * 本地 FileProvider 的 `content://<pkg>.updates/sessionart/...`。
         * 但 OkHttpDataSource **只认 http/https**，遇到 content:// 直接失败
         * → Media3 拿不到 Bitmap → MediaSession 里 METADATA_KEY_ALBUM_ART 为空
         * → CarLife / OPPO Car+ 车机卡片没有专辑图（手机上看不出来的那种毛病）。
         *
         * DefaultDataSource 会按 scheme 自动分流：
         *   content:// / file:// → 本地 FileDataSource
         *   http(s)://           → 我们传进去的 OkHttpDataSource
         * 两种都能读，本地图还是零网络秒出。
         */
        val bitmaps = DataSourceBitmapLoader.Builder(this)
            .setDataSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(
                    this,
                    OkHttpDataSource.Factory(graph.http.images),
                ),
            )
            .build()
        /**
         * 2026-12-03（#363）**给系统 Session 用的 player 屏蔽「起播瞬间的 BUFFERING」**。
         *
         * ## 为什么要包一层
         * 冷启动点系统卡片【播放】，底层 ExoPlayer 必然经历
         * `PAUSED → BUFFERING → READY → PLAYING`。
         * 每变一次，Media3 就把新的 `PlaybackState` 推给系统，
         * ColorOS 的媒体卡片**每收到一次就重新 bind 一次按钮图标**
         * （`bindSeedlingMediaActionButtons` 重新加载 playDark.svg）——
         * 用户看到的就是按钮「播放 → 正在连接 → 暂停」闪一下。
         *
         * ## 只包系统这一层
         * - **不动底层 ExoPlayer**：App 内 UI、缓存逻辑、播放上报读的还是原始 player
         * - **不动 `updateMediaCard()`**：它仍然读原始 player（能看到真的 BUFFERING 并让位）
         *
         * ## 判据
         * `BUFFERING && playWhenReady && 有内容` = 「用户已经点了播放、正在准备」，
         * 对外报 `READY` / `isPlaying=true` —— 系统直接显示「暂停」按钮，不再有中间态。
         * 真正需要缓冲（网络卡顿导致 re-buffering）时 `playWhenReady` 仍然是 true，
         * 也会被报成 READY —— 这点是刻意的：卡片按钮本来就不该因为缓冲而变形状。
         */
        /**
         * 2026-12-03（#367）**给系统 MediaSession 套一层「状态去抖」代理**。
         *
         * ## 上一版为什么还闪
         * #366 的 `ForwardingPlayer` 只重写了 `getPlaybackState()` / `isPlaying()`，
         * **没有拦截 `addListener` 的回调流**。底层 ExoPlayer 点播放时依次经历：
         * ```
         *  ① playWhenReady=false → true，state 仍 IDLE   → 系统收到一次 PLAYING/NONE
         *  ② IDLE → BUFFERING                            → 包装层对外报 READY+isPlaying=true
         *  ③ BUFFERING → READY（真加载完）                → 这条 isPlaying 没变，
         *                                                  但 state 变化被原样透传
         * ```
         * 第 ③ 步 Media3 又往系统推了一次 `STATE_PLAYING`，ColorOS SystemUI
         * 重新 bind 一遍按钮图标，肉眼就是「闪一下」。
         *
         * ## 现在
         * 用 `addListener` 包一层代理 Listener：每个外部监听者都拿到一个
         * **只转发「有效状态真的变了」** 的代理。
         * `BUFFERING → READY` 这种「对外有效状态一直是 READY」的变化被直接吞掉。
         *
         * 注意 `isMasking()` 里把 `STATE_IDLE` 也算进掩码 ——
         * 点播放的第一瞬间 `playWhenReady` 已经 true 但 state 还是 IDLE，
         * 如果不掩，系统会先看到一次「IDLE 播放中」的怪状态再跳 READY。
         */
        val rawPlayer = graph.music.player
        val sessionPlayer = object : androidx.media3.common.ForwardingPlayer(rawPlayer) {
            /** 外部 listener → 我们包给玩家的代理，用于 removeListener 时反查。 */
            private val listenerMap =
                java.util.IdentityHashMap<androidx.media3.common.Player.Listener, androidx.media3.common.Player.Listener>()

            /** 对外是否处于「已经开播、只是还在缓冲」的掩码态。 */
            private fun isMasking(): Boolean {
                val raw = super.getPlaybackState()
                return (raw == androidx.media3.common.Player.STATE_BUFFERING ||
                    raw == androidx.media3.common.Player.STATE_IDLE) &&
                    super.getPlayWhenReady() &&
                    super.getMediaItemCount() > 0
            }

            override fun getPlaybackState(): Int =
                if (isMasking()) androidx.media3.common.Player.STATE_READY
                else super.getPlaybackState()

            override fun isPlaying(): Boolean =
                if (isMasking()) true else super.isPlaying()

            override fun addListener(listener: androidx.media3.common.Player.Listener) {
                val self = this
                val proxy = object : androidx.media3.common.Player.Listener {
                    /** 上一次「已经转发出去」的有效状态。 */
                    private var lastState = self.getPlaybackState()
                    private var lastPlaying = self.isPlaying()

                    /** 把当前有效状态与上次比较，有变化才转发。 */
                    private fun flushState() {
                        val eff = self.getPlaybackState()
                        if (eff != lastState) {
                            lastState = eff
                            listener.onPlaybackStateChanged(eff)
                        }
                        val playing = self.isPlaying()
                        if (playing != lastPlaying) {
                            lastPlaying = playing
                            listener.onIsPlayingChanged(playing)
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) = flushState()

                    override fun onIsPlayingChanged(isPlaying: Boolean) = flushState()

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        listener.onPlayWhenReadyChanged(playWhenReady, reason)
                        flushState()
                    }

                    override fun onMediaItemTransition(
                        mediaItem: androidx.media3.common.MediaItem?,
                        reason: Int,
                    ) = listener.onMediaItemTransition(mediaItem, reason)

                    override fun onMediaMetadataChanged(
                        mediaMetadata: androidx.media3.common.MediaMetadata,
                    ) = listener.onMediaMetadataChanged(mediaMetadata)

                    override fun onTimelineChanged(
                        timeline: androidx.media3.common.Timeline,
                        reason: Int,
                    ) = listener.onTimelineChanged(timeline, reason)

                    override fun onAvailableCommandsChanged(
                        availableCommands: androidx.media3.common.Player.Commands,
                    ) = listener.onAvailableCommandsChanged(availableCommands)

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) =
                        listener.onPlayerError(error)

                    override fun onPositionDiscontinuity(
                        oldPosition: androidx.media3.common.Player.PositionInfo,
                        newPosition: androidx.media3.common.Player.PositionInfo,
                        reason: Int,
                    ) = listener.onPositionDiscontinuity(oldPosition, newPosition, reason)

                    override fun onRepeatModeChanged(repeatMode: Int) =
                        listener.onRepeatModeChanged(repeatMode)

                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) =
                        listener.onShuffleModeEnabledChanged(shuffleModeEnabled)

                    override fun onEvents(
                        player: androidx.media3.common.Player,
                        events: androidx.media3.common.Player.Events,
                    ) = listener.onEvents(self, events)
                }
                synchronized(listenerMap) { listenerMap[listener] = proxy }
                super.addListener(proxy)
            }

            override fun removeListener(listener: androidx.media3.common.Player.Listener) {
                val proxy = synchronized(listenerMap) { listenerMap.remove(listener) } ?: listener
                super.removeListener(proxy)
            }
        }
        session = androidx.media3.session.MediaLibraryService.MediaLibrarySession.Builder(
            this,
            sessionPlayer,
            object : androidx.media3.session.MediaLibraryService.MediaLibrarySession.Callback {
                /**
                 * 用户口径（2026-11-28，#161）**播视频时把音乐从蓝牙按键上摘下来**。
                 *
                 * 用户原话：
                 * ```
                 * 「用蓝牙耳机播放或者连蓝牙设备播放音乐的时候，如果我暂停播放音乐，
                 *   转去播放视频，那么这个蓝牙耳机操作下一首还是好使，只不过音乐不播放，
                 *   单纯的跳下一首，这个在系统的状态栏上那个播放小窗能看到。
                 *   然后我在耳机上触发播放暂停，视频能暂停，
                 *   但是视频暂停的同时，又触发了音乐的播放，因为之前音乐是暂停的。
                 *   所以我想播放视频的时候，是不是应该把音乐那边断掉跟蓝牙的操作，
                 *   然后视频播放退出后，恢复蓝牙设备对音乐的操控」
                 * 「你改的是不是还是要注意别把我那个耳机唤醒音乐播放操作干没了，
                 *   还有要注意，别把那个车机 CarLife 上面的歌词啥的干没了」
                 * ```
                 *
                 * ## 根因（官方文档 + 本仓库代码）
                 *
                 * Android 媒体键的派发优先级（developer.android.com/media/legacy/media-buttons）：
                 * ```
                 * ① App 的 UI Activity 可见      → 按键给前台 Activity
                 * ② UI 隐藏、session active      → 按键给 session
                 * ③ UI 隐藏、session inactive    → 用来重启 session
                 * ```
                 * 视频播放页是**可见的 Activity**，按键本来就该归它。
                 * 但音乐的 `MediaSession` 也同时挂着 —— 同一次 `KEYCODE_MEDIA_PLAY`
                 * 被两边都吃到，视频暂停/播放的同时音乐跟着动。
                 *
                 * 之前 `MusicSessionHolder.yieldToVideo()` 只做了 `player.pause()`，
                 * **暂停 ≠ 交出按键**：会话还在，蓝牙按「播放」照样能把音乐叫起来。
                 * 而且它只在「音乐正在播」时才 pause，用户这种「先暂停音乐再播视频」的情形
                 * 压根没进 if 分支，等于什么都没做。
                 *
                 * ## 改法：在命令执行前拦截（不 release、不动蓝牙唤醒链）
                 *
                 * `onPlayerCommandRequest` 是 Media3 在**执行命令之前**问一句的地方，
                 * 返回 `RESULT_ERROR_NOT_SUPPORTED` 就表示「这条命令我不处理」。
                 *
                 * ```
                 * videoHolding == true 时：
                 *   PLAY_PAUSE / PLAY  → 拦掉   （否则音乐被蓝牙唤醒复活）
                 *   NEXT / PREVIOUS    → 拦掉   （否则音乐在后台偷偷切歌）
                 *   PAUSE / STOP       → 放行   （音乐已经暂停了，放行无害）
                 * videoHolding == false → 一律放行（完全保持原来的蓝牙唤醒行为）
                 * ```
                 *
                 * ## 三条红线都没碰
                 *
                 * ```
                 * ✗ 不 release 会话       → 蓝牙唤醒链路完好（松开后按键照常到达）
                 * ✗ 不动 Receiver/按键分流 → EtknMediaButtonReceiver、MusicService 按键处理原样
                 * ✗ 不动音频栈/歌词        → CarLife 车机的歌词照旧（它走音频会话元数据，不走这条）
                 * ```
                 * 只在「视频页面处于前台」这个窗口内临时返回 not supported，
                 * 视频退出（`onDestroy` → `resumeFromVideo()`）立刻恢复正常。
                 */
                override fun onPlayerCommandRequest(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    @androidx.media3.common.Player.Command playerCommands: Int,
                ): Int {
                    if (MusicSessionHolder.isVideoHolding()) {
                        when (playerCommands) {
                            /**
                             * 用户实测反馈（2026-11-28，#163）**第 4 步没拦住**。
                             *
                             * 用户原话：
                             * ```
                             * 「第一个、第二个、第三个都没问题，但是第四个，
                             *   正在播放视频的时候耳机按暂停，视频暂停了，音乐又播放了」
                             * ```
                             *
                             * ## 为什么上一版拦不住
                             *
                             * 上一版只拦了 `SEEK_TO_NEXT/PREVIOUS`，**故意放过
                             * `COMMAND_PLAY_PAUSE`**，理由是「播放和暂停在 Media3 里合并成
                             * 一个命令（`COMMAND_PLAY_PAUSE = 1`），拦了会连用户想暂停音乐也拦掉」。
                             *
                             * 这个理由在**视频占用期间不成立**：
                             * ```
                             * 视频在前台时，用户按播放/暂停想控制的是「视频」，
                             * 音乐本来就该保持安静 —— 此时拦掉 PLAY_PAUSE 完全正确。
                             * ```
                             * 而且 `MusicSessionHolder.yieldToVideo()` 里的
                             * `playWhenReady = false` 只是一次性设置，
                             * 蓝牙按下 PLAY 会把它改回 true —— 所以必须在这里硬拦。
                             *
                             * ## 现在：视频占用期间，播放/暂停 + 切歌全部拦掉
                             *
                             * ```
                             * COMMAND_PLAY_PAUSE              → 拦  （否则音乐被叫起来）
                             * COMMAND_SEEK_TO_NEXT/PREVIOUS   → 拦  （否则后台偷偷切歌）
                             * COMMAND_STOP                    → 放行（停下来无害，也不出声）
                             * 其余                            → 放行
                             * ```
                             *
                             * ## 为什么不会误伤「暂停音乐」
                             *
                             * 这个 if 只在 `videoHolding == true`（视频页面处于前台）时成立。
                             * 用户离开视频页 → `onDestroy` → `resumeFromVideo()` 立刻清掉标记，
                             * 音乐这边一切按键行为恢复原样。
                             *
                             * ## 蓝牙唤醒红线仍然完好
                             *
                             * 拦的是「命令执行」，**会话没有 release、Receiver 没有动**
                             * （`EtknMediaButtonReceiver` / `onStartCommand` / `systemPlay`
                             * 一行都没改）。视频退出后蓝牙按键照常到达、照常能唤醒音乐。
                             */
                            androidx.media3.common.Player.COMMAND_PLAY_PAUSE,
                            androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT,
                            androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                            androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS,
                            androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                            -> {
                                android.util.Log.i("ETKN-Music", "视频占用中 → 拦下音乐命令 cmd=$playerCommands")
                                return androidx.media3.session.SessionResult.RESULT_ERROR_NOT_SUPPORTED
                            }
                        }
                    }
                    /**
                     * 用户口径（2026-11-28，#191）**暂停时按下一首 = 继续播放**。
                     *
                     * 用户实测（CarLife 车机方向盘）：
                     * ```
                     * 「我按方向盘上的下一首歌，它没有继续播放，它是直接下一首了，
                     *   然后也不播放，必须得手动点击那个卡片上的暂停按钮，它才播放」
                     * ```
                     *
                     * ## 原因
                     *
                     * 下面这行 `super.onPlayerCommandRequest` 把命令直接交给 Media3，
                     * 而 Media3 对 `SEEK_TO_NEXT` 的语义就是「切歌」——
                     * **不管当前是不是暂停，切完仍然是暂停**。
                     * 所以车机方向盘按下一首 → 歌变了但不出声 → 用户以为没反应。
                     *
                     * ## 用户要的行为（原话）
                     * ```
                     * 「如果当前这个音乐是暂停的状态，点下一曲就是播放；
                     *   如果当前这个音乐是播放的状态，点下一曲就是下一曲」
                     * ```
                     *
                     * 这正是蓝牙耳机/CarLife 的通用直觉：没在播的时候任何媒体键
                     * 都应该「把音乐叫起来」。
                     *
                     * ## 只做这一件事，不越界
                     *
                     * ```
                     * 暂停 + NEXT/PREV  → 切歌，然后把 playWhenReady 置 true（开始播）
                     * 播放中 + NEXT     → 原样放行（照常下一首）
                     * 视频占用          → 上面那段已经拦掉了，不会走到这
                     * ```
                     * 不碰 `restoreForResumption()`、不碰蓝牙 Receiver、
                     * 不碰 `saveMemory()` —— 续播红线完好。
                     */
                    /**
                     * 用户口径（2026-11-28，#196）**把收到的命令原样记下来**。
                     *
                     * ## 为什么必须记原始值
                     *
                     * 上一版我凭「猜」用了位运算：
                     * ```kotlin
                     * playerCommands and (COMMAND_SEEK_TO_NEXT or ...) != 0
                     * ```
                     * 结果 Media3 的常量是**位掩码**：
                     * ```
                     * COMMAND_PLAY_PAUSE   = 1  (0001)
                     * COMMAND_SEEK_TO_NEXT = 9  (1001) ← 含 bit0
                     * ```
                     * `1 and 9 = 1 ≠ 0` → 用户点暂停被当成「下一首」，
                     * 暂停键直接变成切歌。
                     *
                     * 根子是**没查清车机方向盘到底发什么命令**就动手。
                     *
                     * ## 现在只记录，不改行为
                     *
                     * 把每一次收到的命令、原始值、以及能否解出已知名字都打出来：
                     * ```
                     * ETKN-Cmd: raw=9 playing=false -> SEEK_TO_NEXT
                     * ETKN-Cmd: raw=1 playing=true  -> PLAY_PAUSE
                     * ```
                     * 用户上车按几个键，把 App 里导出的日志发来，
                     * 就能拿到真实映射，再按真实值写规则 —— 不再猜。
                     *
                     * 注意：**这里绝对不 return**，继续走 `super` 默认逻辑，
                     * 保证暂停/播放/切歌行为与线上一致，不受诊断影响。
                     */
                    runCatching {
                        android.util.Log.i(
                            "ETKN-Cmd",
                            "raw=${playerCommands} hex=0x${playerCommands.toString(16)} " +
                                "playing=${graph.music.player.isPlaying} " +
                                "state=${graph.music.player.playbackState} " +
                                "name=${commandName(playerCommands)}",
                        )
                    }

                    /**
                     * 用户口径（#195）**这里完全回滚到默认行为**。
                     *
                     * ## 事故（我引入的）
                     *
                     * 用户实测：
                     * ```
                     * 「我现在在系统状态栏上点暂停按钮不是暂停功能了，是下一曲」
                     * ```
                     *
                     * ## 真因：Media3 的命令常量是组合位
                     *
                     * 官方源码常量值：
                     * ```
                     * COMMAND_PLAY_PAUSE       = 1   (二进制 0001)
                     * COMMAND_SEEK_TO_PREVIOUS = 7
                     * COMMAND_SEEK_TO_NEXT     = 9   (二进制 1001) ← 本身就含 bit0！
                     * ```
                     * 我原来的判断：
                     * ```kotlin
                     * playerCommands and (COMMAND_SEEK_TO_NEXT or ...) != 0
                     * ```
                     * 点暂停时 `playerCommands = 1`，而 `1 and 9 = 1 ≠ 0`
                     * → 被误判成「下一首」→ 切歌 + 播放。
                     * **暂停键因此变成了下一曲。**
                     *
                     * ## 教训
                     *
                     * Media3 的 `COMMAND_*` 不是互斥枚举，是**位掩码**，
                     * 小值的组合位会被大常量覆盖。判命令必须用
                     * `playerCommands == COMMAND_X`（精确相等），
                     * 或只检查**独立**的单一位，不能用 or 组合后做 and。
                     *
                     * ## 现状
                     *
                     * 整段自定义拦截删除，恢复 `super`：
                     * 暂停就是暂停、下一首就是下一首，与 v1.20.8 之前一致。
                     *
                     * 「暂停时按下一首=开始播放」这个需求暂时不做，
                     * 等有实测条件（车机/蓝牙）时再按精确匹配实现。
                     */
                    /**
                     * 2026-12-01（#341）**移除方向盘静音键的冷启动补偿**。
                     *
                     * 用户原话：「方向盘暂停，这个删掉，不要」
                     *
                     * 这里原来在 `COMMAND_PLAY_PAUSE` 且播放器未就绪时，
                     * 自动 `setMediaItem + prepare + play` —— 让刚打开 App 时
                     * 第一次按静音键也能出声。
                     *
                     * 现在整段删除，恢复 Media3 默认行为：
                     * 已就绪 → 正常播放/暂停；未就绪 → 按键不生效（需先手动播放一次）。
                     */

                    /**
                     * 2026-12-09 **CarLife / Car+ 连接后「点下一首」唤醒续播**。
                     *
                     * ## 用户实测
                     * ```
                     * 「点击下一首无法唤醒或恢复播放上次音乐」
                     * ```
                     * 车机连上后按方向盘下一首，Media3 默认逻辑会把曲目切走，
                     * 但播放器仍是暂停/IDLE 状态，用户听不到任何声音。
                     *
                     * ## 处理
                     * 只在「没在播」时拦截：唤醒播放（不跳歌），然后 return SUCCESS，
                     * 不让默认逻辑把歌切走却停在暂停。
                     *
                     * 正在播放 / 正在缓冲起播时不拦，走 super 正常切下一首。
                     *
                     * 命令必须用 `when` 精确匹配 —— Media3 的 COMMAND_* 是位掩码，
                     * `COMMAND_SEEK_TO_NEXT = 9` 本身含 bit0，用 `and` 会把暂停键误判成切歌。
                     */
                    val notPlaying = !graph.music.player.isPlaying &&
                        (!graph.music.player.playWhenReady ||
                            graph.music.player.playbackState == Player.STATE_IDLE ||
                            graph.music.player.playbackState == Player.STATE_ENDED)
                    if (notPlaying) {
                        val isSkipCommand = when (playerCommands) {
                            Player.COMMAND_SEEK_TO_NEXT,
                            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                            Player.COMMAND_SEEK_TO_PREVIOUS,
                            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                            -> true

                            else -> false
                        }
                        if (isSkipCommand) {
                            val p = graph.music.player
                            if (p.mediaItemCount > 1) {
                                // 队列已恢复：就地续播，不跳歌
                                if (p.playbackState == Player.STATE_IDLE ||
                                    p.playbackState == Player.STATE_ENDED
                                ) {
                                    p.prepare()
                                }
                                p.play()
                            } else {
                                // 冷启动只有占位曲目 / 队列为空：恢复完整队列与上次进度
                                graph.music.resumeRemembered()
                            }
                            android.util.Log.i(
                                "ETKN-Music",
                                "未在播收到切歌命令 cmd=$playerCommands → 唤醒继续播放",
                            )
                            return androidx.media3.session.SessionResult.RESULT_SUCCESS
                        }
                    }

                    return super.onPlayerCommandRequest(mediaSession, controller, playerCommands)
                }

                /**
                 * 只实现 `onPlaybackResumption`：系统主动问「要播哪首」时给答案。
                 * 上一首/下一首/播放暂停在 `videoHolding == false` 时
                 * 全部交给 MediaSession 默认逻辑（原行为不变），
                 * 避免与 Receiver 那条路重复执行。
                 */
                override fun onPlaybackResumption(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    isForPlayback: Boolean,
                ) = this@MusicService.onPlaybackResumption(mediaSession, controller)

                // ── 2026-12-01（#344）Car+ 浏览接口 ─────────────────────────
                override fun onGetLibraryRoot(
                    session: androidx.media3.session.MediaLibraryService.MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    params: androidx.media3.session.MediaLibraryService.LibraryParams?,
                ): com.google.common.util.concurrent.ListenableFuture<LibraryResult<MediaItem>> {
                    carLog("onGetLibraryRoot browser=${browser.packageName}")
                    val root = MediaItem.Builder()
                        .setMediaId(ROOT_ID)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setTitle("OSM 音乐")
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                                .build(),
                        )
                        .build()
                    return Futures.immediateFuture(LibraryResult.ofItem(root, params))
                }

                /**
                 * 2026-12-02（#344）**搜索入口在这里，不是 onPlayFromSearch**。
                 *
                 * media3 里没有独立的 `onPlayFromSearch`：Car+ 的搜索请求会被转换成
                 * 一个带 `RequestMetadata.searchQuery` 的 MediaItem 走 `onSetMediaItems`。
                 * 官方文档写明 legacy 的 `playFromSearch`/`prepareFromSearch` 都映射到这里。
                 */
                override fun onSetMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                    startIndex: Int,
                    startPositionMs: Long,
                ): com.google.common.util.concurrent.ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    // 先处理搜索（带 searchQuery，没有 mediaId）
                    val query = mediaItems.firstOrNull()
                        ?.requestMetadata?.searchQuery
                        ?.trim()
                        .orEmpty()
                    if (query.isNotEmpty()) {
                        carLog("onSetMediaItems 搜索: $query")
                        return com.google.common.util.concurrent.Futures.immediateFuture(
                            MediaSession.MediaItemsWithStartPosition(searchSongs(query), 0, 0L),
                        )
                    }

                    // 2026-12-02（#344）**Car+ 点歌走 playFromMediaId → 这里，
                    // 传进来的 MediaItem 只有 mediaId、没有 LocalConfiguration，也没有 metadata**。
                    //
                    // ## 两个实测问题
                    //
                    // ① 原样返回 → ExoPlayer 的 `createMediaSource` 因
                    //    `localConfiguration == null` 抛 NullPointerException：
                    //    `Attempt to invoke virtual method 'Class Object.getClass()' on a null object reference`
                    //    崩溃栈：gu2.onPlayFromMediaId → rc1.setMediaItems → bo0.createMediaSource。
                    //    → 必须补占位 URI（播放时由 resolve() 换成真直链）。
                    //
                    // ② 只补 URI 还不够（2026-12-02 实测）：
                    //    ```
                    //    车机点歌：title=未知歌曲   LRC长度=905
                    //    手机点歌：title=真的爱你   LRC长度=1002
                    //    ```
                    //    车机那条的 metadata 里**没有标题**，Car+ 拿到「未知歌曲」
                    //    就不渲染歌词区 —— 用户看到「在加载歌词但加载不出来」。
                    //    → 必须从数据库按 mediaId 把标题/歌手/封面/时长补全。
                    val fixed = mediaItems.map { item ->
                        if (item.localConfiguration != null && item.mediaMetadata.title != null) {
                            item
                        } else {
                            val id = item.mediaId
                            val full = runCatching { fullCarItem(id) }.getOrNull()
                            carLog(
                                "onSetMediaItems 补全 id=$id " +
                                    "有URI=${item.localConfiguration != null} " +
                                    "标题=${full?.mediaMetadata?.title}",
                            )
                            full ?: item.buildUpon().setUri("etkn-music://track/$id").build()
                        }
                    }
                    /**
                     * 2026-12-02（#344）**「播放全部」只播第一首**。
                     *
                     * ## 实测
                     *
                     * 用户：「播放全部按钮不是播放整个页，就播放第一个，
                     *        按理来说应该把整页加入播放列表」
                     *
                     * `car_browse.log` 每次都是：
                     * ```
                     * onSetMediaItems 补全 id=item-25100 ...
                     * onSetMediaItems 1 条，补 URI 后 1 条可播   ← 只有 1 条
                     * ```
                     * Car+ 点「播放全部」时**只发一个 mediaId**过来，
                     * 它指望我们把它所在的那一页整批塞进队列。
                     *
                     * ## 补队列
                     *
                     * 用 `lastBrowseParent` 记着上一次浏览的是哪个节点
                     * （歌单 / 我的音乐 / 分组），收到单条时把那一页全都带上，
                     * 起点设成被点的那首。
                     */
                    /**
                     * 2026-12-02（#344）**扩展成功与否用显式标志记录**。
                     *
                     * 原来用 `ordered === fixed` 比引用，扩展后列表内容已变但判断不可靠，
                     * 实测起点算成 `idx=1`（用户点第一首却从第二首开始播）。
                     */
                    var expanded = false
                    var ordered: List<MediaItem> = fixed
                    if (fixed.size == 1) {
                        val one = fixed.first()
                        val more = runCatching { expandToPage(one) }.getOrDefault(emptyList())
                        if (more.size > 1) {
                            carLog("播放全部：单条扩展成 ${more.size} 首（当前=${one.mediaMetadata.title}）")
                            ordered = more
                            expanded = true
                        } else {
                            carLog("播放全部：扩展失败，只播 1 首（${one.mediaMetadata.title}）")
                        }
                    }
                    /**
                     * 2026-12-02（#344）**「播放全部」必须从第一首开始**（用户明确要求）。
                     *
                     * ## 实测（v1.79.60，`car_browse.log`）
                     * ```
                     * 播放全部：起点 idx=90/601      ← 从用户点的那首（第 90 位）开始
                     * ```
                     * 用户原话：「正常第一个播放的就是看到的第一个」。
                     *
                     * `onSetMediaItems` 收到**单条**说明是「播放全部」（Car+ 只发了被点的那首），
                     * 此时队列是我们补的整页，起点就应该是 0 —— 屏幕上第一首。
                     *
                     * 只有 Car+ 一次发来多条（它自己选了多首）时才用它给的 startIndex。
                     */
                    /**
                     * 起点判定：**点的是列表第一首 = 「播放全部」= 从 0 开始**；
                     * 点的是中间某一首 = 单曲播放 = 定位到那首。
                     *
                     * 这样「播放全部」和「点某一首」两种意图都能正确区分。
                     */
                    /**
                     * 2026-12-02（#344）**扩展出整页时，起点必须是 0**。
                     *
                     * ## 实测对比（`car_browse.log`）
                     * ```
                     * 14:05:53  切歌 idx=90/601  id=item-25225   ← 第一次点，顺序错
                     * 14:06:36  切歌 idx=0/601   id=item-25455   ← 第二次点，对
                     * ```
                     * 第一次 Car+ 传的「被点 id」是第 90 位那首，我们据此定位 → 从中间开始播。
                     * 用户口径：「正常第一个播放的就是看到的第一个」。
                     *
                     * 队列既然是**我们补的整页**，起点就只有 0 有意义 —— 屏幕上第一首。
                     * 想从某首开始播，Car+ 走的是单曲播放路径（fixed.size == 1 且扩展失败）。
                     */
                    /**
                     * 2026-12-02（#344）**区分「播放全部」和「点某一首」**。
                     *
                     * ## 用户实测
                     * 「点击想播放的音乐也是跟播放全部按钮一样，从第一个播放。
                     *   相当于所有的播放按钮都变成了全部播放按钮」
                     *
                     * 上一版把起点一律设 0，把单曲播放也弄坏了。
                     *
                     * ## 判定依据
                     * Car+ 点「播放全部」时传过来的 mediaId 是**列表第一首**；
                     * 点某一首时传过来的是那首本身。所以：
                     * ```
                     * clickedId == ordered[0]  → 播放全部 → start = 0
                     * 否则                      → 单曲播放 → start = 那首的下标
                     * ```
                     * 注意必须先**按缓存顺序**判断，不能用 Car+ 给的 startIndex
                     * （它对两种情况都给 UNSET）。
                     */
                    val clickedId = fixed.first().mediaId
                    val firstServerId = ordered.firstOrNull()?.mediaId
                    val realStart = if (expanded) {
                        if (clickedId == firstServerId) {
                            0
                        } else {
                            val idx = ordered.indexOfFirst { it.mediaId == clickedId }
                            if (idx < 0) 0 else idx
                        }
                    } else {
                        if (startIndex == androidx.media3.common.C.INDEX_UNSET) 0 else startIndex
                    }
                    carLog("播放全部/单曲 判定：clicked=$clickedId 首位=$firstServerId start=$realStart")
                    carLog("播放全部：起点 idx=$realStart/${ordered.size}")
                    carLog("onSetMediaItems ${ordered.size} 条，补 URI 后 ${ordered.count { it.localConfiguration != null }} 条可播")
                    /**
                     * 2026-12-02（#344）**这里只返回完整队列，不要自己再 play()**。
                     *
                     * ## 实测（v1.79.47，车机点「播放全部」）
                     *
                     * ```
                     * 11:46:31  改为走 App 队列：461 首 start=0
                     * 11:46:31  切歌 idx=0/461      ← play() 装好了 461 首
                     * 11:46:32  切歌 idx=0/0        ← 被清空
                     * 11:46:32  切歌 idx=0/1        ← 又变成 1 首
                     * ```
                     *
                     * 原因：media3 在回调返回**之后**还会用返回值再 `setMediaItems` 一次。
                     * 我们返回空列表 → media3 用它自己那条单曲设置 → 461 首被冲掉。
                     * 而 `play()` 已经在同一时刻设过一次，两次互相覆盖。
                     *
                     * ## 正确做法
                     *
                     * **只返回完整队列**，让 media3 设这一次就够。
                     * 之前（1.79.46）走的就是这条路，日志显示播放器确实是 461 首
                     * （`idx=0/461`、`idx=245/461`），说明队列没问题；
                     * 只是 Car+ 的 legacy `getQueue()` 显示不出来（media3 的限制）。
                     *
                     * 所以：
                     * - 队列完整性 → 靠返回值（已验证有效）
                     * - Car+ 显示数量 → media3 legacy 限制，不归这里管
                     */
                    // 把 Item 字段登记回 App 状态，让手机端播放列表也能看到同一批
                    runCatching {
                        adoptCarTracks(ordered)
                    }.onFailure { carLog("adoptCarTracks 失败: $it") }
                    return com.google.common.util.concurrent.Futures.immediateFuture(
                        MediaSession.MediaItemsWithStartPosition(
                            ordered,
                            realStart,
                            startPositionMs,
                        ),
                    )
                }

                /**
                 * 2026-12-02（#344）**传统 playFromMediaId 的默认入口是 onAddMediaItems**。
                 *
                 * 实测崩溃栈（v1.79.38 仍崩）：
                 * ```
                 * NullPointerException: getClass() on a null object reference
                 *   at bo0.createMediaSource
                 *   at rc1.setMediaItems
                 *   at gu2.onPlayFromMediaId     ← Car+ 走的这条
                 *   at android.media.session.MediaSession$CallbackMessageHandler.handleMessage
                 * ```
                 * 且 `onSetMediaItems` 的日志一次都没出现 → media3 没走那个回调。
                 * 传统 `playFromMediaId` 在 media3 里映射到 onAddMediaItems，所以补 URI 放这里。
                 */
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): com.google.common.util.concurrent.ListenableFuture<MutableList<MediaItem>> {
                    val fixed = mediaItems.map { item ->
                        if (item.localConfiguration != null) {
                            item
                        } else {
                            val id = item.mediaId
                            carLog("onAddMediaItems 补 URI: id=$id title=${item.mediaMetadata.title}")
                            item.buildUpon().setUri("etkn-music://track/$id").build()
                        }
                    }.toMutableList()
                    carLog("onAddMediaItems ${mediaItems.size} 条 -> 可播 ${fixed.count { it.localConfiguration != null }} 条")
                    return com.google.common.util.concurrent.Futures.immediateFuture(fixed)
                }

                override fun onGetChildren(
                    session: androidx.media3.session.MediaLibraryService.MediaLibrarySession,
                    browser: MediaSession.ControllerInfo,
                    parentId: String,
                    page: Int,
                    pageSize: Int,
                    params: androidx.media3.session.MediaLibraryService.LibraryParams?,
                ): com.google.common.util.concurrent.ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                    /**
                     * 2026-12-02（#344）**只记录真正的列表节点，不记录歌曲 id**。
                     *
                     * 实测（车机点「播放全部」）：
                     * ```
                     * onGetChildren parent=item-25666     ← Car+ 把每首歌都当节点问一次
                     * onGetChildren parent=item-25609
                     * onGetChildren parent=item-25683     ← lastBrowseParent 被覆盖成歌曲 id
                     * 播放全部：parent=item-25683 没有可用缓存（0 条）  → 只播 1 首
                     * ```
                     * 所以 `item-` 开头的不能记，否则「播放全部」永远找不到列表。
                     *
                     * 清缓存的时机：**只有从别的节点切过来**（真的换了一页）才清，
                     * 同一个节点重复进（Car+ 经常反复问）沿用缓存，
                     * 避免每次重拉全库（601 首要好几秒）。
                     */
                    /**
                     * 2026-12-02（#344）**清缓存的判断放到洗牌那一刻做**。
                     *
                     * 原来在这里清，问题很大：Car+ 点「播放全部」前会再请求一次
                     * 同一个节点（`onGetChildren parent=osm_songs`），
                     * 一清缓存 → 重新洗牌 → 队列顺序就和屏幕上看到的不一样了
                     * （用户实测「好像在进播放列表之前，它又重新打乱排序了一遍」）。
                     *
                     * 现在：这里只记录「当前在哪个节点」，清不清缓存交给
                     * `childrenAsync` 里用「节点名 + TTL」判断，语义更明确。
                     */
                    if (!parentId.startsWith("item-")) {
                        lastBrowseParent = parentId
                    }
                    carLog("onGetChildren parent=$parentId page=$page size=$pageSize")
                    /**
                     * 2026-12-02（#344）**在这里固化「真正发给 Car+ 的那一份」**。
                     *
                     * 之前把 `rememberServed` 写在 `childrenAsync` 内部，
                     * 但真正返回给车机的是这里的 `childrenAsync(parentId)` 结果，
                     * 两者可能不是同一个对象（尤其是磁盘缓存分支）。
                     * 「播放全部」于是拿到另一份顺序 → 永远对不上。
                     *
                     * 现在：**返回值本身**就是固化对象，一一对应，不可能错位。
                     */
                    val served = childrenAsync(parentId)
                    if (!parentId.startsWith("item-") && served.size > 1) {
                        rememberServed(parentId, served)
                    }
                    return Futures.immediateFuture(
                        LibraryResult.ofItemList(served, params),
                    )
                }
            },
        )
            .setSessionActivity(open)
            .setBitmapLoader(bitmaps)
            .build()
        /** 用户口径 #77：交给 WifiExitGuard 在退出前释放，卡片才会立刻消失。 */
        session?.let {
            MusicSessionHolder.attach(it)
            // 2026-11-29（#245）：把 platform token 交给车机歌词的第二条通道
            LyricsBridge.install(this, it)
        }

        /**
         * 用户口径（2026-11-28，#200）**蓝牙耳机唤醒又坏了，这是回归 bug**。
         *
         * 用户原话：
         * ```
         * 「蓝牙耳机唤醒是让你给我删了吗」
         * 「拉起来播放」（App 完全退出后，按耳机键要能拉起并播放）
         * 「本来就是这样的啊设置好了都，这个功能之前的版本是好使的，
         *   不知道哪个版本开始就不好使了」
         * ```
         *
         * ## 回归点（git 查到的，不是猜）
         *
         * `b1832b3`「refactor: 删代码，不打补丁」（11-27）把
         * **MusicService.kt 从 853 行砍到 93 行**，同时删掉了这三段：
         * ```kotlin
         * // ① session 建好后，同步把 remembered 的 MediaItem 塞进 player
         * if (mem != null && player.mediaItemCount == 0) {
         *     player.setMediaItem(resumeMediaItem(mem))
         * }
         * // ② 监听 remembered，一拿到也装进 player
         * // ③ runCatching { player.prepare() } 触发一次 Session 状态同步
         * ```
         * 这几段是**专门为「App 不在前台时蓝牙按键能认到」**写的，
         * 当时代码注释里就记着实机日志：
         * ```
         * OplusMediaControlService: D players is empty
         * ```
         * 也就是说：player 里没有 MediaItem → ColorOS 判定 players 为空
         * → 把会话踢出媒体栈 → 蓝牙按键没有接收者 → 按了没反应。
         *
         * ## 现在只恢复最小的一块
         *
         * 不整段恢复（当时删它是因为「代码套重了」），只补这一步：
         * ```
         * Session 建好 → player 是空的但磁盘有记忆 → 同步塞一首进去
         * ```
         * 目的只有一个：让 ColorOS 的媒体栈里始终有一个有内容的会话，
         * 蓝牙按键才找得到落点，才能把 App 拉起来播放。
         *
         * 不动 `restoreForResumption()`（真正的续播解析）、
         * 不动 `MediaLibraryService`、不动 `onPlaybackResumption`。
         */
        runCatching {
            val player = graph.music.player
            val mem = graph.music.remembered.value
            if (mem != null && player.mediaItemCount == 0) {
                val item = graph.music.resumeMediaItem(mem)
                /**
                 * 2026-12-03（#370）**预装时就带上记忆位置**。
                 *
                 * 原来 `setMediaItem(item)` 不带位置，播放器默认停在 0。
                 * 冷启动点播放时 `prepare()+play()` 会从 0 秒出声，
                 * 几百毫秒后 `restoreForResumption()` 再 seek 到记忆位置
                 * —— 耳朵先听到 0 秒再跳，同时触发一次位置不连续事件，
                 * 卡片也跟着重绘。
                 *
                 * 直接用 `setMediaItem(item, startPositionMs)` 一次性定位到位。
                 */
                player.setMediaItem(item, mem.positionMs.coerceAtLeast(0L))
                /**
                 * 2026-12-01（#343）**冷启动点播放"抽一下"的最后一块拼图**。
                 *
                 * ## 日志铁证（v1.79.26，平板 OPD2515）
                 *
                 * ```
                 * 37.124  Session 建立后预装 MediaItem：count=1
                 * 37.125  LoadTask: IllegalStateException: 未登录   ← prepare 触发加载
                 * 37.129  Playback error: Source error              ← 占位 URL 播不了
                 * 37.849  （resumeRemembered 被跳过 setMediaItems）
                 * 37.565  restore: 真直链已装入，prepare
                 * 38.048  AudioTrack start(12185)                   ← 这才出声
                 * ```
                 *
                 * ## 为什么会抽
                 *
                 * `resumeMediaItem()` 给的是**占位 URI** `etkn-music://track/<id>`，
                 * 真直链要等 `resolve()` 才换。这里提前 `prepare()`，播放器立刻去加载
                 * 占位 URI → `未登录` → `Source error`。状态栏先看到"准备播放"，
                 * 紧接着报错退出 → 用户看到闪一下。
                 *
                 * ## 修法
                 *
                 * **只 `setMediaItem` 不 `prepare`**。metadata（歌名/歌手/时长/封面）
                 * 在 `setMediaItem` 之后就能推给系统，卡片照样亮、蓝牙照样认得；
                 * 真正的播放交给 `restoreForResumption()` 用真直链 prepare。
                 *
                 * 这样冷启动全程不会再有"占位 URL 加载失败"的错误一闪。
                 */
                android.util.Log.i(
                    "ETKN-Music",
                    "Session 建立后预装 MediaItem（只设元数据，不 prepare）：${mem.name} count=${player.mediaItemCount}",
                )
            }
        }.onFailure { android.util.Log.w("ETKN-Music", "预装 MediaItem 失败", it) }

        /**
         * 用户口径（#174）**服务一起来就把媒体卡片建出来**，不等播放。
         *
         * 会话刚建好时 `currentMediaItem` 可能还是 null（队列要等
         * `restoreForResumption()` 异步解析真实直链后才填上），
         * 所以这里先试一次，再挂一个观察者：队列一有内容立刻出卡片。
         */
        updateMediaCard()
        graph.music.player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 2026-12-02（#344）车机播放列表要能定位当前歌 —— 打日志确认索引对得上
                runCatching {
                    val p = graph.music.player
                    carLog(
                        "切歌 idx=${p.currentMediaItemIndex}/${p.mediaItemCount} " +
                            "id=${mediaItem?.mediaId} reason=$reason",
                    )
                }
                updateMediaCard()
            }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updateMediaCard()
            }
        })

        /**
         * 用户口径（#74 修正）**监听也要挂在 Service 上**。
         *
         * 用户实测「WiFi 断掉，关闭 APP 不好使」。
         * 只挂在 Application 上不够 —— App 切后台久一点，或被系统回收，
         * ConnectivityManager 的进程内回调就没人响应了。
         * MusicService 是前台服务（MediaSessionService），播放期间一定活着，
         * 在这里再挂一份，断开时一定能收到。
         * （WifiExitGuard.start 内部会先 stop 旧的，重复调用安全。）
         */
        runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(1_000L) {
                    applicationContext.graph.settings.flow.first().wifiExitEnabled
                } ?: false
            }
        }.getOrDefault(false).let { on ->
            if (on) {
                runCatching { WifiExitGuard.start(applicationContext) }
                android.util.Log.i("ETKN-WifiExit", "Service 侧监听已启动=$on")
            }
        }
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo,
    ): androidx.media3.session.MediaLibraryService.MediaLibrarySession? = session


    /**
     * 2026-12-02（#344）**Car+ 调试落盘**。
     *
     * ColorOS 的 main log buffer 只有 256 KiB，车机一操作就冲掉，
     * `logcat | grep ETKN-Car` 经常什么都抓不到（实测进程活了 29 分钟、日志一条没有）。
     * 同时写一份到外部私有目录 `car_browse.log`，用 `adb pull` 或文件管理直接看。
     */
    private fun carLog(msg: String) {
        android.util.Log.i("ETKN-Car", msg)
        runCatching {
            val f = java.io.File(getExternalFilesDir(null), "car_browse.log")
            f.appendText(
                java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()) + " " + msg + "\n",
            )
        }
    }

    /**
     * 2026-12-02（#344）**已下发给 Car+ 的那一页**（用户屏幕上看到的就是它）。
     *
     * ## 为什么必须单独存
     *
     * 实测「播放全部」顺序不对的根因：
     * ```
     * ① 进页面 → 缓存洗牌 A → 返回 A（界面显示 A）
     * ② 后台 kickMyMusicRefresh 又洗了一次 → myMusicCache = B
     * ③ 点播放全部 → expandToPage 读 myMusicCache = B ≠ 界面 A
     * ```
     * 所以队列顺序永远和屏幕上不一样。
     *
     * 现在把「真正下发出去的那一份」固化在这里，`expandToPage` 只认它，
     * 后台刷新只更新 `myMusicCache`（下一次浏览用），绝不覆盖这里。
     */
    @Volatile
    private var carServedPage: ImmutableList<MediaItem>? = null

    @Volatile
    private var carServedParent: String? = null

    /** 这份下发页面属于哪个节点。 */
    private fun rememberServed(parent: String, page: ImmutableList<MediaItem>) {
        carServedParent = parent
        carServedPage = page
        carLog("下发页面固化 parent=$parent ${page.size} 条")
    }

    /** 后台刷新「我的音乐」全库 + 洗牌，不挡响应路径。 */
    @Volatile
    private var myMusicRefreshing = false

    private fun kickMyMusicRefresh() {
        if (myMusicRefreshing) return
        myMusicRefreshing = true
        val graph = applicationContext.graph
        Thread {
            runCatching {
                val urls = graph.sessions.current?.let { graph.images(it) }
                val all = mutableListOf<xyz.etkn.mobile.data.model.Item>()
                var startIdx = 0
                while (all.size < 5000) {
                    val p = kotlinx.coroutines.runBlocking {
                        graph.api.musicList("", "songs", "", startIdx, 200)
                    }
                    if (p.items.isEmpty()) break
                    all += p.items
                    startIdx += p.items.size
                    if (p.items.size < 200) break
                }
                if (all.isEmpty()) return@runCatching
                /**
                 * 2026-12-02（#344）**已经有磁盘缓存时，后台刷新绝不再洗牌、不重写磁盘**。
                 *
                 * ## 用户实测
                 * 「第二次再点全部播放，他就是按照看到的顺序播放」
                 *
                 * 说明第 1 次和第 2 次拿到的顺序不同：第 1 次下发 A，
                 * 但同一秒 `kickMyMusicRefresh` 洗出 B 覆盖了磁盘和 `myMusicCache`；
                 * 第 2 次读磁盘就是 B，于是「屏幕 = B，队列 = B」对上了。
                 *
                 * 正确语义：**磁盘里的顺序就是唯一权威**，只有它不存在时才洗。
                 * 「每次打开都随机」由 TTL 过期后清磁盘来实现，不靠每次刷新重洗。
                 */
                /**
                 * 2026-12-02（#344）**只要磁盘里有顺序，后台就彻底不动**（既不洗也不写）。
                 *
                 * 首次路径已经把「下发给车机的那一套」写进磁盘了，
                 * 这里再洗一套就必然和屏幕不一致（只有缓存空的冷启动才暴露，用户已复现）。
                 */
                val hasDisk = runCatching {
                    xyz.etkn.mobile.music.MusicListCache.read(applicationContext, "", "songs")
                }.getOrNull()?.isNotEmpty() == true
                if (hasDisk) {
                    carLog("我的音乐：磁盘已有固定顺序，后台不动（${all.size} 首）")
                    return@runCatching
                }
                val shuffledForDisk = all.shuffled()
                runCatching {
                    xyz.etkn.mobile.music.MusicListCache.write(applicationContext, "", "songs", shuffledForDisk)
                }
                /**
                 * 2026-12-02（#344）**缓存只建一次，之后只做「顺序追加」**。
                 *
                 * 用户反复反馈「播放全部不是按看到的顺序」——因为这里每次刷新
                 * 都 `all.shuffled()` 换一套顺序，而界面用的是上一次的。
                 *
                 * 现在：已有缓存时，只在后面追加新出现的歌（老歌保持原位），
                 * 顺序对用户而言是稳定的；只有缓存为空（首次）才洗牌。
                 */
                /**
                 * 2026-12-02（#344）**缓存存活期间绝不重排**。
                 *
                 * 用户反复反馈「播放全部不是按看到的顺序」——根因就是这里
                 * 每次刷新都 `all.shuffled()` 换一套顺序，界面用的却是上一次的。
                 *
                 * 现在：缓存非空 = 直接跳过（顺序就是屏幕上那一套）；
                 * 只有缓存为空（首次/清过数据）才洗牌。
                 * 「每次打开都随机」由 TTL 过期后清空 myMusicCache 来保证。
                 */
                if (!myMusicCache.isNullOrEmpty()) {
                    carLog("我的音乐：已有序，跳过重排（${all.size} 首）")
                    return@runCatching
                }
                val rebuilt = shuffledForDisk
                    .mapNotNull { it2 -> runCatching { graph.music.carItem(it2, urls) }.getOrNull() }
                myMusicCache = ImmutableList.copyOf(rebuilt)
                myMusicCacheAt = System.currentTimeMillis()
                myMusicShuffledAt = System.currentTimeMillis()
                carLog("我的音乐：首次洗牌 ${rebuilt.size} 条")
            }.onFailure { carLog("我的音乐后台刷新失败: $it") }
            myMusicRefreshing = false
        }.apply { isDaemon = true }.start()
    }

    /**
     * 2026-12-02（#344）**把车机送来的队列登记进 App 状态**。
     *
     * 只登记、不播放 —— 播放由 media3 用 `onSetMediaItems` 的返回值完成。
     * 登记的目的是让手机端播放列表能看到同一批歌（两边同步）。
     */
    private fun adoptCarTracks(mediaItems: List<MediaItem>) {
        val music = applicationContext.graph.music
        mediaItems.forEach { mi ->
            runCatching { music.carItemToTrack(mi) }
        }
    }

    /** 2026-12-02（#344）上一次浏览的节点 id，用于「播放全部」补队列。 */
    @Volatile
    private var lastBrowseParent: String? = null

    /**
     * 2026-12-02（#344）「我的音乐」随机结果的缓存。
     *
     * 随机列表必须稳定：Car+ 点「播放全部」后会再调一次 `childrenAsync`
     * 来补队列，如果每次重新洗牌，目标歌就不在新列表里，扩展必然失败。
     */
    @Volatile
    private var myMusicCache: ImmutableList<MediaItem>? = null

    /** 缓存的建立时间。超过 [SHUFFLE_TTL_MS] 视为新一次浏览，重新洗牌。 */
    @Volatile
    private var myMusicCacheAt: Long = 0L

    /**
     * 2026-12-02（#344）「我的音乐」上一次真正洗牌的时间。
     *
     * 和 `myMusicCacheAt` 的区别：后台补全也会更新后者，
     * 但「什么时候该重新洗牌」只看这个，避免补全把 TTL 续命。
     */
    @Volatile
    private var myMusicShuffledAt: Long = 0L

    /** 2026-12-02（#344）歌单随机结果缓存，理由同上。 */
    private val playlistCache = java.util.concurrent.ConcurrentHashMap<String, ImmutableList<MediaItem>>()

    /** 歌单缓存时间戳。 */
    private val playlistCacheAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * 随机列表缓存 10 秒。
     *
     * 用户口径：「我就是要每次打开都随机」。
     * 缓存只为让同一次浏览（列列表 → 点播放全部）内顺序稳定，
     * 超时后重新洗牌，所以下次打开一定会变。
     */
    /**
     * 随机列表缓存时长。
     *
     * 2026-12-02（#344）从 10 秒放宽到 5 分钟：用户可能翻看一会儿再点「播放全部」，
     * 10 秒太短会让队列顺序和界面不一致（用户实测「加入播放队列时候好像又随机了一下」）。
     *
     * 5 分钟内重新进入同一节点仍然是同一顺序；超过就重新洗牌，
     * 满足「每次打开都随机」。
     */
    private val SHUFFLE_TTL_MS = 300_000L

    /**
     * 2026-12-02（#344）**把单条扩展成整页**。
     *
     * Car+ 点「播放全部」只发一个 mediaId，指望我们把它所在的整页塞进队列。
     * 这里按 `lastBrowseParent` 重新拉一遍那个节点，找到目标歌的位置，
     * 把整页都返回。
     */
    private fun expandToPage(target: MediaItem): List<MediaItem> {
        val parent = lastBrowseParent
        if (parent.isNullOrBlank()) {
            carLog("播放全部：lastBrowseParent 为空，无法扩展")
            return emptyList()
        }
        /**
         * 2026-12-02（#344）**这里绝对不能调 `childrenAsync()`**。
         *
         * ## 用户实测
         *
         * 「歌单里面点击全部播放…但是问题是他不是按照当前看到的歌顺序加入到播放队列，
         *   加入播放队列时候好像又随机了一下」
         *
         * 原因就是这里：`childrenAsync(parent)` 会**重新洗牌**，
         * 拿到的是另一个随机顺序，跟用户屏幕上看到的不一样。
         * 而且目标歌可能不在新列表里 → 扩展失败 → 只播 1 首
         * （首页「播放全部」只播第一首就是这个）。
         *
         * ## 正确做法
         *
         * 只用**浏览时真正返回给 Car+ 的那份列表**（缓存），
         * 保证队列顺序 ≡ 用户看到的顺序。
         */
        /**
         * 2026-12-02（#344）**优先用「已下发页面」**。
         *
         * `myMusicCache` 会被后台刷新覆盖（换了一批随机顺序），
         * 而 `carServedPage` 恒定是用户屏幕上看到的那一份。
         */
        /**
         * 2026-12-02（#344）**优先用「最近一次下发给 Car+ 的那一份」，不要求 parent 完全相等**。
         *
         * ## 实测（用户反馈）
         * 「必须点两次全部播放，列表才正常」「第一次顺序不对」
         *
         * 原因：第一次点的时候 `carServedParent` 可能还停在别的节点
         * （Car+ 点播放前会再问一次别的列表），`== parent` 匹配失败 →
         * 落到 `myMusicCache` 分支 → 那份被后台刷新换过顺序 → 队列不对。
         * 第二次点的时候 parent 才对齐 → 正常。
         *
         * 现在：只要「最近下发的那一份」里**确实包含目标歌**，就用它，
         * 不再挑剔 parent 字符串。顺序天然 = 用户屏幕上那一份。
         */
        val servedHit = carServedPage?.takeIf { page ->
            page.isNotEmpty() && page.any { it.mediaId == target.mediaId }
        }
        val cached: ImmutableList<MediaItem>? = if (servedHit != null) {
            carLog("播放全部：用最近下发页面 ${servedHit.size} 条（parent=${carServedParent ?: "-"}）")
            servedHit
        } else {
            when {
                parent.startsWith("pl:") -> playlistCache[parent.substringAfter(':')]
                parent == NODE_SONGS || parent == "recommend" || parent == "我的音乐" -> myMusicCache
                else -> null
            }
        }
        if (cached != null && cached.size > 1 && cached.any { it.mediaId == target.mediaId }) {
            carLog(
                "播放全部：parent=$parent 用缓存 ${cached.size} 条（首3=${cached.take(3).map { it.mediaMetadata.title }}）",
            )
            return cached
        }

        /**
         * 2026-12-02（#344）**目标歌不在缓存里 → 现场把整页拉全**。
         *
         * ## 实测（`car_browse.log`）
         * ```
         * 播放全部：parent=pl:1 缓存 200 条里没有 item-25445
         * onSetMediaItems 1 条  → 只播 1 首
         * ```
         * 歌单 `pl:1` 有 461 首，缓存只存了首屏 200 条，
         * 用户点的是第 250 首 → 直接放弃 → 退回只播 1 首。
         *
         * 「首屏先给 200 首」和「播放全部要整页」天生冲突，
         * 这里以「必须包含目标歌」为准：缓存不够就拉全，顺序沿用缓存的相对次序。
         */
        carLog("播放全部：parent=$parent 缓存缺 ${target.mediaId}（缓存 ${cached?.size ?: 0} 条），拉全页")
        val full = pullWholeList(parent)
        if (full.size <= 1) {
            carLog("播放全部：整页拉取失败（${full.size} 条）")
            return emptyList()
        }
        if (full.none { it.mediaId == target.mediaId }) {
            carLog("播放全部：整页 ${full.size} 条里仍无 ${target.mediaId}")
            return emptyList()
        }
        // 拉回来的整页回写缓存，下次直接用
        if (parent.startsWith("pl:")) {
            playlistCache[parent.substringAfter(':')] = full
            playlistCacheAt[parent.substringAfter(':')] = System.currentTimeMillis()
        } else {
            myMusicCache = full
            myMusicCacheAt = System.currentTimeMillis()
        }
        carLog("播放全部：parent=$parent 整页 ${full.size} 条（首3=${full.take(3).map { it.mediaMetadata.title }}）")
        return full
    }

    /**
     * 2026-12-02（#344）**按节点把整页拉全**（`expandToPage` 缓存不足时兜底）。
     *
     * 顺序规则：**已经下发过的歌保持原相对次序在前**，新增的接在后面。
     * 这样队列和用户屏幕上的顺序一致，不会又「随机了一下」。
     */
    private fun pullWholeList(parent: String): ImmutableList<MediaItem> {
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        val tab = if (parent.startsWith("pl:")) "playlists" else "songs"
        val key = if (parent.startsWith("pl:")) parent.substringAfter(':') else ""
        val all = mutableListOf<xyz.etkn.mobile.data.model.Item>()
        var start = 0
        while (all.size < 5000) {
            val p = kotlinx.coroutines.runBlocking {
                graph.api.musicList("", tab, key, start, 200)
            }
            if (p.items.isEmpty()) break
            all += p.items
            start += p.items.size
            if (p.items.size < 200) break
        }
        if (all.isEmpty()) return ImmutableList.of()

        // 已有下发顺序 = 基准；新歌接在尾部
        val servedIds = (carServedPage ?: ImmutableList.of()).map { it.mediaId }.toMutableList()
        val byId = all.associateBy { "item-${it.id}" }
        val ordered = mutableListOf<xyz.etkn.mobile.data.model.Item>()
        val used = hashSetOf<String>()
        for (mid in servedIds) {
            val it2 = byId[mid] ?: continue
            if (used.add(mid)) ordered += it2
        }
        for (it2 in all) if (used.add("item-${it2.id}")) ordered += it2

        return ImmutableList.copyOf(
            ordered.mapNotNull { runCatching { graph.music.carItem(it, urls) }.getOrNull() },
        )
    }

    /**
     * 2026-12-02（#344）**按 mediaId 把完整条目查回来**。
     *
     * Car+ 的 `playFromMediaId` 只带一个 mediaId 过来，没有标题/歌手/封面。
     * 直接拿它去播，metadata 就是「未知歌曲」，车机不画歌词区。
     *
     * 这里先用接口把这首歌的详情查出来（`/Items/{id}`），
     * 拿不到就退回浏览列表里的那一条，再拿不到就只给个占位标题。
     */
    private fun fullCarItem(id: String): MediaItem? {
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        // ① 先看 player 队列里有没有现成的（从列表点进来时通常有）
        runCatching {
            val p = graph.music.player
            for (i in 0 until p.mediaItemCount) {
                val it = p.getMediaItemAt(i)
                if (it.mediaId == id && it.mediaMetadata.title != null) return it
            }
        }
        // ② 再问接口要
        val item = kotlinx.coroutines.runBlocking {
            runCatching { graph.api.item(id) }.getOrNull()
        } ?: return null
        return graph.music.carItem(item, urls)
    }

    /** 把 ETKN 的数据组装成 Car+ 要的 MediaItem 列表。 */
    private fun childrenAsync(parentId: String): ImmutableList<MediaItem> = try {
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        /** 拉一页音乐列表并转成 Car+ 的条目。块内阻塞调用在 worker 线程上跑。 */
        fun page(tab: String, limit: Int = 60, shuffle: Boolean = false): ImmutableList<MediaItem> {
            // 2026-12-01（#344）**三个 tab 各有各的键，不能都读 Items**：
            //   songs / artists → Items
            //   playlists       → Playlists
            //   recommended     → Latest / Recent / Frequent（推荐页没有 Items）
            // 实测返回：songs Total=601、artists Total=286、playlists Total=2、recommended 20/12/12。
            val rows: List<xyz.etkn.mobile.data.model.Item> = kotlinx.coroutines.runBlocking {
                when (tab) {
                    "recommended" -> {
                        // 2026-12-02（#344）**首页推荐 = 全库随机歌曲**（用户明确要求）。
                        //
                        // 原来取服务端推荐三组（Latest/Recent/Frequent），但那三组是
                        // 「最新 / 最近播放 / 常听」，内容重复且只覆盖 44 首。
                        // 用户要的是随机听，所以拉全库再打乱。
                        //
                        // 全库 601 首、服务端单页上限 200，所以要翻页。
                        val all = mutableListOf<xyz.etkn.mobile.data.model.Item>()
                        var start = 0
                        while (all.size < 600) {
                            val p = graph.api.musicList("", "songs", "", start, 200)
                            if (p.items.isEmpty()) break
                            all += p.items
                            start += p.items.size
                            if (p.items.size < 200) break
                        }
                        carLog("推荐候选 ${all.size} 首，随机取 $limit")
                        all.shuffled().take(limit)
                    }
                    "playlists" -> graph.api.playlistItems("", limit)
                    else -> {
                        val p = graph.api.musicList("", tab, "", 0, limit)
                        android.util.Log.i(
                            "ETKN-Car",
                            "拉取 $tab: items=${p.items.size} folders=${p.folders.size} total=${p.total}",
                        )
                        p.items + p.folders
                    }
                }
            }
            val songs = rows.mapNotNull { item ->
                runCatching { graph.music.carItem(item, urls) }.getOrNull()
            }
            /**
             * 2026-12-02（#344）**「我的音乐」随机排序**（用户要求）。
             *
             * 用户原话：「这个界面的歌曲能默认让他把我所有的歌随机排序显示吗」
             * 原来按服务端顺序（字母序）出，每次打开都是同一批。
             */
            return ImmutableList.copyOf(if (shuffle) songs.shuffled() else songs)
        }

        when (parentId) {
            // 2026-12-02（#344）**根节点的 4 个格子按 Car+ 的标题匹配来命名**。
            //
            // 反编译 MediaRootV2ImprovedFragment:1390 起：Car+ 拿到 childrenTabs 后，
            // 用 `MediaRecommendViewModel.E(childrenTabs, titles, idKeyword)` 按「标题列表 +
            // id 关键字」去匹配四个格子（RECOMMEND / SECOND_COLUMN / MY_MUSIC / RANK）。
            // 网易云那套配置的 titles 是：["精彩推荐"] / ["我的音乐"] / ["歌单广场"] / 榜单三项。
            // 我们原来叫「推荐/歌曲/歌手/歌单」，四个全对不上 → 第一格永远空。
            //
            // 2026-12-02（#344）**用户要求只留「我的音乐」和「歌单广场」两个板块**。
            // 但 Car+ 的四格是硬编码的，返回几个节点它都按四个槽渲染，
            // 所以把这两个板块**同时占住前两个槽**，后两个槽不返回节点（大概率空着或隐藏）。
            ROOT_ID -> ImmutableList.of(
                folderNode(NODE_SONGS, "我的音乐"),
                folderNode(NODE_PLAYLISTS, "歌单广场"),
            )
            // 2026-12-02（#344）「我的音乐」占第一槽。第一槽 Car+ 认的 id 关键字是
            // `recommend`、标题「精彩推荐」，所以两种写法都认，避免匹配不上变空。
            // 原来单独的 NODE_RECOMMENDED 分支已合并到这里（两者 id 相同会重复分支编译失败）。
            NODE_SONGS, "recommend", "RECOMMEND", "精彩推荐", "推荐", "我的音乐" -> {
                /**
                 * 2026-12-02（#344）**全库随机**（用户明确要求）。
                 *
                 * 用户原话：「首页全部音乐的随机不是全库音乐随机」
                 *
                 * 原来调 `page("songs", shuffle = true)`，但它先取前 60 首
                 * （`musicList("", tab, "", 0, 60)`）再打乱 ——
                 * 永远只在这 60 首里换顺序，全库 601 首大部分根本出不来。
                 *
                 * 现在：翻页把全库拉完，打乱后整批交给车机。
                 */
                /**
                 * 2026-12-02（#344）**随机结果要缓存住**。
                 *
                 * 用户点「播放全部」→ Car+ 只发一个 mediaId → 我们调
                 * `expandToPage()` 重新 `childrenAsync(parent)`。
                 * 如果每次都重新 `shuffled()`，第二次的顺序和第一次完全不同，
                 * 目标歌根本不在新列表里 → 扩展失败 → 退回只播 1 首。
                 *
                 * 所以「我的音乐」这一页的结果缓存在 `myMusicCache`，
                 * 翻页/重进时（`lastBrowseParent` 变化）才重新洗牌。
                 */
                val cached = myMusicCache
                /**
                 * 2026-12-02（#344）**`myMusicShuffledAt == 0` 表示「还没洗过」，不是「过期」。**
                 *
                 * ## 实测（`car_browse.log`，冷启动）
                 * ```
                 * 14:53:43 缓存过期，清内存+磁盘，准备重新随机   ← 0 值被当成过期
                 * 14:53:43 无可用缓存，先返回空，后台拉全库
                 * 14:53:43 缓存过期，清内存+磁盘               ← 第二次请求又清一遍
                 * 14:53:43 无可用缓存，先返回空
                 * ```
                 * 结果：后台刚拉到的缓存被反复清空，列表永远返回空
                 * → 车机一直显示「暂无歌曲」，必须手动点一下才触发重拉。
                 *
                 * `0L` 是「还没建立缓存」的哨兵值，判断为「不新鲜」即可，
                 * 但**绝不能走清缓存分支**（那里会把并发中的后台任务成果清掉）。
                 */
                val fresh = myMusicShuffledAt != 0L &&
                    System.currentTimeMillis() - myMusicShuffledAt < SHUFFLE_TTL_MS
                if (cached != null && cached.size > 1 && fresh) {
                    carLog("我的音乐：命中缓存 ${cached.size} 条")
                    return cached
                }
                // TTL 过期 = 新一次浏览，旧的下发页面必须一起作废，否则「播放全部」会用上一轮的顺序
                /**
                 * TTL 过期 = 「每次打开都随机」的兑现点：
                 * 必须**连磁盘一起清掉**，否则下次进来又读到旧顺序，永远不换。
                 */
                // 只有「曾经建立过缓存且已过期」才清理；0L 是初始值，跳过
                if (!fresh && myMusicShuffledAt != 0L) {
                    carServedPage = null
                    carServedParent = null
                    myMusicCache = null
                    runCatching {
                        xyz.etkn.mobile.music.MusicListCache.clear(applicationContext, "", "songs")
                    }
                    carLog("我的音乐：缓存过期，清内存+磁盘，准备重新随机")
                }
                /**
                 * 2026-12-02（#344）**先拉全库，再随机，先返回前 60 条**。
                 *
                 * 用户原话：
                 * 「首页的列表随机显示这个有问题，还是应该把所有的全加载之后再随机，
                 *   先加载60个，好像大部分全是之前排序的前60个」
                 *
                 * 之前是「先取前 200 首 → 洗牌」，所以永远是字母序靠前的歌在轮换，
                 * 全库 601 首里后 400 首根本出不来。
                 *
                 * 现在：翻页拉完整个库 → 洗牌 → 先返回 60 条让界面立刻出来，
                 * 剩下的 541 条在后台补进缓存（下次进来就是完整的随机序列）。
                 */
                /**
                 * 2026-12-02（#344）**冷启动不再同步等全库**（用户要「转圈快」）。
                 *
                 * ## 实测时间线（冷启动，`/tmp/spin2.log`）
                 *
                 * ```
                 * 12:57:17  onGetChildren(parent=recommend)   ← Car+ 来要数据，转圈开始
                 * 12:57:17  我的音乐：开始拉全库
                 * 12:57:19  全库 601 首，开始随机              ← 卡了 2 秒
                 * 12:57:19  返回 60 条                        ← 转圈才消失
                 * ```
                 *
                 * 这 2 秒就是两个转圈一直转的原因。
                 *
                 * ## 新策略
                 *
                 * ```
                 * ① 内存缓存命中        → 立刻返回（0ms）
                 * ② 磁盘缓存有内容      → 立刻返回上次的顺序（几十 ms）
                 * ③ 都没有              → 先返回空，后台拉；拉完写缓存，下次进来就有了
                 * ```
                 * 后台拉全库 + 洗牌始终跑，但**不再挡在响应路径上**。
                 */
                val disk = runCatching {
                    xyz.etkn.mobile.music.MusicListCache.read(applicationContext, "", "songs")
                }.getOrNull()
                if (!disk.isNullOrEmpty()) {
                    val urls2 = graph.sessions.current?.let(graph::images)
                    /**
                     * 2026-12-02（#344）**磁盘缓存不再洗牌，原样用**。
                     *
                     * ## 实测（v1.79.57，`car_browse.log`）
                     * ```
                     * 13:43:38  下发页面固化 601 条       ← 第 1 次请求
                     * 13:43:39  缓存过期，作废下发页面     ← 被作废
                     * 13:43:39  下发页面固化 601 条       ← 第 2 次请求（另一套顺序）
                     * ```
                     * Car+ 1 秒内请求两次，`disk.shuffled()` 两次洗出不同结果 →
                     * 界面用第 1 套、播放用第 2 套 → **永远对不上**。
                     *
                     * 磁盘里存的就该是「一次洗好后固定下来」的顺序，
                     * 每次读出来原样用，要做新随机交给 TTL 过期后的后台刷新。
                     */
                    val fromDisk = disk
                        .mapNotNull { it2 -> runCatching { graph.music.carItem(it2, urls2) }.getOrNull() }
                    if (fromDisk.size > 1) {
                        myMusicCache = ImmutableList.copyOf(fromDisk)
                        myMusicCacheAt = System.currentTimeMillis()
                        /**
                         * **必须同时置 `myMusicShuffledAt`**，否则是 0：
                         * 下一次请求算 `now - 0 > TTL` → 判定「缓存过期」→
                         * 把刚固化的下发页面作废 → Car+ 两次请求拿到两套顺序。
                         */
                        myMusicShuffledAt = System.currentTimeMillis()
                        carLog("我的音乐：磁盘缓存 ${fromDisk.size} 条，立刻返回（不阻塞）")
                        // 后台刷新只更新 myMusicCache，**不动 carServedPage**
                        kickMyMusicRefresh()
                        return ImmutableList.copyOf(fromDisk)
                    }
                }

                /**
                 * 2026-12-02（#344）**没有缓存时必须同步拉，不能返回空**。
                 *
                 * ## 用户实测
                 * 「我要是不点击屏幕她就一直显示暂无歌曲」
                 *
                 * 之前这里返回 `ImmutableList.of()`，指望后台拉完 Car+ 会自己刷新——
                 * 但 Car+ 拿到空列表就画「暂无歌曲」，**我们没有任何接口能通知它重拉**，
                 * 用户必须手动点一下屏幕才会重新请求。
                 *
                 * 宁可这一次多等 1~2 秒，也要给到真实数据。
                 * 只有拉取失败（网络异常）才返回空。
                 */
                carLog("我的音乐：无缓存，同步拉首屏（宁可等 1 次请求，也不给空）")
                val graphNow = applicationContext.graph
                val urlsNow = graphNow.sessions.current?.let(graphNow::images)
                // 只读第一页（200 首，一次请求几百毫秒），够画满屏幕；全库交给后台
                val page1 = kotlinx.coroutines.runBlocking {
                    runCatching { graphNow.api.musicList("", "songs", "", 0, 200) }.getOrNull()
                }
                val firstItems = page1?.items.orEmpty()
                if (firstItems.isEmpty()) {
                    carLog("我的音乐：首屏拉取失败，返回空")
                    kickMyMusicRefresh()
                    return ImmutableList.of()
                }
                /**
                 * 2026-12-02（#344）**首次下发的顺序必须原样落盘，不能交给后台重新洗。**
                 *
                 * ## 用户实测（缓存为空的冷启动才会复现）
                 * ```
                 * ① 这里 firstItems.shuffled() → A，下发给车机（屏幕显示 A）
                 * ② 没写盘；kickMyMusicRefresh 里 all.shuffled() → B，写进磁盘
                 * ③ 用户点「播放全部」→ 匹配到 A，但后台已把 myMusicCache 换成 B
                 * ④ 第二次进页面：读磁盘 = B → 「屏幕上 B，队列 B」对上了
                 * ```
                 * 所以只有第一次错。修法：**A 就是权威顺序，立刻写盘并置时间戳**，
                 * 后台刷新读到已有磁盘就直接返回，不再洗第二套。
                 */
                val orderedFirst = firstItems.shuffled()
                runCatching {
                    xyz.etkn.mobile.music.MusicListCache.write(
                        applicationContext, "", "songs", orderedFirst,
                    )
                }
                val built = orderedFirst
                    .mapNotNull { it2 -> runCatching { graphNow.music.carItem(it2, urlsNow) }.getOrNull() }
                myMusicCache = ImmutableList.copyOf(built)
                myMusicCacheAt = System.currentTimeMillis()
                myMusicShuffledAt = System.currentTimeMillis()
                carLog("我的音乐：首屏 ${built.size} 条下发并落盘（顺序即权威）")
                carServedPage = ImmutableList.copyOf(built)
                carServedParent = parentId
                ImmutableList.copyOf(built)
            }
            NODE_ARTISTS -> {
                // 2026-12-02（#344）**歌手 / 歌单两栏改成真正的分组，不再直接铺歌**。
                //
                // ETKN 没有 MusicArtist / MusicAlbum 类型（实测 `IncludeItemTypes=MusicArtist`
                // 返回 TotalRecordCount=0），全库音乐都是扁平的 `Type=Audio`。所以只能
                // 从歌曲里按歌手/专辑名聚合出可展开的文件夹节点。
                //
                // 不这样做的话，Car+ 拿到的就是一列歌 → 顶部自动加「播放全部」按钮
                // （用户明确不要：歌手和歌单都是分组，不是播放列表）。
                val rows = kotlinx.coroutines.runBlocking {
                    graph.api.musicList("", "artists", "", 0, 200).items
                }
                val byArtist = rows.groupBy { it.artistLine.ifEmpty { it.name } }
                    .entries.sortedBy { it.key.lowercase() }
                    .map { (artist, songs) ->
                        // 用该歌手第一首歌的封面当分组封面
                        val cover = urls?.music(songs.first(), 512)?.let(android.net.Uri::parse)
                        groupNode("artist:${songs.first().id}", artist, songs.size, cover)
                    }
                carLog("歌手分组 -> ${byArtist.size} 组")
                ImmutableList.copyOf(byArtist)
            }
            NODE_PLAYLISTS -> {
                // 2026-12-02（#344）**歌单用真实的 Playlists 列表 + 数字 key 展开**。
                //
                // 之前误判「服务端没接口」：我拿歌单**名字**去试 `Key=xue` 只捞到 3 条模糊匹配，
                // 就下了结论。实际 `Key` 是歌单的数字 id：
                // `Tab=playlists&Key=1` → TotalRecordCount=461，歌曲正常返回。
                // App 内点歌单走的就是 `MusicListRoute(..., tab="playlists", key=list.key, ...)`。
                val lists = kotlinx.coroutines.runBlocking { graph.api.playlists("") }
                carLog("歌单列表 -> ${lists.size} 个")
                // 2026-12-02（#344）歌单封面：拿该歌单第一首的封面。
                // 歌单本身没有图片字段，服务端只给 Key/Name/Count。
                ImmutableList.copyOf(
                    lists.map { pl ->
                        val cover = runCatching {
                            val first = kotlinx.coroutines.runBlocking {
                                graph.api.musicList("", "playlists", pl.key, 0, 1)
                            }.items.firstOrNull()
                            first?.let { urls?.music(it, 512) }?.let(android.net.Uri::parse)
                        }.getOrNull()
                        groupNode("pl:${pl.key}", pl.name, pl.count, cover)
                    },
                )
            }
            // 分组节点展开：
            //   `pl:<key>`     → 该歌单内的歌（真实服务端歌单）
            //   `artist:<id>`  → 同歌手的歌（本地按名聚合）
            else -> if (parentId.startsWith("pl:")) {
                val key = parentId.substringAfter(':')
                carLog("展开歌单 key=$key")
                pagePlaylist(key)
            } else if (parentId.startsWith("artist:")) {
                val seed = parentId.substringAfter(':')
                carLog("展开歌手 $parentId")
                pageOfSeed(seed, true)
            } else {
                ImmutableList.of()
            }
        }
    } catch (e: Throwable) {
        carLog("childrenAsync($parentId) 失败: ${e}")
        ImmutableList.of()
    }

    /** 一个可点进去的节点（推荐/歌曲/歌手/歌单）。 */
    private fun folderNode(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setTitle(title)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    /**
     * 2026-12-02（#344）**歌手 / 专辑分组节点**。
     *
     * 带 `MediaMetadata.MEDIA_TYPE_FOLDER_MIXED` + `IsPlayable=false`，
     * Car+ 会把它渲染成可点进去的条目，顶部**不会**出现「播放全部」——
     * 那个按钮只在返回的是「一列可播放歌曲」时出现（用户明确要求歌手/歌单两栏不要）。
     */
    private fun groupNode(
        id: String,
        title: String,
        count: Int,
        artwork: android.net.Uri? = null,
    ): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setTitle(title)
                .setSubtitle("$count 首")
                // 2026-12-02（#344）**分组也要有封面**：用户反馈「歌手和歌单不显示图了」。
                // 原来没设 ArtworkUri，Car+ 就只能画一个占位灰框。
                .setArtworkUri(artwork)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    /**
     * 2026-12-02（#344）**Car+ 搜索**。
     *
     * 走服务端搜索接口，命中后转成可播条目（带占位 URI，播放时由 resolve() 换直链）。
     */
    private fun searchSongs(query: String): MutableList<MediaItem> = try {
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        val page = kotlinx.coroutines.runBlocking {
            graph.api.musicList("", "songs", query, 0, 50)
        }
        val out = page.items.mapNotNull { runCatching { graph.music.carItem(it, urls) }.getOrNull() }
        carLog("搜索「$query」-> ${out.size} 首")
        out.toMutableList()
    } catch (e: Throwable) {
        carLog("searchSongs($query) 失败: ${e}")
        mutableListOf()
    }

    /**
     * 2026-12-02（#344）**展开一个服务端歌单**。
     *
     * `Key` 是歌单的数字 id（`Playlists` 数组里的 `Key` 字段），不是名字。
     * 实测 `Tab=playlists&Key=1` → TotalRecordCount=461。
     * 名字当 Key 传只会命中 3 条模糊匹配（那是搜索语义）。
     */
    private fun pagePlaylist(key: String): ImmutableList<MediaItem> = try {
        // 随机结果必须稳定：Car+「播放全部」会再调一次来补队列
        val hit = playlistCache[key]
        val hitFresh = System.currentTimeMillis() - (playlistCacheAt[key] ?: 0L) < SHUFFLE_TTL_MS
        if (hit != null && hitFresh) {
            carLog("歌单 $key 命中缓存 ${hit.size} 条")
            return hit
        }
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        /**
         * 2026-12-02（#344）**歌单要翻页拉全 + 随机排序**（用户要求）。
         *
         * 用户原话：「歌单那个我也想每次点进去都随机排序显示」
         *
         * 服务端单页上限 200（实测传 1000 也只回 200），
         * 而 `xue` 有 461 首、`zhang` 有 140 首，
         * 原来只拉第一页 → 后 261 首永远看不到。
         */
        /**
         * 2026-12-02（#344）**歌单也先快后全**（同「我的音乐」）。
         *
         * 先拉第一页 200 首立刻返回（转圈马上消失），
         * 剩下的在后台补齐。`xue` 有 461 首，分三次请求。
         */
        /**
         * 2026-12-02（#344）**歌单也必须「先拉全库再洗牌」**，否则和前 200 首不是同一套顺序。
         *
         * 原来：先拉 200 首 → 洗牌 → 下发；后台再拉全 → **重新洗牌** → 覆盖缓存。
         * 结果：①「播放全部」用补全后的顺序 ≠ 界面；②翻到第 201 首时整页换了一套顺序。
         *
         * 现在：一次拉全（461 首要 3 次请求，总共几百毫秒）→ 洗一次 →
         * 下发前 200 首给界面 → 后台只做「补 map」（不洗牌），顺序天然一致。
         */
        /**
         * 2026-12-02（#344）**歌单必须一次给全，不能只给 200 首**。
         *
         * ## 用户实测
         * 「播放歌单，他给出的列表起200首，不是全部」
         *
         * 之前为了首屏快只发第一页，后台补齐的 261 首只写进缓存、没重发给 Car+，
         * 于是列表永远停在 200 首（461 首的歌单少了 261 首）。
         *
         * 歌单请求很快（461 首 = 3 次 200 条，几百毫秒），直接拉全再一次性下发。
         */
        val all = mutableListOf<xyz.etkn.mobile.data.model.Item>()
        var pageStart = 0
        while (all.size < 5000) {
            val p = kotlinx.coroutines.runBlocking {
                graph.api.musicList("", "playlists", key, pageStart, 200)
            }
            if (p.items.isEmpty()) break
            all += p.items
            pageStart += p.items.size
            if (p.items.size < 200) break
        }
        val full = all.shuffled()
            .mapNotNull { runCatching { graph.music.carItem(it, urls) }.getOrNull() }
        val list = ImmutableList.copyOf(full)
        playlistCache[key] = list
        playlistCacheAt[key] = System.currentTimeMillis()
        carLog("歌单 $key -> 拉全 ${all.size} 首，下发 ${full.size} 条")

        list
    } catch (e: Throwable) {
        carLog("pagePlaylist($key) 失败: ${e}")
        ImmutableList.of()
    }

    /**
     * 展开分组：用种子歌（`artist:<seedId>` 里的 seedId）反查同组歌曲。
     *
     * ETKN 没有独立的歌手/专辑实体，只能拉一批歌再在本地按名过滤。
     * 拉 200 首够覆盖大多数分组；找不到时退回空列表而不是抛异常。
     */
    private fun pageOfSeed(seedId: String, byArtist: Boolean): ImmutableList<MediaItem> = try {
        val graph = applicationContext.graph
        val urls = graph.sessions.current?.let(graph::images)
        val all = kotlinx.coroutines.runBlocking {
            graph.api.musicList("", if (byArtist) "artists" else "playlists", "", 0, 200).items
        }
        val seed = all.firstOrNull { it.id == seedId }
        val key: (xyz.etkn.mobile.data.model.Item) -> String = if (byArtist) {
            { it.artistLine.ifEmpty { it.name } }
        } else {
            { it.album.orEmpty().ifEmpty { it.name } }
        }
        val same = if (seed == null) emptyList() else all.filter { key(it) == key(seed) }
        val out = same.mapNotNull { runCatching { graph.music.carItem(it, urls) }.getOrNull() }
        carLog("展开 $seedId -> ${out.size} 首")
        ImmutableList.copyOf(out)
    } catch (e: Throwable) {
        carLog("pageOfSeed($seedId) 失败: ${e}")
        ImmutableList.of()
    }

    /**
     * 用户口径（2026-11-28，#174）**不播放也要显示媒体卡片**。
     *
     * 用户原话：
     * ```
     * 「压根就没实现，APP 就是打开的，但是系统的那个音乐播放控件是空白的」
     * 「按我的理解是只要这个 APP 不全部退出，
     *   它那个音乐控件上就一直应该显示现在正在播放的音乐，
     *   就算现在没有音乐，应该也是暂停的状态」
     * ```
     *
     * ## 走过的弯路（都实测过，别再走）
     *
     * ```
     * ① onUpdateNotification(session, forceForeground=true)
     *    实测：一次都没被调用 —— Media3 判断「没在播放就不需要通知」，
     *    根本不进这个钩子，改参数写什么都无效
     * ② 加 DefaultMediaNotificationProvider
     *    实测：这个类不在 media3-session 1.11.1 的公开 API 里，编译不过
     * ③ 通知权限没开
     *    adb 查到 granted=false（USER_FIXED），但用户手动打开后通知仍然是 0
     *    → 权限不是根因，只是同时存在的第二个问题
     * ```
     *
     * ## 现在：自己发一条标准 MediaStyle 通知
     *
     * 不依赖 Media3 的内部判断。用平台 API：
     * ```
     * Notification.Builder(this, channel)   ← 普通渠道，不依赖 Media3 通知
     *     .setStyle(MediaStyle().setMediaSession(token))
     *     .setSmallIcon / setContentTitle / setContentText
     * startForeground(NOTIFICATION_ID, notification)
     * ```
     * `setMediaSession(token)` 是关键：把通知和 MediaSession 绑定后，
     * 系统媒体卡片（含 OPPO 那个）会把它当成「正在播放的媒体」来渲染，
     * 显示歌名/歌手，并给出播放/暂停/上一首/下一首按钮。
     *
     * 暂停态也显示，因为通知是我们主动发的，不看播放状态。
     *
     * ## 何时更新
     *
     * 每次 `publish()`（换歌/进度变化）都会走到 `updateMediaCard()`，
     * 内容取 `MediaMetadata` —— 和会话保持一致，不会出现「卡片和播放对不上」。
     */
    private var cardBuilt = false

    /** 建/刷新那条常驻媒体通知。任何能拿到 session 的地方都可以调。 */
    fun updateMediaCard() {
        val s = session ?: return
        /**
         * 2026-12-03（#367）**必须读原始 player，不能读 `s.player`**。
         *
         * `s.player` 是 `sessionPlayer`（带 #367 的状态掩码：BUFFERING 会对外报 READY）。
         * 本方法要靠 `playbackState == STATE_BUFFERING` 判断「已经在准备播放，
         * 通知交给 Media3」，读包装层就永远看不到 BUFFERING → 判断失效 →
         * 我们自己的 startForeground 又插一脚，和 Media3 的通知互顶。
         */
        val p = applicationContext.graph.music.player
        /**
         * 2026-12-03（#360）**进入播放/缓冲流程后，通知交给 Media3 打理**。
         *
         * 起播后 Media3 的 `MediaNotificationManager` 会自己维护前台通知。
         * 这时如果本方法还去 `startForeground(CARD_ID, ...)`，两者会互相覆盖，
         * 导致 SystemUI 反复 `unBindMediaData` → 卡片拆了重建 → 视觉闪动。
         * 只在「还没起播」阶段由我们自己把服务钉在前台。
         */
        if (p.playWhenReady || p.isPlaying || p.playbackState == Player.STATE_BUFFERING) {
            return
        }
        /**
         * 用户口径（2026-11-28，#187）**服务一起来就必须进前台，不能等队列**。
         *
         * ## 实测证据（adb，决定性的）
         *
         * 故障态下抓到的真实状态：
         * ```
         * 进程 8175 还活着
         * 会话栈 = 空、通知 = 无、MusicService = 不存在
         * ```
         * 同时系统日志显示 ColorOS 在**反复杀进程**：
         * ```
         * 16:19:15.563  UserAwareMgr: process killed pid=6231 flags='bg'
         * 16:19:16.574  Start proc 8270 for service MusicService
         * 16:19:20.318  UserAwareMgr: process killed pid=8270 flags='bg'
         * 16:19:21.141  Background started FGS: MusicService
         * 16:19:23.958  UserAwareMgr: process killed pid=7669 flags='bg'
         * ```
         * `UserAwareMgr` 是 ColorOS 的后台管理，`flags='bg'` = 后台进程 → 可杀。
         *
         * ## 为什么会被判成后台
         *
         * 之前这段写的是：
         * ```kotlin
         * val meta = p.currentMediaItem?.mediaMetadata ?: return   // ← 队列没恢复就 return
         * val title = meta.title?.toString().orEmpty().ifBlank { return }
         * ```
         * 而 **MusicService 启动比队列恢复快**：
         * ```
         * Service.onCreate → updateMediaCard() → currentMediaItem 还是 null
         * → 直接 return → 从没调过 startForeground
         * → 服务一路都是"后台服务" → ColorOS 随时可杀
         * ```
         * `dumpsys` 里 `startForegroundCount: 0` 就是铁证。
         *
         * 于是形成交替：
         * ```
         * 打开 App → 服务起来、赶在被杀前恢复好队列 → 卡片亮
         * 下次打开 → 服务刚起来就被判 bg 杀掉 → 卡片灭
         * ```
         *
         * ## 现在：没有标题也要进前台
         *
         * 用占位文案「正在加载」先进前台，把服务钉住；
         * 队列恢复后 `onMediaItemTransition` / `onMediaMetadataChanged`
         * 会再调一次，把文案换成真实歌名。
         */
        val meta = p.currentMediaItem?.mediaMetadata
        val rawTitle = meta?.title?.toString().orEmpty()
        /**
         * 2026-12-03（#360）**卡片建好之后，title 短暂为空就跳过本次刷新**。
         *
         * 切队列那一瞬间 `meta.title` 会是空串，原来无条件填成「正在加载…」，
         * 系统卡片被刷成 `song=正*** / artist=EMPTY` —— 用户看到标题闪一下。
         * 「正在加载…」只用于**首次建卡**（那时服务必须进前台，见上面 #187 的说明）。
         */
        if (cardBuilt && rawTitle.isBlank()) return
        val title = rawTitle.ifBlank { "正在加载…" }
        val artist = (meta?.artist ?: meta?.subtitle)?.toString().orEmpty()
        runCatching {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            /** Android 8+ 必须走渠道。 */
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                val ch = android.app.NotificationChannel(
                    CARD_CHANNEL,
                    "正在播放",
                    android.app.NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(ch)
            }
            val intent = android.content.Intent(this, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val content = android.app.PendingIntent.getActivity(
                this, 0, intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            /**
             * 用户口径（2026-11-28，#176）**必须绑 MediaSession token，系统才认媒体控件**。
             *
             * 官方文档原话（`Notification.MediaStyle` 页面）：
             * ```
             * Finally, if you attach a MediaSession.Token using
             * android.app.Notification.MediaStyle.setMediaSession(MediaSession.Token),
             * the System UI can identify this as a notification representing
             * an active media session.
             * ```
             *
             * ## 前面几版为什么失败（都实测过）
             *
             * ```
             * ① 平台 MediaStyle() 不绑 token
             *    → startForeground 成功、通知能显示，但通知被静默丢弃
             * ② 换成普通通知（不带 MediaStyle）
             *    → 通知正常显示（1.19.8 实测状态栏有「龙卷风 / G.E.M. 邓紫棋」）
             *      但 OPPO 的播放控件仍然空白 —— 因为它只认「带 token 的媒体通知」
             * ③ Media3 的 MediaSession 没有公开 getPlatformToken()
             *    → 拿不到 android.media.session.MediaSession.Token
             * ```
             *
             * ## 正解：`MediaStyleNotificationHelper.MediaStyle(session)`
             *
             * 这是 Media3 官方给的工具（`androidx.media3:media3-ui`，
             * 本仓库已依赖）。它接收 **Media3 的 session**，
             * 内部负责把 token 绑到通知上 —— 我们不需要碰平台 token。
             *
             * 注意它作用在 `NotificationCompat.Builder` 上（core 库），
             * 不是平台 `Notification.Builder`，所以整段用 compat 写。
             */
            val builder = androidx.core.app.NotificationCompat.Builder(this, CARD_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(artist)
                .setContentIntent(content)
                .setOngoing(true)
                .setShowWhen(false)
                .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PUBLIC)
                .setStyle(
                    androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(s)
                )
            startForeground(CARD_ID, builder.build())
            if (!cardBuilt) {
                cardBuilt = true
                android.util.Log.i("ETKN-Music", "媒体卡片已建立（带 session token）：$title / $artist")
            }
        }.onFailure { android.util.Log.w("ETKN-Music", "媒体卡片建立失败", it) }
    }

    /**
     * 用户口径（#69）**系统问「要播哪首」时给答案**。
     *
     * 有记忆 → 返回那一首 + 起播位置，并异步真正开始播。
     * 没记忆 → 返回空列表（系统不会拉起播放，符合预期）。
     */
    private fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val music = applicationContext.graph.music
        val remembered = music.remembered.value
        android.util.Log.i(
            "ETKN-Music",
            "onPlaybackResumption: item=${remembered?.itemId} name=${remembered?.name}",
        )
        if (remembered == null) {
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(ImmutableList.of(), 0, 0L),
            )
        }
        /**
         * 2026-12-03（#368）**只在这里返回队列，不再另起协程调 `resumeRemembered()`**。
         *
         * ## 为什么删掉那行 `scope.launch { music.resumeRemembered() }`
         * 两处同时装队列 = 必然二次重建：
         * ```
         *  t=0    本方法返回 1 条记忆曲目 → Media3 prepare()+play() → 开始出声
         *  t=+300ms resumeRemembered() 也跑到 play() → setMediaItems(601 首)
         *          → 正在播的音频被掐断 → resolve 重来 → 第二次起播
         * ```
         * 用户听到/看到的就是「闪一下暂停再继续」。
         *
         * 现在一次装完整队列（`queueIds` 全带上），`startIndex` 定位到记忆那首，
         * 位置用 `positionMs`，Media3 拿到就直接播，中间没有第二个入口。
         */
        val queue = buildResumptionQueue(music, remembered)
        return Futures.immediateFuture(queue)
    }

    /**
     * 2026-12-03（#368）按 `MusicMemory` 组装完整的续播队列。
     *
     * - `queueIds` 为空（老版本存的记忆）→ 退回单曲，至少能播；
     * - 记忆里那首在队列中的下标 = `startIndex`；
     * - 记忆里有名字但缺 metadata 的曲目，用 `queueNames` 补标题，
     *   避免系统卡片显示空白（尤其 Car+ 和锁屏）。
     */
    private fun buildResumptionQueue(
        music: xyz.etkn.mobile.music.MusicConnection,
        remembered: xyz.etkn.mobile.music.MusicMemory,
    ): MediaSession.MediaItemsWithStartPosition {
        val ids = remembered.queueIds.ifEmpty { listOf(remembered.itemId) }
        val startIndex = ids.indexOf(remembered.itemId).takeIf { it >= 0 } ?: 0
        val items = ids.mapIndexed { index, id ->
            if (index == startIndex) {
                /** 当前这首用完整记忆（含封面 tag / 时长 / 专辑）。 */
                music.resumeMediaItem(remembered)
            } else {
                /**
                 * 队列里其它曲目只需能认出「是哪首」：
                 * 用同一个记忆对象换掉 id 与标题即可，元数据等真正切到它时再刷。
                 */
                music.resumeMediaItem(
                    remembered.copy(
                        itemId = id,
                        name = remembered.queueNames.getOrNull(index) ?: remembered.name,
                    ),
                )
            }
        }
        return MediaSession.MediaItemsWithStartPosition(
            ImmutableList.copyOf(items),
            startIndex,
            remembered.positionMs,
        )
    }

    /**
     * 用户口径（#69/#70）**媒体键入口 —— 只在这里动手，且只在「没在播」时**。
     *
     * 实测背景：系统把 MediaButton 广播转成 `startService` 时**不带原始 Intent**，
     * 所以这里读不到 keyCode。keyCode 由 [EtknMediaButtonReceiver] 先存进
     * [MediaButtonHint]（同进程静态变量），这里取出来。
     *
     * 决策表（这是防"跳两首"的核心）：
     * ```
     * 正在播放  → 立刻 return，一个字都不做（Media3 自己处理，只切 1 首）
     * 没在播    → 把 remembered 播起来（播放键/下一首键都算"开始播放"）
     * ```
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pressed = MediaButtonHint.consume()
        val player = applicationContext.graph.music.player

        /** ① 硬判断：正在播就彻底放手。 */
        if (player.isPlaying && player.mediaItemCount > 0) {
            android.util.Log.i(
                "ETKN-Music",
                "onStartCommand: 正在播(${player.currentMediaItemIndex})，放手给 Media3，key=$pressed",
            )
            return super.onStartCommand(intent, flags, startId)
        }

        /**
         * ② 只有媒体键触发的启动才接管（普通启动不动）。
         *
         * ## 用户实测（2026-11-28，#202）
         *
         * ```
         * 「耳机后台拉起的下一首是打开暂停」
         * ```
         * 也就是说：耳机确实把 App 拉起来了（说明 `b1832b3` 删掉的那段
         * 「预装 MediaItem」恢复有效），但拉起后停在**暂停**状态，没开始播。
         *
         * ## 为什么会漏
         *
         * `pressed` 来自 `MediaButtonHint`，只有 `EtknMediaButtonReceiver`
         * 先收到广播才会被赋值。
         * 但实际存在两条拉起路径：
         * ```
         * 路径 A：耳机广播 → Receiver → 记录 keyCode → 转发 Media3 → 拉起服务
         *          → pressed 有值 ✅
         * 路径 B：系统直接通过会话恢复服务（不经过我们的 Receiver）
         *          → pressed == null → 上一版直接 return → 不播放 ❌
         * ```
         * 用户遇到的就是 B。
         *
         * ## 现在：没有 keyCode 也不再直接放弃
         *
         * 只在「明确是暂停/停止键」时才不播（下面第 ③ 段）。
         * 拿不到 keyCode 的情况，按「用户希望它响」处理 ——
         * 因为这种冷启动只可能由媒体按键或系统恢复触发，
         * 不会是用户随手点图标（那走 Activity 不走 Service）。
         *
         * 若误判（比如系统后台恢复服务），代价是开始播放音乐，
         * 用户按一下暂停即可；而漏判的代价是「按了没反应」，
         * 对上车场景更糟。
         */
        /**
         * 用户实测（2026-11-28，#204）**持续暂停和播放**。
         *
         * ## 日志铁证
         *
         * ```
         * 19:34:29.928  无 keyCode → 按要播放处理
         * 19:34:29.928  未在播 + key=null → 开始播放
         * 19:34:29.965  无 keyCode → 按要播放处理     ← 37ms 后又来
         * 19:34:30.527  播放触发完成 isPlaying=true
         * 19:34:30.888  无 keyCode → 按要播放处理     ← 又来了
         * 19:34:30.891  又来了
         * ```
         * `onStartCommand` 在几百毫秒内被反复调用，每次都执行 `play()`，
         * 于是播放/暂停不停来回切。
         *
         * ## 上一版错在哪
         *
         * 为了让「耳机冷启动也能播放」，我把 `pressed == null` 时的 `return` 去掉了，
         * 改成「按要播放处理」。但 `onStartCommand` 不只由媒体键触发：
         * ```
         * startForeground / 会话重建 / 系统恢复服务 / startService 幂等重入
         * ```
         * 这些都会调 `onStartCommand`，进去就 `play()` —— 变成自我驱动的循环。
         *
         * ## 现在恢复严格判断
         *
         * **没有 keyCode 一律不接管**，退回 Media3 默认行为。
         * 也就是说宁可「耳机冷启动那一下不播」，也不能让 App 自己抽风。
         *
         * 真正要支持「耳机冷启动直接播」，得靠 MediaSession 的
         * `onPlaybackResumption` 或者给媒体键单独记一个一次性标记，
         * 不能用 onStartCommand 无差别接管 —— 那条路必然自激。
         */
        if (pressed == null) {
            android.util.Log.i("ETKN-Music", "onStartCommand: 无 keyCode，放手给 Media3")
            return super.onStartCommand(intent, flags, startId)
        }

        /** ③ 暂停键就是暂停，不要播。 */
        if (pressed == KeyEvent.KEYCODE_MEDIA_PAUSE || pressed == KeyEvent.KEYCODE_MEDIA_STOP) {
            android.util.Log.i("ETKN-Music", "onStartCommand: 暂停键，忽略启动")
            return super.onStartCommand(intent, flags, startId)
        }

        /**
         * ④ 其余键（播放 / 下一首 / 上一首 / 耳机线控）在「没在播」时
         *    一律当作「开始播放」，接着上次的进度播，不跳歌。
         */
        /**
         * 用户实测（#204）**防抖**：同一次按键可能触发多次 `onStartCommand`，
         * 于是 `play()` 被调多次，表现为「持续暂停和播放」。
         *
         * 2 秒内只处理一次媒体键启动。
         */
        val now = System.currentTimeMillis()
        if (now - lastKeyStartAt < 2_000L) {
            android.util.Log.i(
                "ETKN-Music",
                "onStartCommand: 2 秒内重复触发(距上次 ${now - lastKeyStartAt}ms)，忽略",
            )
            return super.onStartCommand(intent, flags, startId)
        }
        lastKeyStartAt = now
        android.util.Log.i("ETKN-Music", "onStartCommand: 未在播 + key=$pressed → 开始播放")
        // DIG: 记录按下播放时播放器的真实状态
        runCatching {
            val dp = applicationContext.graph.music.player
            android.util.Log.i(
                "ETKN-Diag",
                "onStartCommand 开始播放分支 count=${dp.mediaItemCount} state=${dp.playbackState} isPlaying=${dp.isPlaying} idx=${dp.currentMediaItemIndex}",
            )
        }
        /**
         * 2026-12-03（#370）**收到播放键立刻同步起播，不要等协程**。
         *
         * ## 日志实证（1.82.1，01:06:11）
         * ```
         * 11.248  onStartCommand: 未在播 + key=126 → 开始播放
         * 11.711  才第一次 play()          ← 中间 463ms 什么都没发生
         * ```
         * 这 463ms 里 `MediaSession` 一直对外报 `playWhenReady=false / STATE_IDLE`，
         * ColorOS 卡片先弹回「播放」图标，等真正出声后再切成「暂停」
         * —— 肉眼就是「闪一下暂停」。
         *
         * 现在 `MusicConnection.resolve()` 已经会自己等登录态就绪
         * （见 #368，不再抛「未登录」），所以这里不需要再排队等协程：
         * 直接 `prepare() + play()`，播放器立刻进入 BUFFERING（对外报播放中），
         * 卡片一次到位。
         */
        runCatching {
            val dp = applicationContext.graph.music.player
            if (dp.mediaItemCount > 0 && !dp.playWhenReady) {
                dp.prepare()
                dp.play()
                android.util.Log.i("ETKN-Music", "onStartCommand: 已立即同步 prepare+play 消除状态闪烁")
            }
        }
        applicationContext.graph.scope.launch {
            runCatching {
                /** 冷启动要等两个前提，缺一个都会"起来了但没声音"。 */
                withTimeoutOrNull(15_000L) {
                    applicationContext.graph.sessions.state.first {
                        it is xyz.etkn.mobile.data.session.SessionState.SignedIn
                    }
                }
                /**
                 * 用户实测（2026-12-01）**点状态栏播放"抽一下"**。
                 *
                 * ## 日志铁证（平板 OPD2515，v1.79.23）
                 *
                 * ```
                 * 14.542  init done: mediaItemCount=-1 queue=0   ← 启动瞬间队列是空的
                 * 14.545  Receiver: 收到媒体键 126
                 * 14.566  onStartCommand: 未在播 + key=126 → 开始播放
                 * 14.588  restore: 开始恢复队列                  ← 26ms 后才装载
                 * 14.592  restore done: count=12
                 * 14.714  restore: prepare 开始
                 * 14.959  onStartCommand: 正在播(10)             ← 这才真的播
                 * ```
                 *
                 * ## 为什么会抽
                 *
                 * `resumeRemembered()` → `play()` 内部会
                 * `setMediaItems(...)` → `prepare()` → `play()`
                 * （见 `MusicConnection.play` 1463-1465 行）。
                 *
                 * `setMediaItems` 会把播放器状态**重置**。而这里在队列还是空
                 * （`mediaItemCount=-1`）的时候就先 `play()` 了一次 ——
                 * 空播放器上 play 不出声，却把状态推成 NONE/PAUSED 闪一下；
                 * 紧接着 `setMediaItems` 又重置一次。用户看到的就是"跳一下"。
                 *
                 * ## 修法
                 *
                 * 队列没就绪时**不在空播放器上 play()**，直接交给
                 * `resumeRemembered()` 一次性装载 + 播。只有已经有内容
                 * （`onCreate` 预装的那首）时才走 `play()` 兜底。
                 */
                /**
                 * 2026-12-01（#343）**"就绪"不能只看 mediaItemCount**。
                 *
                 * `onCreate` 会预装一首**占位 URI**（`etkn-music://track/<id>`）
                 * 的 MediaItem，`mediaItemCount` 立刻变成 1，但那个 URI 播不了
                 * （prepare 报 `未登录` → `Source error`，见 37.125 日志）。
                 *
                 * 所以这里必须判断"是不是占位"：只有已解析出真直链（http/https）
                 * 才算真就绪，才允许直接 `play()`。
                 */
                val cur0 = applicationContext.graph.music.player.currentMediaItem
                val hasRealUri = cur0?.localConfiguration?.uri?.let {
                    val s = it.scheme.orEmpty()
                    s == "http" || s == "https"
                } ?: false
                val ready = applicationContext.graph.music.player.mediaItemCount > 0 && hasRealUri
                val mem = withTimeoutOrNull(5_000L) {
                    applicationContext.graph.music.remembered.first { it != null }
                }
                if (mem == null) {
                    /**
                     * 用户实测（#202）**耳机拉起后停在暂停**。
                     *
                     * 原来这里不管记忆有没有拿到都硬调 `resumeRemembered()`，
                     * 拿不到时它内部会静默返回 —— 表现为「拉起来了但不播」。
                     *
                     * 现在明确区分：没有记忆就退化成「直接播当前装好的那首」，
                     * 因为 `onCreate` 里已经预装了 MediaItem（恢复蓝牙唤醒那段），
                     * 播放器里是有内容的，直接 `play()` 就能出声。
                     */
                    android.util.Log.w(
                        "ETKN-Music",
                        "onStartCommand: 没拿到记忆队列，改为直接播放已装载的曲目",
                    )
                    runCatching {
                        val p = applicationContext.graph.music.player
                        if (p.mediaItemCount > 0) {
                            /**
                             * `play()` 必须在播放器能播之后才有效果。
                             * 冷启动时直链还没解析，`prepare()` 后会先 BUFFERING，
                             * 此时 `play()` 只是设置「准备好就播」，不会立刻出声。
                             * 所以要等它到 READY（最多 8 秒）再确认一次。
                             */
                            p.prepare()
                            p.play()
                            var waited = 0L
                            while (waited < 8_000L && p.playbackState != Player.STATE_READY) {
                                kotlinx.coroutines.delay(200L)
                                waited += 200L
                            }
                            android.util.Log.i(
                                "ETKN-Music",
                                "兜底播放：等待 ${waited}ms 后 state=${p.playbackState} " +
                                    "isPlaying=${p.isPlaying} pos=${p.currentPosition}ms",
                            )
                            /** 到了 READY 但没在播，再点一次（有些机型第一次 play 被吞）。 */
                            if (!p.isPlaying) p.play()
                        }
                    }
                } else {
                    /**
                     * 队列没就绪（`mediaItemCount <= 0`）时不要先 `play()` ——
                     * 空播放器上 play 不出声只会闪状态；`resumeRemembered()`
                     * 内部 `play()` 会用 `setMediaItems` 一次性装好整个队列再播，
                     * 只走这一条路就不会"跳一下"。
                     *
                     * 队列已经就绪（`onCreate` 预装了那首）时，先 `play()`
                     * 让它立刻出声，`resumeRemembered()` 随后补全队列也不影响。
                     */
                    /**
                     * 2026-12-03（#368）**已经在播就别再 resumeRemembered()**。
                     *
                     * ## 为什么
                     * 冷启动点系统卡片时，`onPlaybackResumption` 已经把完整队列装好
                     * 并开始出声；但 ColorOS 常常**同时**再发一次 `startService`，
                     * 于是 `onStartCommand` 也走到这里，又调一次 `resumeRemembered()`
                     * → `setMediaItems()` → 正在播的音频被掐断重来。
                     * 用户看到的就是「闪一下暂停」。
                     *
                     * 判据：播放器里已有内容且「在播 / 已就绪 / 正在缓冲」，
                     * 三个条件任一成立就认为**另一条路径已经在处理**，这里只补一次
                     * `play()` 保证出声，绝不重建队列。
                     */
                    val p0 = applicationContext.graph.music.player
                    val alreadyRunning = p0.mediaItemCount > 0 &&
                        (p0.isPlaying ||
                            p0.playWhenReady ||
                            p0.playbackState == Player.STATE_READY ||
                            p0.playbackState == Player.STATE_BUFFERING)
                    if (alreadyRunning) {
                        android.util.Log.i(
                            "ETKN-Music",
                            "onStartCommand: 已有队列在跑(count=${p0.mediaItemCount} state=${p0.playbackState})，" +
                                "跳过 resumeRemembered，避免二次重建",
                        )
                        /**
                         * 2026-12-03（#371）**`STATE_IDLE` 下只 play() 不出声**。
                         *
                         * `play()` 只设置「准备好就播」，不会自己触发 prepare。
                         * 如果播放器此刻是 IDLE（比如上面那个误判 stop() 刚把队列清掉，
                         * 或者冷启动还没 prepare 过），只调 play() 永远不会出声 ——
                         * 表现就是「系统卡片在播、App 里没声音」。
                         *
                         * 所以 IDLE 时先 prepare() 再 play()。
                         */
                        if (!p0.isPlaying) runCatching {
                            if (p0.playbackState == Player.STATE_IDLE) p0.prepare()
                            p0.play()
                        }
                    } else {
                        if (ready) {
                            runCatching { p0.play() }
                        } else {
                            android.util.Log.i(
                                "ETKN-Music",
                                "onStartCommand: 队列未就绪，跳过空 play()，交给 resumeRemembered 一次装好",
                            )
                        }
                        applicationContext.graph.music.resumeRemembered()
                    }
                }
                /**
                 * 延迟一拍再读状态，`play()` 之后 isPlaying 不是立刻变 true 的。
                 *
                 * 2026-12-01：固定 600ms 在冷启动时**正好撞上**
                 * `setMediaItems` + `prepare` 的中间态，读出来必然是
                 * `isPlaying=false state=2`，日志误报「播放失败」——
                 * 实测 14.959 其实已经在播（state=10）。
                 * 改成最多等 3 秒，播起来就提前退出。
                 */
                var waited = 0L
                while (waited < 3_000L && !applicationContext.graph.music.player.isPlaying) {
                    kotlinx.coroutines.delay(100L)
                    waited += 100L
                }
                val nowPlaying = applicationContext.graph.music.player.isPlaying
                android.util.Log.i(
                    "ETKN-Music",
                    "onStartCommand: 播放触发完成 isPlaying=$nowPlaying " +
                        "state=${applicationContext.graph.music.player.playbackState} 等了${waited}ms",
                )
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        /**
         * 用户口径（2026-11-28，#221 定稿）**打开 App 卡片出现，关掉 App 卡片就该消失**。
         *
         * 用户原话：
         * 「我想要的只是我打开app音乐卡片加载，我关闭APP，就不要再加载了」
         * 「就这一个逻辑这么费劲吗？」
         *
         * ## 已经不绕弯子了
         *
         * 之前两次都在服务内部折腾（stopSelf / release 会话），
         * 结果要么被 START_STICKY 重建，要么把会话搞坏成「一次有一次没有」。
         *
         * 现在用系统自带的声明式开关（见 AndroidManifest）：
         * ```
         * android:stopWithTask="true"
         * ```
         * 含义就是字面意思：**任务被划掉，系统就把这个服务停掉**，
         * 而且这是「正常停止」，系统不会拿 START_STICKY 去重建它。
         * 卡片随之消失，不会再自己冒出来。
         *
         * 这里只做最朴素的收尾：停播放 + 停服务。
         * 不释放会话对象（交给 Service 销毁时的 onDestroy 统一处理），
         * 不清队列、不动续播记忆 —— 所以不会重演「一次有一次没有」。
         */
        android.util.Log.i("ETKN-Music", "onTaskRemoved: 任务被划掉 → 停止播放并结束服务")
        runCatching { graph.music.stop() }
        stopSelf()
    }

    override fun onDestroy() {
        alive = false
        /**
         * 用户口径（2026-11-28，#201）**这段自动重建必须删掉**。
         *
         * 用户实测：
         * ```
         * 「修出问题了，那个播放卡片一直在跳，好像是频繁启停」
         * ```
         *
         * 原因：服务被销毁时立刻 `startService` 重建，而重建后
         * `onCreate` 里的 `prepare()` / 唤醒逻辑又会触发一次状态变化，
         * 招惹 ColorOS 再次停掉它 —— 形成
         * ```
         * onDestroy → 重建 → onCreate → prepare → 被停 → onDestroy → ...
         * ```
         * 于是卡片就一直在「出现→消失→出现」地跳。
         *
         * 教训：**「被系统杀就自重建」这种对抗系统的写法不能用**。
         * ColorOS 的进程/服务管理是它的地盘，硬重建只会被判定成异常应用，
         * 待机分桶继续往下降，越修越糟。
         *
         * 蓝牙唤醒的正确修法在**别处**：`onCreate` 里 Session 建好后
         * 预装 MediaItem（那一段保留），让系统媒体栈里始终有内容可认，
         * 而不是靠不停重启服务去占位。
         */
        session?.release()
        session = null
        super.onDestroy()
    }
}

/**
 * 用户口径（#69）**媒体键事件的静态中转站**。
 *
 * 为什么需要它：
 * ```
 * 按媒体键 → 系统发 MEDIA_BUTTON 广播 → 拉起进程 → Media3 startService（不带原始 Intent）
 *                                                       ↑ onStartCommand 读不到 keyCode
 * ```
 * [EtknMediaButtonReceiver] 在转发给 Media3 之前先把 keyCode 存进这里（同一进程），
 * Service 起来后 [consume] 读走，就知道用户刚才按了哪个键。
 */
object MediaButtonHint {
    @Volatile private var keyCode: Int? = null
    @Volatile private var at: Long = 0L

    fun remember(code: Int) {
        keyCode = code
        at = System.currentTimeMillis()
        android.util.Log.i("ETKN-Music", "MediaButtonHint: 记住 key=$code")
    }

    /** Service 起来时调用；**只认 10 秒内**的事件，避免误判。 */
    fun consume(): Int? {
        val code = keyCode
        val age = System.currentTimeMillis() - at
        keyCode = null
        return if (code != null && age in 0..10_000L) code else null
    }
}

/**
 * 用户口径（#69）**自己的 MediaButtonReceiver**。
 *
 * 照 QQ 音乐的做法（它也是自己的 Receiver + 播放 Service 双注册），
 * 在转发给 Media3 之前先记下 keyCode，解决「冷启动时拿不到按键」的问题。
 */
/**
 * 把 Media3 的 `playerCommands` 位掩码翻译成可读名字，只用于日志诊断。
 *
 * 之所以要单独写：Media3 的 `COMMAND_*` 是**位掩码不是枚举**，
 * `COMMAND_SEEK_TO_NEXT(9)` 里本身就含 `COMMAND_PLAY_PAUSE(1)` 那一位，
 * 直接拿名字对照会看串行。这里按位逐个展开，能看出真实构成。
 */
private fun commandName(cmd: Int): String {
    if (cmd == 0) return "NONE"
    val parts = ArrayList<String>()
    if (cmd and androidx.media3.common.Player.COMMAND_PLAY_PAUSE != 0) parts += "PLAY_PAUSE(1)"
    if (cmd and androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS != 0) parts += "SEEK_TO_PREVIOUS(7)"
    if (cmd and androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM != 0) parts += "SEEK_TO_NEXT_MEDIA_ITEM(8)"
    if (cmd and androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT != 0) parts += "SEEK_TO_NEXT(9)"
    if (parts.isEmpty()) parts += "OTHER($cmd)"
    return parts.joinToString("+")
}

class EtknMediaButtonReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MEDIA_BUTTON) return
        @Suppress("DEPRECATION")
        val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
        event?.let {
            MediaButtonHint.remember(it.keyCode)
            android.util.Log.i("ETKN-Music", "Receiver: 收到媒体键 ${it.keyCode}")
        }
        /** 继续交给 Media3 的标准 Receiver（它负责拉起 Service / 转发 Session）。 */
        runCatching {
            androidx.media3.session.MediaButtonReceiver().onReceive(context, intent)
        }.onFailure {
            android.util.Log.w("ETKN-Music", "转发给 Media3 MediaButtonReceiver 失败", it)
        }
    }
}
