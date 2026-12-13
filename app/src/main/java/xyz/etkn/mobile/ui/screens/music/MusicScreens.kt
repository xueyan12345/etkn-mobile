package xyz.etkn.mobile.ui.screens.music

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.data.model.Playlist
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.GlassDialog
import xyz.etkn.mobile.ui.components.InlineLoading
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.SectionHeader
import xyz.etkn.mobile.ui.components.SquareCard
import xyz.etkn.mobile.ui.components.formatClock
import xyz.etkn.mobile.ui.components.glassBarClearance
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.components.px
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.MusicListRoute
import xyz.etkn.mobile.ui.screens.library.LargeTitle
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import xyz.etkn.mobile.ui.nav.MusicSearchRoute
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import xyz.etkn.mobile.ui.components.IosSegmentedCapsule
import xyz.etkn.mobile.ui.components.IosCircleIconButton
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Person

@Composable
fun MusicHomeScreen() {
    val graph = LocalContext.current.graph
    val vm = graphViewModel { MusicLibrariesViewModel(it) }
    val libraries by vm.libraries.collectAsStateWithLifecycle()
    val selected by graph.music.libraryId.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    var tab by rememberSaveable { mutableStateOf(MusicTab.Recommended) }
    RequestNotificationsOnce()

    /**
     * 用户口径（2026-11-27，#33）**去掉「音乐」大标题，整体上移，右侧加音乐专用搜索**。
     *
     * 用户原话：「音乐界面把最上方的音乐俩字去掉，不要留空，整体上移」
     *          「再右边加个搜索功能。这个功能专门用来搜索音乐的，不要搜索其他库，
     *            就搜索音乐。搜专辑/歌手/歌名都可以」
     */
    /**
     * 用户口径（2026-11-27，#36）**顶部补状态栏间距，对齐探索页**。
     *
     * 修的 bug（用户原话）：「界面提的太高了，你可以参考探索界面的那个最上边的高度是到哪？
     *                        现在提的有点太高了，都已经压住状态栏了」
     *
     * 根因：删掉 `LargeTitle("音乐")` 时，它内部带的 `windowInsetsPadding(statusBars)`
     * 也一起没了 → 整个 Column 从屏幕最顶端开始画 → 压住状态栏。
     *
     * 探索页的写法（对齐参考）：`statusBars` 内边距 + 一点呼吸空间。
     */
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 4.dp),
    ) {
        when (val s = libraries) {
            Load.Loading -> LoadingState()
            is Load.Failed -> ErrorState(s.message, vm::load)
            is Load.Ready -> {
                if (s.value.isEmpty()) {
                    MessageState("服务器上没有音乐库", icon = Icons.Rounded.MusicNote)
                    return@Column
                }
                if (s.value.size > 1) {
                    /**
                     * 2026-11-29（#260）：多音乐库选择也用 iOS 分段控件，不再是胶囊。
                     */
                    // 2026-12-05：与主分段条同一套 iOS 胶囊形状，只是更矮一号
                    IosSegmentedCapsule(
                        items = s.value,
                        // first() 一定非空（上面已判空），这样泛型 T 推成 Library 而不是 Library?
                        selected = s.value.firstOrNull { it.id == selected } ?: s.value.first(),
                        label = { it.name },
                        onSelect = { graph.music.selectLibrary(it.id) },
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = Etkn.space.screen)
                            .padding(bottom = 6.dp),
                        height = 32.dp,
                        fontSize = 13.sp,
                    )
                }
                /**
                 * 2026-11-29（#260）**音乐页顶部四个胶囊 + 搜索按钮 → 现代风格**。
                 *
                 * 用户原话：「同时音乐的最上方也是4个大胶囊，一个搜索，
                 *            把这个也改成现代的风格」
                 *
                 * ## 原来
                 *
                 * ```
                 * LazyRow { PillToggle × 4 }   +   IconButton(搜索)
                 * ```
                 * 四个圆角药丸横排，右边一个 Material 图标按钮 —— 和探索页、搜索页
                 * 之前的问题一模一样（三套视觉混在一起）。
                 *
                 * ## 现在（与探索页、搜索页完全同一套语言）
                 *
                 * ```
                 * 一条 iOS 分段控件（浅灰底槽 + 白色选中块，通栏）
                 * 右侧一个扁平图标按钮（无背景、蓝色，32dp 点击区）
                 * ```
                 * 不再有胶囊、不再有 Material 圆角药丸。
                 */
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 2026-12-05：换成 iOS 圆角分段胶囊，选中块随点击平滑滑动
                    /**
                     * 2026-12-06（顶栏比例）**主分段条 40dp / 15sp**。
                     *
                     * 和下面的「播放 / 随机播放」36dp 拉开一层：顶栏是导航级控件、
                     * 操作按钮是次级控件，两者同高会让页面没有层次。
                     */
                    IosSegmentedCapsule(
                        items = MusicTab.entries,
                        selected = tab,
                        label = { it.label },
                        onSelect = { tab = it },
                        modifier = Modifier.weight(1f),
                        height = 40.dp,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    /**
                     * #273：搜索按钮同步放大。
                     * 点击区 32 → 40dp、图标 19 → 23dp，跟分段控件高度对齐。
                     */
                    IosCircleIconButton(
                        onClick = { selected?.let { nav.to(MusicSearchRoute(it)) } },
                        size = 40.dp,
                    ) {
                        Icon(
                            Icons.Rounded.Search, "搜索音乐",
                            tint = iosBlueColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                val parent = selected ?: return@Column
                when (tab) {
                    MusicTab.Recommended -> Recommended(parent)
                    MusicTab.Playlists -> Playlists(parent)
                    else -> MusicListBody(MusicListRoute(parent, tab.wire, "", tab.label), header = null)
                }
            }
        }
    }
}

@Composable
private fun RequestNotificationsOnce() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun Recommended(parentId: String) {
    val vm = graphViewModel(key = "rec-$parentId") { MusicRecommendedViewModel(it, parentId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val graph = LocalContext.current.graph
    when (val s = state) {
        Load.Loading -> LoadingState()
        is Load.Failed -> ErrorState(s.message, vm::load)
        is Load.Ready -> {
            /**
             * 2026-12-06（每日推荐）**推荐页改成「今天抽的 50 首」**。
             *
             * 原来是「最近听的 / 最近常听」两段、天天同一批。
             * 现在最上方是与歌曲页完全一致的控制区（等宽「播放 / 随机播放」+ 排序位置留白），
             * 下面直接铺这 50 首 TrackRow —— 左右边距、行距、分隔线都与歌曲页同源。
             */
            val tracks = s.value
            val recDark = MaterialTheme.colorScheme.surface.red < 0.5f
            val ghostBg = if (recDark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7)
            val iosBlue = iosBlueColor()
            /**
             * 2026-12-06（推荐页贴边）**补上左右屏幕边距**。
             *
             * 这里原来只给了 bottom，而里面的按钮、计数、TrackRow 全是 0dp 边距，
             * 整页就贴死在屏幕左右边缘，与歌曲页对不齐。
             */
            LazyColumn(
                contentPadding = PaddingValues(
                    start = Etkn.space.screen,
                    end = Etkn.space.screen,
                    bottom = LocalBottomInset.current,
                ),
            ) {
                item(key = "daily-controls") {
                    Column(Modifier.padding(top = 8.dp, bottom = 2.dp).fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 播放：实心蓝底白字，与歌曲页同规格 36dp / 14sp
                            Row(
                                Modifier.weight(1f).height(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(iosBlue)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { vm.playAll() },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("播放", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                            // 随机播放：浅底 + 蓝字
                            Row(
                                Modifier.weight(1f).height(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ghostBg)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { vm.shuffle() },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Rounded.Shuffle, null, tint = iosBlue, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("随机播放", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = iosBlue)
                            }
                        }
                        if (tracks.isNotEmpty()) {
                            Text(
                                "共 ${tracks.size} 首",
                                fontSize = 13.sp,
                                color = Color(0xFF8A8A8E),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
                items(tracks, key = { "daily-${it.id}" }) { track ->
                    TrackRow(track, onClick = { vm.play(track) }, horizontalPadding = 0.dp)
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.trackSection(key: String, title: String, tracks: List<Item>, onPlay: (Item) -> Unit) {
    if (tracks.isEmpty()) return
    item(key = "$key-head") { SectionHeader(title, Modifier.padding(top = 8.dp)) }
    items(tracks, key = { "$key-${it.id}" }) { TrackRow(it, onClick = { onPlay(it) }) }
}

@Composable
private fun Playlists(parentId: String) {
    val vm = graphViewModel(key = "pl-$parentId") { MusicPlaylistsViewModel(it, parentId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    when (val s = state) {
        Load.Loading -> LoadingState()
        is Load.Failed -> ErrorState(s.message, vm::load)
        is Load.Ready -> LazyColumn(contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
            item {
                /**
                 * 2026-11-29（#299）：Material `FilledTonalButton` → iOS 文字按钮。
                 * 用户报「歌曲歌手歌单这三个页面还是老安卓风」。
                 */
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = Etkn.space.screen, vertical = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iosBlueColor().copy(alpha = 0.10f))
                        .clickable { creating = true }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Add, null,
                        tint = iosBlueColor(),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "新建歌单",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = iosBlueColor(),
                    )
                }
            }
            items(s.value, key = { it.key }) { list ->
                /**
                 * 2026-11-29（#299）：Material `ListItem` → iOS 列表行。
                 *
                 * 规格同歌曲行：主标题 16sp Medium、副行 13sp #8A8A8E、
                 * 前导图标灰色、尾部删除灰色、行内边距 8dp、无涟漪。
                 */
                /**
                 * 2026-11-29（#309）**歌单行重做**。
                 *
                 * 用户原话：「这个歌单画圈的部分也重做一下，不好看」
                 *
                 * ## 原来难看在哪
                 * ```
                 * 44dp 灰方块 + 灰图标   ← 像"图片没加载出来"的占位图，不像歌单封面
                 * 名字 16sp Medium        ← 偏小，扫读不够利落
                 * 「461 首」贴着名字      ← 层级和主标题几乎同重
                 * 删除键裸图标            ← 和整行挤在一起，容易误触
                 * 无分隔线                ← 两行之间界限不清
                 * ```
                 *
                 * ## 现在
                 * ```
                 * 封面    48dp 蓝紫渐变圆角方块 + 白色音符图标（像真封面，不是灰占位）
                 * 名字    17sp SemiBold 黑
                 * 副行    13sp #8A8A8E
                 * 删除    右侧独立 40dp 触控区，灰色图标
                 * 分隔线  从文字列起画 0.5dp #E5E5EA（iOS 列表习惯）
                 * ```
                 * 逻辑未改：点击进歌单、删除按钮回调 `deleting = list`。
                 */
                Box {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { nav.to(MusicListRoute(parentId, "playlists", list.key, list.name)) }
                            .padding(horizontal = Etkn.space.screen, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(48.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF5B8DEF), Color(0xFF8F6BD9)),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.QueueMusic, null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                list.name,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = iosTextColor(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${list.count} 首",
                                fontSize = 13.sp,
                                color = Color(0xFF8A8A8E),
                                modifier = Modifier.padding(top = 1.dp),
                            )
                        }
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                .clickable { deleting = list },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Delete, "删除歌单",
                                tint = Color(0xFF8A8A8E),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    // 分隔线：从文字列起画（16 + 48 + 12 = 76dp），不穿过封面
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(start = Etkn.space.screen + 60.dp)
                            .height(0.5.dp)
                            .background(iosSeparatorColor()),
                    )
                }
            }
        }
    }
    if (creating) {
        var name by remember { mutableStateOf("") }
        GlassDialog(
            onDismissRequest = { creating = false },
            title = { Text("新建歌单") },
            text = {
                // #299：Material 描边输入框 → iOS 实色底无描边
                Box(
                    Modifier.fillMaxWidth().height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (name.isEmpty()) {
                        Text("名称", fontSize = 16.sp, color = Color(0xFF8A8A8E))
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = name,
                        onValueChange = { name = it.take(80) },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontSize = 16.sp, color = iosTextColor(),
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(iosBlueColor()),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.create(name); creating = false }, enabled = name.isNotBlank()) { Text("创建") } },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("取消") } },
        )
    }
    deleting?.let { list ->
        GlassDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除歌单“${list.name}”？") },
            text = { Text("只删除歌单，保留音乐文件。") },
            confirmButton = { TextButton(onClick = { vm.delete(list); deleting = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
fun MusicListScreen(route: MusicListRoute) {
    val nav = LocalNav.current
    val haze = rememberHazeState()
    Box(Modifier.fillMaxSize()) {
        MusicListBody(route, header = route.title, top = glassBarClearance(), modifier = Modifier.glassSource(haze))
        GlassBackBar(route.title, collapsed = true, haze = haze, onBack = nav::back)
    }
}

/** Groups render as a square-cover grid; tracks as full-width rows (one grid, span-aware). */
@Composable
private fun MusicListBody(route: MusicListRoute, header: String?, top: Dp = 0.dp, modifier: Modifier = Modifier) {
    val vm = graphViewModel(key = "ml-${route.parentId}-${route.tab}-${route.key}-${route.tracksOnly}") {
        MusicListViewModel(it, route.parentId, route.tab, route.key, route.tracksOnly)
    }
    val paged by vm.paged.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val overview by vm.overview.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val grid = rememberLazyGridState()
    /**
     * 用户口径（#47）**必须在 Composable 作用域订阅排序结果**。
     *
     * `collectAsStateWithLifecycle` 是 @Composable，不能写在 LazyVerticalGrid 的
     * item 作用域里（那里不是 Composable 上下文，会报
     * 「@Composable invocations can only happen from the context of a @Composable function」）。
     */
    val sortedList by vm.sortedTracks.collectAsStateWithLifecycle()
    val allLoaded by vm.allLoaded.collectAsStateWithLifecycle()

    /**
     * 用户口径（#103）**队列 id 列表在函数顶层订阅**。
     *
     * `collectAsStateWithLifecycle` / `LaunchedEffect` 都是 @Composable，
     * 不能写在 LazyVerticalGrid 的 content lambda（那是 LazyGridScope，不是 Composable）。
     * 上一版我放在 items 前面仍然在 scope 内，编译会报
     * 「@Composable invocations can only happen from the context of a @Composable function」。
     */
    val graph = LocalContext.current.graph
    val musicState by graph.music.state.collectAsStateWithLifecycle()
    /**
     * 用户口径（2026-11-27，#17）**歌曲 tab 不做滚动分页**。
     *
     * 原来这里会在滚动到底部时 `vm.loadMore()`，把新一页追加进列表 ——
     * 那正是用户看到的「往下翻，一个个跳着出来」。
     *
     * 现在歌曲 tab 由 ViewModel 一次性全量拉完（`allLoaded`），
     * 这里只对其它 tab（专辑/歌手/歌单）保留滚动分页。
     */
    val pagingEnabled = route.tab != "songs" && !route.tracksOnly
    val shouldLoad by remember(paged, pagingEnabled) {
        derivedStateOf {
            pagingEnabled && paged.canLoadMore &&
                (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= paged.items.size - 12
        }
    }
    LaunchedEffect(grid, paged, pagingEnabled) {
        snapshotFlow { shouldLoad }.collect { if (it) vm.loadMore() }
    }

    when {
        /** 歌曲 tab 全量还没回来时先显示 loading，别让用户看到半截列表。 */
        !pagingEnabled && !allLoaded && sortedList.isEmpty() -> LoadingState()
        paged.items.isEmpty() && folders.isEmpty() && paged.loading -> LoadingState()
        paged.items.isEmpty() && folders.isEmpty() && paged.error != null -> ErrorState(paged.error!!, vm::retry)
        paged.items.isEmpty() && folders.isEmpty() && paged.endReached -> MessageState("暂无音乐", icon = Icons.Rounded.MusicNote)
        else -> LazyVerticalGrid(
            state = grid,
            /**
                         * 用户口径（2026-11-27，#119）**歌手页一行四个，不改显示比例**。
                         *
                         * 用户原话：
                         * ```
                         * 「这个界面太不友好了，我现在用的是封面缩放比率是0.9，
                         *   我想在不动缩放比率的情况下，把这一行两个变成一行四个」
                         * ```
                         *
                         * 原来 `Adaptive(140.dp)`：0.9 倍率下屏宽 400dp，
                         * 去掉左右边距剩 360dp，360/140 = 2.57 → 只能放 2 列。
                         * 改成 90dp → 360/90 = 4 列，正是一行四个。
                         *
                         * 代价：头像从约 150dp 缩到 90dp，下方「7首 · 歌手名」那行
                         * 放不下时会省略（用户接受，要的是一行四个）。
                         */
                        columns = GridCells.Adaptive(90.dp),
            contentPadding = PaddingValues(start = Etkn.space.screen, end = Etkn.space.screen, top = top, bottom = LocalBottomInset.current),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            /**
             * 2026-12-06：纯歌曲列表时行间距归零。
             *
             * 12dp 是给歌手/专辑卡片网格留的；单列歌曲时 TrackRow 自身已有
             * vertical = 8dp 内边距，两者叠加会在「共 N 首」与第一首之间
             * 平白多出 20dp+ 的空洞。这里按「当前列表里有没有分组卡片」分流。
             */
            verticalArrangement = Arrangement.spacedBy(
                // 纯歌曲列表、歌手主列表（单列整行）都用 0；专辑网格保持 12dp
                if (paged.items.none { it.isMusicGroup } || (route.tab == "artists" && route.key.isEmpty())) {
                    0.dp
                } else {
                    12.dp
                },
            ),
            modifier = Modifier.fillMaxSize().then(modifier),
        ) {
            overview?.takeIf { it.isNotBlank() }?.let { bio ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "bio") { ArtistBio(bio) }
            }
            val hasTracks = paged.items.any { it.isAudio && !it.isMusicGroup }
            /**
             * 用户口径（2026-11-27，#34）**列表顶部：播放全部 + 排序菜单**。
             *
             * 用户原话：
             *  「首先就是播放全部按钮，然后右边有个排序菜单，可以点开之后按照选择的方式排序，
             *    点这个播放全部就会把这些歌曲全部加入播放列表，
             *    并且顺序就按照排序的顺序添加到播放列表」
             *
             * 注意「播放全部」不再是原来的 `vm.play(null)`（那只播已加载的 60 条），
             * 改成 `vm.playAll()` —— 会先把剩余分页拉完（601 首都进队列），再按当前排序播。
             */
            /**
             * 用户口径（2026-11-27，#3）**音乐 tab 主列表也要显示这一行**。
             *
             * 修的 bug（用户截图确认：跟原来一模一样，按钮根本没出现）。
             *
             * 根因：这里原来是 `if (header != null && hasTracks)`，
             * 而音乐 tab 的主列表传的是 `header = null`：
             * ```
             * else -> MusicListBody(MusicListRoute(parent, tab.wire, "", tab.label), header = null)
             * ```
             * → 整块按钮一次都没渲染过。上一版只改了按钮内部，没动这个守卫条件。
             *
             * 现在：只要列表里有歌就显示（header 为空也显示）。
             */
            if (hasTracks) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "play-all") {
                    var menu by remember { mutableStateOf(false) }
                    var count by remember { mutableStateOf<Int?>(null) }
                    val sort by vm.sort.collectAsStateWithLifecycle()
                    /**
                     * 2026-12-05（音乐列表控制区）**改成 Apple Music 的等宽排布**。
                     *
                     * 原来是「播放全部」一长一短的胶囊 + 方块排序按钮，三个控件的宽度
                     * 各不相同、视觉上散。现在：
                     * ```text
                     * [   播放   ]  [ 随机播放 ]  (排序)
                     *        共 601 首
                     * ```
                     * 前两个等宽（weight 1f）、38dp 高、10dp 圆角，排序是 38dp 正圆。
                     * 数量从按钮文字里拿出来，单独一行小字放在下面 —— 按钮文字才能保持
                     * 「播放 / 随机播放」这种干净的短词。
                     */
                    // 总数：分页返的 total 优先（601 这种服务端总数），否则用已加载条数
                    val totalSongs = count ?: paged.total.takeIf { it > 0 } ?: sortedList.size
                    val musicDark = MaterialTheme.colorScheme.surface.red < 0.5f
                    val ghostBg = if (musicDark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7)
                    val circleBg = if (musicDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
                    val iosBlue = iosBlueColor()
                    // 2026-12-06：上接分段条 8dp、下接第一首 2dp（歌曲行自身还有 8dp）
                    Column(Modifier.padding(top = 8.dp, bottom = 2.dp).fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 播放：实心蓝底白字
                            Row(
                                Modifier.weight(1f).height(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(iosBlue)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { vm.playAll { count = it } },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.PlayArrow, null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "播放",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                            // 随机播放：浅底 + 蓝字
                            Row(
                                Modifier.weight(1f).height(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ghostBg)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { vm.shuffle() },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Shuffle, null,
                                    tint = iosBlue,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "随机播放",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = iosBlue,
                                )
                            }
                            // 排序：38dp 正圆
                            Box {
                                Box(
                                    Modifier.size(36.dp)
                                        .clip(CircleShape)
                                        .background(circleBg)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) { menu = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.Sort, "排序",
                                        tint = iosBlue,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                /**
                                 * 2026-11-29（#311）**这里必须继续用 DropdownMenu**。
                                 *
                                 * 上一版为了 iOS 外观换成 `Popup(focusable = true)`，
                                 * 嵌在 `LazyVerticalGrid` 的 item 里会和列表焦点管理互相拉扯
                                 * → 点歌后整页卡死。DropdownMenu 自己管窗口与焦点，Lazy 里安全。
                                 * 外观靠 containerColor 与自定义行实现，不换控件。
                                 */
                                DropdownMenu(
                                    expanded = menu,
                                    onDismissRequest = { menu = false },
                                    modifier = Modifier.clip(RoundedCornerShape(14.dp)),
                                    containerColor = if (musicDark) Color(0xFA2C2C2E) else Color(0xFAFFFFFF),
                                ) {
                                    MusicSort.entries.forEachIndexed { idx, option ->
                                        if (idx > 0) {
                                            Box(
                                                Modifier.fillMaxWidth().height(0.5.dp).background(
                                                    if (musicDark) Color(0x1FFFFFFF) else Color(0x14000000),
                                                ),
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().height(42.dp)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                ) { vm.setSort(option); menu = false }
                                                .padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                option.label,
                                                fontSize = 15.sp,
                                                color = if (musicDark) Color.White else Color(0xFF111111),
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (option == sort) {
                                                Text(
                                                    "✓",
                                                    fontSize = 16.sp,
                                                    color = iosBlue,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // 副行：共 N 首
                        if (totalSongs > 0) {
                            Text(
                                "共 $totalSongs 首",
                                fontSize = 13.sp,
                                color = Color(0xFF8A8A8E),
                                // 与上面两个按钮隔 8dp，与第一首歌隔 2dp
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
            if (route.tab == "artists" && route.key.isNotEmpty() && !route.tracksOnly) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "artist-tracks") {
                    // 2026-12-06：与歌曲列表的「播放」按钮同一套 iOS 圆角实心样式
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(iosBlueColor())
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { nav.to(route.copy(tracksOnly = true, title = "${route.title} · 全部歌曲")) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow, null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "播放歌手全部歌曲",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
            }
            items(folders, key = { "f-" + (it.key ?: it.id) }) { folder -> SquareCard(folder, onClick = { nav.open(folder) }, width = null) }
            /** 用户口径（#47）列表按当前排序显示（`sortedList` 在 Composable 顶层订阅）。 */
            /**
             * 用户口径（2026-11-28，#135）**歌单里的排序必须生效**。
             *
             * 用户原话：
             * ```
             * 「歌单里边的排序跟歌曲里面的排序一样啊，一共有四种选项，
             *   选哪个都可以排呀，现在选哪个都不好使没有什么变化」
             * ```
             *
             * ## 原来的 bug
             *
             * ```kotlin
             * val ordered = if (route.tab == "songs" || route.tracksOnly) sortedList else paged.items
             * ```
             * 只给「歌曲」tab 和「歌手全部歌曲」用了排序结果。
             * 而**歌单页的 tab 是 `playlists`**（见歌单卡片点击时
             * `MusicListRoute(parentId, "playlists", list.key, list.name)`），
             * 既不是 `songs` 也没有 `tracksOnly` → 走 `paged.items`（服务端原始顺序）
             * → 排序菜单点哪个都不变。
             *
             * 现在：**任何列表页只要当前显示的是单曲行，就一律用排序结果**。
             * 歌单、歌手全部歌曲、歌曲 tab 三者共用同一套排序，
             * 这本来就是用户说的「歌单里边的排序跟歌曲里面的排序一样」。
             */
            val showTracks = route.tab == "songs" || route.tab == "playlists" || route.tracksOnly
            val ordered = if (showTracks) sortedList else paged.items
            ordered.forEach { entry ->
                if (entry.isAudio && !entry.isMusicGroup) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "t-" + entry.id, contentType = "track") {
                        /**
                         * 用户口径（2026-11-28，#131）**歌曲页恢复三点菜单**。
                         *
                         * 这里之前被我改成了垃圾桶 —— 那是**改错了页面**。
                         *
                         * 用户原话：
                         * ```
                         * 「推荐页里的歌后边是跟着三个点的，3个点点开有两个选项，
                         *   一个是加入播放队列，一个是添加到歌单，但是歌曲列表，
                         *   我说的是上边四个胶囊里面的歌曲列表，不是说右下角的播放列表，
                         *   它俩是两个东西，你之前给我改错了」
                         * 「我之前是让你把播放列表的音乐后边三个点加上删除那个小按钮，
                         *   你现在怎么把歌曲界面的那个三个点也给我改成删除了，
                         *   你得给我恢复成跟推荐一样的那个三个点啊，
                         *   那三个点是有用的，一个是加入播放队列，一个是添加到歌单」
                         * ```
                         *
                         * ## 两个"列表"必须分清
                         * ```
                         * ① 歌曲页（顶部胶囊「歌曲」）      → 三点菜单：加入播放队列 / 添加到歌单
                         * ② 右下角播放列表面板（NowPlaying）→ 垃圾桶：从当前队列移除
                         * ```
                         * ① 是**音乐库的全部歌曲**（601 首，不是队列），
                         * 所以「从队列移除」在这里没有意义，三点菜单才有用。
                         *
                         * 修法：不传 `trailing`，`TrackRow` 就会画默认的 MoreVert 三点。
                         */
                        TrackRow(
                            entry,
                            onClick = { vm.play(entry) },
                            horizontalPadding = 0.dp,
                        )
                    }
                } else {
                    /**
                     * 2026-12-06：歌手主列表（`tab == "artists"` 且没有进入某位歌手）
                     * 用整行 ArtistRow；专辑网格仍用 SquareCard。
                     */
                    val isArtistList = route.tab == "artists" && route.key.isEmpty()
                    if (isArtistList) {
                        item(
                            span = { GridItemSpan(maxLineSpan) },
                            key = "a-" + (entry.key ?: entry.id),
                            contentType = "artist",
                        ) {
                            ArtistRow(entry, onClick = { nav.open(entry) })
                        }
                    } else {
                        item(key = "g-" + (entry.key ?: entry.id), contentType = "group") {
                            SquareCard(entry, onClick = { nav.open(entry) }, width = null)
                        }
                    }
                }
            }
            if (paged.loading) item(span = { GridItemSpan(maxLineSpan) }) { InlineLoading() }
            if (paged.error != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            "加载失败，点击重试",
                            fontSize = 15.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                            color = iosBlueColor(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
                                .clickable(onClick = vm::retry)
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistBio(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.animateContentSize().clickable { expanded = !expanded }.padding(vertical = 4.dp),
    )
}

/**
 * 2026-12-06（方案 A：Apple Music 圆形头像单列列表）**歌手主列表用整行，不用网格卡**。
 *
 * 原来歌手是 90dp 的方形卡片、一行四个，头像是方的、下面挤两行小字。
 * Apple Music 的歌手页是「圆形头像 + 名字 + N 首 + 右箭头」的单列列表 ——
 * 名字能写全、曲目数能放下，而且扫读时一眼一个人。
 *
 * 分隔线起点跳过「头像 56 + 间距 14 = 70dp」，与文字左边缘对齐
 * （与 TrackRow 的分隔线同一套做法）。
 */
@Composable
internal fun ArtistRow(artist: Item, onClick: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.surface.red < 0.5f
    Column(
        Modifier.fillMaxWidth().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                images().music(artist, 56.dp.px()),
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .border(
                        0.5.dp,
                        if (isDark) Color(0x22FFFFFF) else Color(0x14000000),
                        CircleShape,
                    ),
                artist.name,
                placeholder = Icons.Rounded.Person,
            )
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(
                    artist.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isDark) Color.White else iosTextColor(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                artist.count?.let { c ->
                    Text(
                        "$c 首",
                        fontSize = 13.sp,
                        color = Color(0xFF8A8A8E),
                        maxLines = 1,
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                tint = Color(0xFFC7C7CC),
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            Modifier.fillMaxWidth()
                .padding(start = 70.dp)
                .height(0.5.dp)
                .background(if (isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)),
        )
    }
}

@Composable
/**
 * 用户口径（2026-11-27，#103）**播放列表里用垃圾桶「替换」三点，不是并存**。
 *
 * 用户原话：
 * ```
 * 「我是让你把原来的播放列表里的音乐后面的3个点删掉，换成那个小垃圾桶删除的图标，
 *   不是共存的关系，因为那三个点没有任何用，里边点不开，没有任何东西」
 * 「删除按钮，三个点都在，你拿我说话当放屁啊」
 * ```
 *
 * `trailing` 为 null 时保持原样（其它页继续用三点菜单：加入队列/添加到歌单）；
 * 传了 `trailing` 就**整个不渲染 MoreVert**，右边只画传进来的那个。
 */
fun TrackRow(
    track: Item,
    onClick: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = Etkn.space.screen,
    trailing: (@Composable () -> Unit)? = null,
) {
    val graph = LocalContext.current.graph
    val music by graph.music.state.collectAsStateWithLifecycle()
    val playing = music.current?.id == track.id
    var picker by remember { mutableStateOf(false) }
    val more = rememberPopupAnchor()
    val choices = {
        listOf(
            PopupChoice("加入播放队列", Icons.AutoMirrored.Rounded.QueueMusic) { graph.music.append(listOf(track)) },
            PopupChoice("添加到歌单", Icons.AutoMirrored.Rounded.PlaylistAdd) { picker = true },
        )
    }
    /**
     * 2026-11-29（#275）**歌曲行改成 iOS 列表行**。
     *
     * 用户原话：「这个音乐列表是不是也能优化优化，变成 ios 的感觉」
     *
     * ## 原来是纯 Material
     *
     * ```
     * 背景      secondaryContainer.copy(alpha=.6)  ← 主题绿/紫的浅色块，iOS 里没这种东西
     * 歌名      titleSmall + primary 色            ← Material 排版 + 主题色
     * 副标题    bodySmall + onSurfaceVariant
     * 时长      labelMedium
     * 行距      vertical 6dp（很挤）
     * 长按      Material Popup
     * ```
     *
     * ## 现在（iOS「音乐」App 的歌曲行）
     *
     * ```
     * · 正在播的行：底色 #007AFF 极淡（8%）——不是主题色块
     * · 歌名 16sp Medium；正在播放时变蓝 #007AFF
     * · 副标题 13sp #8A8A8E
     * · 时长 13sp #8A8A8E（等宽数字）
     * · 行高 64dp（封面 48 + 上下 8），比原来的挤紧凑舒服
     * · 分隔线不画（iOS 音乐列表本来就没有）
     * ```
     * 功能一行未改：onClick / 长按弹菜单 / trailing / 播放态图标全部保留。
     */
    /**
     * 2026-12-05（歌曲行统一）**推荐 / 歌曲 / 歌单 / 歌手全部 / 搜索结果共用这一套**。
     *
     * 三项改动：
     * · 封面加 0.5dp 极淡描边 —— 白底封面在浅色背景上会糊成一片
     * · 时长从右侧独立一列并入副标题（`歌手 · 专辑 · 3:00`），右侧只剩一颗横三点
     * · 行下加一细分隔线，起点与文字左边缘对齐（跳过 48dp 封面 + 12dp 间距）
     */
    val rowDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val dividerColor = if (rowDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    val iconTint = Color(0xFF8A8A8E)
    // 2026-12-06：不再额外内缩 8dp —— 歌曲页/歌单/歌手全部歌曲传 0dp，
    // 之前 coerce 到 8dp 会让这几处的左右边缘比顶部分段条内缩一截，看起来不齐。
    val inset = horizontalPadding
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .combinedClickable(onClick = onClick, onLongClick = { more.open(choices()) })
                /**
                 * #354：**当前播放行不再铺 8% 蓝底**。
                 *
                 * iOS 音乐 App 只让歌名变蓝，行底色保持透明。
                 */
                .padding(horizontal = inset, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                images().music(track, 56.dp.px()),
                Modifier.size(48.dp)
                    .clip(RoundedCornerShape(6.dp))
                    // 极淡描边：白底封面在浅色背景上不然会糊进背景
                    .border(
                        0.5.dp,
                        if (rowDark) Color(0x22FFFFFF) else Color(0x14000000),
                        RoundedCornerShape(6.dp),
                    ),
                track.name, placeholder = Icons.Rounded.MusicNote,
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    track.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = when {
                        playing -> iosBlueColor()
                        rowDark -> Color.White
                        else -> iosTextColor()
                    },
                )
                Text(
                    // 时长并入副标题末尾：歌手 · 专辑 · 3:00
                    listOfNotNull(
                        track.artistLine.ifEmpty { null },
                        track.album,
                        track.runtimeMs.takeIf { it > 0 }?.let { formatClock(it) },
                    ).joinToString(" · "),
                    fontSize = 13.sp,
                    color = iconTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (playing && music.isPlaying) {
                Icon(
                    Icons.Rounded.Equalizer, "正在播放",
                    tint = iosBlueColor(),
                    modifier = Modifier.size(18.dp),
                )
            }
            /** 有 trailing 就不画三点（#103）。 */
            if (trailing == null) {
                Box(
                    Modifier.size(36.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { more.open(choices()) }
                        .then(more.modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.MoreHoriz, "更多",
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                trailing()
            }
        }
        // 分隔线：从文字左边缘起画（跳过封面 48dp + 间距 12dp）
        Box(
            Modifier.fillMaxWidth()
                .padding(start = inset + 60.dp, end = inset)
                .height(0.5.dp)
                .background(dividerColor),
        )
    }
    if (picker) PlaylistPicker(track, onDismiss = { picker = false })
}

@Composable
private fun PlaylistPicker(track: Item, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val parent by graph.music.libraryId.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    LaunchedEffect(parent) { lists = runCatching { graph.api.playlists(parent ?: "") }.getOrDefault(emptyList()) }
    GlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加到歌单") },
        text = {
            val current = lists
            when {
                current == null -> InlineLoading()
                current.isEmpty() -> Text("还没有歌单，请先在“歌单”中新建")
                else -> Column {
                    current.forEach { list ->
                        Text(
                            "${list.name}  ·  ${list.count} 首",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().clip(Corner.card).clickable {
                                scope.launch { runCatching { graph.api.addToPlaylist(list.key, track.id) }; onDismiss() }
                            }.padding(vertical = 12.dp, horizontal = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}


