package xyz.etkn.mobile.ui.screens.me

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import android.app.Activity
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.session.SessionState
import xyz.etkn.mobile.data.settings.ColorSource
import xyz.etkn.mobile.data.settings.DanmakuStyle
import xyz.etkn.mobile.data.settings.DecoderPreference
import xyz.etkn.mobile.data.settings.HeroMode
import xyz.etkn.mobile.data.settings.HeroModePerAccount
import xyz.etkn.mobile.data.settings.NavPosition
import xyz.etkn.mobile.data.settings.PlayerEngine
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.settings.SkipMode
import xyz.etkn.mobile.data.settings.ThemeMode
import xyz.etkn.mobile.data.settings.UiScale
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.PillToggle
import xyz.etkn.mobile.ui.components.glassBarClearance
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.nav.DOCK_MAX
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.nav.TopLevel
import xyz.etkn.mobile.ui.nav.visibleTabs
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.LocalSettings
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import xyz.etkn.mobile.data.settings.HiddenLibrariesPerAccount
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.layout.heightIn
import xyz.etkn.mobile.ui.components.IosSlider
import xyz.etkn.mobile.ui.components.GlassDialog
import androidx.compose.ui.text.style.TextAlign
import xyz.etkn.mobile.ui.components.InlineChoiceRow

enum class SettingsPage(val title: String) {
    Appearance("主题显示"),
    /**
     * 用户口径（2026-11-27）**新增「媒体库设置」板块**，位置在外观和播放之间。
     *
     * 从「外观」搬过来：首页推荐、隐藏媒体库（都按账号独立）。
     * 从「播放」搬过来：最新列表隐藏已观看（服务端存）、入库与获取通知（本地存）。
     */
    MediaLibrary("媒体库配置"),
    Playback("播放设置"),
    /** 2026-12-13 用户口径：新增「手势操作」，位置在播放设置与弹幕设置之间。 */
    Gestures("手势操作"),
    Danmaku("弹幕设置"),
    /**
     * 2026-11-29（#236）**「检查更新」改成「关于」页**。
     *
     * 用户原话：
     *   「单开一个关于的设置，把检查更新和这个界面最下边显示的版本号移动到关于里边」
     *
     * 参考 iOS：设置最底层是「通用 → 关于本机」，版本号、更新检查都收在里面。
     * 原来版本号孤零零挂在「我的」页最底下，检查更新单独占一个入口，两处分散。
     *
     * 枚举项名称保持 `Update` 不变 —— 路由/持久化/深链可能引用这个 name，
     * 改名会影响已有调用方；只把显示标题改成「关于」。
     */
    /**
     * 2026-12-02（#345）**缓存管理**（用户要求放在「关于软件」上方）。
     *
     * 用户原话：「在我的关于软件得上方加一个菜单名叫缓存管理，
     * 具体里面的内容先不做，后续再做，你先把位置做出来」
     *
     * 现在只做入口占位，点进去是一张空状态卡。
     */
    CacheManager("缓存管理"),
    Update("关于软件"),
}

@Composable
fun SettingsScreen(page: SettingsPage) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val settings = LocalSettings.current
    val haze = rememberHazeState()
    /**
     * 2026-11-29（#236）**播放器日志弹窗挂在设置页自己身上**。
     *
     * 原来这个 `exportingLog` 状态在 MeScreen 里，点击后弹 PlayerLogsScreen。
     * 现在入口搬进「播放」页，状态跟着搬过来 —— 这样 `SettingsScreen`
     * 的对外签名（只有一个 `page` 参数）不用动，NavGraph 那边零改动。
     */
    var exportingLog by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                .background(iosBgColor())          // #228：iOS 分组灰底
                .glassSource(haze)
                .verticalScroll(rememberScrollState())
                .padding(top = glassBarClearance()),
        ) {
            /**
             * 2026-11-29（#235）**二级页从「一个大卡包所有行」拆成多张卡**。
             *
             * 用户原话：
             *   「人家这个设置里边是带各种分类的，咱们那个就设置就是一长条全下来，
             *    一点也不好看，不美观」
             *   「反正就是整体，我想把这个设计成 iOS 的感觉」
             *
             * iOS 设置二级页的样子是：一页里 3-5 张独立卡片，
             * 每张卡 2-4 行（比如「播放行为」「缓存」「音轨字幕」各一张），
             * 卡与卡之间有 18dp 留白和可选的分组标题。
             *
             * 我们原来是一个 `SettingsGroup` 把所有行都装进去 ——
             * 十几行连成一条，既没有层次也不好扫读。
             *
             * 现在外层不再包组，每个 page 分支自己铺若干 `IosGroup`。
             * **业务行（ChoiceRow/SwitchRow/CacheSettings…）一个都没动**，
             * 只是换外层容器。
             */
            /**
             * #296：外层 top 8dp → 0。
             * 首组 `IosGroupTitle(first = true)` 自带 8dp，
             * 两者叠加会让二级页顶部又空一截。
             */
            Column(Modifier.padding(top = 0.dp)) {
                /**
                 * **二级页加页面大标题**（2026-11-30）。
                 *
                 * 用户原话：
                 * ```
                 * 「人家做的好的地方都给我改吧」
                 * 「就是总感觉人家这个看起来好看，我也说不上来」
                 * ```
                 * 参考 App 每个设置页顶部都有一行 34sp 粗体标题，
                 * 我们这里直接就是第一张分组卡，页面"没有头"。
                 *
                 * 标题文字取 [SettingsPage] 的显示名（就是「我的」页里那一行的字）。
                 */
                /**
                 * 2026-12-02（#345）**删掉设置页顶部 34sp 大标题**（用户口径）。
                 *
                 * 用户原话：「所有的设置里面这个画圈的标题都是多余的」
                 *
                 * 顶部毛玻璃返回栏已经有页面名了，下面再来一个 34sp 大字就是重复。
                 */
                Spacer(Modifier.height(4.dp))
                when (page) {
                    SettingsPage.Appearance -> {
                        IosGroupTitle("主题", first = true)
                        IosGroup {
                        ChoiceRow("外观主题", ThemeMode.entries, settings.themeMode, { it.label }) { scope.launch { graph.settings.setTheme(it) } }
                        /**
                         * 2026-11-29（#240）**「配色」这一项隐藏**。
                         *
                         * 用户原话：「可以不用跟随什么服务器啥的」
                         *        「这个颜色可以随便改，无所谓，就是改成咱想要的样子就行」
                         *
                         * 留着它有两个后果：
                         * ① 选「系统壁纸取色」→ 换壁纸全 App 变色（用户说的「不像一套东西」）
                         * ② 选「服务器主题色」→ 换账号变色
                         * iOS 设置页没有这种选项，强调色全局固定。
                         *
                         * 代码注释保留而不是删：`colorSource` 字段与 `setColorSource()` 都还在，
                         * 已存的偏好值不影响任何功能 —— 只是 UI 不再读它。
                         */
                        // val sources = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ColorSource.entries else listOf(ColorSource.Server)
                        // if (sources.size > 1) {
                        //     ChoiceRow("界面配色", sources, settings.colorSource, { it.label }) { scope.launch { graph.settings.setColorSource(it) } }
                        // }
                        // 2026-12-13 用户口径：「纯黑深色」开关删除，深色统一走 iOS 纯黑底。
                        val context = LocalContext.current
                        // 用户口径（2026-11-22）：写死的四档换成连续倍率滑块（0.8x~1.3x）。
                        // 拖动时只更新文案，松手才写入并重建 Activity —— 拖动过程中反复 recreate 会闪屏。
                        var scaleFactor by remember { mutableFloatStateOf(UiScale.readFactor(context)) }
                        SliderRow(
                            label = "封面缩放倍率",
                            value = scaleFactor,
                            range = UiScale.MIN..UiScale.MAX,
                            step = UiScale.STEP,
                            format = { UiScale.label(it) },
                        ) { value ->
                            scaleFactor = value
                            val snapped = (value / UiScale.STEP).roundToInt() * UiScale.STEP
                            if (snapped != UiScale.readFactor(context)) {
                                UiScale.writeFactor(context, snapped)
                                (context as? Activity)?.recreate()
                            }
                        }
                        }
                        val wide = LocalWindowLayout.current.wide
                        if (wide) {
                            IosGroupTitle("导航栏")
                            IosGroup {
                                ChoiceRow("导航位置", NavPosition.entries, settings.navPosition, { it.label }) { scope.launch { graph.settings.setNavPosition(it) } }
                            }
                        }
                        IosGroupTitle(if (wide && settings.navPosition == NavPosition.Side) "侧栏项目" else "底栏项目")
                        IosGroup {
                            TabPicker(settings, side = wide && settings.navPosition == NavPosition.Side) { scope.launch { graph.settings.setTabs(it) } }
                        }
                    }
                    /**
                     * 用户口径（2026-11-27）**新板块：媒体库设置**（位置 = 外观和播放之间）。
                     *
                     * 内容全部来自原「外观」和原「播放」，搬过来后功能必须照旧生效：
                     *  · 首页推荐 —— 按账号独立（HeroModePerAccount），改完要 recreate 让首页重排
                     *  · 隐藏媒体库 —— 按账号独立（HiddenLibrariesPerAccount），改完 recreate
                     *  · 最新列表隐藏已观看 —— 存服务端 playback_preferences
                     *  · 入库与获取通知 —— 存本地 DataStore，生效点 MainShell 的 IngestNoticesEffect
                     */
                    SettingsPage.MediaLibrary -> {
                        val mlContext = LocalContext.current
                        val mlSession = (graph.sessions.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn)?.session
                        val mlSessionKey = mlSession?.key
                        // #256：session 未就绪时整块不画（避免"先画错再改"的闪烁）
                        if (mlSession != null) {
                        /**
                         * 2026-11-29（#256）**修「打开媒体库设置时闪一下」**。
                         *
                         * 用户原话：「我每次打开媒体库的时候，里面的东西感觉好像闪了一下」
                         *
                         * ## 根因（两层）
                         *
                         * ① `SessionManager._state` 初值是 `SessionState.Restoring`，
                         *    要等 SecureBox 从磁盘解出来才变成 SignedIn。所以这一页
                         *    第一次组合时 `mlSessionKey` **一定是 null**，
                         *    几十毫秒后才变成真 key → `remember(mlSessionKey)` 重新计算
                         *    → 开关/选项从默认值跳到真实值。
                         * ② 下面 `ServerHideWatchedLatest()` 异步拉服务端偏好，
                         *    数据没回来那行直接 `return` 不渲染，回来才冒出来。
                         *
                         * 两件事加起来就是用户看到的"闪一下"。
                         *
                         * ## 现在
                         *
                         * session 还没就绪（Restoring）时，**整块什么都不画**，
                         * 让这一页先空着；等状态定了再一次性渲染。
                         * 这样用户看到的是"页面出来时内容就是对的"，
                         * 而不是"先画一遍错的、再改一遍"。
                         */
                        val heroNow = remember(mlSessionKey, settings.heroMode) {
                            HeroModePerAccount.read(mlContext, mlSessionKey, settings.heroMode)
                        }
                        IosGroupTitle("首页", first = true)
                        IosGroup {
                        ChoiceRow("首页推荐", HeroMode.entries, heroNow, { it.label }) {
                            // 只写当前账号，绝不改全局默认值（沿用 11-23 的口径）
                            HeroModePerAccount.write(mlContext, mlSessionKey, it)
                            (mlContext as? Activity)?.recreate()
                        }
                        val hiddenLibs = remember(mlSessionKey) {
                            HiddenLibrariesPerAccount.read(mlContext, mlSessionKey)
                        }
                        var hiddenLibsNow by remember(mlSessionKey) { mutableStateOf(hiddenLibs) }
                        SwitchRow("隐藏媒体库", hiddenLibsNow) {
                            hiddenLibsNow = it
                            HiddenLibrariesPerAccount.write(mlContext, mlSessionKey, it)
                            (mlContext as? Activity)?.recreate()
                        }
                        /** 服务端存的开关，见 ServerPreferences.kt 的 ServerHideWatchedLatest。 */
                        ServerHideWatchedLatest()
                        }
                        /**
                         * 2026-12-14 模块四：**频道推送（磁力 / ED2K）**。
                         *
                         * 只放在「媒体库配置」里，不进「关于软件」。
                         * 服务端收不到裸磁力/ED2K —— 只能靠 TG 频道监听接住，
                         * 所以这里存一组 Bot 凭据，内置浏览器嗅探到链接后往频道里发。
                         */
                        IosGroupTitle("频道推送（115 / 磁力 / ED2K）")
                        IosGroup {
                            IosTextInputRow(
                                label = "Bot Token",
                                value = settings.tgBotToken,
                                placeholder = "123456:ABC-DEF...",
                                password = true,
                            ) { v -> scope.launch { graph.settings.setTgBotToken(v.trim()) } }
                            IosTextInputRow(
                                label = "频道",
                                value = settings.tgChannelId,
                                placeholder = "-100xxxxxxxxxx 或 @name",
                            ) { v -> scope.launch { graph.settings.setTgChannelId(v.trim()) } }
                            var tgTesting by remember { mutableStateOf(false) }
                            var tgResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
                            val tgCtx = LocalContext.current
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !tgTesting) {
                                        if (tgTesting) return@clickable
                                        tgTesting = true
                                        tgResult = null
                                        scope.launch {
                                            val r = xyz.etkn.mobile.webview.TgChannelPusher.sendTest(
                                                token = settings.tgBotToken,
                                                channel = settings.tgChannelId,
                                                proxyEnabled = settings.webProxyEnabled,
                                                proxyRaw = settings.webProxyUrl,
                                                proxyUser = settings.webProxyUser,
                                                proxyPass = settings.webProxyPass,
                                            )
                                            tgResult = r
                                            tgTesting = false
                                            android.widget.Toast
                                                .makeText(tgCtx, r.second, android.widget.Toast.LENGTH_LONG)
                                                .show()
                                        }
                                    }
                                    .padding(horizontal = ROW_INSET, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "测试发送",
                                    fontSize = 17.sp,
                                    color = iosTextColor(),
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    if (tgTesting) "发送中…" else "点击测试",
                                    fontSize = 15.sp,
                                    color = iosSecondaryColor(),
                                )
                            }
                            tgResult?.let { (ok, msg) ->
                                Text(
                                    msg,
                                    fontSize = 13.sp,
                                    color = if (ok) Color(0xFF34C759) else Color(0xFFFF3B30),
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(start = ROW_INSET, end = ROW_INSET, bottom = 10.dp),
                                )
                            }
                            IosHintRow("嗅探到的 115 分享、磁力与 ED2K 链接将统一发送至 ETKN 正在监听的 Telegram 频道，由服务端自动识别入库。")
                        }
                        IosGroupTitle("通知")
                        IosGroup {
                            /** 本地存的通知开关，生效点 MainShell.kt 的 IngestNoticesEffect。 */
                            SwitchRow("入库通知", settings.ingestNotices) {
                                scope.launch { graph.settings.setIngestNotices(it) }
                            }
                        }
                    }
                    }
                    SettingsPage.Playback -> {
                        // ── 卡 1：播放行为（内核/解码/倍速/连播）──
                        IosGroupTitle("播放", first = true)
                        IosGroup {
                            ChoiceRow("播放内核", PlayerEngine.entries, settings.engine, { it.label }) { scope.launch { graph.settings.setEngine(it) } }
                            ChoiceRow("解码方式", DecoderPreference.entries, settings.decoder, { it.label }) { scope.launch { graph.settings.setDecoder(it) } }
                            ChoiceRow("片头片尾", SkipMode.entries, settings.skipMode, { it.label }) { scope.launch { graph.settings.setSkipMode(it) } }
                            ChoiceRow("默认倍速", listOf(1f, 1.25f, 1.5f, 2f), settings.defaultSpeed, { "${it}×" }) { scope.launch { graph.settings.setDefaultSpeed(it) } }
                            SwitchRow("自动连播", settings.autoPlayNext) { scope.launch { graph.settings.setAutoPlayNext(it) } }
                            SwitchRow("后台播放", settings.backgroundPlay) { scope.launch { graph.settings.setBackgroundPlay(it) } }
                            SwitchRow("音乐音量平衡", settings.musicLoudnessBalance) { scope.launch { graph.settings.setMusicLoudnessBalance(it) } }
                            /**
                             * 2026-11-29（#246）**「车载歌词」开关**。
                             *
                             * 用户原话：「箭头音乐也是……用CarLife投上去播放，它就显示」
                             *
                             * 主流音乐 App 的惯例：连接车机时是否把歌词传给车机，
                             * 默认关闭（行车安全）。箭头音乐能显示就是因为开了它。
                             * 这里给同一个开关，默认开。
                             */
                            /**
                             * 2026-11-29（#289）：**「车载歌词」开关已删除**。
                             *
                             * 用户原话：「车载歌词那个开关是不是可以去掉了？没啥用」
                             *
                             * 它原本只控制要不要写 `ucar.*` 私有键，而车机不读那些键。
                             * 现在歌词改走标准 `artist` 字段（见 MusicConnection #290），
                             * 始终生效，不需要开关。
                             */
                        }
                        /**
                         * 用户口径（2026-11-29 #237）**「默认音轨 / 默认字幕」整块删掉**。
                         * 原话：「默认音轨和默认字幕那个可以删掉，我觉得不要了」
                         *
                         * 只删界面入口，函数 `ServerPlaybackPreferences()` 保留在
                         * ServerPreferences.kt 里没有删 —— 服务端那两个偏好值还在，
                         * 万一别处（详情页/播放器）还在读，删函数会编译不过。
                         * 播放器里选音轨/字幕的能力本身也完全不受影响。
                         */
                        /**
                         * ── 卡 3/4：缓存（2026-11-29 #337 拆成视频/音乐两块）──
                         *
                         * 用户原话：
                         * ```
                         * 「我的设置里面播放的设置页，想把缓存那块给它分开，
                         *   现在的效果很不好。你给它分开，一个是视频缓存，一个是音乐缓存分个类」
                         * ```
                         *
                         * 原来视频六项和音乐一项混在同一张卡里，只靠一条细线 + 一行小标题分隔，
                         * 视觉上仍是"一坨"，而且「音乐缓存」四个字夹在中间，分不清是标题还是设置项。
                         *
                         * 现在拆成两张独立白卡、两个分组标题：
                         * ```
                         * 视频缓存：预加载项 / 内存缓存 / 缓存时长 / 磁盘缓存 / 播完清空 / 清空磁盘缓存
                         * 音乐缓存：音乐缓存大小 / 清空音乐缓存
                         * ```
                         * 函数仍是一个（`CacheSettings`），内部按顺序输出两块的业务行；
                         * 卡片边界由调用处的两个 `IosGroup` 切开。
                         */
                        IosGroupTitle("视频缓存")
                        IosGroup { CacheSettings(settings, part = CachePart.Video) }
                        IosGroupTitle("音乐缓存")
                        IosGroup { CacheSettings(settings, part = CachePart.Music) }
                    }
                    /**
                     * 2026-12-13 用户口径：**新增「手势操作」页**。
                     *
                     * 两块：`点击与滑动`、`长按倍速`。
                     * 所有默认值都等于现有播放器行为，老用户进来不改手感不变。
                     */
                    SettingsPage.Gestures -> {
                        IosGroupTitle("点击与滑动", first = true)
                        IosGroup {
                            SwitchRow("双击屏幕手势", settings.gestureDoubleTap) { scope.launch { graph.settings.setGestureDoubleTap(it) } }
                            IosHintRow("左上角后退、右上角快进，其余区域暂停/播放")
                            ChoiceRow(
                                label = "双击快进/退时长",
                                options = listOf(5, 10, 15, 30),
                                selected = settings.doubleTapSeekSeconds,
                                name = { "${it}秒" },
                                onSelect = { scope.launch { graph.settings.setDoubleTapSeekSeconds(it) } },
                                enabled = settings.gestureDoubleTap,
                            )
                            SwitchRow("横向滑动调节进度", settings.gestureSeekDrag) { scope.launch { graph.settings.setGestureSeekDrag(it) } }
                            SwitchRow("左侧上下滑动调节亮度", settings.gestureBrightness) { scope.launch { graph.settings.setGestureBrightness(it) } }
                            SwitchRow("右侧上下滑动调节音量", settings.gestureVolume) { scope.launch { graph.settings.setGestureVolume(it) } }
                        }
                        IosGroupTitle("长按倍速")
                        IosGroup {
                            SwitchRow("长按屏幕加速", settings.gestureLongPressSpeed) { scope.launch { graph.settings.setGestureLongPressSpeed(it) } }
                            ChoiceRow(
                                label = "上 1/3 区域倍速",
                                options = listOf(1.5f, 2.0f, 2.5f, 3.0f),
                                selected = settings.gestureLongPressTopSpeed,
                                name = { "${it}×" },
                                onSelect = { scope.launch { graph.settings.setGestureLongPressTopSpeed(it) } },
                                enabled = settings.gestureLongPressSpeed,
                            )
                            ChoiceRow(
                                label = "中 1/3 区域倍速",
                                options = listOf(1.5f, 2.0f, 2.5f, 3.0f),
                                selected = settings.gestureLongPressMidSpeed,
                                name = { "${it}×" },
                                onSelect = { scope.launch { graph.settings.setGestureLongPressMidSpeed(it) } },
                                enabled = settings.gestureLongPressSpeed,
                            )
                            ChoiceRow(
                                label = "下 1/3 区域倍速",
                                options = listOf(1.25f, 1.5f, 2.0f, 2.5f),
                                selected = settings.gestureLongPressBottomSpeed,
                                name = { "${it}×" },
                                onSelect = { scope.launch { graph.settings.setGestureLongPressBottomSpeed(it) } },
                                enabled = settings.gestureLongPressSpeed,
                            )
                            SwitchRow("长按左右滑动调速", settings.gestureLongPressSlideSpeed) { scope.launch { graph.settings.setGestureLongPressSlideSpeed(it) } }
                            IosHintRow("按住后左右滑动可按 0.1× 增减倍速")
                        }
                    }
                    SettingsPage.Danmaku -> IosGroup { DanmakuControls(settings.danmaku) { scope.launch { graph.settings.setDanmaku(it) } } }
                    /**
                     * 2026-12-02（#345）**缓存管理**：先做占位页。
                     *
                     * 用户要求「内容先不做，后续再做，你先把位置做出来」。
                     * 这里先给出入口 + 空状态，后续接真实清理/查看功能。
                     */
                    SettingsPage.CacheManager -> CacheManagerScreen()
                    SettingsPage.Update -> AboutSettings(settings) { exportingLog = true }
                }
            }
            Spacer(Modifier.height(LocalBottomInset.current + 16.dp))
        }
    }
    Box(Modifier.widthIn(max = 720.dp)) { GlassBackBar(page.title, collapsed = true, haze = haze, onBack = nav::back) }
    }
    if (exportingLog) PlayerLogsScreen(onDismiss = { exportingLog = false }, graph = graph)
}

/**
 * Which top-level pages the dock / rail shows. 首页 is fixed; 探索 only appears for accounts with
 * the right; the phone dock stops at [DOCK_MAX].
 */
/**
 * 底栏/侧栏显示哪些 Tab。
 *
 * 2026-11-29（#230）**从一排彩色胶囊改成 iOS 开关列表**。
 *
 * 用户原话：「我都跟你说了，我不想要那种大胶囊的椭圆按钮」「太丑」。
 *
 * 原来是 `FlowRow` 里铺一圈 `PillToggle`（蓝色药丸 + 图标 + 文字），
 * 这正是用户最反感的那种控件。iOS 设置里「显示哪些项」一律是
 * 一列开关行（显示我的媒体 / 显示继续观看 ……），不是一排按钮。
 *
 * 现在每个 Tab 一行：`标签 + iOS 开关`，和上面的开关行完全同构。
 */
@Composable
private fun TabPicker(settings: Settings, side: Boolean, onChange: (Set<String>) -> Unit) {
    val canDiscover by LocalContext.current.graph.discover.allowed.collectAsStateWithLifecycle()
    val shown = visibleTabs(settings.tabs, canDiscover, side)
    val limit = if (side) Int.MAX_VALUE else DOCK_MAX

    // 用户口径（2026-11-23）：底栏已删「媒体库」「搜索」，预览也不显示。
    TopLevel.entries
        .filter { it != TopLevel.Libraries && it != TopLevel.Search && (it != TopLevel.Discover || canDiscover) }
        .forEach { tab ->
            val on = tab in shown
            val fixed = tab == TopLevel.Home     // 首页常驻，开关锁死
            IosSwitchRow(
                label = tab.label,
                checked = on,
                onChange = { want ->
                    if (fixed) return@IosSwitchRow
                    if (want && shown.size >= limit) return@IosSwitchRow
                    val next = if (want) shown + tab else shown - tab
                    onChange(next.filter { it != TopLevel.Home }.mapTo(HashSet()) { it.name })
                },
            )
        }
}

/** Danmaku switches and sliders; shared by the settings page and the player sheet. */
@Composable
fun DanmakuControls(style: DanmakuStyle, onChange: (DanmakuStyle) -> Unit) {
    SwitchRow("显示弹幕", style.enabled) { onChange(style.copy(enabled = it)) }
    SwitchRow("跟随主题", style.themeColor) { onChange(style.copy(themeColor = it)) }
    SliderRow("行数", style.rows.toFloat(), DanmakuStyle.Rows.first.toFloat()..DanmakuStyle.Rows.last.toFloat(), 1f, { it.roundToInt().toString() }) {
        onChange(style.copy(rows = it.roundToInt()))
    }
    SliderRow("密度", style.density.toFloat(), DanmakuStyle.Density.first.toFloat()..DanmakuStyle.Density.last.toFloat(), 10f, { "${it.roundToInt()}%" }) {
        onChange(style.copy(density = it.roundToInt()))
    }
    SliderRow("字号", style.fontSize.toFloat(), DanmakuStyle.FontSize.first.toFloat()..DanmakuStyle.FontSize.last.toFloat(), 1f, { it.roundToInt().toString() }) {
        onChange(style.copy(fontSize = it.roundToInt()))
    }
    SliderRow("不透明度", style.opacity.toFloat(), DanmakuStyle.Opacity.first.toFloat()..DanmakuStyle.Opacity.last.toFloat(), 5f, { "${it.roundToInt()}%" }) {
        onChange(style.copy(opacity = it.roundToInt()))
    }
    SliderRow("速度", style.speed, DanmakuStyle.Speed, 0.25f, { "${(it * 100).roundToInt() / 100f}×" }) {
        onChange(style.copy(speed = it))
    }
}

/** Where every settings row starts its label (and a pill row its first pill), inside a [SettingsGroup]. */
internal val ROW_INSET = 20.dp

/**
 * 分组卡片。2026-11-29（#228）改成 **iOS inset grouped** 风格：
 * 圆角 10dp 的纯白卡、无内边距（让行自己撑满）、组间留白靠调用方的 gap。
 *
 * 原来用的是 `Corner.panel`（28dp 大圆角）+ `surfaceContainer`（带色相的表面色），
 * 那是 Material 3 的语言，看起来就是「安卓味」的来源之一。
 */
@Composable
internal fun SettingsGroup(horizontal: Dp = Etkn.space.screen, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.White,
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontal),
    ) { Column { content() } }
}

/**
 * 单选行。2026-11-29（#228）**从横向胶囊改成 iOS 的「当前值 + ›」**。
 *
 * 用户原话：「尤其是上面的这个椭圆大胶囊按钮我很不喜欢」。
 *
 * ## 原来的样子
 *
 * ```
 * 播放内核
 * [自动] [ExoPlayer] [mpv]      ← 一排胶囊铺在页面上
 * 解码
 * [自动] [仅硬件] [软件]
 * ```
 * 把选择器整个摊在页面上，既占地方又抢注意力，而且那种「一排圆角胶囊」
 * 正是最典型的安卓/Material 观感。
 *
 * ## 现在的样子
 *
 * ```
 * 播放内核                    自动 ›
 * 解码方式                    自动 ›
 * ```
 * 一行显示当前值，点开才是一个干净的单选列表（带对勾）。
 * 页面从「一堆控件」变成「一条列表」，这才是 iOS 设置页的节奏。
 */
@Composable
internal fun <T> ChoiceRow(
    label: String,
    options: List<T>,
    selected: T,
    name: (T) -> String,
    /**
     * 2026-12-13：父开关关闭时整行置灰不可点。
     *
     * ★ 必须排在 `onSelect` **之前**：既有的十几个调用点都是
     * `ChoiceRow(...) { ... }` 尾随 lambda 写法，lambda 只会绑到最后一个参数。
     * 插在 onSelect 后面会把尾随 lambda 变成 enabled 的实参，全站编译报
     * 「No value passed for parameter 'onSelect'」。
     */
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    /**
     * 2026-11-29（#375）**选项改成内联展开**（原来是屏幕中央对话框）。
     *
     * 用户原话：
     * ```
     * 「设置的界面有好多类似于这种选项。现在的处理方式是点开这个选项，
     *   在上层中间弹出了一个对话框，效果不好，你按照视频的方式，
     *   把这种带选项的都做成这种形式」
     * ```
     *
     * `IosValueRow`（带 › 箭头）→ `InlineChoiceRow`（带上下双箭头 + 就地展开）。
     * 行为从「弹遮罩对话框」变成「行下方长出一块白色浮层」，
     * 操作路径短一步，也不会打断整页视觉。
     */
    InlineChoiceRow(
        label = label,
        value = name(selected),
        options = options.map(name),
        selectedIndex = options.indexOfFirst { it == selected },
        onPick = { idx -> options.getOrNull(idx)?.let(onSelect) },
        enabled = enabled,
    )
}

/**
 * 2026-12-14 **卡片内的可编辑文本行**（内置浏览器代理用）。
 *
 * 沿用 iOS 设置页同一套形态：左边标签、右边一个实色底无描边的输入区，
 * 与 Wi-Fi 手动输入框同一做法（`iosFieldColor` + 圆角 10dp + 15sp）。
 *
 * [password] = true 时用 `PasswordVisualTransformation` 掩码，
 * 行尾给一个「显示 / 隐藏」切换（iOS 密码框的惯常做法）。
 */
@Composable
internal fun IosTextInputRow(
    label: String,
    value: String,
    placeholder: String = "",
    password: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    var revealed by remember { mutableStateOf(false) }
    var local by remember(value) { mutableStateOf(value) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ROW_INSET, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 17.sp,
            color = iosTextColor(),
            modifier = Modifier.width(96.dp),
            maxLines = 1,
        )
        Box(
            Modifier.weight(1f).height(40.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .background(iosFieldColor())
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (local.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, fontSize = 15.sp, color = iosSecondaryColor(), maxLines = 1)
            }
            androidx.compose.foundation.text.BasicTextField(
                value = local,
                onValueChange = {
                    local = it
                    onValueChange(it)
                },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 15.sp,
                    color = iosTextColor(),
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(iosBlueColor()),
                visualTransformation = if (password && !revealed) {
                    androidx.compose.ui.text.input.PasswordVisualTransformation()
                } else {
                    androidx.compose.ui.text.input.VisualTransformation.None
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = if (password) {
                        androidx.compose.ui.text.input.KeyboardType.Password
                    } else {
                        androidx.compose.ui.text.input.KeyboardType.Text
                    },
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (password) {
            Text(
                if (revealed) "隐藏" else "显示",
                fontSize = 13.sp,
                color = iosBlueColor(),
                modifier = Modifier
                    .clickable { revealed = !revealed }
                    .padding(start = 8.dp),
            )
        }
    }
}

/**
 * 2026-12-13 卡片内的一行说明文字（副标题）。
 *
 * 「手势操作」页需要给「双击屏幕手势」「长按左右滑动调速」各配一句说明，
 * 规范要求用副标题形式。这里沿用设置页同一套边距与字号：
 * 左边距与 `SwitchRow` / `ChoiceRow` 一致（ROW_INSET），
 * 字号 13sp、次要色，不画分隔线（它属于上一行的补充，不是独立设置项）。
 */
@Composable
internal fun IosHintRow(text: String) {
    Text(
        text,
        fontSize = 13.sp,
        color = iosSecondaryColor(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ROW_INSET, end = ROW_INSET, bottom = 10.dp),
    )
}

/**
 * 开关行。2026-11-29（#228）改用 iOS 风格开关（开=绿、关=灰）。
 * 原来用 Material3 `Switch`，轨道形状和颜色都是 Material 语言。
 */
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    /** 缓存卡用 IosDivider() 自行插线，传 false 避免双线。 */
    showDivider: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    IosSwitchRow(label = label, checked = checked, onChange = onChange, showDivider = showDivider)
}

/** Slider that previews locally while dragging and commits once on release. */
@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    format: (Float) -> String,
    onCommit: (Float) -> Unit,
) {
    var local by remember(value) { mutableFloatStateOf(value) }
    val steps = (((range.endInclusive - range.start) / step).roundToInt() - 1).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth().padding(horizontal = ROW_INSET, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // #233：和 IosValueRow 同一套字号/颜色，不再用 Material typography
            Text(label, fontSize = 17.sp, color = iosTextColor(), modifier = Modifier.weight(1f))
            Text(format(local), fontSize = 17.sp, color = Color(0xFF8A8A8E))
        }
        /**
         * 2026-11-29（#233）**滑块改成 iOS 样子**。
         *
         * 用户原话：「那个缩放那个一看就是老安卓风」。
         *
         * Material 3 的 Slider 默认视觉：
         * ```
         * · 轨道上有一排小圆点刻度（steps 越多越明显）
         * · 滑块是一根细竖线
         * · 已走过的一段是饱和主色（紫/蓝）
         * ```
         * 这就是典型安卓感。iOS 是：细轨道 + 白色圆点 + 中性灰填充，无刻度点。
         *
         * 做法：**不用 Material Slider 的 thumb/track slot**（不同版本签名不一样，
         * 编译期会报 "None of the following candidates is applicable"），
         * 而是叠一层透明 Slider 只吃手势，视觉完全自己画。
         * 这样不管 Compose 版本怎么变，样式都是我们要的。
         */
        // 2026-11-29（#255）：换成公共 IosSlider（同一套造型，跨页面统一）
        IosSlider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onCommit(local) },
            valueRange = range,
            steps = steps,
        )
    }
}

/**
 * 用户口径（2026-11-23）：缓存设置（照参考图六项）。
 *  · 预加载                    开关
 *  · 最大缓存大小              数值（MB）
 *  · 最大缓存时长              数值（秒）
 *  · 最大磁盘缓存大小           数值（GB）
 *  · 播放结束后自动清空磁盘缓存  开关
 *  · 清空磁盘缓存              按钮 + 当前占用
 */
/**
 * 缓存设置分两块输出（2026-11-29 #337）。
 *
 * `part = Video` 只渲染视频缓存的行，`part = Music` 只渲染音乐缓存的行。
 * 同一个 composable 被调用两次、分别包在两张 `IosGroup` 里，
 * 这样业务逻辑不用重复写，卡片边界却真的分开了。
 */
internal enum class CachePart { Video, Music }

@Composable
private fun CacheSettings(settings: xyz.etkn.mobile.data.settings.Settings, part: CachePart) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = context.graph
    /**
     * 用户口径（2026-11-23）：**改完上限立刻收敛一次，并回读真实占用**。
     *
     * 之前这里只读了 usage 显示数字，改动「最大磁盘缓存大小」后
     * 不会触发任何清理 —— 用户把 5GB 改了，实际占用还是 12.7GB，
     * 看上去就是「设置没生效」。现在改完当场 trim + 重新统计。
     */
    /**
     * 用户口径（2026-11-27）**占用/清空必须读官方缓存（VideoCache），不是旧目录**。
     *
     * 修的 bug（用户截图实测）：日志里 disk usage=620MB，设置页却显示 0 MB。
     *
     * 根因：缓存已经全部迁到官方 SimpleCache（cacheDir/videocache），
     * 而这里还在读 PlaybackCache.diskUsage() —— 那是旧的自建目录 mediafiles/，
     * 早就没数据了。所以显示永远是 0，清空也清不到地方。
     */
    if (part == CachePart.Video) {
    /**
     * 2026-12-03（#364）**删掉「只算不显示」的 LaunchedEffect**。
     *
     * 原来这里每次 `cacheDiskGb` 变化都重新建缓存实例 + trim 一次 + 算占用，
     * 但算出来的 `usage` **没有任何 UI 在读**（那块数字早就换成官方 API 直读了）。
     * 也就是说：用户每调一次滑块，就白白触发一次 20GB 目录的 trim 扫描。
     *
     * 注意：这里**不能**顺便删掉「改上限后收敛」这个行为 ——
     * 真正需要收敛发生在缓存实例创建时（见 `VideoCache.get(limit)`），
     * 滑块改动后下次进播放器会用新上限重建，无需在这里提前扫盘。
     */
    /**
     * 2026-11-29（#349）**缓存卡：所有行同一层级 + 行间横线**。
     *
     * 用户原话：
     * ```
     * 「预加载项和内存缓存我的意思是他们不要主次关系，都是主标题，
     *   不要副标题矮一头，就是所有的都变成主标题的样式，左边对齐，中间加横线」
     * ```
     *
     * ## 两个问题
     * 1. `SwitchRow` 内部走 `IosSwitchRow` → `IosRow`，`IosRow` 自带
     *    `padding(horizontal = 16.dp, vertical = 8.dp)`；
     *    `NumberRow` 自己写 `padding(horizontal = ROW_INSET, vertical = 14.dp)`。
     *    两者垂直内边距不同、左边距计算方式不同 → 数值行比开关行"矮一头"。
     * 2. 卡片内部从来没画过分隔线（`IosDivider` 定义了但全项目零调用），
     *    六行糊在一起。
     *
     * ## 现在
     * · 六行统一走 `NumberRow` 的规格：`ROW_INSET` 左边距 + 14dp 垂直内边距
     * · 行与行之间插 `IosDivider()`（0.5dp，从 16dp 处起，不顶到卡片边）
     * · 最后一行后面**不加**线（iOS 惯例）
     */
    SwitchRow("预加载项", settings.preloadNext, showDivider = false) {
        scope.launch { graph.settings.setPreloadNext(it) }
    }
    IosDivider()
    NumberRow("内存缓存", settings.cacheMemoryMb, "MB", listOf(200, 400, 600, 800, 1200)) {
        scope.launch { graph.settings.setCacheMemoryMb(it) }
    }
    IosDivider()
    NumberRow("缓存时长", settings.cacheMemorySeconds, "秒", listOf(600, 1200, 1800, 2400, 3600)) {
        scope.launch { graph.settings.setCacheMemorySeconds(it) }
    }
    IosDivider()
    NumberRow("磁盘缓存", settings.cacheDiskGb, "GB", listOf(2, 5, 10, 20, 50)) {
        scope.launch { graph.settings.setCacheDiskGb(it) }
    }
    IosDivider()
    SwitchRow("播完清空", settings.cacheClearOnFinish, showDivider = false) {
        scope.launch { graph.settings.setCacheClearOnFinish(it) }
    }
    /**
     * 2026-12-02（#345）**删除「清空磁盘缓存」这一行**（用户口径）。
     *
     * 用户原话：「这两个清空缓存跟那个重复了，可以删了」
     * 缓存清理统一收在「我的 → 缓存管理」里，播放设置只负责配置配额。
     */

    /**
     * 用户口径（2026-11-27，#39）**音乐缓存单独一项**。
     *
     * 用户原话：
     *  「音乐单独缓存，那个你要在我的，播放那个设置里，加一个选项，
     *    就是专门给音乐设置一个大小区间，可以选择的，类似于视频那个」
     *
     * 和上面那几个视频缓存项完全独立：
     *  · 音乐有自己的目录 `filesDir/musiccache`
     *  · 音乐有自己的配额（这里选）
     *  · 视频的「最大磁盘缓存大小 / 播放完清空」不会碰到音乐
     */
    }  // end part == Video

    if (part == CachePart.Music) {
    /**
     * 2026-11-29（#350）**音乐缓存卡改成和视频卡同一套**。
     *
     * 用户原话：
     * ```
     * 「下面的音乐缓存也一样，与视频缓存分开那行字不要。
     *   允许后台运行那个简要说明一行就可以，然后改一改，
     *   也搞成视频缓存那样，中间有横条，全都是主标题」
     * 「选2」
     * ```
     *
     * · 「与视频缓存分开存放…」整行删除（用户明确不要）
     * · 「允许后台运行」由「标题 + 两行说明 + 去设置按钮」压成**一行**
     * · 三行之间用 IosDivider()，与视频卡一致
     */
    /**
     * 用户口径（2026-11-27，#1 真根因）**ColorOS 自启动开关引导**。
     *
     * adb 实测（一加 13 / ColorOS 16）：
     * ```
     * OplusAppStartupManager: *Do not want to launch app xyz.etkn.mobile/10687
     * for broadcast Intent { act=android.intent.action.MEDIA_BUTTON
     * cmp=xyz.etkn.mobile/...MediaButtonReceiver }
     * ```
     * 系统发播放按键 → ColorOS 拦下不拉起进程 → 状态栏卡片一直是灰的。
     *
     * 这个白名单只能用户手动开，App 无法自己改（系统设置权限）。
     * 这里给一个一键跳转，避免用户找不到入口。
     */
    /**
     * #350：**标题与说明合并成一行**（用户选 2）。
     *
     * 原来三行：标题 17sp + 说明 13sp + 右侧蓝色「去设置」按钮。
     * 现在一行：`允许后台运行（需在系统设置里开启）`，右侧只留箭头，整行可点。
     * 行内边距与 NumberRow / IosRow 一致（16dp / 14dp）。
     */
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("允许后台运行（需在系统设置里开启）", fontSize = 17.sp, color = iosTextColor())
        }
        androidx.compose.foundation.layout.Box(
            Modifier.clickable {
                val pkg = context.packageName
                // ColorOS 的自启动管理页，多个候选按序尝试
                val candidates = listOf(
                    android.content.ComponentName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                    ),
                    android.content.ComponentName(
                        "com.coloros.oppoguardelf",
                        "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
                    ),
                    android.content.ComponentName(
                        "com.oplus.battery",
                        "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
                    ),
                )
                var launched = false
                for (cmp in candidates) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent().apply {
                                component = cmp
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            },
                        )
                        launched = true
                    }
                    if (launched) break
                }
                if (!launched) {
                    // 兜底：跳系统电池优化列表
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            },
        ) {
            // #350：不再用蓝色「去设置」三字（用户说突兀），改 iOS 右箭头
            Text("›", fontSize = 22.sp, color = Color(0xFFC7C7CC))
        }
    }
    IosDivider()
    /**
     * #380：**音乐缓存单位改成 GB**。
     *
     * 用户原话：
     * ```
     * 「音乐缓存的单位给他转换成G」
     * ```
     *
     * 408 / 1024 / 2048 MB 这种四位数在 iOS 设置页里显得拥挤，
     * 换成 `2 GB` 这种读法与其他存储类设置项一致。
     *
     * 存储仍按 MB 落库（`settings.musicCacheMb` / `MusicCache.setLimit(mb)`），
     * 只在**显示和选项**上换算成 GB —— 避免动到缓存引擎的内存配额单位。
     * `512MB` 不是整 GB，故用 GbChoice 把 MB 与显示文本解耦。
     */
    NumberRow(
        label = "音乐缓存",
        value = settings.musicCacheMb,
        unit = "MB",
        options = listOf(512, 1024, 2048, 4096, 8192, 16384, 20480),
        display = ::mbAsGb,
    ) {
        /** 同时写进 MusicCache 的内存配额，播放器下次创建就用新值（#39）。 */
        xyz.etkn.mobile.music.MusicCache.setLimit(it)
        scope.launch { graph.settings.setMusicCacheMb(it) }
    }
    var musicUsage by remember { mutableLongStateOf(0L) }
    LaunchedEffect(settings.musicCacheMb) {
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            /** 启动时把设置里的配额同步给 MusicCache，保证播放器读到的值是对的。 */
            xyz.etkn.mobile.music.MusicCache.setLimit(settings.musicCacheMb)
            xyz.etkn.mobile.music.MusicCache.get(context.applicationContext, settings.musicCacheMb)
            musicUsage = xyz.etkn.mobile.music.MusicCache.sizeBytes()
        }
    }
    /**
     * 2026-12-02（#345）**删除「清空音乐缓存」这一行**（用户口径，与磁盘缓存重复）。
     * 清理统一在「我的 → 缓存管理」里做。
     */
    }  // end part == Music
}

/** 数值型设置行：标签 + 当前值（点了弹选择）。 */
@Composable
private fun NumberRow(
    label: String,
    value: Int,
    unit: String,
    options: List<Int>,
    /**
     * #380：**可选的值格式化**。默认 `"$value $unit"`；
     * 音乐缓存传 `mbAsGb` 显示成 `2 GB`（存储仍是 MB）。
     */
    display: ((Int) -> String)? = null,
    onPick: (Int) -> Unit,
) {
    /**
     * 2026-11-29（#375）**数值设置改成内联展开**（原来是屏幕中央对话框）。
     *
     * 用户原话：
     * ```
     * 「设置的界面有好多类似于这种选项。现在的处理方式是点开这个选项，
     *   在上层中间弹出了一个对话框，效果不好，你按照视频的方式，
     *   把这种带选项的都做成这种形式。它的选项最右边有一个上下的小箭头，
     *   那个小箭头也按它的一模一样给咱们那个加上」
     * ```
     *
     * 行为变化：
     * ```
     * 旧：点行 → 屏幕中央弹 IosChoiceDialog（带全屏遮罩）→ 选 → 关闭
     * 新：点行 → 行下方就地展开白层（带上下箭头指示态）→ 选 → 收起
     * ```
     * 组件见 [InlineChoiceRow]。
     */
    val fmt: (Int) -> String = display ?: { "$it $unit" }
    InlineChoiceRow(
        label = label,
        value = fmt(value),
        options = options.map(fmt),
        selectedIndex = options.indexOf(value).takeIf { it >= 0 } ?: options.indexOfFirst { it == value },
        onPick = { idx -> options.getOrNull(idx)?.let { onPick(it) } },
    )
}

/**
 * #382（待办 5）：MB → **一律 G**。
 *
 * 用户原话：
 * ```
 * 「音乐缓存那个521m咋没改成g的单位」
 * ```
 *
 * 上一版只在能整除 1024 时才用 GB，512MB 被留成 MB —— 用户要的是**全部成 G**：
 * ```
 * 512   → 0.5 GB
 * 1024  → 1 GB
 * 2048  → 2 GB
 * 20480 → 20 GB
 * ```
 * 非整数结果保留一位小数，且去掉多余的 `.0`。
 */
private fun mbAsGb(mb: Int): String {
    val gb = mb / 1024.0
    return if (gb % 1.0 == 0.0) "${gb.toInt()} GB" else "%.1f GB".format(gb)
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / 1024.0 / 1024)
    else -> "0 MB"
}

/**
 * 用户口径（2026-11-27，#74/#77）**离开指定 WiFi 时退出 App**。
 *
 * 用户原话：
 * ```
 * 「当连接特定 wifi 并正在播放音乐的情况下。如果这个设定的 wifi 断开了，
 *   直接彻底关闭 etkn」
 * 「wifi 的名你能不能像 MACRODROID 这个软件一样，能直接弹出个窗口，
 *   选择系统已经连接过或者保存过的 wifi，这样就不用手动填了，并且更准确」
 * 「确认断开就立即退出」
 * 「主要就是用在车上」
 * 「放这个设置的菜单里，放最后就行」
 * ```
 *
 * 位置：我的 → 播放 → 最底部（在缓存设置之后）。
 * WiFi 名称**不是输入框**，是弹窗列出系统保存过的网络让你点。
 */
@Composable
internal fun WifiExitSettings(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = context.graph

    /** 读 SSID 必须位置权限（Android 10+ 系统规定），这里主动申请一次。 */
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }

    /**
     * 用户口径（#78）**扫描是异步的**：startScan() 之后要等 2~4 秒结果才回来。
     * 弹窗先显示能拿到的，随后自动补两轮（1.5s / 3.5s）。
     */
    var pickerOpen by remember { mutableStateOf(false) }
    var ssids by remember { mutableStateOf<List<String>>(emptyList()) }
    var granted by remember { mutableStateOf(false) }

    LaunchedEffect(pickerOpen) {
        if (!pickerOpen) return@LaunchedEffect
        repeat(3) { round ->
            if (round > 0) kotlinx.coroutines.delay(if (round == 1) 1_500 else 2_000)
            ssids = xyz.etkn.mobile.music.WifiExitGuard.savedSsids(context.applicationContext)
        }
    }

    /**
     * 2026-11-29（#253）**WiFi 退出改成 iOS 卡片，不再裸在灰底上**。
     *
     * 用户原话：
     *   「这个下边儿 WiFi 选择那块，那个部分怎么跟别的有割裂感呢？
     *    它怎么像单独放在一块似的？不是一体的感觉跟别的」
     *
     * 根因：播放页其他项都包进了 IosGroup（白卡+分隔线），唯独这块是老写法 ——
     * 自己画 1dp 分隔线、裸标题、裸说明、裸 Row，直接贴在灰底上，
     * 形成「白卡 → 灰底裸文字 → 白卡」的三截断裂感。
     *
     * 现在完全走 iOS 行体系。逻辑一行未改：
     * setWifiExitEnabled / WifiExitGuard.start|stop / setWifiExitArmed / pickerOpen
     */
    IosGroupTitle("网络")
    IosGroup {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            /**
             * 2026-11-29（#280）**去掉副行**。
             *
             * 用户发参考截图：「你看这个参考图，她只有一行，没有副行」
             *
             * 参考图里每一行都只有一个标题 + 右侧当前值/开关，
             * 没有下面的灰色说明文字。我们这行是唯一的例外。
             *
             * 现在跟参考图对齐：只留标题，说明文字移除。
             */
            Text(
                "离开此 WiFi 时退出",
                fontSize = 17.sp,
                color = iosText(),
                modifier = Modifier.weight(1f),
            )
            IosSwitch(
                checked = settings.wifiExitEnabled,
                onChange = { on ->
                    scope.launch { graph.settings.setWifiExitEnabled(on) }
                    if (on) {
                        xyz.etkn.mobile.music.WifiExitGuard.start(context.applicationContext)
                    } else {
                        xyz.etkn.mobile.music.WifiExitGuard.stop()
                        scope.launch { graph.settings.setWifiExitArmed(false) }
                    }
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .clickable {
                    granted = androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.ACCESS_FINE_LOCATION,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    /**
                     * 2026-12-03（#364）**扫码 WiFi 不能放主线程**。
                     *
                     * `savedSsids()` 内部要遍历 `WifiManager.configuredNetworks`
                     * 并逐个读 SSID —— 在部分 ROM 上要几十到几百毫秒，
                     * 直接在主线程调会让点击「目标 WiFi」时界面卡一下。
                     */
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val list = xyz.etkn.mobile.music.WifiExitGuard.savedSsids(context.applicationContext)
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            ssids = list
                            pickerOpen = true
                        }
                    }
                }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("目标 WiFi", fontSize = 17.sp, color = iosText(), modifier = Modifier.weight(1f))
            val armed = settings.wifiExitArmed && settings.wifiExitEnabled
            Text(
                when {
                    settings.wifiExitSsid.isBlank() -> "未选择"
                    armed -> "${settings.wifiExitSsid} · 已上膛"
                    else -> settings.wifiExitSsid
                },
                fontSize = 17.sp,
                color = if (armed) Color(0xFF34C759) else IOSValue,
            )
            IosChevron()
        }
        /**
         * 2026-11-29（#280）**去掉独立的状态行**。
         *
         * 用户参考图口径：「只有一行，没有副行」
         *
         * 原来这里单独占一行放「已启用 · 等待上膛」，
         * 是整块里唯一的"第三行"。
         * 现在把状态并入上面「目标 WiFi」那行的右侧值，
         * 形如 `CarLife · 已上膛` / `CarLife · 等待上膛`，不再多占一行。
         */

    }

    if (pickerOpen) {
        /**
         * 2026-11-29（#288）**WiFi 选择弹窗真正改成 iOS 风**。
         *
         * 用户原话：「这个界面你没改，还是老安卓风」（附弹窗截图）
         *
         * ## 上一版错在哪
         *
         * #263 我只把**外层**从 `AlertDialog` 换成了 `GlassDialog`
         * （也就是 iOS 卡片外观），以为这样就够了。但**里面的内容全是 Material**：
         * ```
         * OutlinedTextField + label          ← 描边输入框、浮动标签
         * RadioButton + bodyLarge            ← Material 单选框（带涟漪圆圈）
         * labelMedium + colorScheme.primary  ← Material 分组标题（主题色）
         * TextButton("关闭")                  ← Material 按钮
         * ```
         * 外壳是 iOS、内芯是安卓，看着当然还是安卓风。
         *
         * ## 现在（iOS 的选项列表 sheet）
         *
         * ```
         * 白底 + 顶部 16dp 圆角 + 拖拽条 + 标题居中
         * 手动输入  实色底 (#E3E3E8) 10dp 圆角输入框，无描边
         * 分组标题  13sp #8A8A8E 灰字，不用主题色
         * 选项行    52dp 高，选中项右侧一个蓝色 ✓（iOS 就是这样，不用单选圈）
         * 取消      底部通栏 17sp 蓝色文字按钮
         * ```
         * 逻辑一行未改：权限判断、`setWifiExitSsid`、`savedSsids`、`permissionLauncher` 全部原样。
         */
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { pickerOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color(0x4D000000)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .background(iosCardColor()),
                ) {
                    // 拖拽条
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.width(36.dp).height(5.dp)
                                .clip(RoundedCornerShape(3.dp)).background(iosGrabberColor()),
                        )
                    }
                    // 标题 + 关闭
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(44.dp))
                        Text(
                            "选择 WiFi",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = iosTextColor(),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "关闭",
                            fontSize = 15.sp,
                            color = iosBlueColor(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { pickerOpen = false }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(iosSeparatorColor()))

                    when {
                        !granted -> Column(
                            Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "需要「位置信息」权限才能读取 WiFi 名称（Android 系统规定）",
                                fontSize = 15.sp,
                                color = Color(0xFF8A8A8E),
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(14.dp))
                            Box(
                                Modifier.fillMaxWidth().height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(iosBlueColor())
                                    .clickable {
                                        permissionLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
                                        pickerOpen = false
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("去授权", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                        }
                        ssids.isEmpty() -> Column(Modifier.fillMaxWidth().padding(20.dp)) {
                            Text("没有读到 WiFi 列表", fontSize = 15.sp, color = iosTextColor())
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "可能需要：① 打开手机「定位开关」 ② 允许本应用获取位置 ③ 先连接一次该 WiFi。\n扫不到的也可以直接手打。",
                                fontSize = 13.sp,
                                color = Color(0xFF8A8A8E),
                            )
                        }
                        else -> Column(
                            Modifier.fillMaxWidth().heightIn(max = 520.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            var manual by remember { mutableStateOf("") }
                            // 手动输入：实色底、无描边（iOS 搜索框做法）
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.weight(1f).height(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(iosFieldColor())
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (manual.isEmpty()) {
                                        Text("扫不到？手动输入 WiFi 名", fontSize = 15.sp, color = Color(0xFF8A8A8E))
                                    }
                                    androidx.compose.foundation.text.BasicTextField(
                                        value = manual,
                                        onValueChange = { manual = it },
                                        singleLine = true,
                                        textStyle = androidx.compose.ui.text.TextStyle(
                                            fontSize = 15.sp,
                                            color = iosTextColor(),
                                        ),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(iosBlueColor()),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "确定",
                                    fontSize = 15.sp,
                                    color = if (manual.isNotBlank()) iosBlueColor() else Color(0xFFB0B0B5),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = manual.isNotBlank()) {
                                            scope.launch {
                                                graph.settings.setWifiExitSsid(manual.trim())
                                                /** 2026-12-03（#364）选完立刻校准上膛状态。 */
                                                xyz.etkn.mobile.music.WifiExitGuard
                                                    .recalibrate(context.applicationContext)
                                            }
                                            pickerOpen = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }

                            // 最近连过的
                            if (settings.recentWifis.isNotEmpty()) {
                                Text(
                                    "最近连过（一定能选到）",
                                    fontSize = 13.sp,
                                    color = Color(0xFF8A8A8E),
                                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                                )
                                settings.recentWifis.forEach { ssid ->
                                    IosWifiRow(
                                        ssid = ssid,
                                        selected = ssid == settings.wifiExitSsid,
                                        onPick = {
                                            scope.launch {
                                                graph.settings.setWifiExitSsid(ssid)
                                                xyz.etkn.mobile.music.WifiExitGuard
                                                    .recalibrate(context.applicationContext)
                                            }
                                            pickerOpen = false
                                        },
                                    )
                                }
                                Text(
                                    "其他已保存的",
                                    fontSize = 13.sp,
                                    color = Color(0xFF8A8A8E),
                                    modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp),
                                )
                            }
                            ssids.forEach { ssid ->
                                IosWifiRow(
                                    ssid = ssid,
                                    selected = ssid == settings.wifiExitSsid,
                                    onPick = {
                                        scope.launch {
                                            graph.settings.setWifiExitSsid(ssid)
                                            xyz.etkn.mobile.music.WifiExitGuard
                                                .recalibrate(context.applicationContext)
                                        }
                                        pickerOpen = false
                                    },
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
        }
    }


}

/**
 * iOS 风格的 WiFi 选项行（2026-11-29，#288）。
 *
 * 52dp 高、17sp 黑字，选中项右侧一个蓝色 ✓。
 *
 * 不用 Material `RadioButton` —— 那个带圆圈轮廓和涟漪动画，
 * 是 WiFi 选择弹窗里最典型的"安卓味"来源之一。
 * iOS 的选项列表（UIActionSheet / 设置里的单选）就是「✓」而不是圆圈。
 */
@Composable
private fun IosWifiRow(ssid: String, selected: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clickable(onClick = onPick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            ssid,
            fontSize = 17.sp,
            color = iosTextColor(),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Text(
                "✓",
                fontSize = 19.sp,
                color = iosBlueColor(),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
