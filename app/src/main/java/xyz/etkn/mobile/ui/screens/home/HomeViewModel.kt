package xyz.etkn.mobile.ui.screens.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.etkn.mobile.AppGraph
import xyz.etkn.mobile.data.events.ServerEvent
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.LibraryCounts
import xyz.etkn.mobile.data.net.ResponseCache
import xyz.etkn.mobile.launcher.LauncherEntries
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.userMessage
import kotlin.random.Random
import xyz.etkn.mobile.data.api.LibraryQuery
import xyz.etkn.mobile.data.settings.HeroPool

@Immutable
data class LatestShelf(val library: Item, val items: List<Item>)

@Immutable
data class HomeData(
    val hero: List<Item> = emptyList(),
    val resume: List<Item> = emptyList(),
    val libraries: List<Item> = emptyList(),
    val latest: List<LatestShelf> = emptyList(),
    val musicLatest: Pair<Item, List<Item>>? = null,
    val counts: LibraryCounts? = null,
)

class HomeViewModel(
    private val graph: AppGraph,
    /** 用户口径（2026-11-23）：轮播快照要按账号存本地，需 Application Context。 */
    private val context: android.content.Context,
) : ViewModel() {
    private val api = graph.api
    private val _state = MutableStateFlow<Load<HomeData>>(Load.Loading)
    val state: StateFlow<Load<HomeData>> = _state.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private var heroJob: Job? = null
    /** 上一次算出 hero 的账号 key：用于判断切账号后不能沿用旧轮播。 */
    private var lastHeroAccountKey: String? = null
    private var lastLoad = 0L

    /**
     * **出图互斥锁**（2026-12-01）。
     *
     * ## 必须声明在 init 之前
     * Kotlin 里属性初始化和 `init {}` 按**源码顺序**执行。
     * 这个字段原本写在文件后半（约 811 行），而 `init { showCached() }` 在 70 行 ——
     * 结果 `showCached` 里 `synchronized(heroGate)` 拿到的是 **null**：
     * ```
     * java.lang.NullPointerException: Null reference used for synchronization (monitor-enter)
     * ```
     * v1.79.8 一启动就闪退就是这个原因。
     *
     * ## 作用
     * `showCached()` 和 `launcherShuffle()` 是两条独立协程，
     * 都会读 `heroPublished` 再决定要不要发图。没有锁时存在这个竞态：
     * ```
     * T0  showCached 读到 false → 准备发 A
     * T1  launcherShuffle 也读到 false → 准备发 B
     * T2  两个都发了 → 用户看到图被换一次
     * ```
     * 加锁后「读 → 判断 → 发布」变成原子动作。
     */
    private val heroGate = Any()
    /**
     * **本账号的本地影片池**（2026-12-01）。
     *
     * 首屏和主路径都走这里，保证两批数据完全一致 ——
     * 之前首屏用 `fallbackHero`（最新入库头 8 部）、主路径用池子随机，
     * 两者必然不同 → 画面跳一次、图要重新下载。
     */
    private fun poolHero(data: HomeData): List<Item>? {
        val pool = runCatching { HeroPool.read(context, sessionKey()) }
            .getOrDefault(emptyList())
        if (pool.isEmpty()) return null
        return shuffleFromPool(data, pool)
    }

    init {
        /**
         * 2026-12-03（#368）**构造期就把进程级闸门对齐到当前账号**。
         *
         * `EtknRoot` 用 `key(session.key)` 包 `MainShell`，切账号会销毁旧 ViewModel。
         * 旧实例的 `viewModelScope` 被取消时，「账号变了 → resetHeroGateGlobal()」
         * 那段协程可能还没跑就被掐断，`gFinalizedKey` 残留上一次的值。
         * 新实例的 `launcherShuffle()` 一发布就被误判「已定稿」丢弃。
         *
         * 放在 `showCached()` 之前 —— 它内部第一个判断就要读闸门。
         */
        alignGateTo(sessionKey())
        showCached()
        load()
        // Changes from the item menu: reload the shelves quietly (the hero is kept).
        viewModelScope.launch { graph.itemChanges.collect { load() } }
        /**
         * **切账号立刻刷新**（2026-12-01）。
         *
         * 用户反馈：切账号后轮播要等几秒才换，或者干脆停在旧账号那批。
         *
         * 根因：HomeViewModel 挂在 NavBackStackEntry 上，切账号**不会重建**它，
         * 而刷新只有两个触发点 ——
         *  · ON_RESUME（切回来才跑）
         *  · itemChanges（只在删除/标记时发，与切账号无关）
         * 所以切完账号，首页仍显示旧账号那一批，直到某个别的事件把它带出来。
         *
         * 现在直接盯会话状态：账号 key 一变就 load()，
         * 用新账号的池子摇新图。
         */
        viewModelScope.launch {
            var seenKey = sessionKey()
            graph.sessions.state.collect { state ->
                val key = (state as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session?.key
                if (key != null && key != seenKey) {
                    android.util.Log.i("ETKN-Hero", "账号切换: $seenKey -> $key，立刻刷新")
                    seenKey = key
                    /* 账号已变 → 首屏那批和定稿标记全部作废，允许主路径重新出图 */
                    heroPublished = false
                    heroSrc = null
                    resetHeroGateGlobal()
                    /**
                     * 2026-12-03（#363）**切账号要清掉摇号防抖**。
                     *
                     * `lastShuffleKey/At` 是「同一账号 3 秒内不重复摇」的保护。
                     * 切账号后如果 3 秒内就到新账号，新账号的第一轮会被它直接跳过
                     * → 轮播空白直到用户手动刷新。
                     */
                    lastShuffleKey = null
                    lastShuffleAt = 0L
                    load()
                }
            }
        }
        /**
         * 用户口径（2026-11-26）：播放器退出/切集上报完成后 → **立刻**刷续播，
         * 不受 onResume 那个 60 秒节流限制。
         */
        viewModelScope.launch {
            graph.playbackChanged.collect {
                lastLoad = 0L          // 清掉节流，允许马上刷
                refreshResume()
            }
        }
    }

    fun refresh() = load(manual = true)

    /** Reloads the shelves whenever the server's home revision moves (while the screen is started). */
    suspend fun followServer() {
        var seen: String? = null
        graph.events.stream().collect { event ->
            if (event !is ServerEvent.Home) return@collect
            if (seen != null && seen != event.revision) load()
            seen = event.revision
        }
    }

    /** Called when the screen resumes; reloads only the volatile shelves after a minute. */
    fun onResume() {
        if (System.currentTimeMillis() - lastLoad > 60_000) refreshResume()
    }

    /**
     * Last session's shelves from disk, painted while the network load runs; the hero starts
     * from cached titles with artwork until the recommendation stream answers.
     */
    private fun showCached() {
        viewModelScope.launch {
            val cached = runCatching { withContext(graph.cacheUse(ResponseCache.Mode.Read)) { fetch() } }.getOrNull() ?: return@launch
            if (_state.value is Load.Ready || cached.libraries.isEmpty()) return@launch
            /**
             * 用户口径（2026-11-24）：**缓存路径也要按账号的 HeroSnapshot 出图**。
             *
             * 原来这里用 fallbackHero(最新入库头 6 部) —— 完全不看账号，
             * 于是「切账号 → 先显示缓存的旧图，必须手动刷新才变」。
             * 现在优先读当前账号的 snapshot；没有 snapshot 才退回 fallback。
             */
            /**
             * **不用本地快照了**（2026-11-30 用户口径：轮播不缓存）。
             *
             * 用户原话：
             * ```
             * 「轮播图不要缓存本地，每次打开app或者切换账号，都要刷新」
             * ```
             * 原来的 `HeroSnapshot.read()` 会按账号读上次那批 id，
             * 导致「切账号还是旧图 / 重开 app 还是那几张」。
             * 现在直接按当前缓存数据现抽。
             */
            val pool = cached.latest.flatMap { it.items }.filter(::hasBackdrop).distinctBy { it.id }
            val fromSnapshot = emptyList<xyz.etkn.mobile.data.model.Item>()
            /**
             * 用户口径（2026-11-26）**首屏这一帧也必须是「第 1 位=继续播放」**。
             *
             * 修的问题（用户截图实证）：进首页第一眼看到的轮播第 1 个
             * 不是「继续观看」里的任何一部，要等网络数据回来才变对。
             *
             * 根因：loadHero 已经改成「第 1 位插继续播放」，但 showCached 是
             * 另一条独立代码路径，它直接照搬快照 ids 顺序 / fallbackHero，
             * 所以首屏那一帧永远是旧顺序。
             *
             * 现在这里也做同样的处理：
             *  · 快照有货 → 沿用其顺序，但把「继续播放随机 1 部」提到最前
             *  · 快照第 1 位本来就不是继续播放的（改版前存的旧快照）→ 直接重排
             *  · 快照没货 → fallbackHero 兜底，同样插继续播放位
             */
            /**
             * 用户口径（2026-11-27）**轮播必须一次出满 10 个，不许「先给几个再补」**。
             *
             * 用户实证：「切换账号后轮播不直接出 10 个，感觉有三四个是后加载出来的，
             * 像是代码固定 6 个、再打个补丁检测不够就补 4 个」—— 判断完全正确。
             *
             * 原逻辑的病灶：
             *  · showCached 用快照 ids 直接出图（快照可能是旧的、可能只有 6 个）
             *  · 300ms 后网络回来，主路径凑满 10 个 → 画面跳变补上 4 个
             *
             * 现在：**凑不满 10 个就不出这一帧**，直接等主路径一次 publish 满 10 个。
             * `keepOld` 那段会兜住「上一次已经在显示的 hero」，所以不会出现白闪。
             */
            /**
             * **优先用本地影片池摇**（2026-12-01）。
             *
             * 池子已有货时直接 `poolHero`（内部已含「第 1 位继续观看」），
             * 不再走 `pickResumeFirst` 二次摇号 —— 那样会和主路径出的第一批不同。
             * 池子为空（首次安装/新账号）才退回 `fallbackHero + pickResumeFirst`。
             */
            val pooled = poolHero(cached)
            val base = pooled ?: fallbackHero(cached)
            /**
             * 每次都用当前时间当 seed —— 保证「每次进来都是新的一批」。
             */
            val seedNow = System.currentTimeMillis()
            val hero = if (pooled != null || base.isEmpty()) base
            else pickResumeFirst(cached, base, seedNow)
            val enough = hero.size >= HERO_SIZE
            /**
             * 用户口径（2026-11-26）**绝不让 hero 变空**。
             *
             * HomeScreen 里 `hasHero = data.hero.isNotEmpty()`，
             * 一旦为空，hero 那个 item 会被整个移除、换成 12dp 的 Spacer
             * → 顶部整块消失，用户看到的就是一次白闪。
             *
             * 所以这里如果算出来是空（缓存里没有该账号的对应条目），
             * 就保留上一次已经在显示的 hero，宁可短暂显示旧图也不闪。
             */
            val keepOld = (_state.value as? Load.Ready)?.value?.hero.orEmpty()
            /**
             * 够 10 个才用新的；不够就保留上一次的（通常也是满 10 个），
             * 绝不让首页顶部先出 6 个再跳变。
             */
            /**
             * 用户口径（2026-11-27，#2 第三版）**不足 10 个时保留旧 hero，但会记一条日志**。
             *
             * 之前这里是静默兜底，导致「只有 3 个」这种问题在日志里完全看不见。
             * 现在打点，方便下次直接定位到底是快照只有 3 个、还是池子只有 3 个。
             */
            /**
             * 用户口径（2026-11-27，#2 第五版）**切账号必须立刻出图，不能等**。
             *
             * 上一版我让「不足 10 个就发空列表」，结果切账号要等 3 秒才看到轮播
             * （用户实测）—— 为了不生硬地把数量跳变消掉，却把首屏响应速度搞坏了。
             *
             * 这两个诉求的正确平衡：
             *  · 有快照 → 立刻显示（哪怕 6 个），先让用户看到东西
             *  · 主路径随后补齐到 10 个（数量变化只在第一次进入时发生一次）
             *
             * 用户要的是「别等」，不是「宁可空着」。所以这里改回「有多少先给多少」。
             */
            val useHero = hero.ifEmpty { keepOld }
            android.util.Log.i(
                "ETKN-Hero",
                "showCached: snapshot=${fromSnapshot.size} hero=${hero.size} " +
                    "enough=$enough keepOld=${keepOld.size} use=${useHero.size} " +
                    "alreadyPublished=$heroPublished key=$heroPublishedKey",
            )
            /**
             * **统一走 publishHero 出图**（2026-12-01 重做）。
             *
             * 原来这里直接 `_state.value = Load.Ready(cached.copy(hero = useHero))`，
             * 绕过了 publishHero —— 等于开了第二个出图口子。
             *
             * **2026-12-01 竞态修复**：用 heroGate 互斥，
             * 保证「谁先决定出图」这件事只有一个赢家。
             * 之前 showCached 和 launcherShuffle 是两条独立协程，
             * 谁先跑完谁先发 → 后完的那个看不到 heroPublished 的更新 → 又发一批。
             *
             * **注意：首屏这批只用来「先占位」，不是最终结果。**
             * 主路径（launcherShuffle）拿到网络数据后必须能覆盖它 ——
             * 用户明确要求「不要缓存」，首屏这批本来就是缓存里抽的。
             * 所以这里发布时 force=true，把「已发布」标记留给主路径用
             * （主路径用它来判断「首屏是不是已经出过图」，但首屏这批
             *   本身随时允许被主路径顶掉）。
             */
            _state.value = Load.Ready(cached.copy(hero = keepOld))
            synchronized(heroGate) {
                if (heroSrc == null) {
                    /**
                     * 2026-12-03（#355）**本地池摇出来的就是最终结果，直接定稿**。
                     *
                     * ## 用户反馈
                     * 「打开首页过 1 秒多轮播图会刷新闪一下」
                     *
                     * ## 原因
                     * 这里原来一律发 `FIRST`（占位）。1 秒后 `load()` 网络返回，
                     * `launcherShuffle()` 又从**同一个本地池**重摇一批发 `FINAL`，
                     * 把首屏这批整批顶掉 —— 两次随机必然不同，所以肉眼看到整块换图。
                     *
                     * 但池子（`HeroPool`）本来就是本地磁盘数据，`showCached` 摇的和
                     * `launcherShuffle` 摇的是同一个池：**没有任何理由摇两次**。
                     *
                     * 所以：池子有货（`pooled != null`）→ 首屏这批就是正式结果，发 `FINAL`，
                     * 主路径看到已定稿就不会再摇。只有退到 `fallbackHero`（池子空）时
                     * 才发 `FIRST` 占位，等主路径用网络数据补齐。
                     */
                    /**
                     * 2026-12-03（#363）**缓存里没有「继续观看」时不许定稿**。
                     *
                     * 如果 `cached.resume` 为空，这批 hero 的第 1 位就不是「继续播放」。
                     * 一旦标成 FINAL，`gFinalizedKey` 会锁死 → 后面网络 load() 带回
                     * 真正的 resume 列表也覆盖不了 → 用户第一眼看到的永远是错的。
                     */
                    val src = if (pooled != null && cached.resume.isNotEmpty()) {
                        HeroSrc.FINAL
                    } else {
                        HeroSrc.FIRST
                    }
                    /**
                     * 2026-12-03（#368）**缓存里完全没有「继续观看」时，先不出轮播**。
                     *
                     * 用户实证：切账号后第 1 页固定显示同一部最新入库影片，
                     * 而且一直换不掉 —— 因为那一批是 `fallbackHero` 抽的，
                     * 发出去之后被当成"已有批在显示"，主路径就不敢覆盖（见下面 else 分支）。
                     *
                     * 现在：`cached.resume` 为空就不发，等网络 `load()` 带回真实
                     * 继续列表后由主路径一次性发布。宁可顶部空 1 秒，
                     * 也不把错的片子钉在第 0 页。
                     */
                    if (cached.resume.isEmpty()) {
                        android.util.Log.i(
                            "ETKN-Hero",
                            "showCached: cached.resume 为空，跳过发布，等网络数据",
                        )
                    } else {
                        publishHero(useHero, src = src)
                    }
                }
                /* 已经有批在显示 → 不发，等主路径用网络数据定稿 */
            }
        }
    }

    /**
     * **同一时刻只允许一个 load() 在跑**（2026-12-01 第四次修）。
     *
     * ## 日志证据（切账号后 3 秒内出了两批 FINAL）
     * ```
     * 12:59:57.504  FIRST   first=item-37264
     * 13:00:00.640  FINAL   first=item-26530   ← load #1
     * 13:00:00.804  FINAL   first=item-36228   ← load #2（只隔 164ms）
     * ```
     * 切账号时同时有两个 `load()`：账号切换监听触发一个、
     * `init` 那个还在跑（或 itemChanges/serverEvent 又触发了一个）。
     * 两个各自 `launcherShuffle` → 各摇一批 → 画面被换两次。
     *
     * ## 现在
     * 新 load 进来时，如果上一个还没跑完，**取消上一个**再跑新的。
     * 取消而不是丢弃，是因为新的一定是「更新的状态」，
     * 留旧的反而会用过期数据覆盖。
     */
    private var loadJob: Job? = null

    private fun load(manual: Boolean = false) {
        if (manual) _refreshing.value = true
        loadJob?.cancel()
        loadJob = viewModelScope.launch {

            try {
                val data = withContext(graph.cacheUse(ResponseCache.Mode.Store)) { fetch() }
                    .let { fresh ->
                        /**
                         * **旧 hero 只当占位，不参与最终结果**（2026-11-30 重构）。
                         *
                         * 用户原话：
                         * ```
                         * 「每次进去都是第一页正常刷新，后边那7个都是原先那些，
                         *   然后要刷新一下才能出来，老慢」
                         * 「我都让你重新做了，重构重构这个」
                         * ```
                         *
                         * ## 为什么留着旧 hero
                         * 数据还没到时如果 hero 为空，HomeScreen 会把整个轮播区移除
                         * → 页面往上一跳（白闪）。
                         * 所以先拿上一批占着位置，视觉上不空。
                         *
                         * ## 关键：它只是占位
                         * 下面的 `loadHero()` 算完后会**整批替换**，
                         * 不做任何「保留前缀」的合并 —— 这就是之前那 7 个不刷新的根源。
                         */
                        val keep = (_state.value as? Load.Ready)?.value?.hero.orEmpty()
                        fresh.copy(hero = keep)
                    }
                val fromCache = (_state.value as? Load.Ready) != null && lastLoad == 0L
                lastLoad = System.currentTimeMillis()
                _state.value = Load.Ready(data)
                val cur = graph.sessions.current
                val defaultKey = graph.sessions.accounts.firstOrNull()?.defaultKey
                if (defaultKey == null || cur?.key == defaultKey) {
                    LauncherEntries.publishResume(graph.app, data.resume, keep = cur?.privateAccount == false)
                }

                /**
                 * **每次 load 都重算 hero**（2026-11-30 重构）。
                 *
                 * 原来这里有三个条件（heroShort / manual / fromCache），
                 * 只有其中一个成立才重算 —— 正常进首页时 hero 已经满了，
                 * 三个都不成立 → **不重算** → 看到的就是上一批。
                 *
                 * 用户明确要求「每次打开 app 都刷新」，所以这里无条件重算。
                 * 计算在后台协程里，不阻塞首屏渲染。
                 */
                /**
                 * **轮播改用「本地影片池 + 摇号」**（2026-11-30 重构）。
                 *
                 * 用户原话：
                 * ```
                 * 「你直接在这个APP的后台做一个，把所有影片的名全缓冲到一个池子里，
                 *   然后你每次打开，你就直接在这池子里随机摇就完事了呗，
                 *   摇出来名，然后再加载信息」
                 * 「每次打开之后，你都重新刷新这个影片池，
                 *   有变化你就更新，没变化就不动」
                 * ```
                 *
                 * ## 执行顺序
                 * ```
                 * ① 池子有货 → 立刻摇 8 个名字发出去（毫秒级，画面马上有内容）
                 * ② 后台重建池子（有变化才写盘，不影响前台）
                 * ③ 池子重建完 → 再摇一次、补齐详情
                 * ```
                 * 这样每次打开都是新的 8 个，且不依赖网络往返。
                 */
                /**
                 * **只走「本地池摇号」这一条路**（2026-11-30 重构）。
                 *
                 * 原来这里是 `launcherShuffle + loadHero` 两套并存，
                 * 各自调 publishHero，谁后算完谁覆盖 —— 结果就是
                 * 「先看到新的一批，等一下又被旧的覆盖掉」。
                 *
                 * 现在删掉 loadHero，轮播只有一个来源：本地影片池。
                 */
                launcherShuffle(data, manual = manual)
            } catch (error: Exception) {
                if (_state.value !is Load.Ready) _state.value = Load.Failed(error.userMessage())
            } finally {
                _refreshing.value = false
            }
        }
    }


    private suspend fun fetch(): HomeData = coroutineScope {
        val viewsJob = async { api.views() }
        // Shelves come from the libraries themselves, including those inside a group.
        val librariesJob = async { api.libraries() }
        /**
             * **继续观看拉全量，不再写死 20 条**（2026-11-30）。
             *
             * 用户原话：
             * ```
             * 「我感觉好像是你这个应用有问题，它最多就能显示20个好像继续观看」
             * ```
             * 判断正确 —— 这里原本硬编码 `resume(20)`，
             * 而服务端实际有 27 条，用户只能看到前 20 条。
             * 现在拉全量（limit 给一个大值，服务端有多少给多少）。
             */
            val resumeJob = async { runCatching { api.resume(RESUME_LIMIT_ALL) }.getOrDefault(emptyList()) }
        val countsJob = async { runCatching { api.libraryCounts() }.getOrNull() }
        val views = viewsJob.await()
        val libraries = librariesJob.await()
        val videoLibraries = libraries.filter { it.collectionType !in NON_LATEST }
        val shelves = videoLibraries.map { library ->
            async {
                val types = when (library.collectionType) {
                    "movies" -> "Movie"
                    "tvshows" -> "Series"
                    else -> null
                }
                LatestShelf(library, runCatching { api.latest(library.id, types, 20) }.getOrDefault(emptyList()))
            }
        }
        val music = libraries.firstOrNull { it.collectionType == "music" }?.let { library ->
            async {
                runCatching {
                    library to api.musicList(library.id, "albums", "", 0, 20, newest = true).items
                }.getOrNull()
            }
        }
        HomeData(
            resume = resumeJob.await(),
            libraries = views,
            latest = shelves.awaitAll().filter { it.items.isNotEmpty() },
            musicLatest = music?.await()?.takeIf { it.second.isNotEmpty() },
            counts = countsJob.await(),
        )
    }

    private fun refreshResume() {
        viewModelScope.launch {
            val resume = runCatching { api.resume(RESUME_LIMIT_ALL) }.getOrNull() ?: return@launch
            lastLoad = System.currentTimeMillis()
            _state.update { current -> if (current is Load.Ready) Load.Ready(current.value.copy(resume = resume)) else current }
        }
    }

    /**
     * 用户口径（2026-11-23）轮播图：
     * · 不读服务端 `PersonalRecommendations`（服务端 media.item_vectors 是空表，
     *   personal_vector 推荐实测一直返回 0 条，还会因为缺 ShuffleSeed 报 400）
     * · 从本账号所有影视库各自取一批，合并去重后**整体打乱**随机抽 8 部
     * · 按账号独立，**「上次生成满 12 小时」才换一批**（不是按日历 0 点/12 点换）
     *
     * 为什么不用日历桶：用户两天没打开 App，一打开日历桶早变了好几轮，
     * 但更关键的是「上午看到一批好片、下午再打开就换掉了，找不回来」。
     * 现在改成记 lastShownAt：不足 12 小时就用上次那 8 个 id，
     * 超过 12 小时才重抽。这样「一天开十次」看到的都是同一批，
     * 「两天没开」一进来就是新的一批。
     */
    private fun loadHero(data: HomeData, quiet: Boolean = false, manualHero: Boolean = false) {
        heroJob?.cancel()
        heroJob = viewModelScope.launch {
            computeHero(data, quiet, manualHero)
        }
    }

    private suspend fun computeHero(data: HomeData, quiet: Boolean, manualHero: Boolean) {
            val accountKey = sessionKey()
            lastHeroAccountKey = accountKey
            /**
             * **去掉快照复用**（2026-11-30 用户口径：轮播不缓存本地）。
             *
             * 用户原话：
             * ```
             * 「轮播图不要缓存本地，每次打开app或者切换账号，都要刷新」
             * ```
             *
             * 原来这里有一大段：读快照 → 2 小时内沿用 → 只修第 1 位 → 不足才重抽。
             * 现在整段删除，每次进首页 / 切账号都走下面的完整抽签流程。
             */
            val seed = System.currentTimeMillis()
            /**
             * 轮播图 = 所有媒体库的片子全部汇总 → 整体打乱 → 随机取 7 个（+ 第 1 位继续播放 = 共 8 个）。
             *
             * 明确不要分层抽样（不按库轮流取、不给每个库配额）。就是全量池打乱。
             * 种子用当前时间 —— 每次进首页/切账号都重新抽（用户要求不缓存）。
             */
            /**
             * **改成「全库所有影片」**（2026-11-30 用户口径）。
             *
             * 用户原话：
             * ```
             * 「轮播图除了第一个位置刷新了继续观看之外，其他的没咋刷新，
             *   应该不是从这个账号的全库所有影片随机抽出来7个」
             * ```
             * 判断完全正确。
             *
             * ## 原来的问题
             * 这里调的是 `api.latest(库, 类型, 60)` —— `/Items/Latest` 是
             * **「按入库时间倒序，取最新 60 条」**，不是全库。
             * ```
             * 实测 h 账号：全库 1018 条，Latest 只能捞到每库最新 60 条（最多 240 条）
             * → 剩下 700+ 部永远进不了池子
             * → 每次打乱都在这批"最新片"里滚，看起来就像"没刷新"
             * ```
             *
             * ## 现在
             * 每个库用 `libraryItems()` 翻页拉**全量**（Recursive=true），
             * 再合并成一个池子。库多时并发拉，每库内部顺序翻页。
             *
             * 代价：h 账号 4 个库共 1018 条，约 3 次翻页请求 × 4 库并发 = 一下就回来。
             */
            /**
             * **一次请求拿全库样本，立刻出结果**（2026-11-30 重构，修「后 7 个老慢」）。
             *
             * 用户原话：
             * ```
             * 「它只有第一页刷新是正常的，是要我要那样的东西，后边那7个都按照第一页刷新那么弄」
             * 「咋就这么费劲呢」
             * ```
             *
             * ## 上一版为什么慢
             * 为了「真的从全库随机」，每个库翻页拉全量（h 账号 1018 条 = 3 次翻页 × 4 库）。
             * 虽然并发，但**必须等所有翻页都结束**才能开始抽签
             * → 首屏轮播要等 1~2 秒才替换，用户感觉「后 7 个要刷一下才出来」。
             *
             * ## 现在
             * **每库一次请求取 300 条，不翻页** ——
             * ```
             * 一次往返（约 100-200ms），4 个库并发 → 总耗时 ≈ 单个请求
             * 拿到后立刻在客户端打乱抽 8 个 → 跟第 1 页一样快
             * ```
             *
             * ## 为什么不用服务端 Random 排序
             * 实测 `SortBy=Random` 两次请求返回**完全相同**的结果
             * （服务端用的是固定种子，不是每次重新洗牌）。
             * 所以改为「客户端在取回的样本里打乱」——
             * 样本虽然每次相同，但 300 条里挑 7 个每次结果都不同。
             *
             * 每库 300 条：h 账号最大库 835 条，覆盖 36%，
             * 抽 7 个的随机性足够；比原来「每库最新 60 条」宽 5 倍。
             */
            /**
             * **先发一批用第一个库的结果，剩下的到齐再整批替换**（2026-11-30 重构）。
             *
             * 用户原话：
             * ```
             * 「它只有第一页刷新是正常的……后边那7个都按照第一页刷新那么弄」
             * 「咋就这么费劲呢」
             * ```
             *
             * ## 为什么要分两步
             * 4 个库并发各取 300 条，**必须等全部返回**才能开始抽签 ——
             * 最慢的那个库决定整体耗时。用户感知就是「后 7 个要等一下才出来」。
             *
             * 现在：
             * ```
             * 第 1 步：哪个库先回来，就用它 300 条立刻抽 8 个发布（约 100ms）
             * 第 2 步：全部库到齐后，用完整池子重抽 8 个，整批替换
             * ```
             * 第 1 步让画面立刻有内容、且**每次都不一样**（客户端打乱），
             * 第 2 步补上真正的全库随机性。两步都是整批替换。
             */
            val pool = coroutineScope {
                val jobs = data.libraries
                    .filter { it.collectionType !in NON_LATEST }
                    .map { lib ->
                        async {
                            runCatching {
                                val types = when (lib.collectionType) {
                                    "movies" -> "Movie"
                                    "tvshows" -> "Series"
                                    else -> null
                                }
                                api.libraryItems(
                                    LibraryQuery(parentId = lib.id, includeTypes = types),
                                    start = 0,
                                    limit = HERO_POOL_PAGE,
                                ).items
                            }.getOrDefault(emptyList())
                        }
                    }
                /**
                 * **第 1 步：哪个库先回来，就先出一批**。
                 *
                 * `jobs` 是按库顺序排的，但网络返回顺序不固定。
                 * 这里等第一个非空结果 —— 已经有内容的库立刻可用于抽签，
                 * 用户看到轮播马上换成新的（约 100ms），不用等最慢那个库。
                 */
                if (jobs.isNotEmpty()) {
                    /**
                     * 注意这里**不能 `awaitAll()`** —— 那会等所有库完成，等于没提速。
                     * 逐个 `await()`，拿到第一个非空结果就先用。
                     */
                    for (job in jobs) {
                        val part = job.await()
                        if (part.isNotEmpty()) {
                            val quick = pickResumeFirst(
                                data,
                                part.shuffled(Random(seed)).take(HERO_RANDOM_SIZE),
                                seed,
                            )
                            if (quick.isNotEmpty()) publishHero(quick)
                            break
                        }
                    }
                }
                /* 第 2 步：用完整池子重抽，整批替换 */
                jobs.awaitAll().flatten()
            }
            /**
             * 用户口径（2026-11-27）**凑不满 10 个时放宽 backdrop 要求**。
             *
             * 原来硬性 `filter(::hasBackdrop)`：没有横版背景图的条目直接丢掉，
             * 小库 / 新账号扣完就剩不到 10 个 → 轮播数量永远不够。
             *
             * 现在两级：
             *  ① 优先「有 backdrop 且没看完」—— 效果最好
             *  ② 不足 HERO_SIZE 个 → 把上一轮被过滤掉的也加进来
             *     （HeroCarousel 那边本来就有海报兜底，取不到横图会用竖版）
             */
            val strict = pool.asSequence()
                .filter(::hasBackdrop)
                .filter { !isFinished(it) }
                .distinctBy { it.id }
                .toList()
            val candidates = if (strict.size >= HERO_SIZE) {
                strict
            } else {
                val extra = pool.asSequence()
                    .filter { !isFinished(it) }
                    .filter { cand -> strict.none { it.id == cand.id } }
                    .distinctBy { it.id }
                    .toList()
                strict + extra
            }
            if (candidates.isNotEmpty()) {
                /**
                 * 用户口径（2026-11-26）**主路径也必须插「继续播放位」**。
                 *
                 * 修的问题：第 1 个轮播不是「继续观看」里的剧，而且闪一下就没了。
                 *
                 * 根因：上一版只给「首屏 showCached」和「兜底分支」加了
                 * pickResumeFirst，**漏了这条主路径**（网络数据回来走的正是这里）。
                 * 于是：首屏正确 → 1 秒后主路径覆盖成纯随机 → 用户看到闪一下变错。
                 *
                 * 现在三条路径统一：第 1 位=继续播放随机 1 部，后 7 位=全库随机（不分层）。
                 */
                    val randomRest = candidates.shuffled(Random(seed)).take(HERO_RANDOM_SIZE)
                val picked = pickResumeFirst(data, randomRest, seed)
                /**
                 * 用户口径（2026-11-27，#2 第三版）**凑不满就现场从服务端再补一轮**。
                 *
                 * 现象：h 账号进来只有 3 个圆点，服务端直查却有 50 个合格候选。
                 * 说明 `data.latest` 这条链路在某些情况下给不全（缓存/首屏/时序都可能）。
                 *
                 * 与其继续猜是哪一环阉了数据，不如在「最终结果」上加一道硬保障：
                 * 算完如果还不到 HERO_SIZE，就按库 id 直接从服务端再拉一次补足。
                 * 这一步很便宜（一次并发请求），但能保证用户永远看到满 10 个。
                 */
                val finalPicked = if (picked.size >= HERO_SIZE) {
                    picked
                } else {
                    /**
                     * 注意：`async` 必须在 coroutineScope 里（否则 Kotlin 报 deprecation 且编译失败）。
                     * 这里外面包 coroutineScope，内层 runCatching 只包网络异常。
                     */
                    val extra = runCatching {
                        coroutineScope {
                            data.libraries
                                .filter { it.collectionType !in NON_LATEST }
                                .map { lib ->
                                    async {
                                        val t = when (lib.collectionType) {
                                            "movies" -> "Movie"
                                            "tvshows" -> "Series"
                                            else -> null
                                        }
                                        runCatching { api.latest(lib.id, t, HERO_POOL_PER_LIBRARY) }
                                            .getOrDefault(emptyList())
                                    }
                                }.awaitAll().flatten()
                                .filter(::hasBackdrop)
                                .filter { !isFinished(it) }
                                .distinctBy { it.id }
                        }
                    }.getOrDefault(emptyList())
                    val have = picked.map { it.id }.toSet()
                    val merged = picked + extra.filter { it.id !in have }
                    android.util.Log.i(
                        "ETKN-Hero",
                        "hero 补足: picked=${picked.size} extra=${extra.size} final=${merged.size}/${HERO_SIZE}",
                    )
                    merged.take(HERO_SIZE)
                }
                publishHero(finalPicked)
                return
            }
            // 连库列表都还没到（首屏缓存路径）时退回旧的兜底，别让轮播空着
            if (!quiet) {
                val fallback = fallbackHero(data)
                if (fallback.isNotEmpty()) {
                    val randomRest = fallback.shuffled(Random(seed)).take(HERO_RANDOM_SIZE)
                    val picked = pickResumeFirst(data, randomRest, seed)
                    /**
                     * 用户口径（2026-11-27，#2 第四版）**兜底分支也不许发半截**。
                     *
                     * 这里是「连库列表都还没到」的极端情况，池子可能只有几个。
                     * 与其先发 3~6 个让用户看到跳变，不如不发 —— 等 loadHero 的
                     * 主路径（会现场从服务端补拉）一次性给出满 8 个。
                     */
                    if (picked.size >= HERO_SIZE) {
                        publishHero(picked)
                    } else {
                        android.util.Log.i(
                            "ETKN-Hero",
                            "兜底分支不足 ${HERO_SIZE} 个（${picked.size}），跳过不发布",
                        )
                    }
                }
            }
    }

    /** 账号 key（serverId|userId），轮播按账号独立。 */
    private fun sessionKey(): String? =
        (graph.sessions.state.value as? xyz.etkn.mobile.data.session.SessionState.SignedIn)?.session?.key

    /** 轮播候选池：本账号所有影视库各取一批，合并去重。 */
    private suspend fun heroPool(data: HomeData): List<Item> = coroutineScope {
        data.latest.map { shelfData ->
            async {
                val types = when (shelfData.library.collectionType) {
                    "movies" -> "Movie"
                    "tvshows" -> "Series"
                    else -> null
                }
                runCatching { api.latest(shelfData.library.id, types, HERO_POOL_PER_LIBRARY) }
                    .getOrDefault(emptyList())
            }
        }.awaitAll().flatten()
            .asSequence()
            .filter(::hasBackdrop)
            .distinctBy { it.id }
            .toList()
    }

    /**
     * 用户口径（2026-11-27）**填充只往后加，不动前面已经显示的**。
     *
     * 用户原话：「你填充的时候，前边已经显示的就不要再刷新填充了，
     * 要不就会让我感觉到是在用原来的老缓存，然后刷新了一下新缓存」。
     *
     * 所以：新算出来的 [items] 只用来补「当前位置之后还空着的那几页」。
     * 已经在显示的那几页原样保留 —— 用户看到的是一段内容慢慢变长，
     * 而不是前几张图被换掉。
     *
     * 例外：当前 hero 为空（刚启动/刚切账号）时，整批都是新的，直接用它。
     */
    /**
     * **轮播摇号**：从本地影片池随机抽 8 个（2026-11-30 重构）。
     *
     * 用户原话：
     * ```
     * 「你直接在这个APP的后台做一个，把所有影片的名全缓冲到一个池子里，
     *   相当于这个池子就专门存它，然后你每次打开，你就直接在这池子里随机摇就完事了呗，
     *   摇出来名，然后再加载信息」
     * 「每次打开之后，你都重新刷新这个影片池，有变化你就更新，没变化就不动」
     * ```
     *
     * ## 两步
     * ```
     * ① 先用本地池摇一批（毫秒级，画面立刻有内容）
     * ② 后台重建池 → 建完再摇一次（拿到最新数据）
     * ```
     *
     * ## 「摇出来名，再加载信息」
     * 池里只有 (id, name)。摇出 id 后：
     * ```
     * 立刻构造 Item(id, name) 发出去 → 首页能显示标题和占位底色
     * 海报由 Coil 按 id 拼 URL 异步加载
     * 完整信息进详情页时才请求
     * ```
     * 所以不用等任何网络请求就能出画面。
     */
    /** 上一次摇号的时间戳 + 账号，用于防抖（切账号时会连着触发两次 load）。 */
    private var lastShuffleAt = 0L
    private var lastShuffleKey: String? = null

    /**
     * **本次进首页是否已经发布过轮播**（2026-12-01）。
     *
     * 修「轮播先显示旧图、再跳成新图、图还得重新下载」：
     * 启动有两条路各自发布 hero ——
     * ① showCached()  用 ResponseCache 抽一批（A）
     * ② launcherShuffle() 用 HeroPool 摇一批（B）
     *
     * A 和 B 必然不同 → 用户看到图被换掉一次，
     * 而且新图的 id 变了 → pager 的 key 变化 → 整页重建 → 图片重新下载 →
     * 「新标题先出来、图是空白、过一会儿才补上」。
     *
     * 现在：**谁先发布谁定稿**。launcherShuffle 发布后置 true，
     * showCached 发现已发布就不再覆盖（反之亦然）。
     * 这样启动只出一次图，不跳、也不重复下载。
     */
    /**
     * **首屏已发布轮播时对应的账号**（2026-12-01 二次修）。
     *
     * 用户反馈：切账号后轮播还是会跳一下（视频里第 6 秒顶部大图整块换掉）。
     *
     * ## 为什么上一版没修干净
     * ```
     * init { showCached(); load() }
     * ```
     * `showCached()` 用的是**旧账号**的 HeroPool 摇一批（A），发布后置
     * `heroPublished = true`；
     * 紧接着 `load()` 发现 accountKey 变了 → 把 heroPublished 重置成 false
     * → 用**新账号**的池子再摇一批（B）→ 两批不同，图被换掉。
     *
     * 「谁先发布谁定稿」只解决了「同一账号内的双发」，
     * 没解决「先后分属两个账号」的情况。
     *
     * ## 现在
     * 首屏发布时记下这一批属于哪个账号（`heroPublishedKey`）。
     * `launcherShuffle` 发现**账号没变** → 保持不动；
     * **账号变了** → 允许覆盖（这是必然要换的，新账号就该有新图），
     * 但会先把旧账号那一批清掉，避免「旧图闪一下再换」。
     */
    @Volatile
    private var heroPublished = false

    /** 首屏那批轮播属于哪个账号；null 表示还没发布过。 */
    @Volatile
    private var heroPublishedKey: String? = null

    /**
     * **当前这批图是哪条路发的**（2026-12-01）。
     *
     * 用户口径（原话）：
     * ```
     * 「那明明都已经出来了，为啥还要再刷新一次呢」
     * 「我都已经说了不要缓存，那说明出来的那个不是缓存呀」
     * ```
     *
     * `showCached` 抽的是**缓存数据**（ResponseCache 里的 latest），
     * `launcherShuffle` 抽的是**网络数据**。
     * 用户看到的「跳一下」= 先看了缓存那批，网络回来后又换成另一批。
     *
     * 所以定稿权必须给主路径：
     * ```text
     * 首屏（cached）：可以立刻出，status=FIRST
     * 主路径（net） ：必须能顶掉 FIRST，status=FINAL
     * 之后任何路径 ：看到 FINAL 就不再发
     * ```
     */
    private enum class HeroSrc { FIRST, FINAL }

    @Volatile
    private var heroSrc: HeroSrc? = null


    private fun launcherShuffle(data: HomeData, manual: Boolean = false) {
        val accountKey = sessionKey()
        val context = graph.app

        /**
         * **首屏已经用本账号的池子出过图 → 主路径不再重摇**（2026-12-01 二次修）。
         *
         * ## 用户反馈
         * 切账号后轮播还是会跳一下：视频里第 6 秒顶部大图整块换掉。
         *
         * ## 根因
         * 这两处都调 `poolHero(...)` 用**同一个池子**，但各自 `randomOrNull`
         * → 摇出来的必然不是同一批：
         * ```
         * init {
         *   showCached()        → 池子摇一批 A → publishHero(A)
         *   load() → launcherShuffle → 池子再摇一批 B → publishHero(B)
         * }
         * ```
         * A 和 B 都是「本账号池子里随机 8 个」，
         * 但随机必然不同 → 用户看到图整块换掉一次。
         *
         * 上一版只加了「谁先发布谁定稿」，但 launcherShuffle 里
         * `accountKey != lastShuffleKey` 在切账号时第一次就成立，
         * 把 `heroPublished` 重置成 false，闸门等于没生效。
         *
         * ## 现在
         * 用 `heroPublishedKey` 判断「当前显示的那批是不是本账号的」：
         *  · 是 → 说明首屏已经出过图，主路径不再摇，只更新下面货架
         *  · 否（真换了账号，或还没发布过）→ 允许摇号覆盖
         *
         * 下拉刷新（manual=true）维持原口径：不换轮播。
         */
        /*
         * 判断 + 摇号发布放在锁里，避免和 showCached 抢跑（见 heroGate 注释）。
         * 注意只锁「读标志 → 发布」这一段，
         * HeroPool.rebuild 那种耗时操作绝不能放进来。
         */
        /**
         * 2026-12-03（#355）**「跳过摇号」不再等于「整个函数返回」**。
         *
         * ## 为什么改
         * 原来这两处直接 `return`，于是后面的 `HeroPool.rebuild(...)` 永远跑不到 ——
         * 池子从此再也不会更新（只有首次安装那一次建过）。
         *
         * 现在用 `skipRoll` 标记：跳过的是「摇号 + 发布」，
         * 后面的池子重建照常执行（它只更新磁盘，不动画面）。
         */
        var skipRoll = false
        /** 2026-12-03（#368）第 0 页不是继续播放里的片 → 绕过闸门强制覆盖。 */
        var forceOverride = false

        synchronized(heroGate) {
            if (heroSrc == HeroSrc.FINAL && accountKey == heroPublishedKey) {
                /**
                 * 2026-12-03（#368）**定稿也要查第 0 页对不对**。
                 *
                 * 用户实证：切账号后第 1 张固定显示同一部最新入库影片，
                 * 怎么切都换不掉。
                 *
                 * 原因：那一批是 `fallbackHero` 抽的占位图，却被标成了 FINAL；
                 * 定稿之后主路径一进来就走这个分支直接跳过，
                 * 再也没有机会用真正的 `data.resume` 覆盖。
                 *
                 * 现在多一道校验：**如果拿到真实继续列表，而当前第 0 页不在里面**，
                 * 就不许跳，强制重新摇一批覆盖掉。
                 */
                val currentFirst = (_state.value as? Load.Ready)?.value?.hero?.firstOrNull()?.id
                val resumeIds = data.resume.map { it.id }.toSet()
                val firstIsValid = currentFirst == null ||
                    resumeIds.isEmpty() ||
                    currentFirst in resumeIds
                if (firstIsValid) {
                    android.util.Log.i(
                        "ETKN-Hero",
                        "主路径跳过图：本账号($accountKey)已定稿",
                    )
                    /* 跳过摇号也要同步「上次账号」，否则下一轮同账号会被误判成切账号 */
                    lastShuffleKey = accountKey
                    lastShuffleAt = System.currentTimeMillis()
                    skipRoll = true
                } else {
                    android.util.Log.w(
                        "ETKN-Hero",
                        "定稿的第0页($currentFirst)不在继续播放列表(${resumeIds.size} 部)里 → 强制重摇",
                    )
                    forceOverride = true
                }
            }
        }

        /* 下拉刷新且已有轮播 → 不摇号、不换图（但也要让池子照常重建） */
        if (!skipRoll && manual && heroPublished) {
            android.util.Log.i("ETKN-Hero", "下拉刷新：轮播保持不动")
            skipRoll = true
        }

        /**
         * **摇号防抖**（2026-11-30，修「切换账号第一页刷新两次」）。
         *
         * 用户反馈：
         * ```
         * 「切换账号好像第一页刷新了两次？」
         * ```
         *
         * ADB 日志证实：切账号后 `load()` 被触发了两次
         * ```
         * 22:34:05  池子重建完成: 0 条     ← 第一轮，池子还没建好
         * 22:34:08  池子重建完成: 1018 条  ← 第二轮
         * ```
         * 两轮都调了 `launcherShuffle` → 两组 `publishHero`
         * → 轮播第 1 页闪了两次。
         *
         * ## 现在
         * 同一账号 3 秒内只摇一次（实测两轮 load 相隔约 3 秒）。
         * 切开账号的第一次（池子空 → 0 条）会被跳过，
         * 等第二次（1018 条）才真正摇号发布。
         */
        val now = System.currentTimeMillis()
        /* 下拉刷新是用户明确要求换一批，不受防抖限制 */
        if (!skipRoll && !manual && accountKey == lastShuffleKey && now - lastShuffleAt < 3_000L) {
            android.util.Log.i("ETKN-Hero", "摇号防抖跳过（${now - lastShuffleAt}ms 内重复触发）")
            skipRoll = true
        }
        /**
         * 2026-12-03（#368）**防抖时间戳只在「真的发布了」之后才写**。
         *
         * 原来这里在判断完 `skipRoll` 就立刻写 `lastShuffleAt = now` ——
         * 哪怕下面 `hadPool == false`、一张图都没发出去，时间戳也已经占了。
         * 结果：池子是空的 → 这次没发布 → 池子重建完成后想补摇，
         * 却被刚才那个"假的"时间戳当成「3 秒内已摇过」直接跳过
         * → 轮播一直空着，或者停在兜底图上换不掉。
         *
         * 现在两处真正发布成功的地方各自写时间戳（见下）。
         */
        var shufflePublished = false

        /* ① 本地池摇一批，立刻出画面（已定稿则跳过，避免整批换图闪一下） */
        val pool = HeroPool.read(context, accountKey)
        val hadPool = pool.isNotEmpty()
        if (!skipRoll && hadPool) {
            publishHero(shuffleFromPool(data, pool), force = forceOverride)
            shufflePublished = true
        }

        /* ② 后台重建池（有变化才写盘），建完再摇一次 */
        viewModelScope.launch {
            val libs = data.libraries
            if (libs.isEmpty()) return@launch
            val count = runCatching {
                HeroPool.rebuild(
                    context = context,
                    accountKey = accountKey,
                    api = api,
                    libraries = libs,
                    skipTypes = NON_LATEST,
                )
            }.getOrDefault(0)
            /**
             * **重建完不再重摇**（2026-11-30，修「后面又刷新了一次、跳一下」）。
             *
             * 用户原话：
             * ```
             * 「再刷新一次就会有中跳了一下的感觉，后面的影片应该也是，又刷新了一次」
             * ```
             *
             * ## 为什么会跳
             * 进页面时已经用**旧池**摇过一次并发布了（第 1 步）。
             * 重建完成后又摇一次（第 2 步）——
             * 摇号是随机的，两次结果必然不同 →
             * 用户看到的就是「先给一批，然后整批被换掉」= 跳一下。
             * 而且第 1 步和第 2 步之间隔了 1-3 秒，跳得非常明显。
             *
             * ## 现在
             * ```
             * 本次打开：只摇一次、只发布一次（用当时的池子）
             * 重建结果：只更新池子本身，留给下次打开用
             * ```
             * 这样每次打开画面稳定不动，但每次打开内容都是新的
             *（因为每次都是新摇号，而不是沿用上次的结果）。
             */
            android.util.Log.i(
                "ETKN-Hero",
                "池子重建完成: $count 条（账号 $accountKey）—— 本次不重摇，留给下次",
            )

            /**
             * **只有「池子本来是空的」这一次才补摇**。
             *
             * 首次安装 / 刚切到新账号时池子还没建过 → 第 1 步没内容可发。
             * 这种情况下必须等池子建好后再摇一次，否则轮播是空的。
             *
             * 而池子本来就有货的情况下（绝大多数情况）不再摇 ——
             * 避免用户说的「后面又刷新了一次、跳一下」。
             */
            if (!skipRoll && !hadPool && count > 0) {
                val built = HeroPool.read(context, accountKey)
                if (built.isNotEmpty()) {
                    publishHero(shuffleFromPool(data, built))
                    /** 2026-12-03（#368）补摇成功才记防抖时间。 */
                    lastShuffleAt = System.currentTimeMillis()
                    lastShuffleKey = accountKey
                }
            }
        }
        /** 2026-12-03（#368）第 ① 步真发布了才记防抖时间。 */
        if (shufflePublished) {
            lastShuffleAt = now
            lastShuffleKey = accountKey
        }
    }

    /**
     * 从池子里摇 8 个：第 1 位继续观看随机 1 部，后 7 位全池随机。
     */
    private fun shuffleFromPool(data: HomeData, pool: List<HeroPool.Entry>): List<Item> {
        /**
         * 第 1 位：继续观看里随机一部。
         *
         * 继续观看给的是完整 Item（带正确的 seriesId / seasonId / userData），
         * 不能从池子里还原 —— 池子里的条目没有播放进度信息。
         */
        val resumePool = data.resume.filter { it.id.isNotBlank() }
        val first = resumePool.randomOrNull()

        /* 后 7 位：从池子里随机抽，排除已在第 1 位的 */
        val rest = pool
            .filter { it.id != first?.id }
            .shuffled()
            .take(HERO_RANDOM_SIZE)
            .map { it.item }

        return (listOfNotNull(first) + rest).take(HERO_SIZE)
    }

    /**
     * **直接替换整批，不再「保留前缀」**（2026-11-30 用户口径）。
     *
     * 用户原话：
     * ```
     * 「貌似还是有本地缓存不刷新」
     * 「轮播图除了第一个位置刷新了继续观看之外，其他的没咋刷新」
     * ```
     * 判断正确 —— 缓存确实是这一层做的，跟 HeroSnapshot 无关。
     *
     * ## 原来的问题
     * 这里有一段「保序合并」：
     * ```
     * ① 新结果里也有、而且已经在显示的 → 保持它们原来的顺序放前面
     * ② 只有新结果里才有的 → 追加到后面
     * ③ 截到 HERO_SIZE
     * ```
     * 目的是「别让用户看到已经显示的卡片被替换」（早期为了消白闪加的保护）。
     * 但现在抽签每次都重算，大多数条目两边都有 →
     * `keptOrder` 几乎占满 8 个位置 → **画面等于完全没变**。
     * 只有第 1 位（继续观看）必然换，所以看起来「只有第一个刷新了」。
     *
     * ## 现在
     * 用户明确要求「每次打开都刷新、不缓存」，
     * 所以这里**直接用新算出来的一批整体替换**。
     * ```
     * 白闪由 showCached 的 keepOld 兜底（数据还没到时保留上一帧），
     * 不靠 publishHero 保序。
     * ```
     */
    /**
     * **轮播总入口**（2026-12-01 重做）。
     *
     * ## 用户口径（原话）
     * ```
     * 「首页第一个，就在那个继续观看里随机找一个，每次我切进账号的时候
     *   都能看见那个随机找的那个，不大一会又随机找了一个，
     *   明显看到他又刷新了一次，后边的也是刷新了一次，
     *   那明明都已经出来了，为啥还要再刷新一次呢」
     * 「我都已经说了不要缓存，那说明出来的那个不是缓存呀」
     * ```
     *
     * ## 之前为什么反复修不好
     * 出图的地方不止一处：
     * ```
     * ① showCached()      进页面立刻摇一批 → publishHero(A)
     * ② launcherShuffle() load() 完成后摇一批 → publishHero(B)
     * ```
     * 两条路都调 `poolHero()` 从**同一个池子**摇，但各自 `randomOrNull`，
     * 结果必然不同 → 用户看到「先出一批，过一会儿整批换掉」。
     *
     * 前几版一直在「谁先发布谁定稿」上加条件，但那只管住了一处，
     * 另一处照样能覆盖 —— 治标的典型。
     *
     * ## 现在：按「来源优先级」放行
     * ```text
     * 首屏（showCached，缓存数据）      → FIRST，先占位
     * 主路径（launcherShuffle，网络数据）→ FINAL，必须能顶掉 FIRST
     * 任何路径看到已经是 FINAL          → 直接丢弃
     * ```
     * 这样用户只会看到一次真正的换图（缓存→网络），
     * 不会再出现「网络批 → 又一批网络」的二次跳变。
     *
     * @param force true = 用户手动下拉刷新，无条件换一批
     * @param src   这批图来自哪条路；null 表示按 FINAL 处理
     */
    private fun publishHero(
        items: List<Item>,
        force: Boolean = false,
        src: HeroSrc = HeroSrc.FINAL,
    ) {
        if (items.isEmpty()) return

        val key = sessionKey()

        /**
         * **闸门必须原子**（2026-12-01 第三次修）。
         *
         * ## 日志证据（切账号后 3 秒内发了 3 次、换了 2 次）
         * ```
         * 12:59:57.504  发布 FIRST  first=item-37264   ← 用户马上看到的那张
         * 13:00:00.640  发布 FINAL  first=item-26530   ← 换掉
         * 13:00:00.804  发布 FINAL  first=item-36228   ← 又换（只隔 164ms）
         * ```
         * 用户原话：「刷完之后的那个推荐跟第一次看到那个不一样」
         * 「给我的感觉就是整个轮播图的刷新逻辑混乱」—— 判断完全正确。
         *
         * ## 为什么检查没拦住第二次
         * `showCached` 和 `launcherShuffle` 是两条独立协程，
         * 「读标志 → 判断 → 写标志」这三步不是原子的。
         * 两次调用几乎同时进来（相隔 164ms，中间还夹着一次图片解码），
         * 都读到「还没定稿」，于是都发布了。
         *
         * ## 现在
         * 整个判断 + 发布放进同一把锁里，后进来的那个一定能看到前者已经定稿。
         * 锁只包住「判断 + 写状态」，`items` 已经在外面算好了，不会拖慢。
         */
        synchronized(gHeroGate) {
            /**
             * **同一账号只允许定稿一次**（2026-12-01 第五次修，最终版）。
             *
             * ## 为什么前几次都没拦住
             *
             * 日志（平板实测，每次切账号都复现）：
             * ```
             * 13:25:57.007  发布 FINAL  first=item-41013
             * 13:25:57.415  发布 FINAL  first=item-37264   ← 408ms 后又一批
             * ```
             * 账号只切了一次（日志只有一条「账号切换」），
             * 说明是 `load()` 被调了两次，各自走 `launcherShuffle` 各发一批。
             *
             * 试过的办法为什么不行：
             * ```text
             * ① 取消旧 loadJob      → cancel() 不中断已在执行的代码，它照样发图
             * ② 判断 heroSrc==FINAL → 第二次进来时确实应该是 FINAL，但被 ③ 破坏
             * ③ 账号监听重置标记     → 两个 load 中间恰好又收到一次会话状态，
             *                          把 heroSrc 清成 null，闸门等于没关
             * ```
             *
             * ## 现在：用「账号+结果」做幂等键
             * 记录「这个账号已经定稿过哪一批」，同一个账号再来就不再接受。
             * 这个标记只在**账号真的变了**时才清（由账号监听负责），
             * 中间任何 load 重复触发都不会把它清掉。
             */
            if (!force && key != null && gFinalizedKey == key) {
                android.util.Log.i(
                    "ETKN-Hero",
                    "丢弃（本账号已定稿·进程级）size=${items.size} src=$src first=${items.firstOrNull()?.id}",
                )
                return
            }
            android.util.Log.i(
                "ETKN-Hero",
                "闸门放行 key=$key gFinal=$gFinalizedKey src=$src first=${items.firstOrNull()?.id}",
            )

            /* 首屏那批如果已经顶不掉了（主路径已经定稿），也别覆盖 */
            if (!force && src == HeroSrc.FIRST && heroSrc == HeroSrc.FINAL) {
                android.util.Log.i("ETKN-Hero", "首屏批晚到，丢弃（主路径已定稿）")
                return
            }

            heroPublished = true
            heroPublishedKey = key
            heroSrc = if (force) HeroSrc.FINAL else src
            /* 只有 FINAL 才算定稿；FIRST 只是占位，允许后面被顶掉 */
            if (force || src == HeroSrc.FINAL) {
                gFinalizedKey = key
            }
        }
        android.util.Log.i(
            "ETKN-Hero",
            "发布轮播 size=${items.size} account=$key src=${heroSrc} force=$force " +
                "first=${(items.firstOrNull()?.id ?: "")}",
        )
        _state.update { current ->
            if (current !is Load.Ready) return@update current
            Load.Ready(current.value.copy(hero = items.take(HERO_SIZE)))
        }
    }

    /**
     * 用户口径（2026-11-26）**拼装轮播：第 1 位继续播放，后面全库随机**。
     *
     * 「继续播放」里既有分集（Episode）也有电影（Movie），都算 —— 用户明确要求。
     * 分集本身通常没有独立 backdrop（背景图），它的图片挂在所属剧上，
     * 所以这里不做 hasBackdrop 过滤，否则会把分集全滤掉、第一位永远是电影。
     * 图片取不到时由 HeroCarousel 那边按海报兜底。
     */
    private fun pickResumeFirst(data: HomeData, random: List<Item>, seed: Long): List<Item> {
        val resumePool = data.resume.filter { it.id.isNotBlank() }
        val first = if (resumePool.isNotEmpty()) {
            // seed = 当前时间，每次进首页都是新的一批（用户要求不缓存）
            resumePool[Random(seed + 7).nextInt(resumePool.size)]
        } else {
            null
        }
        val rest = random.filter { it.id != first?.id }
        return (listOfNotNull(first) + rest).take(HERO_SIZE)
    }

    /**
     * 2026-12-03（#368）**兜底图也要随机**。
     *
     * 原来固定取 `latest` 的第一条（= 最新入库那部电影），
     * 于是「池子为空 / 缓存里没有继续观看」时，第 0 页**永远是同一部**，
     * 用户反复看到的都是那一张（截图里就是这种情况）。
     *
     * 现在打乱后再取 —— 至少每次不一样，不会固定卡在某部片上。
     * 注意：这只是**占位**，主路径拿到网络 `data.resume` 后会覆盖（见下面的 src 判定）。
     */
    private fun fallbackHero(data: HomeData) =
        data.latest.flatMap { it.items }
            .filter(::hasBackdrop)
            .distinctBy { it.id }
            .shuffled()
            .take(HERO_SIZE)

    /**
     * 用户口径（2026-11-23）：轮播图只推荐「没看完的 + 完全没看的」，
     * 已经看完的不再推（用户口径：完全看完的不推，更适合追剧）。
     *
     * 判据（关键：Series 自己的 played / playbackPositionTicks 恒为 0，
     * 播放进度记在 Episode 上，所以剧集必须看 unplayedItemCount）：
     *  · 电影：userData.played == true → 已看完
     *  · 剧集：unplayedItemCount == 0 且 recursiveItemCount > 0 → 全集看完
     *  · 字段拿不到 → 当作没看完（保守保留，别让轮播空掉）
     */
    private fun isFinished(item: Item): Boolean {
        val data = item.userData
        // 电影/单集：played 直接可用
        if (!item.isSeries) return data.played
        // 剧集：有任何一集未看就说明没追完
        val unplayed = data.unplayedItemCount
        val total = item.recursiveItemCount
        if (unplayed != null && total != null && total > 0) return unplayed <= 0
        // 拿不到计数时退回 played（对剧集通常为 false，等于保留）
        return data.played
    }

    private fun hasBackdrop(item: Item) = item.backdropTags.isNotEmpty() || item.parentBackdropTags.isNotEmpty()

    companion object {
        /**
     * 用户口径（2026-11-26）**轮播图改成 10 个**。
     *
     * 需求原文：「我想把轮播改成10个，我需要把第一个轮播图位置留下来，
     * 专门放继续播放里面的剧（无论是电视剧形式还是电影形式都算）
     * 随机抽出来一个放在第一个轮播图，后面的九个还是跟之前逻辑一样，
     * 在库里随机抽取，不要分层」
     *
     * 所以：第 1 个 = 继续播放随机 1 部，第 2~7 个 = 全库打乱随机 6 部。
     *
     * 用户口径（2026-11-27，#26）**数量从 10 改成 8**。
     * 原话：「你直接在 1.9.6 那版的基础上，把轮播图 10 个改成 8 个」。
     * 原因：写死 10 时数据常常只凑到 9 个，最后一页就是空白；
     * 8 个更容易凑满，配合「一定凑满才发布」就不会有空页。
     */
    /**
     * **轮播图总数 = 8**（2026-11-30 用户口径，重做轮播）。
     *
     * 用户原话：
     * ```
     * 「轮播图一共要八个，其中第一个我要随机把这个账号里面的继续观看里面的所有项目
     *   拿出来，随机找出来一个放在第一个轮播图，这个第一个位置就固定放这个继续播放，
     *   剩下的7个不要各个媒体库数量分层抽样显示，直接把库里面所有媒体随机抽出来7个」
     * ```
     *
     * ```
     * 第 1 位：继续观看里随机 1 部（固定）
     * 第 2-8 位：全库汇总池随机 7 部（不分层抽样）
     * ```
     */
    private const val HERO_SIZE = 8

    /**
     * **进程级轮播闸门**（2026-12-01，轮播重复刷新的真正根因）。
     *
     * ## 为什么前面几版全都没用
     *
     * `HomeScreen()` 在 NavGraph 里有两个独立调用点：
     * ```kotlin
     * page<HomeRoute> { HomeScreen() }          // ① 独立路由
     * TabPage(TopLevel.Home) -> HomeScreen()    // ② 底部导航首页
     * ```
     * `graphViewModel` 不传 key 时，两个入口各自 new 一个 HomeViewModel。
     * 进程里同时有两个实例，各有独立的 `heroPublished` / `finalizedKey` /
     * `launcherShuffle` —— **A 的闸门拦不住 B 的发布**。
     *
     * 日志里所有「同账号、相隔 200~400ms、两批 FINAL」都是这么来的：
     * 不是一份代码判了两次，是两份代码各判了一次。
     *
     * ## 现在
     * 闸门放到 companion object，进程内共享。所有实例看到同一份状态。
     */
    @Volatile
    private var gFinalizedKey: String? = null

    /**
     * 2026-12-03（#368）**上一次已知的账号 key**。
     *
     * `EtknRoot` 用 `key(session.key)` 包 `MainShell` —— 切账号会**销毁旧 ViewModel**，
     * 旧实例的 `viewModelScope` 被取消时，那段「账号变了就 resetHeroGateGlobal()」
     * 的协程可能**还没来得及执行就被掐断**。于是进程级闸门 `gFinalizedKey`
     * 仍然残留着上次访问该账号时的值，新实例的 `launcherShuffle()` 一发布就被
     * `gFinalizedKey == key` 误判成「已经定稿」丢弃 → 第 0 页卡在兜底图上。
     *
     * 现在在实例**构造时**比对一次：账号跟上次不同就直接清闸门，
     * 不依赖协程能不能跑完。
     */
    @Volatile
    private var gLastAccountKey: String? = null

    /** 进程级锁（只包住判断+写标记，摇号那种耗时活不能放进来）。 */
    private val gHeroGate = Any()

    /** 账号变了就全清（各实例的会话监听都可以调，幂等）。 */
    internal fun resetHeroGateGlobal() {
        synchronized(gHeroGate) {
            gFinalizedKey = null
        }
    }

    /** 2026-12-03（#368）对齐闸门：见实例里的 `gateAligned`。 */
    internal fun alignGateTo(accountKey: String?) {
        synchronized(gHeroGate) {
            if (accountKey != null && accountKey != gLastAccountKey) {
                gLastAccountKey = accountKey
                gFinalizedKey = null
            }
        }
    }


    /** 后面「全库随机」那把要凑几个（总 7 - 第 1 个继续播放位）。 */
    private const val HERO_RANDOM_SIZE = HERO_SIZE - 1

    /**
     * 「继续观看」拉多少条 —— 取一个足够大的值等于「不限制」。
     *
     * 服务端支持 Limit 参数，但不会返回超过实际的条数，
     * 所以给 500 的效果就是「有多少给多少」（实测 27 条全回来了）。
     */
    private const val RESUME_LIMIT_ALL = 500
        /**
     * 用户口径（2026-11-27）**每库多取一些，保证一定能凑满 HERO_SIZE**。
     *
     * 原来 30 条，扣掉「已看完」+「没有 backdrop」之后，新账号或小库可能剩不到 10 个，
     * 于是主路径也只能给出 6~7 个 → 用户看到的就是「不够 10 个」。
     * 提到 60：多取一点只是一次列表请求，代价很小，但能保证凑满。
     */
    private const val HERO_POOL_PER_LIBRARY = 60

    /**
     * 轮播取池时每库取多少条（**一次请求，不翻页**）。
     *
     * 用服务端随机排序（SortKey.Random），所以这 300 条就是「全库随机样本」，
     * 不是最新的 300 条。抽 7 个的随机性完全够。
     */
    private const val HERO_POOL_PAGE = 300
        /** 轮播图「多久换一批」：满 12 小时（按上次生成时间算，不跟日历走）。 */
        /**
     * 用户口径（2026-11-26）**快照有效期 12 小时 → 2 小时**。
     *
     * 用户反馈「推荐效果不好，总是读到之前的缓存，下拉刷新才换新」。
     * 12 小时太长：上午抽的一批，晚上还在用，跟你当天看了什么完全脱节。
     * 2 小时能在「稳定」和「跟得上」之间取平衡。
     */
    /**
     * **已删除 `HERO_TTL_MS`**（2026-11-30）。
     *
     * 用户原话：
     * ```
     * 「轮播图不要缓存本地，每次打开app或者切换账号，都要刷新」
     * ```
     * 原来有 2 小时的快照有效期，2 小时内进首页沿用同一批 ——
     * 现在完全去掉，每次进首页都重新抽签。
     */
        private val NON_LATEST = setOf("music", "boxsets", "playlists", "livetv", "folders")
    }
}
