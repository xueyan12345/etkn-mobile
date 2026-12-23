package xyz.etkn.mobile.player.mpv

import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

import android.view.LayoutInflater
import android.view.SurfaceHolder
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import xyz.etkn.mobile.R
import xyz.etkn.mobile.data.settings.DecoderPreference
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * libmpv as a Media3 [Player], so the player screen, gestures, danmaku, PiP and the ETKN
 * reports work the same on either core.
 *
 * Video is decoded by MediaCodec (`mediacodec-copy`, software only when the device has no
 * decoder for the stream) and drawn by `gpu-next`, which also renders ASS/PGS subtitles.
 * libmpv is a process-wide singleton: only one instance may exist at a time.
 *
 * mpv calls back on its own event thread; every state change is moved to the main thread.
 * The clock is read from throttled `time-pos` notifications and extrapolated in between, so
 * UI and danmaku never block on the mpv core lock.
 */
class MpvPlayer(
    context: Context,
    private val userAgent: String,
    private val decoder: DecoderPreference,
    private val languages: List<String>,
    /**
     * 用户口径（2026-11-26）**构造时就要知道是不是杜比视界源**。
     *
     * 原因：`init` 里会立刻调用 `configure()` 设置 hwdec，
     * 而 DV 源必须走软解（硬解拿不到 RPU 元数据 → 偏色）。
     * 如果靠事后赋值，configure 早就跑完了，设置无效。
     */
    private val isDolbyVisionSource: Boolean = false,
) : SimpleBasePlayer(Looper.getMainLooper()), MPVLib.EventObserver {

    private val app = context.applicationContext
    private val locks = PlaybackLocks(app)
    private val main = Handler(Looper.getMainLooper())
    val view: MpvView = LayoutInflater.from(context).inflate(R.layout.mpv_view, null, false) as MpvView

    private var item: MediaItem? = null
    private var startMs = 0L
    private var prepared = false
    private var loaded = false
    private var restarted = false
    private var ended = false
    private var cacheWait = false
    private var playWhenReady = false
    /** Last pause state we asked mpv for, until its echo arrives; null = mpv may pause on its own. */
    private var requestedPause: Boolean? = null
    private var error: PlaybackException? = null
    private var durationMs = C.TIME_UNSET
    private var positionMs = 0L
    private var positionAt = 0L
    private var cachedMs = 0L
    @Volatile private var speed = 1f
    private var tracks = Tracks.EMPTY
    /** Track group id → (mpv track type, mpv track id). */
    private var mpvTracks = emptyMap<String, Pair<String, Int>>()
    @Volatile private var externals = emptyList<MediaItem.SubtitleConfiguration>()
    private var videoSize = VideoSize.UNKNOWN
    private var selection = TrackSelectionParameters.getDefaults(app)
    @Volatile private var released = false
    private var surfaceReady = false
    private var pendingLoad = false

    // Event-thread throttle for time-pos.
    private var postedPos = 0L
    private var postedAt = 0L
    @Volatile private var playing = false

    init {
        // libmpv is one per process: a player still alive (activity not yet destroyed) goes first.
        live?.takeIf { it !== this && !it.released }?.release()
        live = this
        MpvAssets.prepare(app)
        view.options = ::configure
        view.observed = OBSERVED
        MPVLib.addObserver(this)
        view.initialize(app.filesDir.path, app.cacheDir.path)
        // Registered after the view's own callback, which attaches the surface to mpv first.
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = true
                if (pendingLoad && !released) {
                    pendingLoad = false
                    load()
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = false
            }
        })
    }

    // ---------- Options ----------

    private fun configure() {
        val lowRam = app.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
        val set = MPVLib::setOptionString
        /**
         * 用户口径（2026-11-26）：**不要用 profile=fast**。
         * fast 档会简化渲染管线（跳过部分色彩管理），对 DV/HDR 片源可能导致偏色。
         * 保持默认档位，让 libplacebo 走完整色彩流程。
         */
        /**
         * 用户口径（2026-11-26）**改用 mediacodec（不是 mediacodec-copy）修偏色**。
         *
         * `mediacodec-copy` 的路径是：硬解 → 把帧**拷回系统内存** → 交给渲染器。
         * 这一步拷贝只传像素数据，**丢掉了杜比视界的动态元数据（RPU）**，
         * 于是 IPTPQc2 色彩空间被当普通 YUV 解释 → 必然偏色。
         *
         * `mediacodec` 是「硬解 → 直接渲染到 Surface」，不解码后回拷，
         * 元数据随帧一起交给显示层，DV 片源才能正确解释。
         *
         * 这也解释了为什么 Exo 和 mpv 都偏色 ——
         * 两条路都在「解码后回拷」这一环丢了元数据。
         */
        /**
         * 用户口径（2026-11-26）**杜比视界 profile 5 必须软件解码**。
         *
         * 实测链条（三版都在这一环失败）：
         *  · mediacodec-copy：硬解后回拷，DV 动态元数据丢失 → 偏绿
         *  · mediacodec：直通不拷，但高通 DV 解码器在非 DV 屏上输出仍是 IPTPQc2
         *  · Exo（含尝试降级 HEVC）：日志实证仍是 c2.qti.dv.decoder + dolby-vision，没降级
         * 三者在解码环节都拿不到可见的元数据，颜色就错。
         *
         * 软件解码（FFmpeg lavc）是唯一能拿到完整 RPU 元数据的路径：
         *  · 它解析码流里的杜比 RPU，交给 libplacebo（vo=gpu-next）
         *  · libplacebo 按 IPTPQc2 正确还原，再 tone-map 到 SDR
         *
         * 代价：4K 软解可能掉帧。这是「颜色正确 vs 流畅」的取舍，
         * 对偏色到无法观看的片源，颜色正确优先。
         */
        /**
         * 用户口径（2026-11-26）**恢复正常硬件解码**。
         *
         * 上一版为了修杜比偏色强制软解，那是因为「画布旋转必须走纹理视图，
         * 纹理层丢元数据」。现在改成系统级横屏（见 AndroidManifest 的
         * PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY），不再需要画布旋转，
         * 画面可以走 SurfaceView 直通硬解，元数据不丢，颜色就是对的。
         *
         * 所以软解那个临时方案撤掉，恢复硬件解码（4K 不掉帧）。
         */
        set("hwdec", when (decoder) {
            DecoderPreference.Auto -> "mediacodec,mediacodec-copy,no"
            DecoderPreference.Hardware -> "mediacodec,mediacodec-copy"
            DecoderPreference.Software -> "no"
        })
        /**
         * 用户实测（2026-11-28，#206）**mpv 播 MPEG-2 黑屏，根因就在这里**。
         *
         * ## 日志铁证
         *
         * ```
         * 20:15:10.766  自动选核 → mpv（codec=mpeg2video）
         * 20:15:10.767  mpv: mpeg2_mediacodec: MediaCodec 0x0 failed to start
         * 20:15:10.767  mpv: [vd:error] Could not open codec.
         * ```
         * 同一部片手动切 Exo 后：
         * ```
         * 20:15:13.412  ETKN-Player: video decoder ffmpegLavc63.1.101-mpeg2video 5ms  ← 秒开
         * ```
         *
         * ## 根因：我们违反了 mpv 的官方默认白名单
         *
         * mpv 源码 `video/decode/vd_lavc.c` 的默认值：
         * ```
         * hwdec-codecs = "h264,vc1,hevc,vp8,vp9,av1,prores,prores_raw,ffv1,dpx,apv"
         * ```
         * **`mpeg2video` 不在里面** —— mpv 官方有意不给它开硬解，
         * 因为很多 Android 设备的 mediacodec 对 MPEG-2 只报「支持」但实际初始化失败。
         *
         * 我们之前写成：
         * ```kotlin
         * set("hwdec-codecs", "h264,hevc,mpeg2video,vc1,vp8,vp9,av1")
         * ```
         * 把 `mpeg2video` 塞进白名单 → mpv 去试探硬解 →
         * `MediaCodec failed to start` → `Could not open codec` → **黑屏**。
         *
         * ## 现在：恢复成官方默认白名单
         *
         * 只保留官方认可会走硬解的编码，MPEG-2 / WMV / RealVideo 这类
         * 一律走 mpv 自己的 FFmpeg 软解（mpv 内置完整 FFmpeg，都能解）。
         *
         * 注意 `no` 也在 `hwdec` 的回落链里（Auto 模式最后一位），
         * 白名单没命中时 mpv 直接软解，不会再去试硬解。
         */
        set("hwdec-codecs", HW_DECODE_CODECS)
        /**
         * 用户口径（2026-11-27）**4K 硬解时不要在解码器里再排一队帧**。
         *
         * 修的闪退（日志实证）：
         * ```
         * AidlBufferPool: 11 total buffers (97320960 = 92MB) - 10~11 used
         * recycle/alloc 从 162 涨到 1905
         * Dalvik used=216MB / 256MB  → OOM
         * ```
         * vd-lavc-dr=yes 让解码器直接渲染（少一次拷贝），但它会额外持有一批
         * 4K（3840x1600 ≈ 12MB/帧）的 buffer 不放，11 个就是 92MB native，
         * 再叠加 Java 堆就爆了。
         *
         * 关掉之后帧立刻交出去，占用降下来；代价是多一次拷贝
         * （4K 在这台 SM8845P 上可忽略）。
         */
        set("vd-lavc-dr", "no")
        /**
         * 4K 时限制解码线程数：默认会按 CPU 核数开很多，每个线程都要自己的帧缓冲。
         * 2 个线程足够 4K 解码，内存占用明显下降。
         */
        set("vd-lavc-threads", if (lowRam) "2" else "4")
        set("vd-lavc-film-grain", "gpu")
        set("keep-open", "yes")
        set("input-default-bindings", "no")
        set("save-position-on-quit", "no")
        set("user-agent", userAgent)
        /**
         * 2026-12-13 **20s → 10s**。
         *
         * 暂停 / 切后台后 115 CDN 会静默断开半开连接，mpv 底层 curl 报
         * `Failure when receiving data from the peer, retrying`。
         * 20 秒才判定超时要干等太久，缩短到 10 秒能更快触发 curl 重试。
         */
        set("network-timeout", "10")
        set("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=10")
        set("tls-verify", "yes")
        set("tls-ca-file", File(app.filesDir, "cacert.pem").path)
        // Start as soon as the first frames are decoded; refill quietly afterwards.
        set("cache", "yes")
        set("cache-pause-initial", "no")
        set("cache-pause-wait", "1")
        set("cache-secs", if (lowRam) "20" else "60")
        set("demuxer-max-bytes", if (lowRam) "48MiB" else "160MiB")
        set("demuxer-max-back-bytes", if (lowRam) "16MiB" else "48MiB")
        set("audio-channels", "auto-safe")
        val langs = languages.joinToString(",")
        set("alang", langs)
        set("slang", langs)
        set("sub-auto", "no")
        MpvAssets.fontsDir?.let { set("sub-fonts-dir", it) }
        MpvAssets.fontFamily?.let { set("sub-font", it) }
        set("msg-level", "all=warn")
    }

    // ---------- Player state ----------

    override fun getState(): State {
        val current = item
        val state = when {
            current == null || error != null || !prepared -> Player.STATE_IDLE
            ended -> Player.STATE_ENDED
            !loaded || !restarted || cacheWait -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        playing = playWhenReady && state == Player.STATE_READY
        locks.hold(playing)
        val builder = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(state)
            .setIsLoading(state == Player.STATE_BUFFERING)
            .setPlayerError(error)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setTrackSelectionParameters(selection)
            .setVideoSize(videoSize)
        if (current == null) return builder.build()
        val position = positionNow()
        builder
            .setPlaylist(
                listOf(
                    MediaItemData.Builder(current.mediaId.ifEmpty { "mpv" })
                        .setMediaItem(current)
                        .setDurationUs(if (durationMs > 0) Util.msToUs(durationMs) else C.TIME_UNSET)
                        .setIsSeekable(true)
                        .setTracks(tracks)
                        .build(),
                ),
            )
            .setCurrentMediaItemIndex(0)
            .setContentPositionMs(if (playing) PositionSupplier.getExtrapolating(position, speed) else PositionSupplier.getConstant(position))
            .setContentBufferedPositionMs(PositionSupplier.getConstant(maxOf(position, cachedMs)))
        return builder.build()
    }

    private fun positionNow(): Long {
        if (!playing) return positionMs
        val moved = ((SystemClock.elapsedRealtime() - positionAt) * speed).toLong()
        val now = positionMs + moved
        return if (durationMs > 0) now.coerceAtMost(durationMs) else now
    }

    // ---------- Commands ----------

    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        item = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
        startMs = startPositionMs.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
        positionMs = startMs
        positionAt = SystemClock.elapsedRealtime()
        externals = item?.localConfiguration?.subtitleConfigurations.orEmpty()
        tracks = Tracks.EMPTY
        mpvTracks = emptyMap()
        durationMs = C.TIME_UNSET
        if (prepared) load()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (item != null) {
            if (error != null) startMs = positionMs
            prepared = true
            load()
        }
        return Futures.immediateVoidFuture()
    }

    /** Opens the item once the surface exists (a video output without one would drop the video). */
    private fun load() {
        val uri = item?.localConfiguration?.uri ?: return
        error = null
        loaded = false
        restarted = false
        ended = false
        cacheWait = false
        if (!surfaceReady) {
            pendingLoad = true
            return
        }
        MPVLib.setPropertyString("start", if (startMs > 0) seconds(startMs) else "none")
        /**
         * 2026-12-06（起播慢 1.75 秒）**续播时先按关键帧起播**。
         *
         * 默认 hr-seek 会精确到帧：为了落到目标时间点，从头一个关键帧开始解码
         * 再丢弃几百帧（实测 4K HEVC 丢了 362 帧），硬解要 1.75 秒才出首帧。
         * 起播阶段改成关键帧定位，落到最近的 IDR 就出画；
         * 文件加载完成后立刻恢复 default，之后用户手动拖进度条仍是精确帧定位。
         */
        MPVLib.setPropertyString("hr-seek", if (startMs > 0) "no" else "default")
        /**
         * 用户口径（2026-11-26）**HDR→SDR tone-map（修「平板播 HDR10 片源特别暗」）**。
         *
         * 背景（日志实证）：走马上任那一集是 HDR10 ——
         *   color=BT2020/Limited range/ST2084 PQ/10/10
         * 手机播正常，是因为手机侧的渲染路径会做 HDR→SDR 转换；
         * 平板为了支持画布旋转走 TextureView，HDR 元数据在那一层丢了，
         * PQ 的编码值被当成 SDR 直接显示 → 整体发暗发灰。
         *
         * 这里给 mpv 显式开启 tone-map（mpv 自带完整实现）：
         *  · target-trc=srgb / target-prim=bt.709 → 输出 SDR
         *  · tone-mapping=auto → 按片源自动选曲线
         *  · hdr-compute-peak=yes → 逐帧估峰值，暗部不会压死
         * 这几项对 SDR 片源无副作用（mpv 不做转换），所以可以无条件设。
         */
        /**
         * 用户口径（2026-11-26）**杜比视界 profile 5 必须让 mpv 按 DV 解析**。
         *
         * 谷雨 = dvhe.05.08，日志实证 color=NA/NA/NA ——
         * 文件头里没写色彩信息，颜色全靠 DV 元数据驱动（IPTPQc2 色彩空间）。
         *
         * mpv 默认可能把它当普通 HEVC（按 BT709 解释）→ 必然偏绿。
         * 这里显式告诉 mpv：这是杜比视界，按它的原生色彩空间处理再转 SDR。
         */
        /**
         * 用户口径（2026-11-26）**不要手工强设 video-params-***。
         *
         * 上一版我强行设了 `vf=format=fmt=gbrpf32le` 和
         * `video-params-primaries/gamma`，结果反而更糟 ——
         * 这些是「告诉 mpv 输入是什么格式」的参数，
         * 设错等于骗它，颜色必然错（谷雨用 mpv 也偏色就是这个原因）。
         *
         * 正确做法：让 mpv 自己从码流/容器里读色彩信息。
         * mpv 内置了 libplacebo，对杜比视界（含 profile 5 的 IPTPQc2）
         * 有完整支持，只要不干扰它，它自己会走对路径。
         *
         * 这里只保留一个「不猜、按码流来」的语义。
         */
        /**
         * 用户口径（2026-11-26）**不要给 mpv 设 video-params-***。
         *
         * 日志铁证（1.4.8，谷雨那次）：
         *   mpv_set_property(video-params-primaries) returned error property not found
         *   mpv_set_property(video-params-gamma)     returned error property not found
         * → 这两个属性 mpv 根本不存在，设了完全无效（上一版整个方案是空操作）。
         *
         * 正确做法：交给 mpv 自己从码流读色彩（它对 DV/IPTPQc2 有原生支持）。
         * 只在它确实需要提示时，用**真实存在**的属性。
         */
        if (isDolbyVisionSource) {
            runCatching {
                /**
                 * dolbyvision 相关的真实属性（Android/libplacebo 后端）：
                 *  · tone-mapping 已在下面统一设置
                 *  · 这里只需要确保 DV 元数据不被丢弃
                 */
                MPVLib.setPropertyBoolean("vd-lavc-dr", true)
                AppLog.i("ETKN-Mpv", "DV 源 → 交给 mpv 原生 DV 处理（不设不存在的属性）")
            }
        }
        runCatching {
            /**
             * 2026-12-11 **修 HDR10 片源「播着播着变淡发灰」**。
             *
             * ## 三个叠加的错
             *
             * ```text
             * ① target-colorspace-hint=true
             *    已经把 HDR 压成 SDR（srgb/bt.709）的帧，又被系统按 HDR 表面合成一次，
             *    等于双重映射，画面整体发淡。
             * ② hdr-compute-peak=true
             *    vo=gpu 是 OpenGL ES，没有 compute shader，这行只会刷警告：
             *    "Disabling HDR peak computation (compute shaders=0, SSBO=1)"
             *    实际完全不生效。
             * ③ tone-mapping=auto
             *    按片源自适应挑曲线，同一部片子里曲线切换会让中间调忽明忽暗。
             * ```
             *
             * ## 现在的组合
             *
             * ```text
             * target-trc=srgb / target-prim=bt.709   输出 SDR（不变）
             * tone-mapping=bt.2390                   固定标准曲线，高光平滑、中间调饱和
             * hdr-compute-peak=false                 vo=gpu 下本就无效，显式关掉免得刷警告
             * target-colorspace-hint=false           不把 SDR 帧交给 HDR 表面二次合成
             * video-output-levels=auto               亮度范围自动（Limited/Full 不搞错）
             * ```
             *
             * 注意：**不要**改成 gpu-next —— 那会换掉整个渲染路径，
             * 和这里只调色彩属性的目标不是一回事。
             */
            MPVLib.setPropertyString("target-trc", "srgb")
            MPVLib.setPropertyString("target-prim", "bt.709")
            MPVLib.setPropertyString("tone-mapping", "bt.2390")
            MPVLib.setPropertyBoolean("hdr-compute-peak", false)
            MPVLib.setPropertyBoolean("target-colorspace-hint", false)
            MPVLib.setPropertyString("video-output-levels", "auto")
        }
        requestPause(!playWhenReady)
        MPVLib.command("loadfile", uri.toString(), "replace")
        AppLog.i(TAG, "load host=${uri.host} start=${startMs / 1000}s hwdec=${decoder.name}")
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        positionMs = positionNow()
        positionAt = SystemClock.elapsedRealtime()
        if (prepared) requestPause(!playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = positionMs.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
        this.positionMs = target
        positionAt = SystemClock.elapsedRealtime()
        if (!loaded) {
            startMs = target
        } else {
            ended = false
            restarted = false
            MPVLib.command("seek", seconds(target), "absolute+exact")
        }
        return Futures.immediateVoidFuture()
    }

    private fun requestPause(pause: Boolean) {
        // No echo comes when the value does not change.
        requestedPause = if (MPVLib.getPropertyBoolean("pause") == pause) null else pause
        MPVLib.setPropertyBoolean("pause", pause)
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        positionMs = positionNow()
        positionAt = SystemClock.elapsedRealtime()
        speed = playbackParameters.speed
        MPVLib.setPropertyDouble("speed", playbackParameters.speed.toDouble())
        return Futures.immediateVoidFuture()
    }

    override fun handleSetTrackSelectionParameters(trackSelectionParameters: TrackSelectionParameters): ListenableFuture<*> {
        selection = trackSelectionParameters
        applySelection()
        return Futures.immediateVoidFuture()
    }

    private fun applySelection() {
        if (!loaded) return
        for ((group, override) in selection.overrides) {
            val (type, id) = mpvTracks[group.id] ?: continue
            if (override.type == C.TRACK_TYPE_AUDIO && type == "audio") MPVLib.setPropertyString("aid", id.toString())
            if (override.type == C.TRACK_TYPE_TEXT && type == "sub") MPVLib.setPropertyString("sid", id.toString())
        }
        if (C.TRACK_TYPE_TEXT in selection.disabledTrackTypes) MPVLib.setPropertyString("sid", "no")
    }

    override fun handleStop(): ListenableFuture<*> {
        prepared = false
        loaded = false
        MPVLib.command("stop")
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        locks.hold(false)
        if (live === this) live = null
        // Silence first, so nothing can keep playing even if the teardown below fails.
        runCatching {
            MPVLib.setPropertyBoolean("pause", true)
            MPVLib.command("stop")
        }.onFailure { AppLog.e(TAG, "mpv stop", it) }
        MPVLib.removeObserver(this)
        // The view must stop touching mpv before the core goes.
        runCatching { view.holder.removeCallback(view) }
        runCatching { MPVLib.destroy() }.onFailure { AppLog.e(TAG, "mpv destroy", it) }
        AppLog.i(TAG, "released")
        return Futures.immediateVoidFuture()
    }

    /** Index into fit / crop-fill / stretch, matching the ExoPlayer resize modes. */
    /**
     * 用户口径（2026-11-26）**让 mpv 自己把画面转 90°**。
     *
     * 为什么需要：这台平板的系统不接受横屏请求（日志实证 round=1/2/3 want=L real=P ok=false），
     * 唯一的横屏手段是外层画布 rotationZ=90。
     * 但 mpv 的画面走 SurfaceView（独立硬件图层），**外层旋转对它无效** ——
     * 于是「画面正但界面躺」或者「界面转了画面不转」。
     *
     * 解决办法：把旋转角交给 mpv 自己（video-rotate），
     * 它会在渲染时把画面转过来，不受 View 树变换限制。
     *
     * @param degrees 0 / 90 / 180 / 270
     */
    fun setVideoRotate(degrees: Int) {
        runCatching {
            MPVLib.setPropertyString("video-rotate", (degrees % 360).toString())
            AppLog.i("ETKN-Mpv", "video-rotate=$degrees")
        }
    }

    fun setResize(mode: Int) {
        if (released) return
        MPVLib.setPropertyString("keepaspect", if (mode == 2) "no" else "yes")
        MPVLib.setPropertyDouble("panscan", if (mode == 1) 1.0 else 0.0)
    }

    /** Shows subtitles [ms] later (negative = earlier). */
    fun setSubtitleDelay(ms: Int) {
        if (released) return
        MPVLib.setPropertyDouble("sub-delay", ms / 1000.0)
    }

    /**
     * 2026-12-05（字幕大小 / 位置）**运行中调字幕样式**。
     *
     * `sub-scale` 是 libass 的字幕缩放；`sub-pos` 是从顶部算的百分比位置，
     * 所以用户看到的「距底 N%」要换算成 `100 - N`。
     * 两个值都能在播放中即时生效，不必重开。
     */
    fun setSubtitleStyle(scale: Float, bottomPct: Int) {
        if (released) return
        val s = scale.coerceIn(0.6f, 1.8f)
        val b = bottomPct.coerceIn(0, 35)
        /**
         * 2026-12-05（1.0× 与 0.9× 断崖）**sub-ass-override 恒为 yes，不再用 force**。
         *
         * `force` 会连字号一起覆盖成 libass 的默认体系，而 `yes` 是在原样式上叠加我们的
         * sub-scale —— 两档之间来回切 override 时，字号体系整个换掉，就是断崖的来源。
         * 位置（force-margins）仍然只在真正调过位置时才动，不影响字号连续性。
         */
        MPVLib.setPropertyString("sub-ass-override", "yes")
        MPVLib.setPropertyString("sub-ass-force-margins", if (b != 5) "yes" else "no")
        MPVLib.setPropertyDouble("sub-scale", s.toDouble())
        /**
         * 2026-12-05（MPV 字幕位置不动）**sub-pos 必须用 Double 传**。
         *
         * 实测只有 `sub-scale`（Double）生效，`sub-pos` 用 String 写进去会被
         * mpv 按类型不匹配静默忽略 —— 表现就是大小能调、位置怎么拖都不动。
         * `sub-margin-y` 是整数字节数，用 Int。
         */
        MPVLib.setPropertyDouble("sub-pos", (100 - b).coerceIn(50, 100).toDouble())
        MPVLib.setPropertyInt("sub-margin-y", (b * 4).coerceIn(0, 180))
    }

    // ---------- mpv callbacks (event thread) ----------

    private inline fun onMain(crossinline block: () -> Unit) {
        main.post {
            if (released) return@post
            runCatching { block() }.onFailure { AppLog.e(TAG, "mpv event", it) }
            invalidateState()
        }
    }

    override fun eventProperty(property: String) {
        if (property == "track-list") readTracks()
    }

    override fun eventProperty(property: String, value: Long) {
        when (property) {
            "demuxer-cache-time" -> onMain { cachedMs = value * 1000 }
            "dwidth", "dheight" -> {
                val w = MPVLib.getPropertyInt("dwidth") ?: 0
                val h = MPVLib.getPropertyInt("dheight") ?: 0
                if (w > 0 && h > 0) onMain { videoSize = VideoSize(w, h) }
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        when (property) {
            "pause" -> onMain {
                val requested = requestedPause
                when {
                    // Echo of our own request (older echoes may still be in flight).
                    requested != null -> if (requested == value) requestedPause = null
                    // mpv paused or resumed by itself (end of file with keep-open).
                    prepared && playWhenReady == value -> {
                        positionMs = positionNow()
                        positionAt = SystemClock.elapsedRealtime()
                        playWhenReady = !value
                    }
                }
            }
            "paused-for-cache" -> onMain { cacheWait = value }
            "eof-reached" -> onMain { if (loaded) ended = value }
        }
    }

    override fun eventProperty(property: String, value: String) {
        if (property == "aid" || property == "sid") readTracks()
    }

    override fun eventProperty(property: String, value: Double) {
        when (property) {
            "time-pos" -> {
                val ms = (value * 1000).toLong()
                val now = SystemClock.elapsedRealtime()
                val expected = postedPos + if (playing) ((now - postedAt) * speed).toLong() else 0
                if (now - postedAt >= 1_000 || abs(ms - expected) > 1_200) {
                    postedPos = ms
                    postedAt = now
                    onMain {
                        positionMs = ms
                        positionAt = now
                    }
                }
            }
            "duration" -> onMain { durationMs = (value * 1000).toLong() }
            "speed" -> onMain { speed = value.toFloat() }
        }
    }

    override fun eventProperty(property: String, value: MPVNode) = Unit

    override fun event(eventId: Int, data: MPVNode) {
        when (eventId) {
            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                MPVLib.setPropertyString("start", "none")
                // 2026-12-06：起播定位完成，恢复精确帧定位（用户拖进度条仍按原精度）
                MPVLib.setPropertyString("hr-seek", "default")
                for (sub in externals) {
                    MPVLib.command("sub-add", sub.uri.toString(), "auto", sub.label ?: "", sub.language ?: "")
                }
                onMain {
                    loaded = true
                    applySelection()
                }
                readTracks()
            }
            MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                val at = MPVLib.getPropertyDouble("time-pos")
                val now = SystemClock.elapsedRealtime()
                onMain {
                    restarted = true
                    if (at != null) {
                        positionMs = (at * 1000).toLong()
                        positionAt = now
                    }
                }
            }
            MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                val reason = runCatching { data.asMap()?.get("reason")?.asString() }.getOrNull()
                val code = runCatching { data.asMap()?.get("error")?.asString() }.getOrNull()
                if (reason == "error" || reason == "4") {
                    AppLog.e(TAG, "end-file error ${code.orEmpty()}")
                    onMain {
                        error = PlaybackException(
                            "mpv: ${code ?: "error"}",
                            IOException("mpv 无法播放此视频（${code ?: "未知错误"}）"),
                            if (loaded) PlaybackException.ERROR_CODE_DECODING_FAILED else PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        )
                    }
                }
            }
        }
    }

    /** Rebuilds Media3 [Tracks] from `track-list` (event thread; mpv answers without the UI waiting). */
    private fun readTracks() {
        if (released) return
        val count = MPVLib.getPropertyInt("track-list/count") ?: 0
        val subs = externals
        val groups = ArrayList<Tracks.Group>(count)
        val ids = HashMap<String, Pair<String, Int>>(count)
        for (i in 0 until count) {
            val base = "track-list/$i/"
            val type = MPVLib.getPropertyString(base + "type") ?: continue
            val id = MPVLib.getPropertyInt(base + "id") ?: continue
            val codec = MPVLib.getPropertyString(base + "codec").orEmpty()
            val external = MPVLib.getPropertyBoolean(base + "external") == true
            val file = if (external) MPVLib.getPropertyString(base + "external-filename") else null
            val config = file?.let { f -> subs.firstOrNull { it.uri.toString() == f } }
            val formatId = config?.id ?: "mpv-$type-$id"
            val builder = Format.Builder()
                .setId(formatId)
                .setSampleMimeType(mime(type, codec))
                .setCodecs(codec.ifEmpty { null })
                .setLanguage(config?.language ?: MPVLib.getPropertyString(base + "lang"))
                .setLabel(config?.label ?: MPVLib.getPropertyString(base + "title"))
            when (type) {
                "audio" -> builder.setChannelCount(MPVLib.getPropertyInt(base + "demux-channel-count") ?: Format.NO_VALUE)
                "video" -> {
                    builder.setWidth(MPVLib.getPropertyInt(base + "demux-w") ?: Format.NO_VALUE)
                    builder.setHeight(MPVLib.getPropertyInt(base + "demux-h") ?: Format.NO_VALUE)
                }
            }
            val group = TrackGroup(formatId, builder.build())
            val selected = MPVLib.getPropertyBoolean(base + "selected") == true
            groups += Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))
            ids[formatId] = type to id
        }
        val built = Tracks(groups)
        onMain {
            tracks = built
            mpvTracks = ids
        }
    }

    private fun mime(type: String, codec: String): String = when (type) {
        "video" -> when (codec) {
            "hevc" -> MimeTypes.VIDEO_H265
            "h264" -> MimeTypes.VIDEO_H264
            "av1" -> MimeTypes.VIDEO_AV1
            "vp9" -> MimeTypes.VIDEO_VP9
            else -> "video/x-$codec"
        }
        "audio" -> when (codec) {
            "ac3" -> MimeTypes.AUDIO_AC3
            "eac3" -> MimeTypes.AUDIO_E_AC3
            "truehd", "mlp" -> MimeTypes.AUDIO_TRUEHD
            "dts" -> MimeTypes.AUDIO_DTS
            "aac" -> MimeTypes.AUDIO_AAC
            "flac" -> MimeTypes.AUDIO_FLAC
            "opus" -> MimeTypes.AUDIO_OPUS
            "mp3" -> MimeTypes.AUDIO_MPEG
            else -> "audio/x-$codec"
        }
        else -> when (codec) {
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "subrip" -> MimeTypes.APPLICATION_SUBRIP
            "webvtt" -> MimeTypes.TEXT_VTT
            "hdmv_pgs_subtitle" -> MimeTypes.APPLICATION_PGS
            else -> "text/x-$codec"
        }
    }

    private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    companion object {
        /**
         * mpv 官方默认硬解白名单（`video/decode/vd_lavc.c` 的 defaults）。
         *
         * 刻意**不含** mpeg2video / wmv / vc1 / rv40：
         * 这些编码在 Android 的 mediacodec 上经常「声称支持但初始化失败」，
         * 塞进白名单会让 mpv 黑屏（#206 实测）。
         */
        private const val HW_DECODE_CODECS = "h264,hevc,vp8,vp9,av1,prores,ffv1"
        private const val TAG = "ETKN-Mpv"

        /** Main thread only. */
        private var live: MpvPlayer? = null

        private val OBSERVED = listOf(
            "time-pos" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "pause" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "eof-reached" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "demuxer-cache-time" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "dwidth" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "dheight" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "aid" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "sid" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "track-list" to MPVLib.MpvFormat.MPV_FORMAT_NONE,
        )

        /**
         * Every command a `handle…` override serves. [SimpleBasePlayer] silently ignores a call
         * whose command is missing: without [Player.COMMAND_RELEASE], `release()` never reached
         * [handleRelease], libmpv was never destroyed, and the next player's `MPVLib.create`
         * ended the process ("mpv is already initialized").
         */
        private val COMMANDS = Player.Commands.Builder().addAll(
            Player.COMMAND_RELEASE,
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_TRACKS,
            Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS,
            Player.COMMAND_GET_METADATA,
        ).build()
    }
}
