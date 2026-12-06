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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.rounded.DeleteOutline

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
    /** 2026-12-02（#345）**整部剧删除**：待确认的下载分组。 */
    var deletingGroup by remember { mutableStateOf<DownloadGroup?>(null) }
    /** 本地进度：每秒刷一次（正在播的那集在变）。 */
    var localProgress by remember { mutableStateOf<Map<String, LocalProgress.Entry>>(emptyMap()) }
    /** 当前点开的剧；null = 一级列表。 */
    var openedKey by remember { mutableStateOf<String?>(null) }
    /**
     * 2026-12-03（#345）**删掉最后一集后要留在这个界面，不能弹回列表**。
     *
     * 用户原话：「这个删除单集后，不要返回到上层界面，就还在这个界面就行」
     *
     * ## 根因
     * ```kotlin
     * val opened = openedKey?.let { k -> groups.firstOrNull { it.key == k } }
     * ```
     * 界面用「分组还在不在」当判据。删掉最后一集 → 这一组从 `groups` 里消失
     * → `opened` 变 null → `when` 落到 `else` 分支 → 直接弹回一级列表。
     *
     * ## 现在
     * 用 `openedKey` 本身决定「是不是在二级页」，标题单独存一份。
     * 分组没了也照样停在二级页，列表区显示「已全部删除」的占位。
     */
    var openedTitle by remember { mutableStateOf<String?>(null) }

    WhileStarted(entries) {
        while (true) {
            progress = graph.downloads.progress(entries)
            localProgress = LocalProgress.all(context)
            delay(1_000)
        }
    }

    /** 下载列表用：外层作用域就能拿到，供分组卡片和单集行共用。 */
    val urls = images()
    val groups = remember(entries, localProgress) { groupBySeries(entries, localProgress) }
    val opened = openedKey?.let { k -> groups.firstOrNull { it.key == k } }
    /** 二级页判据：只要点开过就留在二级页，哪怕这一组已经删空。 */
    val inDetail = openedKey != null

        // 2026-12-06：底色接入 IosSettings 主题体系（深色/纯黑为 #000000）
    Box(Modifier.fillMaxSize().background(iosBgColor())) {
        when {
            /** 二级页优先判断：删空了也要留着（先于 entries.isEmpty 判断）。 */
            inDetail -> {
                val list = opened?.entries.orEmpty()
                if (list.isEmpty()) {
                    MessageState("这一部已经没有下载了", icon = Icons.Rounded.Download)
                } else {
                    val sorted = list.sortedBy { it.offlineItem().indexNumber ?: 0 }
                    LazyColumn(
                        Modifier.fillMaxSize().glassSource(haze),
                        contentPadding = PaddingValues(top = glassBarClearance(), bottom = LocalBottomInset.current + 24.dp),
                    ) {
                        // 2026-12-06：与一级页同一套分组语言
                        item(key = "episodes-group-title") {
                            IosGroupTitle("已下载 ${sorted.size} 集", first = true)
                        }
                        item(key = "episodes-group") {
                            IosGroup {
                                sorted.forEachIndexed { idx, entry ->
                                    EpisodeDownloadRow(
                                        entry = entry,
                                        urls = urls,
                                        downloadProgress = progress[entry.downloadId],
                                        local = localProgress[entry.itemId],
                                        onPlay = { PlayerLauncher.playDownload(context, entry) },
                                        onDelete = { deleting = entry },
                                        showDivider = idx < sorted.size - 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            entries.isEmpty() -> MessageState("还没有下载内容", icon = Icons.Rounded.Download)
            else -> LazyColumn(
                Modifier.fillMaxSize().glassSource(haze),
                contentPadding = PaddingValues(top = glassBarClearance(), bottom = LocalBottomInset.current + 24.dp),
            ) {
                /**
                 * 2026-12-06：一级列表从「每部剧一张独立小卡」改成
                 * 「所有剧放进同一张 IosGroup 大卡片」——这是 iOS 设置页的分组语言，
                 * 也是与其他设置页统一的关键。
                 */
                item(key = "downloads-group-title") {
                    IosGroupTitle("已下载 · ${groups.size} 部", first = true)
                }
                item(key = "downloads-group") {
                    IosGroup {
                        groups.forEachIndexed { idx, group ->
                            SeriesCard(
                                group,
                                onClick = {
                                    openedKey = group.key
                                    openedTitle = group.title
                                },
                                onDeleteAll = { deletingGroup = group },
                                showDivider = idx < groups.size - 1,
                            )
                        }
                    }
                }
            }
        }

        GlassBackBar(
            /** 删空后 opened 为 null，用记下的标题，标题栏不会突然变回「下载管理」。 */
            title = opened?.title ?: openedTitle ?: "下载管理",
            collapsed = true,
            haze = haze,
            /** 判据用 inDetail（openedKey），不是 opened —— 分组删空了也要能点返回。 */
            onBack = { if (inDetail) openedKey = null else nav.back() },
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

    /**
     * 2026-12-02（#345）**删除整部剧**。
     *
     * 用户原话：「下载界面给我加一个删除整部剧的功能，现在只能删除单集」
     *
     * 逐集调 `downloads.remove`，删完由 WhileStarted 的每秒轮询自动刷新列表。
     */
    deletingGroup?.let { group ->
        xyz.etkn.mobile.ui.components.IosAlertDialog(
            title = "删除整部剧",
            message = "「${group.title}」的全部 ${group.entries.size} 集本地文件会被删除",
            confirmText = "全部删除",
            dismissText = "取消",
            destructive = true,
            onConfirm = {
                val entries = group.entries
                deletingGroup = null
                scope.launch {
                    entries.forEach { e -> runCatching { graph.downloads.remove(e) } }
                }
            },
            onDismiss = { deletingGroup = null },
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
private fun SeriesCard(
    group: DownloadGroup,
    onClick: () -> Unit,
    /** 2026-12-02（#345）整部剧删除。用户要「删除整部剧」，原来只能删单集。 */
    onDeleteAll: (() -> Unit)? = null,
    showDivider: Boolean = false,
) {
    val urls = images()
    val first = group.entries.first().offlineItem()
    /**
     * #382（待办 7）：**封面显示不出来**。
     *
     * 用户原话：
     * ```
     * 「下载的封面不显示」
     * ```
     *
     * 根因：`offlineItem()` 是从下载记录里存的**精简 item** 还原的，
     * 那份 JSON 往往只有播放必要的字段（Id/Name/MediaSources…），
     * **`imageTags` 是空的** → `urls.poster()` 拼不出图 → 灰色占位。
     *
     * 修法：多路兜底
     * ```
     * ① poster(离线 item)
     * ② poster(下载记录里的原始 item JSON)  ← 下载时存的是完整条目
     * ③ backdrop(同上)
     * ④ 服务器地址 + 条目 Id 直接拼 Primary 图
     * ```
     * 第 ④ 条最关键：只要记着 itemId + 服务器地址，即使没有任何 tag
     * 也能拿到缩略图（服务端有图就返回、没图就 404，Artwork 自己兜占位）。
     */
    val rawItem = remember(group.entries.first()) {
        runCatching { xyz.etkn.mobile.data.model.Item.from(group.entries.first().item) }.getOrNull()
    }
    /**
     * 拿不到时按 Id 直接拼一批候选（服务端有图就返回）。
     * ```
     * ① 条目自己的 Primary / Thumb
     * ② 剧集 id 的 Primary / Thumb（单集没有海报但剧集有）
     * ③ Backdrop
     * ```
     * tag 传空串 —— 服务端不校验 tag，只看 id 有没有图。
     */
    /**
     * 2026-12-02（#345）**下载列表封面必须是「剧集竖屏主图」，不是单集缩略图**。
     *
     * 用户原话：
     * ```
     * 「这个封面应该显示巨的竖屏主图，不应该显示集图」
     * ```
     *
     * 原来第 ① 条 `urls.poster(first)` 取的是**第一集**自己的 Primary
     * （分集的 Primary 是横屏剧照/缩略图），所以列表里显示的是集图。
     *
     * 现在顺序反过来：
     * ```
     * ① 剧集 SeriesId 的 Primary   ← 竖屏海报，这才是想要的
     * ② 剧集 SeriesId 的 Thumb
     * ③ 条目自己的 Primary/Thumb   ← 兜底（电影没有 seriesId 时）
     * ④ Backdrop
     * ```
     */
    val candidates = buildList {
        first.seriesId?.let { sid ->
            runCatching { urls.image(sid, "Primary", 400, "") }.getOrNull()?.let(::add)
            runCatching { urls.image(sid, "Thumb", 400, "") }.getOrNull()?.let(::add)
        }
        urls.poster(first, 200)?.let(::add)
        rawItem?.let { runCatching { urls.poster(it, 200) }?.getOrNull() }?.let(::add)
        runCatching { urls.image(first.id, "Primary", 200, "") }.getOrNull()?.let(::add)
        runCatching { urls.image(first.id, "Thumb", 200, "") }.getOrNull()?.let(::add)
        rawItem?.let { runCatching { urls.backdrop(it, 400) }?.getOrNull() }?.let(::add)
    }
    val url = candidates.firstOrNull()
    val p = group.progressEntry

    Column(Modifier.fillMaxWidth()) {
    Row(
        Modifier
            .fillMaxWidth()
            // 2026-12-06：整组放在 IosGroup 卡片里，行本身不再自带白底与圆角
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url,
            Modifier.size(width = 62.dp, height = 92.dp)
                .clip(RoundedCornerShape(8.dp))
                // 极淡描边：白底海报在浅色卡片上不然会糊在一起
                .border(0.5.dp, iosSeparatorColor(), RoundedCornerShape(8.dp)),
            group.title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                group.title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = iosTextColor(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "已下载 ${group.entries.size} 集",
                fontSize = 13.sp,
                color = iosSecondaryColor(),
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
                        .background(iosSeparatorColor()),
                ) {
                    Box(
                        Modifier.fillMaxWidth(p.fraction.coerceIn(0f, 1f)).height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF007AFF)),
                    )
                }
            }
        }
        /**
         * 2026-12-02（#345）**整部剧删除按钮**。
         *
         * 放在卡片右侧（「›」左边），点了先弹确认框再删，
         * 不会和「点卡片进分集列表」冲突。
         */
        if (onDeleteAll != null) {
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier.size(28.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onDeleteAll() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    "删除整部剧",
                    Modifier.size(20.dp),
                    tint = iosSecondaryColor(),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text("›", fontSize = 22.sp, color = iosSecondaryColor())
    }
        // 分隔线从封面右侧起画（封面 62 + 间距 12 + 行内左内边距 16）
        if (showDivider) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 90.dp)
                    .height(0.5.dp)
                    .background(iosSeparatorColor()),
            )
        }
    }
}

/**
 * 二级：某部剧已下载的分集（#382 待办 8 重做）。
 *
 * 用户原话：
 * ```
 * 「点进去这个截面还是安卓风，并且不显示剧集名称，拿这个为例应该是跟风间玩耍」
 * ```
 *
 * ## 改了什么
 * ```
 * ① 不再是裸行：改成 iOS 分组卡片（白卡 + 圆角 + 0.5dp hairline）
 * ② **显示剧集名**：原来只显示 `episodeLabel`（S1E441），
 *    用户要看的是「跟风间玩耍」——现在「S1E441」在上、
 *    剧集名在下，或者两者并排（窄屏时优先保证名称可读）
 * ③ 进度条保留（本地播放记录）
 * ④ 删除按钮改成 iOS 的浅灰图标，不再用 Material 的 IconButton 大热区
 * ```
 */
@Composable
private fun EpisodeDownloadRow(
    entry: DownloadEntry,
    urls: xyz.etkn.mobile.data.api.ImageUrls,
    downloadProgress: DownloadProgress?,
    local: LocalProgress.Entry?,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    showDivider: Boolean = false,
) {
    val item = entry.offlineItem()
    val done = downloadProgress?.status == DownloadProgress.Status.Done
    /**
     * 剧集名：优先 item.name（服务端给的分集名，如「跟风间玩耍」），
     * 其次 subtitle（下载记录里的副标题），最后退回 entry.title。
     * **不能再只显示 episodeLabel** —— 那是「S1E441」，用户要的是这一集的标题。
     */
    val episodeTitle = item.name.takeIf { it.isNotBlank() }
        ?: entry.subtitle.takeIf { it.isNotBlank() }
        ?: entry.title
    val label = item.episodeLabel
    /**
     * 2026-12-02（#345）**单集行要显示这一集自己的图（集图）**。
     *
     * 用户原话：「点进去实际下载的集上应该显示集图」
     *
     * 这里和外面的分组封面相反：**取这一集自己的 Primary/Thumb**，
     * 不 fallback 到剧集海报（那会和列表页重复，看不出是哪一集）。
     */
    val episodeArt = remember(entry.itemId) {
        val raw = runCatching { xyz.etkn.mobile.data.model.Item.from(entry.item) }.getOrNull()
        buildList {
            runCatching { urls.image(item.id, "Primary", 200, "") }.getOrNull()?.let(::add)
            runCatching { urls.image(item.id, "Thumb", 200, "") }.getOrNull()?.let(::add)
            raw?.let { r -> runCatching { urls.poster(r, 200) }.getOrNull()?.let(::add) }
        }.firstOrNull()
    }

    /**
     * 2026-12-02（#345）**单集行改成和上面剧集卡片同一套卡片样式**。
     *
     * 用户原话：「第一个界面还挺好，第二个界面就不行了，明显不好看」
     *
     * ## 原来为什么难看
     * ```
     * 68×40 的横图 + 13sp 灰集号 + 16sp 标题 + 状态 + 进度条 + 两个图标
     * ```
     * 全挤在一行里，横向塞了 6 种元素，视觉上没有主次；
     * 而且每个单集是裸行（贴白底），和上面「白卡片 + 圆角 + 内边距」的剧集卡片
     * 完全不是一个体系。
     *
     * ## 现在
     * · 整行也是一张白卡片（12dp 圆角、10dp 内边距），和剧集卡片同语言
     * · 左侧方图（56×56 圆角 8dp），比原来 68×40 的横条更像「一集」
     * · 右侧两行：标题（17sp 半粗）在上，集号 · 状态（13sp 灰）在下
     * · 播放进度条压在最底部，只在有过播放记录时出现
     */
    Column(Modifier.fillMaxWidth()) {
    Row(
        Modifier
            .fillMaxWidth()
            // 2026-12-06：整组已在 IosGroup 卡片里，行不再自带白底与圆角
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = done,
                onClick = onPlay,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        /**
         * 2026-12-02（#345）**集图用横屏比例（16:9），不是正方形**。
         *
         * 用户原话：「这个图好像不是按照季的图尺寸做的，有点太方了」
         *
         * 分集的 Thumb 是视频截图，本来就是 16:9；
         * 塞进 56×56 的方框里会被裁掉左右两侧（或上下留黑），
         * 所以看着「太方」。改成 76×43（≈16:9），和视频画面同比例。
         */
        /**
         * 2026-12-06：集图升级到 96×54（16:9），并把本地播放进度做成
         * 贴压在缩略图底边内部的 3dp 蓝条 —— 不再另占文字区一行。
         */
        Box(
            Modifier.size(width = 96.dp, height = 54.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(0.5.dp, iosSeparatorColor(), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (episodeArt != null) {
                Artwork(
                    episodeArt,
                    Modifier.fillMaxSize(),
                    episodeTitle,
                )
            } else {
                Box(Modifier.fillMaxSize().background(iosCardColor())) {
                    Icon(
                        Icons.Rounded.PlayCircle,
                        null,
                        Modifier.size(24.dp).align(Alignment.Center),
                        tint = if (done) Color(0xFF007AFF) else iosSecondaryColor(),
                    )
                }
            }
            if (local != null) {
                Box(
                    Modifier.align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color(0x66000000)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(local.fraction.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(Color(0xFF007AFF)),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            /** 标题在上（主） */
            Text(
                episodeTitle,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = iosTextColor(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            /** 集号 + 状态在下（次） */
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                if (!label.isNullOrBlank()) {
                    Text(label, fontSize = 13.sp, color = iosSecondaryColor())
                    Text(" · ", fontSize = 13.sp, color = iosSecondaryColor())
                }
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
                            else iosSecondaryColor(),
                )
                if (local != null) {
                    Text(" · ", fontSize = 13.sp, color = iosSecondaryColor())
                    Text(
                        "看到 ${(local.fraction * 100).toInt()}%",
                        fontSize = 13.sp,
                        color = Color(0xFF007AFF),
                    )
                }
            }
            // 2026-12-06：进度条已压在集图底边上，文字区不再重复一行
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier.size(32.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDelete,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.DeleteOutline, "删除",
                Modifier.size(20.dp),
                tint = iosSecondaryColor(),
            )
        }
    }
        // 分隔线从缩略图右侧起画（图 96 + 间距 12 + 行内左内边距 16）
        if (showDivider) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = 124.dp)
                    .height(0.5.dp)
                    .background(iosSeparatorColor()),
            )
        }
    }
}
