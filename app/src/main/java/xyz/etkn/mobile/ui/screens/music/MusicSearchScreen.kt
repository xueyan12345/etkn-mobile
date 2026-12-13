package xyz.etkn.mobile.ui.screens.music

import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.debounce
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.ErrorState
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.components.LoadingState
import xyz.etkn.mobile.ui.components.MessageState
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.glassBarClearance
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.MusicListRoute
import xyz.etkn.mobile.ui.nav.MusicSearchRoute
import xyz.etkn.mobile.ui.components.IosSegmentedCapsule
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import dev.chrisbanes.haze.rememberHazeState
import xyz.etkn.mobile.ui.components.SquareCard
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.text.font.FontWeight

/**
 * 用户口径（2026-11-27，#33）**音乐专用搜索页**。
 *
 * 用户原话：
 *  「再右边加个搜索功能。这个功能专门用来搜索音乐的，不要搜索其他库，
 *    就搜索音乐。搜专辑/歌手/歌名都可以」
 *
 * 与全局搜索的区别：
 *  · 只搜**当前这个音乐库**（[MusicSearchRoute.parentId]），不扫影视库
 *  · 不出「在线共享池」那部分（那是全局搜索的行为）
 *  · 结果分三块：歌曲（可直点播放）、专辑、歌手
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicSearchScreen(route: MusicSearchRoute) {
    val nav = LocalNav.current
    val haze = rememberHazeState()
    val vm = graphViewModel(key = "msearch-${route.parentId}") { MusicSearchViewModel(it, route.parentId) }
    val state by vm.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    var tab by rememberSaveable { mutableStateOf(MusicSearchTab.All) }
    /** 在外层取出：内层 `onClick` 是普通 lambda，不能直接调 LocalContext.current。 */
    val music = LocalContext.current.graph.music

    /**
     * 2026-12-05（最近搜索）**按音乐库隔离的搜索历史**。
     *
     * 存在 `etkn_music_search`，键里带 `route.parentId` —— 不同音乐库互不干扰。
     * 最多留 8 条，重复搜同一个词时把它提到最前（而不是堆两条一样的）。
     */
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("etkn_music_search", android.content.Context.MODE_PRIVATE) }
    val prefsKey = "history_${route.parentId}"
    var recent by remember {
        mutableStateOf(
            prefs.getString(prefsKey, "")?.split("\u0001")?.filter { it.isNotBlank() } ?: emptyList(),
        )
    }
    fun rememberQuery(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val next = (listOf(t) + recent.filter { it != t }).take(8)
        recent = next
        prefs.edit().putString(prefsKey, next.joinToString("\u0001")).apply()
    }

    /**
     * 2026-12-06（点击搜索即弹键盘）**只在输入框为空时自动聚焦一次**。
     *
     * 从专辑/歌手页返回、框里还有词时不重新顶起键盘遮挡结果。
     */
    LaunchedEffect(Unit) {
        if (query.isEmpty()) {
            focus.requestFocus()
            keyboard?.show()
        }
    }

    // 输入停顿 320ms 再发请求，避免每敲一个字打一次服务端
    LaunchedEffect(Unit) {
        snapshotFlow { query }
            .debounce(320)
            .collect {
                vm.search(it)
                // 停手 320ms 且有内容 → 记进最近搜索
                if (it.isNotBlank()) rememberQuery(it)
            }
    }

    /**
     * 2026-11-29（#274）**音乐搜索页改成 iOS 语言**。
     *
     * 用户原话：「这个界面也没做适配」（附「搜索音乐」页截图）
     *
     * ## 原来是
     *
     * ```kotlin
     * OutlinedTextField(shape = Corner.pill, ...)
     * ```
     * Material 的**带描边**输入框 + 胶囊圆角 —— 这正是全 App
     * 已经被清掉的那套老安卓风（搜索页、探索页早就换成 iOS 实色底框了，
     * 唯独音乐搜索这条漏了）。
     *
     * ## 现在（与全局搜索页完全一致）
     *
     * ```
     * 底 #E3E3E8 实色、10dp 圆角、无描边
     * 左侧 17dp 灰放大镜、右侧灰色清空按钮
     * 占位文字 15sp #8A8A8E
     * 页面底色 #F2F2F7
     * ```
     */
    /**
     * 2026-12-05：底色随主题走。原来写死 iosBgColor()(#F2F2F7)，
     * 深色主题下整页发白、输入框与文字对比度也崩。
     */
    val searchDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val pageBg = if (searchDark) MaterialTheme.colorScheme.background else iosBgColor()
    val fieldBg = iosFieldColor()
    val fieldInk = if (searchDark) Color.White else iosTextColor()

    Box(Modifier.fillMaxSize().background(pageBg)) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(glassBarClearance()))
            /**
             * 2026-12-06：搜索框与「取消」放进同一行。
             *
             * 上一版「取消」是单独一行、且只在有输入时出现 —— 位置和 iOS 搜索栏
             * 不符（它是贴着输入框右侧常驻的），清空后按钮消失也少了返回入口。
             * 现在外面一层 Row 负责左右边距，输入框 weight(1f)，取消常驻右侧。
             */
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = Etkn.space.screen)
                    .padding(top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            Row(
                Modifier.weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fieldBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Search, null,
                    tint = Color(0xFF8A8A8E),
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜歌名 / 歌手 / 专辑", fontSize = 15.sp, color = Color(0xFF8A8A8E))
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontSize = 15.sp,
                            color = fieldInk,
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(iosBlueColor()),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        Modifier.size(22.dp).clickable { query = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Clear, "清空",
                            tint = Color(0xFF8A8A8E),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            /**
             * 「取消」常驻：有输入时先清空并收键盘，没有输入时返回上一页。
             * 这样清空之后按钮还在，用户仍然一按就能退出，不必去摸返回键。
             */
            Text(
                "取消",
                fontSize = 16.sp,
                color = iosBlueColor(),
                modifier = Modifier
                    .clickable(
                        interactionSource = androidx.compose.runtime.remember {
                            androidx.compose.foundation.interaction.MutableInteractionSource()
                        },
                        indication = null,
                    ) {
                        /**
                         * 2026-12-06（与全局搜索页对齐）**「取消」直接收键盘并返回**。
                         *
                         * 原来有输入时只清空不返回，与全局搜索页的行为不一致；
                         * 清空输入交给框内的 Clear 按钮，这里只负责退出。
                         */
                        keyboard?.hide()
                        nav.back()
                    }
                    .padding(vertical = 4.dp),
            )
            }

            when (val s = state) {
                Load.Loading -> LoadingState()
                is Load.Failed -> ErrorState(s.message, { vm.search(query) })
                is Load.Ready -> {
                    val result = s.value
                    if (query.isBlank()) {
                        /**
                         * 2026-12-05：空查询不再只放一个音符大留白，
                         * 改成「最近搜索」历史芯片（iOS 搜索页的常见做法）。
                         * 没有历史时仍退回原来的轻提示。
                         */
                        if (recent.isEmpty()) {
                            MessageState("搜歌名、歌手或专辑", icon = Icons.Rounded.MusicNote)
                        } else {
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = Etkn.space.screen, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "最近搜索",
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (searchDark) Color.White else iosTextColor(),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "清空",
                                        fontSize = 16.sp,
                                        color = iosBlueColor(),
                                        modifier = Modifier
                                            .clickable(
                                                interactionSource = androidx.compose.runtime.remember {
                                                    androidx.compose.foundation.interaction.MutableInteractionSource()
                                                },
                                                indication = null,
                                            ) {
                                                recent = emptyList()
                                                prefs.edit().remove(prefsKey).apply()
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                FlowRow(
                                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    recent.forEach { term ->
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(fieldBg)
                                                .clickable(
                                                    interactionSource = androidx.compose.runtime.remember {
                                                        androidx.compose.foundation.interaction.MutableInteractionSource()
                                                    },
                                                    indication = null,
                                                ) {
                                                    query = term
                                                    rememberQuery(term)
                                                }
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                term,
                                                fontSize = 14.sp,
                                                color = fieldInk,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (result.isEmpty) {
                        MessageState("没有找到「$query」", icon = Icons.Rounded.MusicNote)
                    } else {
                        /**
                         * 2026-12-06（音乐搜索结果分层）**全部/歌曲/歌手/专辑 分类切换**。
                         *
                         * 用户原话：「搜出来上百首歌，歌手和专辑全被挤到看不见的地方了」
                         *
                         * 「全部」页按 歌曲 → 歌手 → 专辑 三层预览，每块只放精选若干条
                         * 并带「全部 >」跳到对应分类，避免单类把其它两类挤没。
                         * 列数与媒体库/探索页统一：手机 3 列、平板 5 列。
                         */
                        val screenW = LocalConfiguration.current.screenWidthDp
                        val cols = if (screenW >= 600) 5 else 3
                        Column(Modifier.fillMaxSize()) {
                            IosSegmentedCapsule(
                                items = MusicSearchTab.entries,
                                selected = tab,
                                label = { it.label },
                                onSelect = { tab = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Etkn.space.screen)
                                    .padding(bottom = 8.dp),
                                height = 36.dp,
                                fontSize = 14.sp,
                            )
                            LazyVerticalGrid(
                                state = grid,
                                columns = GridCells.Fixed(cols),
                                contentPadding = PaddingValues(
                                    start = Etkn.space.screen,
                                    end = Etkn.space.screen,
                                    top = 8.dp,
                                    bottom = LocalBottomInset.current,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) {
                                when (tab) {
                                    /**
                                     * 「全部」：三块分层预览。
                                     * 歌曲前 8 / 歌手前 3 / 专辑前 cols 张（刚好一行）。
                                     */
                                    MusicSearchTab.All -> {
                                        if (result.tracks.isNotEmpty()) {
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "h-tracks") {
                                                SectionHeader(
                                                    "歌曲 · ${result.tracks.size}",
                                                    showMore = result.tracks.size > 8,
                                                    onMore = { tab = MusicSearchTab.Tracks },
                                                )
                                            }
                                            result.tracks.take(8).forEach { track ->
                                                item(span = { GridItemSpan(maxLineSpan) }, key = "t-${track.id}") {
                                                    TrackRow(
                                                        track,
                                                        onClick = {
                                                            keyboard?.hide()
                                                            music.play(result.tracks, result.tracks.indexOf(track), "search")
                                                        },
                                                        horizontalPadding = 0.dp,
                                                    )
                                                }
                                            }
                                        }
                                        if (result.artists.isNotEmpty()) {
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "h-artists") {
                                                SectionHeader(
                                                    "歌手 · ${result.artists.size}",
                                                    showMore = result.artists.size > 3,
                                                    onMore = { tab = MusicSearchTab.Artists },
                                                )
                                            }
                                            result.artists.take(3).forEach { artist ->
                                                item(span = { GridItemSpan(maxLineSpan) }, key = "ar-${artist.name}") {
                                                    ArtistRow(
                                                        artist,
                                                        onClick = {
                                                            keyboard?.hide()
                                                            nav.to(
                                                                MusicListRoute(
                                                                    route.parentId,
                                                                    "artists",
                                                                    artist.name,
                                                                    artist.name,
                                                                ),
                                                            )
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                        if (result.albums.isNotEmpty()) {
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "h-albums") {
                                                SectionHeader(
                                                    "专辑 · ${result.albums.size}",
                                                    showMore = result.albums.size > cols,
                                                    onMore = { tab = MusicSearchTab.Albums },
                                                )
                                            }
                                            items(result.albums.take(cols).size, key = { "a-" + result.albums[it].name }) { i ->
                                                val album: Item = result.albums[i]
                                                SquareCard(
                                                    album,
                                                    onClick = {
                                                        keyboard?.hide()
                                                        nav.to(
                                                            MusicListRoute(
                                                                route.parentId,
                                                                "albums",
                                                                album.name,
                                                                album.name,
                                                            ),
                                                        )
                                                    },
                                                    width = null,
                                                )
                                            }
                                        }
                                    }
                                    /** 歌曲：全部命中的音轨，点就播。 */
                                    MusicSearchTab.Tracks -> {
                                        result.tracks.forEach { track ->
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "t-${track.id}") {
                                                TrackRow(
                                                    track,
                                                    onClick = {
                                                        keyboard?.hide()
                                                        music.play(result.tracks, result.tracks.indexOf(track), "search")
                                                    },
                                                    horizontalPadding = 0.dp,
                                                )
                                            }
                                        }
                                    }
                                    /** 歌手：复用 ArtistRow，圆形头像 + 曲目数。 */
                                    MusicSearchTab.Artists -> {
                                        result.artists.forEach { artist ->
                                            item(span = { GridItemSpan(maxLineSpan) }, key = "ar-${artist.name}") {
                                                ArtistRow(
                                                    artist,
                                                    onClick = {
                                                        keyboard?.hide()
                                                        nav.to(
                                                            MusicListRoute(
                                                                route.parentId,
                                                                "artists",
                                                                artist.name,
                                                                artist.name,
                                                            ),
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    /** 专辑：SquareCard 按 cols 排列（手机 3 / 平板 5）。 */
                                    MusicSearchTab.Albums -> {
                                        items(result.albums.size, key = { "a-" + result.albums[it].name }) { i ->
                                            val album: Item = result.albums[i]
                                            SquareCard(
                                                album,
                                                onClick = {
                                                    keyboard?.hide()
                                                    nav.to(
                                                        MusicListRoute(
                                                            route.parentId,
                                                            "albums",
                                                            album.name,
                                                            album.name,
                                                        ),
                                                    )
                                                },
                                                width = null,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        GlassBackBar("搜索音乐", collapsed = true, haze = haze, onBack = nav::back)
    }
}

/** 音乐搜索的分类页签。 */
private enum class MusicSearchTab(val label: String) {
    All("全部"),
    Tracks("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
}

/**
 * 音乐搜索「全部」页的分块标题：左边标题、右边「全部 >」。
 *
 * 只在内容确实超过预览条数时显示「全部 >」，否则点了也看不出变化。
 */
@Composable
private fun SectionHeader(title: String, showMore: Boolean, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = Etkn.space.section - 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (showMore) {
            Row(
                Modifier.clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = onMore,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("全部", fontSize = 14.sp, color = iosBlueColor())
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    null,
                    tint = iosBlueColor(),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}


/**
 * 用户口径（2026-11-27，#33）**音乐搜索 ViewModel**。
 *
 * 三路并发、各自限量，合并成一个结果集：
 *  · 歌曲：`Items?IncludeItemTypes=Audio&SearchTerm=&ParentId=音乐库`
 *  · 专辑：`Music?Tab=albums&Key=<term>`（服务端按关键字过滤）
 *  · 歌手：`Music?Tab=artists&Key=<term>`
 *
 * 为什么不复用全局的 `searchMusic()`：那个不传 ParentId，会把所有音乐库都扫进来，
 * 而且不带歌手分组 —— 用户明确要求「不要搜索其他库，就搜索音乐」。
 */
class MusicSearchViewModel(
    private val graph: xyz.etkn.mobile.AppGraph,
    private val parentId: String,
) : androidx.lifecycle.ViewModel() {
    private val api = graph.api
    private val _state = kotlinx.coroutines.flow.MutableStateFlow<Load<MusicSearchResult>>(Load.Ready(MusicSearchResult()))
    val state: kotlinx.coroutines.flow.StateFlow<Load<MusicSearchResult>> = _state
    private var job: kotlinx.coroutines.Job? = null
    private var lastTerm = ""

    fun search(term: String) {
        val t = term.trim()
        if (t == lastTerm) return
        lastTerm = t
        job?.cancel()
        if (t.isEmpty()) {
            _state.value = Load.Ready(MusicSearchResult())
            return
        }
        job = viewModelScope.launch {
            _state.value = Load.Loading
            _state.value = try {
                coroutineScope {
                    val tracks = async { fetchTracks(t) }
                    val albums = async { fetchGroups(t, "albums") }
                    val artists = async { fetchGroups(t, "artists") }
                    Load.Ready(
                        MusicSearchResult(
                            tracks = tracks.await(),
                            albums = albums.await(),
                            artists = artists.await(),
                        ),
                    )
                }
            } catch (e: Exception) {
                Load.Failed(e.message ?: "搜索失败")
            }
        }
    }

    /**
     * 用户口径（2026-11-27，#37）**搜索必须真的按关键字过滤**。
     *
     * 修的 bug：搜什么都返回同一批结果。
     *
     * 根因：原先把搜索词传给了 `musicList` 的 `Key` 参数，
     * 但那个 Key 是「分组过滤键」（专辑名/歌手名，精确匹配某个分组），
     * 不是搜索词 —— 传进去服务端当"没有过滤"处理，直接返整张列表。
     *
     * 实测证据（音乐库 20，601 首）：
     * ```
     * Key=邓紫棋        → 601 条（全部，搜索词被忽略）
     * SearchTerm=邓紫棋 → 14 条（正确）
     * ```
     *
     * 现在改用 Items 接口的 SearchTerm，并限定 ParentId 只在这个音乐库里搜。
     */
    private suspend fun fetchTracks(term: String): List<Item> = runCatching {
        api.searchMusicInLibrary(parentId, term, "Audio", 0, 120).first
            .filter { it.isAudio && !it.isMusicGroup }
    }.getOrDefault(emptyList())

    /**
     * 用户口径（2026-11-27，#37）**专辑 / 歌手从歌曲结果派生**。
     *
     * 实测：ETKN 音乐库里 `Items` 只有 `Type=Audio`，没有 `MusicAlbum`/`MusicArtist` 条目
     *（`Music?Tab=albums` 返回的也是 Audio，只是把名字换成了专辑名）。
     * 所以专辑/歌手直接从命中的歌曲上取 `album` / `artistLine` 去重，
     * 用 `copy()` 造一个分组条目（不手写几十个字段，避免漏字段编译失败）。
     */
    private suspend fun fetchGroups(term: String, tab: String): List<Item> {
        val tracks = fetchTracks(term)
        val byAlbum = tab == "albums"
        val seen = LinkedHashMap<String, Item>()
        tracks.forEach { track ->
            val key = if (byAlbum) track.album.orEmpty().trim() else track.artistLine.trim()
            if (key.isEmpty() || key in seen) return@forEach
            /**
             * 用户口径（2026-11-27，#40）**封面必须能显示**。
             *
             * 修的 bug：搜索结果里「专辑 · 7」那一排全是灰块，没有图。
             *
             * 根因：上一版用
             * ```
             * track.copy(id = "album:$key", name = key, ...)
             * ```
             * 造了一个**假 ID**。而 `SquareCard` 取图的规则是
             * `images().music(item, ...)` → 内部用 `item.id` 拼
             * `/api/tv/Items/{id}/Images/Primary` —— 服务端不认识 `album:xxx`
             * 这种 id，直接 404，于是显示占位图。
             *
             * 现在：**id 保持该专辑下第一首歌的真实 itemId**（这样封面能正常拿到，
             * 因为歌曲自己带 Primary 图），只把 `name` 换成专辑名/歌手名用于显示。
             * 点进去时按 `name` 去搜这个专辑/歌手的歌，不依赖 id。
             */
            seen[key] = track.copy(
                name = key,
                type = if (byAlbum) "MusicAlbum" else "MusicArtist",
                isFolder = true,
            )
        }
        return seen.values.toList()
    }
}

/**
 * 用户口径（2026-11-27，#33）音乐搜索结果：歌曲 / 专辑 / 歌手 三块。
 */
data class MusicSearchResult(
    val tracks: List<Item> = emptyList(),
    val albums: List<Item> = emptyList(),
    val artists: List<Item> = emptyList(),
) {
    val isEmpty: Boolean get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty()
}
