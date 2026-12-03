package xyz.etkn.mobile.data.downloads

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONObject

/**
 * **本地播放进度**（不依赖服务端）。
 *
 * 2026-11-29（#378）新建。用户原话：
 * ```
 * 「并且要显示播放记录，要带进度的那种，这个播放记录纯依靠本地播放记住记录」
 * ```
 *
 * ## 为什么不用服务端的 `UserData.PlaybackPositionTicks`
 * ```
 * ① 服务端只有「上次播到哪」，没有"看过多少集/总共多少"这种聚合
 * ② 离线播放（下载管理正是离线场景）时服务端根本不会更新
 * ③ 用户明确要求"纯依靠本地"
 * ```
 *
 * ## 存什么
 * ```
 * itemId → { pos: 播放位置ms, dur: 总时长ms, at: 最后播放时间戳 }
 * ```
 * 按 `itemId` 存（单集 id），聚合到剧时由调用方按 `seriesId` 归并。
 *
 * ## 存储形式
 * 单个 JSON 文件（`filesDir/play_progress.json`），内存里持一份 Map，
 * 写操作合并后异步落盘（每 5 秒最多写一次，避免播放中每秒写盘）。
 */
object LocalProgress {
    private const val FILE = "play_progress.json"
    /** 落盘节流：播放中每 10 秒一次就够，没必要每帧写。 */
    private const val MIN_WRITE_INTERVAL_MS = 10_000L

    data class Entry(val positionMs: Long, val durationMs: Long, val updatedAt: Long) {
        /** 0f..1f；时长未知时返回 0。 */
        val fraction: Float
            get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    }

    @Volatile
    private var cache: Map<String, Entry>? = null

    @Volatile
    private var lastWrite = 0L

    /**
     * 2026-12-03（#364）**并发保护**。
     *
     * `record()` 在播放器线程每秒调、`forget()` 在 UI 线程调、`clear()` 在 IO 线程调 ——
     * 三个线程同时 `all(context).toMutableMap()` 再 `cache = cur` 会**互相覆盖丢失进度**；
     * 同时 `persist()` 原来是每写一次就 `Thread { }.start()`，
     * 多个写线程同时 `writeText` 同一个文件 → JSON 被截断 → 下次读失败 → 进度全丢。
     *
     * 现在：`cache/lastWrite` 的读写都在 `lock` 里；落盘排到单线程执行器，
     * 写临时文件再 rename（原子替换），不会再写出半个 JSON。
     */
    private val lock = Any()

    private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "LocalProgress-writer").apply { isDaemon = true }
    }

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** 读全量（首次从磁盘加载，之后走内存）。 */
    fun all(context: Context): Map<String, Entry> = synchronized(lock) {
        cache?.let { return it }
        val map = runCatching {
            val f = file(context)
            if (!f.exists()) emptyMap() else {
                val root = JSONObject(f.readText())
                buildMap {
                    root.keys().forEach { id ->
                        val o = root.optJSONObject(id) ?: return@forEach
                        put(
                            id,
                            Entry(
                                positionMs = o.optLong("pos"),
                                durationMs = o.optLong("dur"),
                                updatedAt = o.optLong("at"),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyMap())
        cache = map
        map
    }

    /** 单条。 */
    fun get(context: Context, itemId: String): Entry? = all(context)[itemId]

    /**
     * 记录一次进度。播放器每 10 秒的 `Progress` 上报里调用。
     *
     * 播放中和片尾都记：`positionMs` 超过 95% 时视为"看完"，位置记成片尾
     * （这样列表里显示"已看完"而不是"99%"）。
     */
    fun record(context: Context, itemId: String, positionMs: Long, durationMs: Long) {
        if (itemId.isBlank() || positionMs < 0) return
        val toPersist: Map<String, Entry>? = synchronized(lock) {
            val cur = all(context).toMutableMap()
            val pos = if (durationMs > 0 && positionMs >= durationMs * 0.95) durationMs else positionMs
            cur[itemId] = Entry(pos, durationMs, System.currentTimeMillis())
            cache = cur
            val now = System.currentTimeMillis()
            if (now - lastWrite < MIN_WRITE_INTERVAL_MS) null else {
                lastWrite = now
                cur
            }
        }
        toPersist?.let { persist(context, it) }
    }

    /** 删除某集时顺手清掉它的进度。 */
    fun forget(context: Context, itemId: String) {
        val toPersist: Map<String, Entry>? = synchronized(lock) {
            val cur = all(context).toMutableMap()
            if (cur.remove(itemId) != null) {
                cache = cur
                cur
            } else {
                null
            }
        }
        toPersist?.let { persist(context, it) }
    }

    /**
     * 按剧聚合：给下载管理的一级列表用。
     *
     * 返回 `seriesId -> (已看集数, 最靠后的那集 id, 那集的进度, 总集数)`。
     * "最靠后"按 `updatedAt` 取最近播放的那条 —— 用户接着看就是从它继续。
     */
    data class SeriesProgress(
        val watchedCount: Int,
        val lastItemId: String,
        val lastFraction: Float,
        val lastPositionMs: Long,
        val lastDurationMs: Long,
    )

    fun aggregate(context: Context, itemIds: Collection<String>): Map<String, Entry> {
        val all = all(context)
        return itemIds.mapNotNull { id -> all[id]?.let { id to it } }.toMap()
    }

    private fun persist(context: Context, map: Map<String, Entry>) {
        val json = JSONObject()
        map.forEach { (id, e) ->
            json.put(id, JSONObject().apply {
                put("pos", e.positionMs)
                put("dur", e.durationMs)
                put("at", e.updatedAt)
            })
        }
        val text = json.toString()
        val f = file(context)
        // 2026-12-03（#364）单线程排队 + 先写 .tmp 再 rename，避免并发写坏 JSON
        ioExecutor.execute {
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) {
                    tmp.delete()
                    f.writeText(text)
                }
            }
        }
    }

    /** 退出登录时清空（进度属于账号，但不区分账号 —— 简单起见整体清）。 */
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            cache = emptyMap()
            lastWrite = 0L
            runCatching { file(context).delete() }
            runCatching { File(file(context).parentFile, FILE + ".tmp").delete() }
        }
        Unit
    }
}
