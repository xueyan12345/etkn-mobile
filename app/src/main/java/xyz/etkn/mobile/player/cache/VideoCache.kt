package xyz.etkn.mobile.player.cache

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * 用户口径（2026-11-27）**缓存只用 Exo 官方机制，不再自己写下载循环**。
 *
 * ══════════════════════════════════════════════════════════════
 * 这一段是踩了很多坑之后定下来的架构，不要再加"主动下载循环"
 * ══════════════════════════════════════════════════════════════
 *
 * 之前我试过自己在后台跑 CacheWriter 循环主动下载 400MB，结果是：
 *  · 和播放器的 CacheDataSource 抢同一段缓存（SimpleCache 不允许双写）
 *  · 每 64MB 重建一次数据源，对象堆积，Java 堆 256MB 撑满 → OOM 闪退
 *  · 播放位置每秒变化，我按位置重算目标 → 循环高频空转
 *
 * 正确的做法是**只配好两个参数，让 Exo 自己干**：
 *
 *  ① `DefaultLoadControl.setTargetBufferBytes(用户设的字节阈值)`
 *     —— 这是关键。默认值是 C.LENGTH_UNSET，Exo 按轨道估算只有几十 MB，
 *        所以以前永远缓存不到 400MB（日志实证 aheadB 峰值 141MB 就不涨了）。
 *        显式设成 400MB 后，Exo 自己就会往下缓冲到 400MB。
 *
 *  ② `DefaultLoadControl.setBufferDurationsMs(max = 时长阈值 + 余量)`
 *     —— 时间上限，和字节上限谁先到谁停。
 *
 * 日志实证（1.8.4 配好这两个参数后）：
 * ```
 * 22:39:50  aheadB=0MB    disk=0MB
 * 22:39:52  aheadB=61MB   disk=64MB
 * 22:39:55  aheadB=119MB  disk=128MB
 * 22:39:57  aheadB=179MB  disk=192MB   ← Exo 自己在稳定缓存
 * ```
 *
 * ══════════════════════════════════════════════════════════════
 * 缓冲条怎么算
 * ══════════════════════════════════════════════════════════════
 * 用 [SimpleCache.getCachedBytes]（Exo 自己的 CacheWriter 统计进度也用这个）：
 * 「从播放位置往后，本地真实存了多少字节」= 能秒开的范围。
 *
 * ══════════════════════════════════════════════════════════════
 * 淘汰
 * ══════════════════════════════════════════════════════════════
 * · 播过的全部保留（用户要能往回拖）
 * · 超过「最大磁盘缓存」由 LeastRecentlyUsedCacheEvictor 自动挤掉最旧的
 */
@UnstableApi
object VideoCache {

    private const val TAG = "ETKN-Cache"

    /**
     * cache key 规则：优先用 DataSpec 里显式指定的 key（= itemId），
     * 拿不到才退回完整 URL。这是「token 一换就命中不了」的解法。
     */
    private val keyFactory = object : CacheKeyFactory {
        override fun buildCacheKey(dataSpec: DataSpec): String {
            val explicit = dataSpec.key
            if (!explicit.isNullOrBlank()) return explicit
            return dataSpec.uri.toString()
        }
    }

    @Volatile private var cache: SimpleCache? = null
    @Volatile private var maxBytes: Long = 0L

    /**
     * 2026-12-11 **预加载熔断名单**。
     *
     * 上游 `.strm` 直链返回 `Accept-Ranges` 为空（非 `bytes`）或 seek 分片
     * `length <= 0` 时，`preloadLoop` 仍会往 `SimpleCache` 写分片，
     * 结果把长度元数据写成错位的，ExoPlayer 直接
     * `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE`。
     *
     * 更糟的是 `VideoSession` 清了缓存并切核，后台 `tickCache` 还在
     * 调 `preloadAhead` 把脏分片又写回去 —— 双核一起卡死。
     *
     * 所以对这类片源**整集禁用预加载**，让它老实走长连接直连。
     * 用 ConcurrentHashMap.newKeySet 而不是普通 Set：`ResolvedRedirects`
     * 在数据源线程写、`tickCache` 在播放线程读。
     */
    private val disabledPreloadIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** 连续失败多少次才把整集拉黑（2026-12-14 定）。 */
    private val PRELOAD_FAIL_LIMIT = 3

    /**
     * 取缓存实例（单例）。
     *
     * 注意：**同一个目录只能打开一个 SimpleCache**。之前我在多处调 get()，
     * 每次上限参数略有差异就 release 重建，导致索引被读空（日志 keys 2→0）。
     * 现在只要已有实例就直接复用，上限变化交给 LRU 淘汰器在下次写入时收敛。
     */
    fun get(context: android.content.Context, maxBytes: Long): SimpleCache? {
        if (maxBytes <= 0L) return null
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            /**
             * 缓存目录用 filesDir，不用 cacheDir。
             * Android 允许系统随时清空 cacheDir（OPPO ColorOS 尤其积极），
             * 放那里会出现「刚写完就被回收、disk 一直是 0」。
             */
            val dir = File(context.filesDir, "videocache")
            val created = runCatching {
                SimpleCache(dir, LeastRecentlyUsedCacheEvictor(maxBytes))
            }.onFailure { AppLog.e(TAG, "SimpleCache open failed", it) }.getOrNull() ?: return null
            cache = created
            this.maxBytes = maxBytes
            AppLog.i(TAG, "cache ready cap=${maxBytes / 1048576}MB keys=${runCatching { created.keys.size }.getOrDefault(0)}")
            return created
        }
    }

    /**
     * 给播放器用的数据源。
     *
     * 这里**带写入**（不设 null）：既然不再有第二个写入者，就让 Exo 自己边播边存，
     * 这是官方的标准用法，也是唯一不会冲突的用法。
     *
     * key 固定用 itemId：解决「默认 key 是带 token 的完整 URL，token 一换就命中不了」。
     */
    fun dataSource(
        context: android.content.Context,
        upstream: DataSource.Factory,
        maxBytes: Long,
    ): DataSource.Factory {
        val store = get(context, maxBytes) ?: return upstream
        return CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory(keyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * 用户口径（2026-11-27）**mpv 代理必须用只读数据源，绝不能再起第二个写入者**。
     *
     * 修的 bug（日志实证 v1.9.0）：
     * ```
     * 05:50:29  engine=mpv proxy uri=http://127.0.0.1:37335/item/item-52352
     * 05:50:29  mpv: [curl:error] HTTP error 502      ← 代理打不开
     * 05:50:29  playback error on mpv ERROR_CODE_IO_UNSPECIFIED
     * 05:50:34  手动切 ExoPlayer → ready after 6099 ms  ← 直连就正常
     * ```
     * 片子是 `Video:mpeg4`（老编码），自动选核走 mpv；代理内部我塞的是
     * **带写入**的 CacheDataSource，而同一时刻磁盘预缓存（preloadAhead）也在写同一个
     * cache key → SimpleCache 不允许两个写入者写同一区间 → 502。
     *
     * 现在分工死守一条线：
     *  · 播放（Exo 直连 / mpv 代理）→ **只读**（命中缓存就本地给，没命中走上游但不落盘）
     *  · 磁盘缓存写入 → **只有** preloadAhead 那一条后台流
     * 这样谁都不会和别人抢，也不会再有 502。
     */
    fun readOnlyDataSource(
        context: android.content.Context,
        upstream: DataSource.Factory,
        maxBytes: Long,
    ): DataSource.Factory {
        val store = get(context, maxBytes) ?: return upstream
        return CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory(keyFactory)
            // 只读：不提供写入 sink，CacheDataSource 就不会往缓存里写
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** 供 mpv 代理用的同一个缓存实例 + 同样的 key 规则。 */
    fun cacheForProxy(context: android.content.Context, maxBytes: Long): SimpleCache? =
        get(context, maxBytes)

    // ---------------------------------------------------------------- 磁盘预缓存

    @Volatile private var preloadJob: kotlinx.coroutines.Job? = null
    @Volatile private var preloadItemId: String = ""
    @Volatile private var preloadTargetBytes: Long = 0L
    @Volatile private var preloadUrl: String = ""
    @Volatile private var preloadUpstream: DataSource.Factory? = null
    @Volatile private var preloadPosBytes: Long = 0L
    @Volatile private var preloadGeneration: Long = 0L
    @Volatile private var preloadTotalBytes: Long = -1L

    /**
     * 2026-12-14 **写入中的实时字节位置**（CacheWriter 的 ProgressListener 每 250ms 更新）。
     *
     * 没有它，UI 只能看到「上一个分片写完」的落盘量 ——
     * 1MB 分片 + 慢网时，缓冲条会一格一格跳。有了它，播放器每秒读这个值就知道
     * 当前这轮已经写到哪里，缓冲条能连续往前走。
     */
    @Volatile var preloadWroteBytes: Long = 0L
        private set

    /** 读取当前写入进度（供 tickCache 算缓存位置）。 */
    fun preloadWrittenBytes(): Long = preloadWroteBytes
    @Volatile private var preloadSpec: androidx.media3.datasource.DataSpec? = null

    /** 记录上游工厂，供预缓存用。 */
    fun rememberUpstream(factory: DataSource.Factory) {
        preloadUpstream = factory
    }

    /** 2026-12-14 换集时清掉实时写入进度，避免读到上一集的绝对字节位置。 */
    fun resetWrittenBytes() {
        preloadWroteBytes = 0L
    }

    /**
     * 用户口径（2026-11-27）**磁盘预缓存：主动把「播放位置往后」写到设定量，全程只占固定内存**。
     *
     * 为什么必须单独做这件事：
     * ExoPlayer 的内存缓冲已固定 32MB（够播几秒），不会把 400MB 塞进内存堆。
     * 但用户要的是「磁盘上往后有 400MB 可秒开」——这必须靠主动写盘。
     *
     * 内存安全的关键（对比我之前那版 OOM 的实现）：
     *  · `CacheWriter` 内部只用 128KB 的临时缓冲，写完就丢
     *  · 每轮只下一个分片（8MB），下完立刻释放数据源
     *  · 目标值放 volatile 字段，**tick 只改字段，绝不重启任务**
     *  · 从窗口起点量已缓存量，不从 0 量（从 0 量遇到洞会恒为 0 → 死循环 → OOM）
     *
     * @param itemId 当前集
     * @param url 上游地址
     * @param positionMs 当前播放位置
     * @param durationMs 总时长（0 表示未知）
     * @param totalBytes 总字节数
     * @param limitBytes 字节阈值（设置里的「最大缓存大小」）
     * @param limitMs 时长阈值（设置里的「最大缓存时长」）
     */
    fun preloadAhead(
        itemId: String,
        url: String,
        positionMs: Long,
        durationMs: Long,
        totalBytes: Long,
        limitBytes: Long,
        limitMs: Long,
    ) {
        // 2026-12-11 熔断：上游不支持 Range / 分片异常的片源不再写缓存。
        if (disabledPreloadIds.contains(itemId)) return
        val store = cache ?: return
        if (totalBytes <= 0 || limitBytes <= 0 || url.isBlank()) return
        val upstream = preloadUpstream ?: return

        // 播放位置对应的字节
        val posBytes = if (durationMs > 0) {
            (totalBytes.toDouble() * positionMs.toDouble() / durationMs.toDouble()).toLong()
        } else 0L
        val bytesByTime = if (durationMs > 0 && limitMs > 0) {
            (totalBytes.toDouble() * limitMs.toDouble() / durationMs.toDouble()).toLong()
        } else Long.MAX_VALUE
        val target = (posBytes + minOf(limitBytes, bytesByTime)).coerceAtMost(totalBytes)

        // 参数更新（不重启任务）
        preloadUrl = url
        preloadTargetBytes = target
        preloadPosBytes = posBytes
        preloadTotalBytes = totalBytes

        if (preloadItemId != itemId) {
            // 换集才重启，用世代号隔离旧协程
            val gen = ++preloadGeneration
            preloadJob?.cancel()
            preloadItemId = itemId
            preloadJob = scope.launch { preloadLoop(itemId, store, upstream, gen) }
            AppLog.i(TAG, "preload start item=$itemId target=${target / 1048576}MB gen=$gen")
        }
    }

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )

    private suspend fun preloadLoop(
        itemId: String,
        store: SimpleCache,
        upstream: DataSource.Factory,
        gen: Long,
    ) {
        var lastLog = 0L
        var stuck = 0
        var lastFrom = -1L
        /** 2026-12-20：复用同一个 CacheDataSource，避免每轮 1MB 都新建一次。 */
        var cachedDs: CacheDataSource? = null
        try {
            while (coroutineContext.isActive && gen == preloadGeneration) {
                val target = preloadTargetBytes
                val posB = preloadPosBytes
                val url = preloadUrl
                if (target <= 0 || url.isBlank()) {
                    kotlinx.coroutines.delay(500)
                    continue
                }
                // 只统计「从播放位置往后」已缓存了多少（不从 0 量，避免遇到洞恒为 0）
                val span = (target - posB).coerceAtLeast(1L)
                /**
                 * 2026-12-03（#362）**用「连续不断开」的算法，遇洞即停**。
                 * 用 `getCachedBytes` 会跳过空洞往后下，中间的洞永远补不回来。
                 */
                val ahead = contiguousCachedBytesFrom(itemId, posB, span)
                val cached = posB + ahead

                /**
                 * 2026-12-14 **休眠死区 2MB → 256KB、间隔 2s → 400ms**。
                 *
                 * 原来是「差 2MB 就歇 2 秒」，播放位置每前进一点都补不上，
                 * 攒够一个大缺口才猛拉一大块 —— 用户看到「缓冲条突然出一大块」。
                 * 现在小缺口也立刻补，配合 1MB 分片就是平滑推进。
                 */
                if (cached >= target - 256L * 1024) {
                    // 达到阈值 → 休眠（这就是「暂时不疯狂下载」）
                    if (android.os.SystemClock.elapsedRealtime() - lastLog > 15_000L) {
                        lastLog = android.os.SystemClock.elapsedRealtime()
                        AppLog.i(TAG, "preload hold item=$itemId cached=${ahead / 1048576}MB target=${(target - posB) / 1048576}MB")
                    }
                    kotlinx.coroutines.delay(400)
                    continue
                }
                // 无进展保护：连续多次起点不变就休眠，绝不死循环
                if (cached == lastFrom) {
                    stuck++
                    if (stuck >= 3) {
                        AppLog.w(TAG, "preload stuck item=$itemId at=${ahead / 1048576}MB，休眠")
                        kotlinx.coroutines.delay(5_000)
                        stuck = 0
                        lastFrom = -1L
                        continue
                    }
                } else {
                    stuck = 0
                }
                lastFrom = cached

                /**
                 * 2026-12-20 **16MB → 32MB**，并复用 CacheDataSource。
                 *
                 * 1MB 串行 Range 请求在蜂窝外网下往返开销过高（实测 115 仅 3~5 MB/s）。
                 * 现有 ProgressListener 已按 250ms 节流回调，放大分片仍保持缓冲条平滑推进。
                 */
                val CHUNK = 32L * 1024 * 1024
                val want = minOf(target - cached, CHUNK).coerceAtLeast(1L)
                val ds = cachedDs ?: runCatching {
                    CacheDataSource.Factory()
                        .setCache(store)
                        .setUpstreamDataSourceFactory(upstream)
                        .setCacheKeyFactory(keyFactory)
                        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                        .createDataSource() as CacheDataSource
                }.getOrNull()?.also { cachedDs = it } ?: break

                val spec = androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(url))
                    .setKey(itemId)
                    .setPosition(cached)
                    .setLength(want)
                    .build()
                try {
                    /**
                     * 2026-12-14 传 ProgressListener（250ms 节流）：
                     * 写入过程中就把进度抛出去，UI 不用等整个分片写完才动。
                     */
                    androidx.media3.datasource.cache.CacheWriter(
                        ds,
                        spec,
                        null,
                        object : androidx.media3.datasource.cache.CacheWriter.ProgressListener {
                            private var lastAt = 0L
                            override fun onProgress(requestLength: Long, bytesCached: Long, newBytesCached: Long) {
                                if (gen != preloadGeneration) return
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - lastAt < 250L) return
                                lastAt = now
                                preloadWroteBytes = cached + bytesCached
                            }
                        },
                    ).cache()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    runCatching { ds.close() }
                    cachedDs = null
                    throw e
                } catch (e: java.io.InterruptedIOException) {
                    runCatching { ds.close() }
                    cachedDs = null
                    break
                } catch (t: Throwable) {
                    runCatching { ds.close() }
                    cachedDs = null
                    if (gen != preloadGeneration) break
                    val reason = (t as? androidx.media3.datasource.DataSourceException)?.reason
                    val exoLen = runCatching { cachedContentLength(itemId) }.getOrDefault(-1L)
                    AppLog.w(
                        TAG,
                        "preload chunk failed item=$itemId at=${cached / 1048576}MB want=$want exoLen=$exoLen " +
                            "err=${t.javaClass.simpleName} reason=$reason msg=${t.message}",
                    )
                    if (reason == androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
                        if (preloadTotalBytes > 0L) {
                            repairContentLength(itemId, preloadTotalBytes)
                        }
                        recordPreloadFailure(itemId)
                        if (isPreloadDisabled(itemId)) break
                        kotlinx.coroutines.delay(1_500)
                        continue
                    }
                    kotlinx.coroutines.delay(1_500)
                    continue
                }
            }
        } finally {
            runCatching { cachedDs?.close() }
            cachedDs = null
        }
        AppLog.i(TAG, "preload exit item=$itemId")
    }

    fun stopPreload() {
        preloadGeneration++
        preloadJob?.cancel()
        preloadJob = null
        preloadItemId = ""
        preloadTargetBytes = 0L
        preloadUrl = ""
        preloadTotalBytes = -1L
        preloadWroteBytes = 0L
    }

    /**
     * 2026-12-11 对某一集**永久禁用预加载**（本次进程内）。
     *
     * 用于 `.strm` 上游不支持 Range 或分片长度异常的场景：
     * 这类片源写缓存只会写脏，不如完全不缓存。
     * 若当前正在预加载的正是这一集，顺带停掉。
     */
    fun disablePreloadFor(itemId: String) {
        if (itemId.isBlank()) return
        disabledPreloadIds.add(itemId)
        if (preloadItemId == itemId) stopPreload()
    }

    fun isPreloadDisabled(itemId: String): Boolean = disabledPreloadIds.contains(itemId)

    /** 重新放行某一集的预加载与 SimpleCache 读写（切集/切网/重进播放器时调用）。 */
    fun enablePreloadFor(itemId: String) {
        if (itemId.isBlank()) return
        disabledPreloadIds.remove(itemId)
        preloadFailCounts.remove(itemId)
    }

    /**
     * 原地修复被瞬时异常截断/毒化的 exo_len 元数据，不删除已落盘的缓存分片。
     * 仅当 realSize > 0 且当前 exo_len 属于 (0, realSize) 异常偏小时才写入。
     */
    fun repairContentLength(itemId: String, realSize: Long): Boolean {
        if (itemId.isBlank() || realSize <= 0L) return false
        val store = cache ?: return false
        return runCatching {
            val cur = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                store.getContentMetadata(itemId),
            )
            if (cur > 0L && cur >= realSize) return@runCatching false
            val mutations = androidx.media3.datasource.cache.ContentMetadataMutations()
            androidx.media3.datasource.cache.ContentMetadataMutations.setContentLength(mutations, realSize)
            store.applyContentMetadataMutations(itemId, mutations)
            AppLog.w(TAG, "repaired exo_len item=$itemId old=$cur new=$realSize")
            true
        }.onFailure { t ->
            AppLog.w(TAG, "repairContentLength failed item=$itemId: ${t.javaClass.simpleName}: ${t.message}")
        }.getOrDefault(false)
    }

    /**
     * 2026-12-14 用户口径：**单次失败不许拉黑整集，连续 3 次才熔断**。
     *
     * ## 修的 bug
     *
     * `ResolvedRedirects` 原来只要有一次 `position > 0` 的请求响应头里没有
     * `Accept-Ranges`（很多 CDN/反代在重定向后就不带这个头），就直接
     * `disablePreloadFor()` 把整集永久拉黑并 stopPreload ——
     * 用户看到的是「缓冲条只剩一截、网速归 0」。
     *
     * 现在：普通抖动只计数并观察，同一集连续 [PRELOAD_FAIL_LIMIT] 次真正失败
     * （分片校验异常 / 明确 `Accept-Ranges: none`）才熔断。
     */
    private val preloadFailCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** 记一次失败，达到上限才真正拉黑；返回当前累计次数。 */
    fun recordPreloadFailure(itemId: String): Int {
        if (itemId.isBlank()) return 0
        val n = preloadFailCounts.merge(itemId, 1, Int::plus) ?: 1
        if (n >= PRELOAD_FAIL_LIMIT) {
            disablePreloadFor(itemId)
            AppLog.w(TAG, "preload disabled after $n failures item=$itemId")
        } else {
            AppLog.i(TAG, "preload failure $n/$PRELOAD_FAIL_LIMIT item=$itemId")
        }
        return n
    }

    /** 一次成功就清零：偶发失败不该累积成熔断。 */
    fun resetPreloadFailure(itemId: String) {
        if (itemId.isNotBlank()) preloadFailCounts.remove(itemId)
    }

    // ---------------------------------------------------------------- 查询

    fun usedBytes(): Long = cache?.cacheSpace ?: 0L

    /**
     * 用户口径（2026-11-27）**缓冲条数据源：官方 getCachedBytes**。
     *
     * 语义 = 区间 [fromBytes, fromBytes+length) 内本地真实可读的字节数。
     * 这是 Exo 自己 CacheWriter 统计进度用的 API，最贴近「能不能秒开」。
     *
     * 之前试过但不对的：
     *  · isCached：只认完全连续的区域（正在写的永远 false → 恒 0）
     *  · getCachedSpans：不含正在写的数据
     *  · getCachedLength：拿到的范围和实际可播范围对不上
     */
    fun cachedBytesFrom(itemId: String, fromBytes: Long, length: Long): Long =
        contiguousCachedBytesFrom(itemId, fromBytes, length)

    /**
     * 2026-12-03（#362）**从 [fromBytes] 起算「连续不断开」的可读长度**。
     *
     * ## 为什么不能用 `getCachedBytes`
     * `SimpleCache.getCachedBytes(key, pos, len)` 会把区间内**跳过空洞的后续零散块**
     * 也一起加进总量。两个后果：
     *
     * ```text
     * ① 缓冲条虚长 —— 看着铺了很长，拖过去卡住（那一段根本没数据）
     * ② 预载窗口错位 —— preloadLoop 用 posB + ahead 当下载起点，
     *    会直接跳过空洞往更后面下，中间的洞**永远补不回来**
     * ```
     *
     * 典型场景：用户把进度条拖到 50% 又拖回 10%，
     * 磁盘上就有了 [0~10%] 和 [50~60%] 两段，中间的洞 `getCachedBytes` 不认。
     *
     * ## 现在的算法
     * 按 span 起始位置升序走，**遇到第一个空洞立刻停**：
     * ```text
     * cursor = fromBytes
     * for span in spans.sortedBy { it.position }:
     *     if span.end <= cursor      → 跳过（在当前游标之前）
     *     if span.position > cursor  → 有洞，break
     *     cursor = min(span.end, endLimit)
     *     if cursor >= endLimit      → break
     * 返回 cursor - fromBytes
     * ```
     * 这样每次预载都会**从第一个空洞处重新开始补**，缓冲条也反映真实可播范围。
     */
    fun contiguousCachedBytesFrom(itemId: String, fromBytes: Long, maxLength: Long): Long {
        val store = cache ?: return 0L
        if (maxLength <= 0) return 0L
        return runCatching {
            val endLimit = fromBytes + maxLength
            var cursor = fromBytes
            val spans = store.getCachedSpans(itemId).sortedBy { it.position }
            for (span in spans) {
                val spanEnd = span.position + span.length
                if (spanEnd <= cursor) continue
                if (span.position > cursor) break      // 空洞
                cursor = minOf(spanEnd, endLimit)
                if (cursor >= endLimit) break
            }
            (cursor - fromBytes).coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    fun isComplete(itemId: String, totalBytes: Long): Boolean {
        if (totalBytes <= 0) return false
        return contiguousCachedBytesFrom(itemId, 0L, totalBytes) >= totalBytes
    }

    /**
     * 2026-12-14 **纯本地状态查询（零网络 IO）**。
     *
     * ## 为什么要加这一组
     *
     * 缓存在 2026-12 已经全量搬到 `SimpleCache`（`filesDir/videocache`），
     * 但 `VideoSession` 起播/续播时仍在查老路径 `cacheDir/mediafiles/`
     * （`PlaybackCache.localFileById`）—— 那个目录文件数恒为 0。
     * 于是日志永远 `cache-probe hit=false size=0`，
     * 明明整集已缓存在本地，续播还是从头走网络。
     *
     * 这组方法直接读 `SimpleCache` 的元数据与 span，不触发任何下载。
     */

    /** 服务端记录的资源总字节数；未知返回 -1。 */
    fun cachedContentLength(itemId: String): Long {
        val store = cache ?: return -1L
        return runCatching {
            androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                store.getContentMetadata(itemId),
            )
        }.getOrDefault(-1L)
    }

    /** 这一集在 SimpleCache 里已落盘的总字节数（含空洞，做事后统计用）。 */
    fun totalCachedBytes(itemId: String): Long {
        val store = cache ?: return 0L
        return runCatching {
            store.getCachedSpans(itemId).sumOf { it.length }
        }.getOrDefault(0L)
    }

    /** 整集是否已经完整落盘（可用于「零网络秒播」）。 */
    fun isCompleteCached(itemId: String): Boolean {
        val total = cachedContentLength(itemId)
        if (total <= 0L) return false
        return isComplete(itemId, total)
    }

    /**
     * 续播位置附近是否已有连续缓存。
     *
     * 只有「从 [positionMs] 往后连续至少 1MB（或到片尾）」才算命中 ——
     * 单纯 totalCachedBytes > 0 可能是前面缓存的、续播点附近仍是空洞，
     * 那种情况交回网络补，不能假装命中。
     */
    fun hasCachedFromPosition(
        itemId: String,
        positionMs: Long,
        durationMs: Long,
        totalBytes: Long,
    ): Boolean {
        if (totalBytes <= 0L || durationMs <= 0L) return false
        val posBytes = (positionMs.toDouble() / durationMs * totalBytes).toLong().coerceIn(0L, totalBytes)
        val want = minOf(1024L * 1024L, (totalBytes - posBytes).coerceAtLeast(1L))
        return contiguousCachedBytesFrom(itemId, posBytes, want) > 0L
    }

    fun remove(itemId: String) {
        if (preloadItemId == itemId) stopPreload()
        runCatching { cache?.removeResource(itemId) }
    }

    fun clearAll(context: android.content.Context) {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
            runCatching { File(context.filesDir, "videocache").deleteRecursively() }
            AppLog.i(TAG, "cache cleared")
        }
    }

    fun release() {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
            maxBytes = 0L
        }
    }
}

/** OkHttpClient → Media3 的 HttpDataSource.Factory。 */
fun httpFactory(client: okhttp3.OkHttpClient, userAgent: String): androidx.media3.datasource.HttpDataSource.Factory =
    androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client)
        .setUserAgent(userAgent)
