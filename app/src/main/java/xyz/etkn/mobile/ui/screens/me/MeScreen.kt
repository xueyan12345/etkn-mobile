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
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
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
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.ui.unit.sp

@Composable
fun MeScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.flow.collectAsStateWithLifecycle(initialValue = Settings())
    val session = (graph.sessions.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn)?.session ?: return
    var confirmLogout by remember { mutableStateOf(false) }
    // 用户口径（2026-11-23）：搜索覆盖层开关（搜索已从底栏挪到这里）
    var showSearch by remember { mutableStateOf(false) }

    // Tablets: a readable centred column instead of edge-to-edge rows.
    Box(
        // #232：一级「我的」页背景统一成 iOS 分组灰，和二级设置页同一个底
        Modifier.fillMaxSize().background(IosSettingsBackground),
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
                    Entry(Icons.Rounded.Download, "下载管理") { nav.to(DownloadsRoute) }
                    // 用户口径（2026-11-23）：这一项删掉 —— 切号/加号全部走
                    // 「长按底栏我的」弹出的浮层（见 Dock.kt）。
                }
            }
        }
        item {
            Column {
                IosGroupTitle("设置")
                IosGroup {
                Entry(Icons.Rounded.Palette, "主题显示") { nav.to(SettingsRoute(SettingsPage.Appearance.name)) }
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
                Entry(Icons.Rounded.VideoLibrary, "媒体库配置") {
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
                    Entry(Icons.Rounded.Info, "关于软件") {
                        nav.to(SettingsRoute(SettingsPage.Update.name))
                    }
                }
            }
        }
        item {
            Column {
                IosGroupTitle("账号")
                IosGroup {
                    /**
                     * 2026-11-29（#372）**退出登录改回黑色**。
                     *
                     * 用户原话：「还有我的界面的退出登录为啥是红色，改成跟其他一样黑色」
                     *
                     * 在此之前这里传的是 `MaterialTheme.colorScheme.error`（红），
                     * 那是「危险操作用红」的一般惯例，但这个 App 的其余入口全是黑色，
                     * 单独一行红字反而显眼、破坏整组视觉。
                     * 现在去色 —— 与「我的收藏 / 下载 / 设置」那些行完全一致。
                     */
                    Entry(Icons.AutoMirrored.Rounded.Logout, "退出登录", chevron = false) { confirmLogout = true }
                }
            }
        }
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
     * 2026-11-29（#263）**退出登录改成 iOS 弹窗**。
     *
     * 用户原话：「退出登录的界面还是老安卓风」
     *
     * 原来用的是 `GlassDialog`（Material AlertDialog 包一层玻璃）+
     * Material `TextButton` —— 按钮是大写/带 ripple/有内边距的 Material 样式。
     *
     * 现在用 [IosAlertDialog]：白卡 14dp 圆角、标题居中半粗、
     * 「退出」用红色（危险操作）、「取消」蓝色，两个按钮并排中间一条竖线。
     *
     * 逻辑一行未改：`graph.music.stop()` + `graph.sessions.logout()`。
     */
    if (confirmLogout) {
        xyz.etkn.mobile.ui.components.IosAlertDialog(
            title = "退出登录？",
            message = "将退出 ${session.userName} 在 ${session.serverName} 上的登录",
            confirmText = "退出",
            dismissText = "取消",
            destructive = true,
            onConfirm = {
                confirmLogout = false
                graph.music.stop()
                scope.launch { graph.sessions.logout() }
            },
            onDismiss = { confirmLogout = false },
        )
    }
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
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().glassSource(haze).verticalScroll(rememberScrollState()).padding(top = glassBarClearance())) {
        SettingsGroup {
            stored.accounts.forEach { account ->
                val active = account.key == current?.key
                val isDefault = account.key == stored.defaultKey
                ListItem(
                    onClick = {
                        if (!active) scope.launch {
                            val ok = runCatching { graph.sessions.switchTo(account) }.getOrDefault(false)
                            if (!ok) { message = "该账号需要重新输入密码"; adding = true }
                        }
                    },
                    supportingContent = {
                        // 用户口径（2026-11-22）：显示「当前」（正在用）和「默认」（冷启动用它），两者可以不是同一个。
                        Text(
                            account.serverName +
                                if (account.sealedToken == null && !active) " · 需要密码" else "",
                        )
                    },
                    /**
                     * 用户口径（2026-11-23）：账号前面的小图标换成 ETKN 服务器里给这个账号设的头像。
                     * 只换图标，弹窗尺寸/行高/布局一律不动；头像做小一点（28dp 圆角方框）。
                     * 没有设置头像（imageTag 为空）时退回原来的通用用户图标。
                     */
                    leadingContent = {
                        val avatar = remember(account.serverUrl, account.userId, account.imageTag) {
                            runCatching {
                                xyz.etkn.mobile.data.api.ImageUrls(account.serverUrl, account.userId)
                                    .user(account.userId, account.imageTag, 96)
                            }.getOrNull()
                        }
                        if (avatar != null) {
                            xyz.etkn.mobile.ui.components.Artwork(
                                avatar,
                                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)),
                                account.userName,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                        } else {
                            Icon(Icons.Rounded.Person, null, modifier = Modifier.size(24.dp))
                        }
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isDefault) Text("默认", color = MaterialTheme.colorScheme.primary)
                            if (active) Text(if (isDefault) " · 当前" else "当前", color = MaterialTheme.colorScheme.primary)
                            val menu = rememberPopupAnchor()
                            IconButton(onClick = {
                                menu.open(
                                    listOf(
                                        PopupChoice(
                                            label = "设为默认账号",
                                            icon = Icons.Rounded.Star,
                                            selected = isDefault,
                                            onClick = {
                                                scope.launch {
                                                    graph.sessions.setDefaultAccount(if (isDefault) null else account.key)
                                                    message = if (isDefault) "已取消默认，改为跟随上次使用的账号" else "已设为默认：${account.userName}"
                                                }
                                            },
                                        ),
                                    ),
                                )
                            }) { Icon(Icons.Rounded.MoreVert, "更多", modifier = menu.modifier) }
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) { Text(account.userName) }
            }
            ListItem(
                onClick = { adding = true },
                leadingContent = { Icon(Icons.Rounded.SwitchAccount, null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) { Text("添加账号或服务器") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(Etkn.space.screen)) }
        Spacer(Modifier.height(LocalBottomInset.current))
    }
    GlassBackBar("切换账号", collapsed = true, haze = haze, onBack = nav::back)
    }
}


/**
 * 用户口径（2026-11-23）：我的页顶部那条长搜索框。
 * 只是个入口 —— 点一下才弹出完整搜索界面（SearchScreen），平时不占功能。
 */
@Composable
/**
 * 顶部搜索入口（点开是整层搜索界面）。
 *
 * 2026-11-29（#234）**从 Material 大胶囊改成 iOS 搜索框**。
 *
 * 原来：
 * ```
 * shape = Corner.panel（28dp 大圆角）
 * color = surfaceContainerHigh（带主题色相）
 * 高 44dp 左右，整条是个饱满的"药丸"
 * ```
 * 用户对这类大胶囊明确表达过反感（「我不想要那种大胶囊的椭圆按钮」），
 * 而且 iOS 设置页顶部的搜索框是**10dp 圆角的浅灰条**，不是药丸。
 *
 * 现在：10dp 圆角、`#E3E3E8`（iOS 的 quaternary fill 量级）、
 * 图标与文字用次级灰，高度 36dp，和卡片同宽。
 */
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
