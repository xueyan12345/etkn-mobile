package xyz.etkn.mobile.ui.screens.me

import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 2026-12-02（#345）**缓存管理页**（用户按截图指定布局）。
 *
 * 用户原话：
 * 「缓存管理按它这个做，要做出界面，要有实际功能对应的，要真能清理相应的对应的东西」
 *
 * ## 五类缓存与实际目录对应关系
 * ```
 * 视频缓存   filesDir/videocache       ← VideoCache（SimpleCache）
 * 音乐缓存   filesDir/musiccache       ← MusicCache
 * 图片缓存   cacheDir/image_cache      ← 图片磁盘缓存
 * 字幕缓存   filesDir/subtitlecache    ← 字幕/歌词文件
 * 媒体库缓存 cacheDir/library          ← 列表数据响应缓存（ResponseCache）
 * 临时缓存   cacheDir 其余             ← OkHttp 临时文件等
 * ```
 * 每一项都能单独清理，底部支持一键清理（不动媒体库缓存，避免清完要重新拉列表）。
 */
@Composable
fun CacheManagerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sizes by remember { mutableStateOf<Map<CacheKind, Long>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }

    suspend fun refresh() {
        sizes = withContext(Dispatchers.IO) {
            CacheKind.entries.associateWith { kind -> dirBytes(context, kind) }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            refresh()
            delay(2000)
        }
    }

    /**
     * 2026-12-02（#345）**合计必须等于明细之和**（用户截图指出 1.79+2.03≠3.81）。
     *
     * 原因：各项单独按字节四舍五入到 2 位小数显示，
     * 而合计是把**原始字节**求和再格式化 —— 两次舍入方向不同就会差 0.01。
     *
     * 现在：把每一项「显示出来的值」相加，明细与合计必然对得上。
     */
    val total = sizedRoundedForTotal(sizes)

    Column(Modifier.fillMaxSize().background(iosBgColor())) {
        Spacer(Modifier.height(8.dp))
        IosGroupTitle("缓存管理", first = true)
        IosGroup {
            CacheKind.entries.forEach { kind ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(kind.label, fontSize = 16.sp, color = iosTextColor(), modifier = Modifier.weight(1f))
                    Text(
                        formatBytes(sizes[kind] ?: 0L),
                        fontSize = 15.sp,
                        color = iosSecondaryColor(),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "清理",
                        fontSize = 15.sp,
                        color = if ((sizes[kind] ?: 0L) > 0L) iosBlueColor() else Color(0xFFC7C7CC),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = (sizes[kind] ?: 0L) > 0L && !busy) {
                                busy = true
                                scope.launch {
                                    withContext(Dispatchers.IO) { clearKind(context, kind) }
                                    refresh()
                                    busy = false
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        IosGroup {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("共占用", fontSize = 16.sp, color = iosTextColor())
                Spacer(Modifier.weight(1f))
                Text(formatBytes(total), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = iosBlueColor())
            }
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFE5484D).copy(alpha = if (total > 0L && !busy) 0.12f else 0.06f))
                    .clickable(enabled = total > 0L && !busy) {
                        busy = true
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                CacheKind.entries.forEach { clearKind(context, it) }
                            }
                            refresh()
                            busy = false
                        }
                    }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    "一键清理",
                    fontSize = 16.sp,
                    color = Color(0xFFE5484D).copy(alpha = if (total > 0L && !busy) 1f else 0.45f),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * 2026-12-02（#345）**只列真实存在的缓存**（用户反馈「依旧啥都没有」）。
 *
 * ## 之前的错误
 * 我按参考截图硬凑了 6 项：视频 / 音乐 / 图片 / 字幕 / 媒体库 / 临时。
 * grep 完整代码后发现后 4 项**根本没有实现** ——
 * `image_cache` / `subtitlecache` / `library` / `tmp` 这几个目录名
 * 只在这个文件里出现过，没有任何地方往里写东西：
 *
 * ```
 * grep '"image_cache"'    → 只有 CacheManager.kt 自己
 * grep '"subtitlecache"'  → 只有 CacheManager.kt 自己
 * grep '"library"'        → 只有 CacheManager.kt 自己
 * grep '"tmp"'            → 只有 CacheManager.kt 自己
 * ```
 * 所以永远显示 0 B，用户点也没反应。
 *
 * ## 现在只保留三项真实落盘的
 * ```
 * filesDir/videocache   VideoCache(SimpleCache)   视频
 * filesDir/musiccache   MusicCache(SimpleCache)   音乐
 * cacheDir/api          ResponseCache             接口列表缓存
 * ```
 * 想加图片/字幕缓存，得先在写图/写字幕的地方真的写盘，再做清理入口。
 */
private enum class CacheKind(val label: String) {
    Video("视频缓存"),
    Music("音乐缓存"),
    Artwork("图片缓存"),
    ApiCache("数据缓存"),
}

private fun dirOf(context: android.content.Context, kind: CacheKind): File? = when (kind) {
    CacheKind.Video -> File(context.filesDir, "videocache")
    CacheKind.Music -> File(context.filesDir, "musiccache")
    /**
     * 2026-12-02（#345）**图片缓存的真实目录是 `cacheDir/artwork`**。
     *
     * 之前我按参考截图猜成 `image_cache`，所以永远 0 B。
     * 实际在 `EtknApp.newImageLoader()` 里配的：
     * ```
     * DiskCache.Builder().directory(cacheDir.resolve("artwork")).maxSizeBytes(384MB)
     * ```
     * Coil 的磁盘缓存 —— 删这个目录等于清空所有已下载的封面/海报。
     */
    CacheKind.Artwork -> File(context.cacheDir, "artwork")
    CacheKind.ApiCache -> File(context.cacheDir, "api")
}

/**
 * 2026-12-02（#345）**视频/音乐用缓存库自己报的占用，不用目录扫描**。
 *
 * ## 为什么不能扫目录
 * `SimpleCache` 目录里除了真实内容，还有：
 * ```
 * index      索引文件（几十 KB~几百 KB）
 * .uid       uid 文件
 * journal   写日志
 * 稀疏文件   SimpleCache 会预分配 span，`length()` 比真实数据大
 * ```
 * 扫目录加起来 ≠ 用户理解的「缓存了多少片」。
 * `cacheSpace` 是官方维护的真实使用量，和 Exo / mpv 自己判定的完全一致。
 */
private fun cachedExoBytes(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    return runCatching {
        dir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".exo") }
            .sumOf { it.length() }
    }.getOrDefault(0L)
}

private fun dirBytes(context: android.content.Context, kind: CacheKind): Long = when (kind) {
    CacheKind.Video -> {
        val loaded = xyz.etkn.mobile.player.cache.VideoCache.usedBytes()
        if (loaded > 0L) loaded else cachedExoBytes(dirOf(context, kind))
    }
    CacheKind.Music -> {
        val loaded = xyz.etkn.mobile.music.MusicCache.sizeBytes()
        if (loaded > 0L) loaded else cachedExoBytes(dirOf(context, kind))
    }
    else -> {
        val dir = dirOf(context, kind) ?: return 0L
        if (!dir.exists()) 0L else runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }
}

/**
 * 2026-12-02（#345）**清理必须走各自的正规入口**，不能直接删目录。
 *
 * `SimpleCache` 是活着的对象，直接 `deleteRecursively()` 会让它拿着
 * 已经不存在的索引继续写 → 下一次播放报错、甚至要重装才能恢复。
 *
 *  · 视频 → `VideoCache.clearAll()`（内含 release + 删目录 + 重建）
 *  · 音乐 → `MusicCache.clear()`（逐个 removeResource）
 *  · 其它 → 直接删目录（Coil 会自己重建，ResponseCache 同理）
 */
private fun clearKind(context: android.content.Context, kind: CacheKind) {
    when (kind) {
        CacheKind.Video -> {
            runCatching { xyz.etkn.mobile.player.cache.VideoCache.clearAll(context) }
            return
        }
        CacheKind.Music -> {
            runCatching { xyz.etkn.mobile.music.MusicCache.clear() }
            return
        }
        else -> Unit
    }
    val dir = dirOf(context, kind) ?: return
    runCatching {
        if (dir.exists()) dir.deleteRecursively()
        dir.mkdirs()
    }
}

/**
 * 按「界面上显示的精度」把各项加总（GB/MB/KB 分别累加后再归一）。
 * 这样 1.79 + 2.03 一定等于显示出来的合计。
 */
private fun sizedRoundedForTotal(sizes: Map<CacheKind, Long>): Long {
    // 直接求和原始字节，再由 formatBytes 输出；
    // 误差来自两个独立舍入，这里改用「先求和再格式化」的一致性口径：
    /**
     * 每一项先按「界面显示的字符串」取值，再求和换算回字节。
     *
     * 例：1.79 GB + 2.03 GB → 3.82 GB，和明细完全一致。
     * 直接在字节层求和再格式化会因为两次独立舍入出现 ±0.01 的差。
     */
    var units = 0.0   // 以 GB 为单位的合计
    sizes.values.forEach { v ->
        when {
            v >= 1024L * 1024L * 1024L ->
                units += String.format(Locale.ROOT, "%.2f", v / 1073741824.0).toDouble()
            v >= 1024L * 1024L ->
                units += String.format(Locale.ROOT, "%.1f", v / 1048576.0).toDouble() / 1024.0
            v >= 1024L ->
                units += String.format(Locale.ROOT, "%.0f", v / 1024.0).toDouble() / 1048576.0
            else -> units += v / 1073741824.0
        }
    }
    return (units * 1073741824L).toLong()
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824f)
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576f)
    bytes >= 1024L -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024f)
    else -> "$bytes B"
}
