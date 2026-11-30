package xyz.etkn.mobile.ui.screens.me

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.downloads.DownloadEntry
import xyz.etkn.mobile.data.downloads.DownloadProgress
import xyz.etkn.mobile.data.downloads.LocalProgress
import xyz.etkn.mobile.data.update.formatBytes
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.player.PlayerLauncher
import xyz.etkn.mobile.ui.common.WhileStarted
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.components.glassBarClearance
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav

/**
 * **下载管理**（2026-11-29，#378 按剧分组重做）。
 *
 * 用户原话：
 * ```
 * 「这个下载管理，如果有下载项，里面的样子感觉还是安卓风吧，我需要改掉，
 *   并我不想直接就把下载的内容列上，我想要带剧图片的，
 *   也就是假如下载的蜡笔小新，那么点开下载首先看到的应该时蜡笔小新封面，
 *   然后蜡笔小新，显示下载几集，必须点进去才能看到下载的分集，
 *   并且要显示播放记录，要带进度的那种，这个播放记录纯依靠本地播放记住记录」
 * ```
 *
 * ## 两级结构
 * ```
 * 一级（本文件）：按剧分组
 *   [封面] 蜡笔小新
 *          已下载 3 集 · S1E441 · 35%
 *          ▓▓▓▓▓░░░░░
 *
 * 二级：点进去才看到该剧已下载的分集（每集可播、可删、显示本地进度）
 * ```
 *
 * ## 进度来源
 * 完全本地 —— [LocalProgress]，播放器每 10 秒 + 退出/切集各记一次。
 * 不依赖服务端 `PlaybackPositionTicks`：离线播放时服务端根本不会更新，
 * 而下载管理正是离线场景。
 */
@Composable
fun DownloadsScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val haze = rememberHazeState()
    val all by graph.downloads.entries.collectAsStateWithLifecycle()
    val session = graph.sessions.current
    val entries = remember(all, session) { session?.let(graph.downloads::of).orEmpty().reversed() }

    var progress by remember { mutableStateOf<Map<Long, DownloadProgress>>(emptyMap()) }
    var deleting by remember { mutableStateOf<DownloadEntry?>(null) }
    /** 本地进度：每秒刷一次（正在播的那集在变）。 */
    var localProgress by remember { mutableStateOf<Map<String, LocalProgress.Entry>>(emptyMap()) }
    /** 当前点开的剧；null = 一级列表。 */
    var openedKey by remember { mutableStateOf<String?>(null) }

    WhileStarted(entries) {
        while (true) {
            progress = graph.downloads.progress(entries)
            localProgress = LocalProgress.all(context)
            delay(1_000)
        }
    }

    val groups = remember(entries, localProgress) { groupBySeries(entries, localProgress) }
    val opened = openedKey?.let { k -> groups.firstOrNull { it.key == k } }

    Box(Modifier.fillMaxSize().background(IosSettingsBackground)) {
        when {
            entries.isEmpty() -> MessageState("还没有下载内容", icon = Icons.Rounded.Download)
            opened != null -> LazyColumn(
                Modifier.fillMaxSize().glassSource(haze),
                contentPadding = PaddingValues(top = glassBarClearance(), bottom = LocalBottomInset.current + 24.dp),
            ) {
                items(opened.entries.sortedBy { it.offlineItem().indexNumber ?: 0 }, key = { it.downloadId }) { entry ->
                    EpisodeDownloadRow(
                        entry = entry,
                        downloadProgress = progress[entry.downloadId],
                        local = localProgress[entry.itemId],
                        onPlay = { PlayerLauncher.playDownload(context, entry) },
                        onDelete = { deleting = entry },
                    )
                }
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().glassSource(haze),
                contentPadding = PaddingValues(top = glassBarClearance(), bottom = LocalBottomInset.current + 24.dp),
            ) {
                items(groups, key = { it.key }) { group ->
                    SeriesCard(group) { openedKey = group.key }
                }
            }
        }

        GlassBackBar(
            title = opened?.title ?: "下载管理",
            collapsed = true,
            haze = haze,
            onBack = { if (opened != null) openedKey = null else nav.back() },
        )
    }

    deleting?.let { entry ->
        xyz.etkn.mobile.ui.components.IosAlertDialog(
            title = "删除下载",
            message = "「${listOf(entry.title, entry.subtitle).filter { it.isNotEmpty() }.joinToString(" ")}」的本地文件会被删除",
            confirmText = "删除",
            dismissText = "取消",
            destructive = true,
            onConfirm = {
                deleting = null
                scope.launch { graph.downloads.remove(entry) }
            },
            onDismiss = { deleting = null },
        )
    }
}

/** 一部剧的下载分组。 */
private data class DownloadGroup(
    val key: String,
    val title: String,
    val entries: List<DownloadEntry>,
    /** 该剧最近播放那条的本地进度（没有则 null）。 */
    val progressEntry: LocalProgress.Entry?,
    /** 最近播放那一集的标签，如「S1E441」。 */
    val lastLabel: String?,
)

/**
 * 把扁平的单集下载记录按剧分组。
 *
 * 分组键优先 `seriesId`（同一部剧的所有集）；
 * 没有 `seriesId`（电影 / 家庭视频 Video）就按 `itemId` 自成一組。
 *
 * 标题优先 `seriesName`，退回 `title`。
 */
private fun groupBySeries(
    entries: List<DownloadEntry>,
    localProgress: Map<String, LocalProgress.Entry>,
): List<DownloadGroup> = entries.groupBy { entry ->
    val item = entry.offlineItem()
    item.seriesId?.takeIf { it.isNotBlank() } ?: entry.itemId
}.map { (key, list) ->
    val first = list.first().offlineItem()
    val title = first.seriesName?.takeIf { it.isNotBlank() } ?: list.first().title
    /** 最近播放的那集（按 updatedAt 取最大）—— 用户接着看就是从它继续。 */
    val played = list.mapNotNull { e -> localProgress[e.itemId]?.let { e.itemId to it } }
        .maxByOrNull { it.second.updatedAt }
    DownloadGroup(
        key = key,
        title = title,
        entries = list,
        progressEntry = played?.second,
        lastLabel = played?.first?.let { id ->
            list.firstOrNull { it.itemId == id }?.offlineItem()?.episodeLabel
        },
    )
    // 新下载的剧排前面
}.sortedByDescending { g -> g.entries.maxOfOrNull { it.downloadId } ?: 0L }

/** 一级卡片：封面 + 剧名 + 已下载集数 + 本地播放进度。 */
@Composable
private fun SeriesCard(group: DownloadGroup, onClick: () -> Unit) {
    val urls = images()
    val first = group.entries.first().offlineItem()
    val url = urls.poster(first, 200) ?: urls.backdrop(first, 400)
    val p = group.progressEntry

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url,
            Modifier.size(width = 62.dp, height = 92.dp).clip(RoundedCornerShape(8.dp)),
            group.title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                group.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF000000),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "已下载 ${group.entries.size} 集",
                fontSize = 13.sp,
                color = Color(0xFF8E8E93),
            )
            if (p != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    listOfNotNull(group.lastLabel, "${(p.fraction * 100).toInt()}%").joinToString(" · "),
                    fontSize = 13.sp,
                    color = Color(0xFF007AFF),
                )
                Spacer(Modifier.height(5.dp))
                /** iOS 风格细进度条：3dp 高、圆角、蓝 */
                Box(
                    Modifier.fillMaxWidth().height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFE5E5EA)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(p.fraction.coerceIn(0f, 1f)).height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF007AFF)),
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text("›", fontSize = 22.sp, color = Color(0xFFC7C7CC))
    }
}

/** 二级：某部剧已下载的分集。 */
@Composable
private fun EpisodeDownloadRow(
    entry: DownloadEntry,
    downloadProgress: DownloadProgress?,
    local: LocalProgress.Entry?,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    val item = entry.offlineItem()
    val done = downloadProgress?.status == DownloadProgress.Status.Done
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = done, onClick = onPlay)
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.PlayArrow, null,
            Modifier.size(18.dp),
            tint = if (done) Color(0xFF007AFF) else Color(0xFFC7C7CC),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.episodeLabel ?: entry.title,
                fontSize = 16.sp,
                color = Color(0xFF000000),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = when (downloadProgress?.status) {
                null, DownloadProgress.Status.Waiting -> "等待中"
                DownloadProgress.Status.Running ->
                    "${(downloadProgress.fraction * 100).toInt()}% · ${formatBytes(downloadProgress.done)} / ${formatBytes(downloadProgress.total)}"
                DownloadProgress.Status.Paused -> "已暂停，等待网络"
                DownloadProgress.Status.Done -> formatBytes(downloadProgress.total)
                DownloadProgress.Status.Failed -> "下载失败"
            }
            Text(
                status,
                fontSize = 13.sp,
                color = if (downloadProgress?.status == DownloadProgress.Status.Failed) Color(0xFFFF3B30)
                        else Color(0xFF8E8E93),
                modifier = Modifier.padding(top = 2.dp),
            )
            /** 本地播放进度 */
            if (local != null) {
                Text(
                    "看到 ${(local.fraction * 100).toInt()}%",
                    fontSize = 13.sp,
                    color = Color(0xFF007AFF),
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier.fillMaxWidth().height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFE5E5EA)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(local.fraction.coerceIn(0f, 1f)).height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF007AFF)),
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier.size(40.dp).clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Delete, "删除", Modifier.size(20.dp), tint = Color(0xFF8E8E93))
        }
    }
}
