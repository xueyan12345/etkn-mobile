package xyz.etkn.mobile.ui.screens.me

import androidx.compose.material.icons.rounded.Star
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.BuildConfig
import xyz.etkn.mobile.data.session.SessionState
import xyz.etkn.mobile.data.session.StoredSessions
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.GlassDialog
import xyz.etkn.mobile.ui.components.glassBarClearance
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.nav.AccountsRoute
import xyz.etkn.mobile.ui.nav.DownloadsRoute
import xyz.etkn.mobile.ui.nav.FavoritesRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.SettingsRoute
import xyz.etkn.mobile.ui.screens.connect.ConnectScreen
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.screens.search.SearchScreen
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.rounded.MoreHoriz
import xyz.etkn.mobile.data.session.SavedAccount
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.ui.text.font.FontWeight

@Composable
fun MeScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.flow.collectAsStateWithLifecycle(initialValue = Settings())
    /**
     * 未登录直接不渲染本页（守卫保留）。
     * #406：原来这里还把 session 存进变量给「退出登录」弹窗用，
     * 那处已删，现在只用来守卫，不再持有引用。
     */
    (graph.sessions.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn)?.session ?: return
    // 用户口径（2026-11-23）：搜索覆盖层开关（搜索已从底栏挪到这里）
    var showSearch by remember { mutableStateOf(false) }

    // Tablets: a readable centred column instead of edge-to-edge rows.
    Box(
        // #232：一级「我的」页背景统一成 iOS 分组灰，和二级设置页同一个底
        Modifier.fillMaxSize().background(iosSettingsBackground()),
        contentAlignment = Alignment.TopCenter,
    ) {
    /**
     * 2026-11-29（#241）**卡片之间必须拉开间距**。
     *
     * 用户对 v1.24.8 的判断：「感觉不是一个玩意」「没有人家那种自然的感觉，
     * 感觉咱们这不像是一套的东西」。
     *
     * 比对参考图后确认差异在这里：
     * ```
     * 参考图（iOS）：组标题 13sp 灰字 → 8dp → 白卡 → 24dp 空白 → 下一组标题
     * 我们 v1.24.8：白卡 → 0dp → 白卡 → 0dp → 白卡（三块白板直接摞着）
     * ```
     * `LazyColumn` 原来没有 `verticalArrangement`，item 之间间距是 0；
     * 卡片内的 `padding` 只作用在左右，上下完全没有留白。
     * 所以三张卡看起来是"一块白板被切了三刀"，而不是三个独立分组。
     *
     * 现在用 `spacedBy(0.dp)` 保持 item 紧凑，组间距由 IosGroupTitle 的
     * padding(top = 18dp) 提供 —— 这样每组的视觉呼吸刚好在标题上方，
     * 和 iOS 一致（标题属于"下一组"的开头，而不是"上一组"的结尾）。
     */
    LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomInset.current)) {
        item {
            Spacer(
                Modifier.windowInsetsPadding(WindowInsets.statusBars).height(12.dp),
            )
        }
        // 用户口径（2026-11-23）：搜索挪到「我的」页最上面。
        // 平时只是一条长搜索框，点一下才覆盖一层完整搜索界面（复刻原搜索页），
        // 底栏「搜索」标签已删。
        /**
         * 2026-11-29（#285）**删掉页面大标题「我的」**。
         *
         * 用户原话：「我的界面最上面那个我的俩字不要」
         *
         * 这是 #241 加的（当时按参考图的 32sp 粗体大标题做的），
         * 但用户不需要这层视觉锚点 —— 底栏已经高亮「我的」，
         * 页面顶部再重复一次是多余的。
         *
         * 整块删除；上面那个 statusBars 留白保留，搜索框直接顶上。
         */
        /**
         * **加页面大标题**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「人家做的好的地方都给我改吧，反正无非就是我的界面显示效果」
         * 「就是总感觉人家这个看起来好看，我也说不上来」
         * ```
         *
         * 参考 App 的「设置 / 我的」页顶部有一行**大号粗体标题**，
         * 紧跟在状态栏下面，给整页一个视觉锚点。
         * 我们这里原来没有 —— 搜索框直接顶在最上面，页面显得"没有头"。
         *
         * iOS 大标题规范：34sp / Bold / 左对齐 / 左右 20dp 边距。
         */
        item {
            Text(
                "我的",
                Modifier.padding(
                    start = Etkn.space.screen,
                    end = Etkn.space.screen,
                    top = 8.dp,
                    bottom = 4.dp,
                ),
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                // 用主题的 onSurface，深色主题下自动变白（写死 IOSText 黑会看不见）
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        item {
            SearchEntry(
                // #297：下方 12 → 8dp，配合首组 first=true，收藏标题上方更匀称
                Modifier.padding(start = Etkn.space.screen, end = Etkn.space.screen, top = 12.dp, bottom = 8.dp),
                onClick = { showSearch = true },
            )
        }
        // 用户口径（2026-11-23）：顶部那块账号信息卡（头像 + 用户名 + 服务器地址）整块删掉，
        // 下面功能列表直接上移。
        /**
         * 2026-11-29（#239）**一级页也按 iOS 分组**。
         *
         * 用户原话：
         *   「这个设置界面不行，你也像他似的给分个那种小类呢」
         *   「没有人家那种自然的感觉，感觉咱们这不像是一套的东西」
         *
         * 「不像一套」的根因是：二级页已经用了 `IosGroupTitle + IosGroup`，
         * 一级页还是三个裸 `SettingsGroup` 直接堆着，没有分组标题、组间距也只有默认的 8dp。
         * 参考图里每一组都有灰色小标题（13sp / #8E8E93），组间 24dp 留白。
         *
         * 现在一级页分成三组：
         *   收藏   —— 我的收藏 / 下载
         *   设置   —— 外观 / 媒体库设置 / 播放 / 弹幕 / 关于
         *   账号   —— 退出登录
         */
        item {
            /**
             * #297：搜索框下方到「收藏」标题的间距收紧。
             *
             * 用户原话：「这个收藏上面的空白好像也有点太大了，
             *            跟下面的设置距离相比，好像偏大」
             *
             * 原来：搜索框 vertical 12dp + 本组 top 4dp + 标题 top 18dp = 34dp，
             * 而「设置」组上方只有 18dp。
             * 现在：标题按首组算（top 8dp），Column 的 4dp 去掉 → 合计约 20dp，
             * 与组间 18dp 基本一致。
             */
            Column(Modifier.padding(top = 0.dp)) {
                IosGroupTitle("收藏", first = true)
                IosGroup {
                    Entry(Icons.Rounded.Favorite, "我的收藏") { nav.to(FavoritesRoute) }
                    Entry(Icons.Rounded.FileDownload, "下载管理") { nav.to(DownloadsRoute) }
                    // 用户口径（2026-11-23）：这一项删掉 —— 切号/加号全部走
                    // 「长按底栏我的」弹出的浮层（见 Dock.kt）。
                }
            }
        }
        item {
            Column {
                IosGroupTitle("设置")
                IosGroup {
                Entry(Icons.Rounded.ColorLens, "主题显示") { nav.to(SettingsRoute(SettingsPage.Appearance.name)) }
                /**
                 * 用户口径（2026-11-27）**「媒体库设置」入口**（外观和播放之间）。
                 *
                 * 之前漏了这一步：只给 SettingsPage 枚举加了 MediaLibrary、也写好了分支，
                 * 但这几行入口是**硬编码**的（不是按枚举遍历），所以界面上根本进不去，
                 * 用户看到的就是「咋没有」。
                 *
                 * 摘要显示当前状态，和其他项风格一致：
                 * 首页推荐模式 + 隐藏媒体库是否开启。
                 */
                /**
                 * 2026-11-29（#283）：**去掉副行后这两个变量成了死代码**。
                 *
                 * `mLibSessionKey` / `mLibSummary` 原来只喂给「媒体库」的副标题。
                 * 现在按参考图统一成单行，它们不再被使用 ——
                 * 而 `collectAsStateWithLifecycle()` 会订阅会话状态，
                 * 留着就是徒增重组，一并删掉。
                 */
                Entry(Icons.Rounded.GridView, "媒体库配置") {
                    nav.to(SettingsRoute(SettingsPage.MediaLibrary.name))
                }
                Entry(Icons.Rounded.PlayCircle, "播放设置") { nav.to(SettingsRoute(SettingsPage.Playback.name)) }
                Entry(Icons.Rounded.ChatBubble, "弹幕设置") { nav.to(SettingsRoute(SettingsPage.Danmaku.name)) }
                /**
                 * 2026-11-29（#236/#238）**「检查更新」+「播放器日志」收进「关于」**。
                 *
                 * 用户原话三条：
                 *   「把那个播放日志移动到播放的里边」
                 *   「单开一个关于的设置，把检查更新和这个界面最下边显示的版本号移动到关于里边」
                 *   「弹幕那个必须得单开一个还跟现在一样」
                 *
                 * 所以「我的」页这里只剩一个「关于」入口：
                 *   · 检查更新      → 关于页的第二张卡
                 *   · 版本号        → 关于页的第一张卡（原来挂在页面最底部的 Text 已删）
                 *   · 播放器日志    → 播放页最后一张卡（见 SettingsScreens.kt Playback 分支）
                 *   · 弹幕          → 保持独立入口，位置不变
                 */
                }
                /**
                 * 2026-12-02（#345）**「缓存管理」+「关于软件」独立成最后一块**。
                 *
                 * 用户原话：「把缓存管理和关于软件像它一样，放在最下边，单独开出一小块」
                 * 参照截图：这两项在页面最底部，和上面的功能设置隔开一段距离。
                 */
                IosGroupTitle("其它")
                IosGroup {
                    Entry(Icons.Rounded.FolderOpen, "缓存管理") {
                        nav.to(SettingsRoute(SettingsPage.CacheManager.name))
                    }
                    Entry(Icons.Rounded.Info, "关于软件") {
                        nav.to(SettingsRoute(SettingsPage.Update.name))
                    }
                }
            }
        }
        /**
         * **「账号」分组整块删除**（2026-11-30）。
         *
         * 用户原话：
         * ```
         * 「这块都给它删掉，不要了」「账号那块就有这个功能」
         * ```
         * 退出登录已经在「切换账号 / 管理账号」页里有了，
         * 这里再放一个入口是重复的，删掉整组（含分组标题）。
         *
         * `confirmLogout` 状态和对应弹窗**保留** —— 账号页那边也用它。
         */
    }
    }


    // 用户口径（2026-11-23）：点击搜索框后覆盖一层完整搜索界面（复刻原搜索页）
    if (showSearch) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showSearch = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    // 用户口径（2026-11-23 修 bug）：返回按钮原来浮在 SearchScreen 上面，
                    // 正好压在搜索框的放大镜图标上。改成独立一行工具栏，搜索框整体下移。
                    Row(
                        Modifier.fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(start = 4.dp, top = 4.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { showSearch = false }) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack, "返回",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            "搜索",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        SearchScreen()
                    }
                }
            }
        }
    }

    /**
     * 「我的」页的退出登录入口与弹窗**已删除**（2026-11-30）。
     *
     * 用户原话：
     * ```
     * 「这块都给它删掉，不要了」「账号那块就有这个功能」
     * ```
     * 入口统一收进「切换账号」页（见 AccountsScreen 末尾），
     * 那里有独立的 confirmLogout 状态和自己的弹窗。
     */
}

/**
 * 「我的」页的一行。
 *
 * 2026-11-29（#232）**从 Material `ListItem` 换成 iOS 行**。
 *
 * 用户原话：
 *   「我的界面还是原来的，你只改到了二级设置菜单，
 *    还有这个整体的背景好像是发灰还是发啥呀，不是纯白的呢，
 *    就导致我进二级菜单你改的部分，明显有色差割裂，一看就是个半成品」
 *
 * ## 为什么会割裂
 *
 * 二级设置页（SettingsScreen）已经换成了 iOS 分组卡片：
 * 灰底 #F2F2F7 + 白卡 + 0.5dp 分隔线 + 44dp 行高。
 * 但一级「我的」页还是 Material 的 `ListItem`：
 * ```
 * · ListItem 自带 72dp 行高、自带 Material 内边距
 * · 图标是裸的 ImageVector（没有彩色方块底）
 * · 箭头用 Material ChevronRight 图标（粗、大）
 * · 文字色走 onSurface（Material 语义色）
 * ```
 * 两页风格完全是两套语言，进去就像换了个 App。
 *
 * ## 现在
 *
 * 用和二级页同一套 `IosRow` 体系：44dp 行高、16dp 内边距、
 * 细箭头 `›`、跟二级页一样的分隔线。图标仍用彩色方块（见 [IosIconChip]），
 * 和 iOS 设置页的惯例一致。
 */
@Composable
private fun Entry(
    icon: ImageVector,
    label: String,
    summary: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    /**
     * 2026-11-29（#283）**修 bug：`tint` 收了却没用**。
     *
     * 「退出登录」传的是 `MaterialTheme.colorScheme.error`（红色，危险操作），
     * 但这个函数的 `tint` 参数**从来没往下传** —— 直接忽略了。
     * 所以界面上那一行显出来是蓝色，和普通入口没区别，
     * 用户看不出这是「会退出的危险操作」。
     *
     * 现在真正传下去：`textColor` 控制标签文字色。
     */
    IosEntryRow(
        icon = icon,
        label = label,
        summary = summary,
        chevron = chevron,
        textColor = tint,
        onClick = onClick,
    )
}

@Composable
fun AccountsScreen() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val stored by graph.sessions.accounts.collectAsStateWithLifecycle(initialValue = StoredSessions())
    var adding by remember { mutableStateOf(false) }
    BackHandler(enabled = adding) { adding = false }
    if (adding) {
        ConnectScreen(onDone = { adding = false; nav.back() }, onCancel = { adding = false })
        return
    }
    val current = graph.sessions.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val haze = rememberHazeState()
    /** #406：「我的」页那组删掉后，退出登录入口挪到这里。 */
    var confirmLogout by remember { mutableStateOf(false) }
    /** 长按/点更多时要弹出操作菜单的那个账号。 */
    var menuFor by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(iosSettingsBackground())) {
        Column(
            Modifier
                .fillMaxSize()
                .glassSource(haze)
                .verticalScroll(rememberScrollState())
                .padding(top = glassBarClearance()),
        ) {
            /**
             * #382（待办 11）：**整页换成 iOS 分组卡片**。
             *
             * 用户原话：
             * ```
             * 「这个管理账号界面也没适配」
             * 「这个切换账号界面也没有适配」
             * ```
             *
             * 原来每一项是 Material `ListItem`：自带 72dp 行高、
             * 自带内边距、箭头是粗 `MoreVert`、文字走 `onSurface` 语义色，
             * 和二级设置页那套（灰底 + 白卡 + 0.5dp 分隔线 + 44dp 行）完全是两种语言。
             *
             * 现在统一用 `IosGroup` / `IosRow`：
             * ```
             * · 白卡 22dp 圆角，页底 #F2F2F7
             * · 行高 56dp、左右内边距 16dp
             * · 头像 34dp 圆角 8dp（和设置页彩色方块同尺寸）
             * · 状态「默认 · 当前」用系统蓝 #007AFF 小字
             * · 右侧「⋯」用细的 17sp 文字点，不再是 Material 图标
             * · 行间 0.5dp hairline，起点与文字对齐
             * ```
             */
            IosGroupTitle("账号")
            SettingsGroup {
                stored.accounts.forEachIndexed { index, account ->
                    val active = account.key == current?.key
                    val isDefault = account.key == stored.defaultKey
                    if (index > 0) IosDivider()
                    AccountRow(
                        account = account,
                        active = active,
                        isDefault = isDefault,
                        onSwitch = {
                            if (!active) scope.launch {
                                val ok = runCatching { graph.sessions.switchTo(account) }.getOrDefault(false)
                                if (!ok) {
                                    message = "该账号需要重新输入密码"
                                    adding = true
                                }
                            }
                        },
                        onMore = { menuFor = account.key },
                    )
                }
            }

            /**
             * #382（待办 10）：**长按弹出的账号菜单也换成 iOS 动作表**。
             *
             * 用户原话：
             * ```
             * 「这个长按我的界面不是弹出来账号切换吗，这个没有改成ios」
             * ```
             *
             * 原来是 Material `DropdownMenu` + 带图标的条目，现在：
             * ```
             * · 白卡圆角 14dp、无图标、17sp 黑字
             * · 危险/次要项在下方、单独一条
             * · 点外面关闭
             * ```
             */
            Spacer(Modifier.height(12.dp))
            IosGroupTitle("服务器")
            SettingsGroup {
                // IosRow 是包内 private，签名也不同，这里直接手写同样规格的一行
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { adding = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("添加账号或服务器", fontSize = 17.sp, color = Color(0xFF007AFF))
                }
            }

            /**
             * **退出登录挪到账号页**（2026-11-30）。
             *
             * 用户原话：
             * ```
             * 「这块都给它删掉，不要了」「账号那块就有这个功能」
             * 「1」（选：保留功能，只删「我的」页那处重复，入口挪到账号页）
             * ```
             * 「我的」页那一组已删除，入口统一收到这里 ——
             * 账号管理相关操作全部集中在「切换账号」页，不再两处重复。
             */
            Spacer(Modifier.height(12.dp))
            IosGroupTitle("账号")
            SettingsGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { confirmLogout = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("退出登录", fontSize = 17.sp, color = Color(0xFF000000))
                }
            }

            /**
             * 退出确认弹窗 —— 逻辑原样搬过来（`graph.music.stop()` + `graph.sessions.logout()`）。
             */
            if (confirmLogout) {
                xyz.etkn.mobile.ui.components.IosAlertDialog(
                    title = "退出登录？",
                    message = "退出后需要重新输入密码才能继续使用",
                    confirmText = "退出",
                    dismissText = "取消",
                    destructive = true,
                    onConfirm = {
                        confirmLogout = false
                        scope.launch { graph.music.stop(); graph.sessions.logout() }
                    },
                    onDismiss = { confirmLogout = false },
                )
            }

            message?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    color = Color(0xFFFF3B30),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            Spacer(Modifier.height(LocalBottomInset.current + 24.dp))
        }
        GlassBackBar("切换账号", collapsed = true, haze = haze, onBack = nav::back)
    }

    /** 账号操作菜单（iOS 动作表形态）。 */
    menuFor?.let { key ->
        val account = stored.accounts.firstOrNull { it.key == key }
        if (account != null) {
            val isDefault = account.key == stored.defaultKey
            xyz.etkn.mobile.ui.components.IosActionSheet(
                title = account.userName,
                actions = listOf(
                    xyz.etkn.mobile.ui.components.IosAction(
                        label = if (isDefault) "取消默认账号" else "设为默认账号",
                        destructive = false,
                        onClick = {
                            menuFor = null
                            scope.launch {
                                graph.sessions.setDefaultAccount(if (isDefault) null else account.key)
                                message = if (isDefault) "已取消默认，改为跟随上次使用的账号"
                                          else "已设为默认：${account.userName}"
                            }
                        },
                    ),
                ),
                onDismiss = { menuFor = null },
            )
        }
    }
}

/**
 * 一个账号行（iOS 设置页风格）。
 *
 * ```
 * [34dp 头像]  用户名                默认 · 当前   ⋯
 *              服务器名
 * ```
 * 整行可点=切换账号；右侧「⋯」单独可点=弹操作菜单；
 * 长按整行也弹同一个菜单（用户说的「长按我的界面」）。
 */
@Composable
private fun AccountRow(
    account: SavedAccount,
    active: Boolean,
    isDefault: Boolean,
    onSwitch: () -> Unit,
    onMore: () -> Unit,
) {
    val avatar = remember(account.serverUrl, account.userId, account.imageTag) {
        runCatching {
            xyz.etkn.mobile.data.api.ImageUrls(account.serverUrl, account.userId)
                .user(account.userId, account.imageTag, 96)
        }.getOrNull()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onSwitch,
                onLongClick = onMore,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (avatar != null) {
            xyz.etkn.mobile.ui.components.Artwork(
                avatar,
                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)),
                account.userName,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                background = Color.Transparent,
            )
        } else {
            // 没有头像 → 蓝底白人的方块（iOS 设置页里「账号」那一项的样子）
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF007AFF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Person, null, Modifier.size(20.dp), tint = Color.White)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                account.userName,
                fontSize = 17.sp,
                color = Color(0xFF000000),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                account.serverName + if (account.sealedToken == null && !active) " · 需要密码" else "",
                fontSize = 13.sp,
                color = Color(0xFF8E8E93),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 状态标记：默认 · 当前
        val marks = listOfNotNull(
            "默认".takeIf { isDefault },
            "当前".takeIf { active },
        )
        if (marks.isNotEmpty()) {
            Text(
                marks.joinToString(" · "),
                fontSize = 13.sp,
                color = Color(0xFF007AFF),
            )
            Spacer(Modifier.width(4.dp))
        }
        Box(
            Modifier.size(32.dp).clickable(onClick = onMore),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.MoreHoriz, "更多",
                Modifier.size(20.dp),
                tint = Color(0xFFC7C7CC),
            )
        }
    }
}

@Composable
private fun SearchEntry(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFE3E3E8))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Search, "搜索",
            tint = Color(0xFF8A8A8E),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "搜索电影、剧集、音乐",
            fontSize = 17.sp,
            color = Color(0xFF8A8A8E),
        )
    }
}
