package xyz.etkn.mobile

import android.app.Application
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.etkn.mobile.data.api.EtknApi
import xyz.etkn.mobile.data.api.ImageUrls
import xyz.etkn.mobile.data.api.ServerProbe
import xyz.etkn.mobile.data.cast.Dlna
import xyz.etkn.mobile.data.discover.DiscoverStore
import xyz.etkn.mobile.data.discover.MoviePilotClient
import xyz.etkn.mobile.data.downloads.Downloads
import xyz.etkn.mobile.data.events.IngestNotices
import xyz.etkn.mobile.data.events.ServerEvents
import xyz.etkn.mobile.data.net.ApiClient
import xyz.etkn.mobile.data.net.ClientIdentity
import xyz.etkn.mobile.data.net.HttpClients
import xyz.etkn.mobile.data.net.ResponseCache
import xyz.etkn.mobile.data.net.str
import xyz.etkn.mobile.data.session.ActiveSession
import xyz.etkn.mobile.data.session.SessionManager
import xyz.etkn.mobile.data.session.SessionState
import xyz.etkn.mobile.data.session.SessionStore
import xyz.etkn.mobile.data.settings.AppSettings
import xyz.etkn.mobile.data.update.UpdateManager
import xyz.etkn.mobile.launcher.LauncherEntries
import xyz.etkn.mobile.music.MusicConnection
import java.util.UUID

/** Manual dependency graph: a handful of long-lived singletons, no reflection, no DI startup cost. */
/** [deleted] = the item is gone (whole delete); otherwise its data changed and should be re-read. */
data class ItemChange(val id: String, val deleted: Boolean = false)

/** Where an outside entry (notification, launcher shortcut, widget) takes the user. */
sealed interface OpenRequest {
    data class Title(val itemId: String) : OpenRequest
    data object Search : OpenRequest
    data object Downloads : OpenRequest

    /**
     * 用户口径（2026-11-29，#224）**点系统播放卡片要直达音乐播放页**。
     *
     * 用户原话：
     * 「点击这个系统播放音乐的卡片，现在只是打app没有打开具体的音乐定位界面，
     *   我想让他直接打开音乐播放的界面，带封面和歌词的那个播放界面」
     *
     * 之前的 `setSessionActivity(PendingIntent)` 只指向 `MainActivity`，
     * 不带任何附加信息，所以点卡片 = 打开 App 首页。
     * 现在加这一个类型，由 MusicService 的 PendingIntent 带上 `PAGE_NOW_PLAYING`，
     * MainShell 收到后直接 `nav.to(NowPlayingRoute)`。
     */
    data object NowPlaying : OpenRequest
}

class AppGraph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val identity = ClientIdentity(
        clientName = CLIENT_NAME,
        device = Build.MODEL ?: "Android",
        deviceId = deviceId(app),
        version = BuildConfig.VERSION_NAME,
    )

    val settings = AppSettings(app)
    private val sessionStore = SessionStore(app)

    val http = HttpClients(
        currentServer = { sessions.current?.server },
        currentToken = { sessions.current?.token },
        userAgent = identity.userAgent,
    )

    val sessions: SessionManager = SessionManager(sessionStore, ServerProbe(http.probe, identity.userAgent), scope)

    /** Last good responses for instant start-up screens ([xyz.etkn.mobile.data.net.ResponseCache]). */
    val responses = ResponseCache(java.io.File(app.cacheDir, "api"))

    val api = EtknApi(
        client = ApiClient(http.api, identity, responses),
        session = { sessions.require() },
        onExpired = { stale -> if (sessions.current?.generation == stale.generation) sessions.expire() },
    )

    /** Server change feed (`Home/Events`) for live home and detail refresh. */
    val events = ServerEvents(http.events, { sessions.current }) { stale -> if (sessions.current?.generation == stale.generation) sessions.expire() }

    /** 投屏 to DLNA renderers on the local network. */
    val cast by lazy { Dlna(app, http.external) }

    /** 离线下载 (system DownloadManager, per-account list). */
    val downloads = Downloads(app, api)

    /** 入库通知 and acquisition results, checked while the app is in front. */
    val ingest = IngestNotices(app, api)

    /** Pages to open from notifications, shortcuts and the widget (replayed once to the shell when it starts). */
    val openRequests = MutableSharedFlow<OpenRequest>(replay = 1, extraBufferCapacity = 1)

    val music by lazy { MusicConnection(app, this) }

    val updates by lazy { UpdateManager(app, http.external, scope) }

    val discover = DiscoverStore()

    /**
     * 2026-12-05（豆瓣数据源接入）**MoviePilot 客户端**（用户自建，默认 :3000）。
     *
     * 未配置地址/token 时 [MoviePilotClient.config] 的 `enabled` 为 false，
     * 探索页不显示「豆瓣」入口，UI 与接入前完全一致。
     * 走 [http.external]：第三方服务，不带 ETKN 凭据。
     */
    val moviePilot by lazy { MoviePilotClient(http.external, app) }

    /**
     * Item-level changes made from this device (favourite, metadata, images, delete …). Lists
     * patch or drop the row, detail pages reload; nothing polls.
     */
    val itemChanges = MutableSharedFlow<ItemChange>(extraBufferCapacity = 16)

    /**
     * 用户口径（2026-11-26）**播放结束/退出后，首页续播要立刻更新**。
     *
     * 首页原来只在 onResume 里刷续播，而且带 60 秒节流 ——
     * 播完一集回来时那个窗口经常还没过，于是「继续观看」还是旧的，
     * 必须手动下拉整页才会变。
     *
     * 这个事件由播放器在退出/切集上报完成后发出，首页收到就**无条件**刷续播，
     * 不再等节流窗口。
     */
    val playbackChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    init {
        sessions.api = api
        /**
         * 用户口径（2026-11-24）：缓存下载器必须复用播放器的 media client。
         * 之前它自己 new 裸 DataSource，下载直链时 403 直接把进程崩了。
         */
        xyz.etkn.mobile.player.PlaybackCache.init(http.media)
        scope.launch(Dispatchers.IO) { responses.prune() }
        /**
         * 用户口径（2026-11-27，#23）**音乐列表缓存不做时间清理**。
         *
         * 它的作用只是「进页面先把列表画出来」，进页面后几秒就被服务端数据覆盖。
         * 按 14 天删掉只会让用户在那一天又看到一次空白，纯亏。
         * 详见 `MusicListCache` 类注释。
         */
        // Nothing of a signed-out account stays on disk.
        scope.launch {
            /**
             * 2026-12-03（#364）记录「上一次登录的账号 key」，用于识别「直接切账号」。
             *
             * 只有 `SignedOut` 分支才清理是不够的：
             * 同一服务器上从账号 A 直接切到账号 B 时，中间可能没有 SignedOut 状态，
             * 于是 B 会看到 A 的歌单缓存。
             */
            var lastSignedInKey: String? = null
            sessions.state.collect {
                if (it is SessionState.SignedOut) {
                    withContext(Dispatchers.IO) {
                        responses.clear()
                        /**
                         * 用户口径（#23）**换账号必须清音乐列表缓存**，
                         * 否则登出后还能看到上一个账号的歌单。
                         */
                        runCatching { xyz.etkn.mobile.music.MusicListCache.clearAll(app) }
                        /** 2026-12-03（#364）退出登录时连本地播放进度一起清掉。 */
                        runCatching { xyz.etkn.mobile.data.downloads.LocalProgress.clear(app) }
                    }
                    LauncherEntries.clear(app)
                    lastSignedInKey = null
                } else if (it is SessionState.SignedIn) {
                    val key = it.session.key
                    if (lastSignedInKey != null && key != lastSignedInKey) {
                        /** 同一服务器内直接切账号：也要清掉上一个账号的音乐缓存。 */
                        withContext(Dispatchers.IO) {
                            runCatching { xyz.etkn.mobile.music.MusicListCache.clearAll(app) }
                        }
                    }
                    lastSignedInKey = key
                }
            }
        }
    }

    /**
     * Cache mode for start-up screens: stored only for accounts that may persist data
     * (private accounts live in memory only).
     */
    fun cacheUse(mode: ResponseCache.Mode): kotlin.coroutines.CoroutineContext =
        if (sessions.current?.privateAccount == false) ResponseCache.Use(mode) else kotlin.coroutines.EmptyCoroutineContext

    fun images(session: ActiveSession): ImageUrls = ImageUrls(session.server, session.userId)

    /** Pulls the account's shared appearance (theme colour / mode) used by the TV and Web clients. */
    suspend fun syncServerAppearance() {
        val prefs = runCatching { api.clientPreferences() }.getOrNull() ?: return
        val color = prefs.str("theme_color").ifEmpty { null }
        val mode = prefs.str("mode").ifEmpty { null }
        settings.setServerAppearance(color, mode?.let { it == "dark" })
    }

    companion object {
        const val CLIENT_NAME = "OSM"

        private fun deviceId(context: Context): String {
            val prefs = context.getSharedPreferences("etkn_device", Context.MODE_PRIVATE)
            prefs.getString("id", null)?.let { return it }
            val created = UUID.randomUUID().toString()
            prefs.edit().putString("id", created).apply()
            return created
        }
    }
}
