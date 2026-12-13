package xyz.etkn.mobile.ui.screens.me

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.etkn.mobile.BuildConfig
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.update.DownloadState
import xyz.etkn.mobile.data.update.UpdateSource
import xyz.etkn.mobile.data.update.UpdateState
import xyz.etkn.mobile.data.update.formatBytes
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.GlassSheet
import androidx.compose.runtime.LaunchedEffect
import xyz.etkn.mobile.ui.components.EtknLoading
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Settings → 关于。
 *
 * 2026-11-29（#236）**从「检查更新」扩成「关于」**，并接管原来挂在
 * 「我的」页最底下的版本号 —— 用户原话：
 *   「单开一个关于的设置，把检查更新和这个界面最下边显示的版本号
 *    移动到关于里边」
 *
 * iOS 的「关于本机」就是这种样子：版本号是一行只读信息，
 * 更新检查是它下面一行可点项。
 *
 * ★ 逻辑零改动：`graph.updates.check()`、`setAutoUpdate`、
 *   `state.checking` / `upToDate` / `release` / `error` 全部原样使用，
 *   只是把 Material 的 `FilledTonalButton` 换成 iOS 行的点击态。
 */
@Composable
internal fun AboutSettings(
    settings: Settings,
    onOpenLogs: () -> Unit,
) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val state by graph.updates.state.collectAsStateWithLifecycle()

    // ── 卡 1：版本信息（只读）──
    /**
     * 2026-11-29（#262）**「关于」页按用户口径重排**。
     *
     * 用户原话（本轮三条）：
     * ```
     * 「把这个启动时检查放在上面」
     * 「这个下边的网络那个块，给它放到关于的菜单里，
     *   放在播放器日志的上边，让播放器日志垫底」
     * 「这个播放日志…把这个保存播放日志提到关于的里边，
     *   就是不点播放日志就能看到这个保存播放日志的按钮」
     * 「这个更新版本，上边的那些英文字母串啥的都不要」
     * ```
     *
     * ## 新的顺序（自上而下）
     *
     * ```
     * 版本      当前版本 / 检查更新 / 启动时自动检查（提到这里）
     * 有更新    版本号 + 更新说明 + 下载按钮（去掉那串 GitHub compare 链接）
     * 网络      离开此 WiFi 时退出（从播放页搬来）
     * 诊断      保存播放日志（开关，从弹窗里提出来）/ 播放器日志（垫底）
     * ```
     */
    /**
     * 2026-12-05（用户口径）**「版本」整块挪到页面最底部**。
     *
     * 用户原话：「把这个版本这个一整块放到最下边」（截图圈的就是「版本 / 当前版本 v1.86.4 / 自动检查」这块）
     *
     * 顺序变为：新版本（有更新时）→ 网络 → 诊断 → 版本（垫底）。
     * 版本块本身内容一字未改，只是位置挪了。
     */

    /**
     * #262：网络块从「播放」页搬来。
     *
     * ★ 2026-11-29（#271）**不要在外层再包 IosGroupTitle + IosGroup**。
     *
     * 用户原话：「这个网络这块跟别的长得不一样啊」（附截图）
     *
     * `WifiExitSettings` 内部已经自带 `IosGroupTitle("网络") + IosGroup { }`，
     * 外面再包一层就变成「标题套标题、白卡套白卡」，
     * 看起来比上下的「版本」「诊断」两组都厚一圈、还有双重缩进。
     *
     * 直接调用即可，它自己就是一组完整卡片。
     */
    WifiExitSettings(settings)

    /**
     * 2026-12-14（第 2 版）用户口径：**内置浏览器代理只占两行**。
     *
     * 用户原话：「这个代理设置太长了，就两行，上面开关，下面地址加测试」。
     *
     * ```text
     * 行 1  启用代理                      [开关]
     * 行 2  代理地址 http://user:pass@ip:port   [测试]
     * ```
     *
     * 账号密码不再单独一栏 —— 直接写在地址里
     * （`http://账号:密码@主机:端口` / `socks5://账号:密码@主机:端口`），
     * 老版本存在 `webProxyUser/webProxyPass` 里的凭据仍然生效（见 WebProxySpec.parse）。
     * 测试结果改用 Toast，不占第三行。
     */
    IosGroupTitle("内置浏览器代理")
    IosGroup {
        SwitchRow("启用代理", settings.webProxyEnabled) {
            scope.launch { graph.settings.setWebProxyEnabled(it) }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ROW_INSET, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("代理地址", fontSize = 15.sp, color = iosTextColor(), maxLines = 1)
            /** 地址输入区：实色底无描边，与其它 iOS 输入行同款。 */
            Box(
                Modifier.weight(1f).padding(start = 8.dp).height(38.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .background(iosFieldColor())
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                var local by remember(settings.webProxyUrl) { mutableStateOf(settings.webProxyUrl) }
                if (local.isEmpty()) {
                    Text(
                        "http://ip:端口 或 socks5://ip:端口",
                        fontSize = 13.sp,
                        color = iosSecondaryColor(),
                        maxLines = 1,
                    )
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = local,
                    onValueChange = {
                        local = it
                        scope.launch { graph.settings.setWebProxyUrl(it) }
                    },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = iosTextColor()),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(iosBlueColor()),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            /**
             * 同一个「测试」按钮：测试中显示「…」，结果用 Toast 轻提示。
             * 不再单独占第三行。
             */
            var testing by remember { mutableStateOf(false) }
            val ctx = LocalContext.current
            Text(
                if (testing) "…" else "测试",
                fontSize = 15.sp,
                color = iosBlueColor(),
                modifier = Modifier
                    .clickable(enabled = !testing) {
                        testing = true
                        scope.launch {
                            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                xyz.etkn.mobile.webview.WebProxyTester.test(
                                    raw = settings.webProxyUrl,
                                    user = settings.webProxyUser,
                                    pass = settings.webProxyPass,
                                )
                            }
                            testing = false
                            android.widget.Toast
                                .makeText(ctx, r.message, android.widget.Toast.LENGTH_LONG)
                                .show()
                        }
                    }
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            )
        }
    }

    IosGroupTitle("诊断")
    IosGroup {
        /**
         * #262：保存日志开关从弹窗里提出来。
         *
         * 逻辑照抄 PlayerLogsScreen 里原来那段（一行不改）：
         * ```
         * Diagnostics.setEnabled(context, on)   ← 真正落盘的开关
         * graph.settings.setDiagnosticsEnabled  ← 持久化
         * 启动失败要回弹并提示
         * ```
         * 只是把它从"弹窗内"搬到"关于页可见"。
         */
        var logEnabled by remember { mutableStateOf(settings.diagnosticsEnabled) }
        val ctx = LocalContext.current
        val logScope = rememberCoroutineScope()
        SwitchRow("保存日志", logEnabled) { on ->
            logScope.launch {
                val real = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    xyz.etkn.mobile.data.diagnostics.Diagnostics.setEnabled(ctx, on)
                }
                logEnabled = real
                runCatching { graph.settings.setDiagnosticsEnabled(real) }
                if (!real && on) {
                    android.widget.Toast.makeText(ctx, "日志启动失败", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        IosValueRow("导出日志", "导出") { onOpenLogs() }
    }

    /**
     * 2026-12-05（用户口径）**「版本」块放到页面最底部**。
     *
     * 用户原话：「把这个版本这个一整块放到最下边」。
     * 内容与原来完全一致（当前版本 / 自动检查 / 检查更新 / 错误提示），只换了位置。
     * 这里是本页最后一块，所以 `IosGroupTitle` 不再传 `first`。
     */
    IosGroupTitle("版本")
    IosGroup {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("当前版本", fontSize = 17.sp, color = iosText(), modifier = Modifier.weight(1f))
            Text(
                "v${BuildConfig.VERSION_NAME}" + when {
                    state.upToDate -> " · 已是最新"
                    state.release != null -> " · 可更新到 v${state.release!!.version}"
                    else -> ""
                },
                fontSize = 15.sp,
                color = IOSValue,
            )
        }
        // #345：**自动检查在上、检查更新在下**（用户要求调换位置）
        SwitchRow("自动检查", settings.autoUpdate) { scope.launch { graph.settings.setAutoUpdate(it) } }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .clickable(enabled = !state.checking) { graph.updates.check() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "检查更新", fontSize = 17.sp,
                color = if (state.checking) IOSValue else iosText(),
                modifier = Modifier.weight(1f),
            )
            if (state.checking) {
                EtknLoading(Modifier.size(20.dp), size = 5.dp)
            } else {
                IosChevron()
            }
        }
        state.error?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(it, fontSize = 13.sp, color = Color(0xFFD9534F))
            }
        }
    }

    /**
     * 2026-12-05（用户要求）**新版本块挪到「版本」卡片下方**。
     *
     * 原来它在页面最顶上，一进「关于软件」先看到的是「有新版本」，
     * 而「当前是什么版本、有没有开自动检查」被压到最底 —— 主次反了。
     * 现在顺序：网络 → 诊断 → 版本（当前版本/自动检查/检查更新）→ 新版本（下载进度/说明）。
     */
    if (state.release != null) {
        IosGroupTitle("新版本 v${state.release!!.version}")
        IosGroup { UpdatePanel(state) }
    }

}

/** Shown once after an automatic check finds a newer release. */
@Composable
/**
 * 有更新时的提示窗 —— 2026-11-29（#263）**改成 iOS 卡片弹窗**。
 *
 * 用户原话：「有更新的时候弹出那个窗，也是老安卓风，也需要改一下」
 * 以及：「这个更新版本，上边的那些英文字母串啥的都不要」
 *
 * 原来：Material `ModalBottomSheet` + headlineSmall 标题 + 左对齐。
 * 现在：iOS 居中卡片（18dp 圆角、白底、标题居中半粗），
 * 内容区复用 [UpdatePanel]（它内部的说明已经过滤掉链接行了）。
 */
fun UpdatePrompt() {
    val graph = LocalContext.current.graph
    val state by graph.updates.state.collectAsStateWithLifecycle()
    if (!state.prompt || state.release == null) return
    val release = state.release!!
    Dialog(
        onDismissRequest = graph.updates::dismissPrompt,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0x4D000000)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth(0.88f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(iosCardColor()),
            ) {
                Text(
                    "发现新版本 v${release.version}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = iosTextColor(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 2.dp),
                )
                Text(
                    "当前 v${BuildConfig.VERSION_NAME}",
                    fontSize = 13.sp,
                    color = Color(0xFF8A8A8E),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                UpdatePanel(state)
                // 底部「以后再说」纯文字按钮
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(iosSeparatorColor()))
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .clickable { graph.updates.dismissPrompt() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("以后再说", fontSize = 17.sp, color = iosBlueColor())
                }
            }
        }
    }
}

/** Release notes, mirror choice, download progress / speed and install. */
@Composable
private fun UpdatePanel(state: UpdateState) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val release = state.release ?: return
    var permissionDenied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) graph.updates.download()
    }
    val start = {
        val needs = graph.updates.needsStoragePermission &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needs) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else graph.updates.download()
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        /**
         * 2026-11-29（#262）**更新说明里过滤掉链接和英文串**。
         *
         * 用户原话：
         *   「这个更新版本，上边的那些英文字母串啥的都不要」
         *
         * 截图里那串是 `https://github.com/.../compare/v1.26.7...v1.26.8` ——
         * 它是 GitHub Release 的 body 里带的（我发版时写的 compare 链接），
         * 对用户来说没有任何意义。
         *
         * 过滤规则：
         * · 去掉整行 http/https 链接
         * · 去掉整行只有 URL 或 markdown 链接语法的行
         * · 去掉 `Full Changelog:` 这类 GitHub 自动追加的行
         */
        /**
         * 2026-12-04 用户：「app内更新说明不要了」。
         *
         * 只在 App 里不显示；GitHub Release 正文里的 release_notes_<tag>.md
         * 照常写（见 AGENTS.md 铁律第 4 条）。
         */
        val running = state.download is DownloadState.Running || state.download is DownloadState.Verifying
        // 用户口径（2026-11-26）：下载源选项框去掉，固定就用**唯一加速源 gh-proxy.com**
        // （对齐原作者的实现）。不再有多镜像轮换、不再有自建代理、不再有 GitHub 直连兜底。
        LaunchedEffect(Unit) {
            if (state.source != UpdateSource.Proxy) {
                graph.updates.setSource(UpdateSource.Proxy)
                scope.launch { graph.settings.setUpdateSource(UpdateSource.Proxy) }
            }
        }
        /**
         * 2026-11-29（#278）**更新下载区块改成 iOS 语言**。
         *
         * 用户原话：「这个下载界面也是安卓风吧」（圈出下载进度那块）
         *
         * ## 原来是纯 Material 三件套
         *
         * ```
         * Button { }                        ← 填色方块按钮，全宽
         * OutlinedButton { }                ← 描边按钮"取消"
         * LinearWavyProgressIndicator       ← Material 3 的波浪动画进度条（最典型的安卓味）
         * bodyMedium / bodySmall            ← Material 排版
         * ```
         *
         * ## 现在（iOS App Store 里「正在下载」的样子）
         *
         * ```
         * 进度条    4dp 圆角细条，#007AFF 实色 / #E5E5EA 底，无波浪
         * 主信息    15sp 黑字「456 KB / 21.5 MB」
         * 副信息    13sp 灰字「241 KB/s · 加速源」
         * 取消      iOS 纯文字按钮（蓝 15sp），不是描边方框
         * 开始下载  iOS 填色主按钮（系统蓝底白字、10dp 圆角、44dp 高）
         * 安装      同上
         * ```
         */
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            when (val download = state.download) {
                DownloadState.Idle -> IosPrimaryButton("下载更新") { start() }
                is DownloadState.Running -> {
                    val fraction = if (download.total > 0) download.done.toFloat() / download.total else 0f
                    // 细进度条：4dp 圆角，蓝条 / 浅灰轨，符合 iOS 观感
                    Box(
                        Modifier.fillMaxWidth().height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(iosSeparatorColor()),
                    ) {
                        if (download.total > 0) {
                            Box(
                                Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f))
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(iosBlueColor()),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                formatBytes(download.done) +
                                    if (download.total > 0) " / ${formatBytes(download.total)}" else "",
                                fontSize = 15.sp,
                                color = iosTextColor(),
                            )
                            Text(
                                "${formatBytes(download.bytesPerSecond)}/s · ${download.source.label}",
                                fontSize = 13.sp,
                                color = Color(0xFF8A8A8E),
                            )
                        }
                        // iOS 文字按钮，不是描边方框
                        Text(
                            "取消",
                            fontSize = 15.sp,
                            color = iosBlueColor(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { graph.updates.cancel() }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
                DownloadState.Verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                    EtknLoading(Modifier.size(28.dp), size = 6.dp)
                    Text(
                        "正在校验安装包…",
                        fontSize = 15.sp,
                        color = Color(0xFF8A8A8E),
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                is DownloadState.Done -> {
                    Text(
                        "已保存到 下载/${download.name}",
                        fontSize = 15.sp,
                        color = iosTextColor(),
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    IosPrimaryButton("安装") { graph.updates.install(context) }
                }
                is DownloadState.Failed -> {
                    Text(download.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = start) { Text("重试") }
                }
            }
            if (permissionDenied) {
                Text(
                    "需要存储权限才能保存到下载目录",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}


/**
 * iOS 填色主按钮（2026-11-29，#278）。
 *
 * 系统蓝底 + 白字 17sp SemiBold + 10dp 圆角 + 44dp 高。
 * 用于「下载更新」「安装」这类主操作。
 * 和 Material `Button` 的区别：没有 elevation、没有 ripple 扩散、
 * 圆角是连续的 10dp 而不是 Material 默认的 20dp 药丸。
 */
@Composable
private fun IosPrimaryButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(iosBlueColor())
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}
