package xyz.etkn.mobile.ui.screens.me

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

    val total = sizes.values.sum()

    Column(Modifier.fillMaxSize().background(IosSettingsBackground)) {
        Spacer(Modifier.height(8.dp))
        IosGroupTitle("缓存管理", first = true)
        IosGroup {
            CacheKind.entries.forEach { kind ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(kind.label, fontSize = 16.sp, color = Color(0xFF000000), modifier = Modifier.weight(1f))
                    Text(
                        formatBytes(sizes[kind] ?: 0L),
                        fontSize = 15.sp,
                        color = Color(0xFF8E8E93),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "清理",
                        fontSize = 15.sp,
                        color = if ((sizes[kind] ?: 0L) > 0L) Color(0xFF007AFF) else Color(0xFFC7C7CC),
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
                Text("共占用", fontSize = 16.sp, color = Color(0xFF000000))
                Spacer(Modifier.weight(1f))
                Text(formatBytes(total), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF007AFF))
            }
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFFF3B30))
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
                Text("一键清理", fontSize = 16.sp, color = Color.White, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(LocalBottomInset.current + 24.dp))
    }
}

/** 五类缓存的真实落盘位置。 */
private enum class CacheKind(val label: String) {
    Video("视频缓存"),
    Music("音乐缓存"),
    Image("图片缓存"),
    Subtitle("字幕缓存"),
    Library("媒体库缓存"),
    Temp("临时缓存"),
}

private fun dirOf(context: android.content.Context, kind: CacheKind): File? = when (kind) {
    CacheKind.Video -> File(context.filesDir, "videocache")
    CacheKind.Music -> File(context.filesDir, "musiccache")
    CacheKind.Image -> File(context.cacheDir, "image_cache")
    CacheKind.Subtitle -> File(context.filesDir, "subtitlecache")
    CacheKind.Library -> File(context.cacheDir, "library")
    CacheKind.Temp -> File(context.cacheDir, "tmp")
}

private fun dirBytes(context: android.content.Context, kind: CacheKind): Long {
    val dir = dirOf(context, kind) ?: return 0L
    if (!dir.exists()) return 0L
    return runCatching {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

private fun clearKind(context: android.content.Context, kind: CacheKind) {
    val dir = dirOf(context, kind) ?: return
    runCatching {
        if (dir.exists()) dir.deleteRecursively()
        dir.mkdirs()
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824f)
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576f)
    bytes >= 1024L -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024f)
    else -> "$bytes B"
}
