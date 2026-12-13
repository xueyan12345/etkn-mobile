package xyz.etkn.mobile.ui.screens.discover

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.webview.LocalForwardProxy
import xyz.etkn.mobile.webview.WebProxySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import xyz.etkn.mobile.data.net.Credentials
import xyz.etkn.mobile.webview.LinkPusher
import xyz.etkn.mobile.webview.LinkSniffer
import xyz.etkn.mobile.webview.TgChannelPusher
import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * 2026-12-14 用户口径：**内置浏览器（MADREEL）**。
 *
 * ## 本版修的四件事
 *
 * ```text
 * ① 顶栏被系统状态栏压住、按钮点不到   → statusBarsPadding + 48dp 热区 + 52dp 高
 * ② 侧滑返回出不去                   → BackHandler 只在网页可后退时启用
 * ③ 代理异步生效，首帧直连泄露真实 IP   → 等 setProxyOverride 回调完成才 loadUrl
 * ④ Cloudflare 因 UA 里的 "; wv)" 拦截 → 去掉该标记
 * ```
 *
 * ## 代理边界
 *
 * 只对进程内 WebView 生效（`ProxyController`），页面退出必清 `clearProxyOverride`。
 * 主 App 的 `ApiClient` / 播放器链路完全不经过它。
 *
 * ## SOCKS5 为什么要本地转发
 *
 * Chromium 的代理栈能配 `socks5://host:port`，
 * 但**不支持 SOCKS5 用户名密码认证**（RFC 1929），带认证会连不上。
 * 因此「SOCKS5 + 账号密码」走本机转发：[LocalForwardProxy] 只监听 127.0.0.1。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MadreelWebScreen(title: String, url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    /** ★ 不能叫 settings：`WebView.settings`（WebSettings）会遮蔽同名外层变量。 */
    val appSettings by context.graph.settings.flow.collectAsStateWithLifecycle(initialValue = Settings())
    val proxy = remember(
        appSettings.webProxyEnabled,
        appSettings.webProxyUrl,
        appSettings.webProxyUser,
        appSettings.webProxyPass,
    ) {
        WebProxySpec.parse(
            raw = appSettings.webProxyUrl,
            user = appSettings.webProxyUser,
            pass = appSettings.webProxyPass,
            enabled = appSettings.webProxyEnabled,
        )
    }

    var progress by remember { mutableFloatStateOf(0f) }
    var loading by remember { mutableStateOf(true) }
    /** **响应式**后退能力：顶栏箭头与系统返回键都靠它决定行为。 */
    var canGoBack by remember { mutableStateOf(false) }
    /** 阻断态：代理没准备好就不加载，避免直连泄露真实 IP。 */
    var blocked by remember { mutableStateOf<String?>(null) }
    /** 代理是否已真正生效（或本来就不需要代理）。false 时绝不 loadUrl。 */
    var proxyReady by remember { mutableStateOf(false) }
    /** 每次点「重试」+1，触发重新走一遍代理准备流程。 */
    var attempt by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** 认证次数上限 2：密码错时不再无限弹认证。 */
    var authAttempts by remember { mutableIntStateOf(0) }
    /**
     * 2026-12-14 **必须是永不关闭的 Executor**。
     *
     * ## 修的崩溃
     *
     * 原来这里 `Executors.newFixedThreadPool(2)`，在 `onDispose` 里 `shutdownNow()`。
     * 但 `AwProxyController.proxyOverrideChanged(...)` 是异步的，
     * 页面退出后它仍在往那个已 Terminated 的池投任务：
     * ```text
     * java.util.concurrent.RejectedExecutionException:
     *   Task rejected from ThreadPoolExecutor[..., Terminated]
     *   at org.chromium.android_webview.AwProxyController.proxyOverrideChanged
     * ```
     * → 主线程崩，表现为「退出内置浏览器闪退」。
     *
     * 现在用主执行器：它跟随进程生命周期，页面销毁不会让它终止。
     */
    val proxyExecutor = androidx.core.content.ContextCompat.getMainExecutor(context)
    var localProxyPort by remember { mutableStateOf(-1) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    /**
     * 2026-12-14 模块三：**链接嗅探 + 推送**。
     *
     * `sniffed` 按完整 URL 去重（LinkedHashMap 保序，列表显示稳定）；
     * `pushState` 记录每条的推送结果，直接渲染在列表右侧。
     */
    val sniffed = remember { androidx.compose.runtime.mutableStateMapOf<String, LinkSniffer.Found>() }
    val pushState = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var showPanel by remember { mutableStateOf(false) }
    var pushing by remember { mutableStateOf(false) }
    var pushSummary by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    /** 屏幕自适应：与播放器同一套短边分档（手机 / 小平板 / 大平板）。 */
    val shortEdge = with(androidx.compose.ui.platform.LocalDensity.current) {
        val info = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
        /** containerSize 是像素，必须先 toDp() 再比 dp 阈值。 */
        minOf(info.width.toDp(), info.height.toDp())
    }
    val uiScale = when {
        shortEdge < 480.dp -> 1.02f
        shortEdge < 720.dp -> 1.12f
        else -> 1.24f
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val currentUrl by rememberUpdatedState(url)

    /**
     * SOCKS5 带认证 → 起本地转发；其它情况不需要。
     * `DisposableEffect(proxy)` 保证代理一变就停旧的、页面销毁一定停掉。
     */
    DisposableEffect(proxy) {
        var forwarder: LocalForwardProxy? = null
        if (proxy != null && proxy.needsLocalForwarder) {
            forwarder = runCatching { LocalForwardProxy.start(proxy) }.getOrNull()
            localProxyPort = forwarder?.port ?: -1
            if (forwarder == null) notice = "本地代理转发启动失败，请检查代理地址"
        }
        onDispose {
            runCatching { forwarder?.stop() }
            localProxyPort = -1
        }
    }

    /**
     * 2026-12-14 **必须等代理回调完成再放行加载**。
     *
     * `setProxyOverride` 是异步的：不等回调直接 `loadUrl`，
     * 首个请求就走直连 —— 真实 IP 泄露出去，或被 Cloudflare 直接拦。
     *
     * 这里用 CountDownLatch 在 IO 线程等回调（最多 3 秒），
     * 成功才把 proxyReady 置 true；失败/超时进入阻断态，**绝不直连**。
     */
    LaunchedEffect(proxy, localProxyPort, attempt) {
        if (proxy == null) {
            clearProxyOverride(proxyExecutor)
            blocked = null
            notice = null
            proxyReady = true
            return@LaunchedEffect
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            blocked = "当前系统 WebView 不支持代理覆写；为避免直连暴露真实 IP，本页已停止加载。\n可关闭代理，或更新系统 WebView 后重试。"
            proxyReady = false
            return@LaunchedEffect
        }
        val target = when {
            proxy.needsLocalForwarder -> {
                if (localProxyPort <= 0) {
                    blocked = "本地代理转发未就绪（带账号密码的代理需要它）"
                    proxyReady = false
                    return@LaunchedEffect
                }
                "http://127.0.0.1:$localProxyPort"
            }
            else -> proxy.cleanUrl
        }
        val done = CountDownLatch(1)
        val err = runCatching {
            val config = ProxyConfig.Builder().addProxyRule(target).addDirect().build()
            /**
             * 该重载返回 **Unit**，结果通过 Runnable 回调给出 ——
             * `Initializer type mismatch: expected Future<Unit>, actual Unit`（CI 实测）。
             * 回调里切回主线程再 countDown，保证后续读取顺序正确。
             */
            ProxyController.getInstance().setProxyOverride(config, proxyExecutor) {
                done.countDown()
            }
            null
        }.getOrElse { it.message ?: it.javaClass.simpleName }
        if (err != null) {
            blocked = "代理设置失败：$err"
            proxyReady = false
            return@LaunchedEffect
        }
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            done.await(3, TimeUnit.SECONDS)
        }
        if (ok) {
            blocked = null
            proxyReady = true
        } else {
            blocked = "代理生效超时，已停止加载以避免直连暴露真实 IP。"
            proxyReady = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            /** 2026-12-14 只清代理 + 落盘 Cookie；**绝不能关闭 executor**（见上面说明）。 */
            runCatching { clearProxyOverride(proxyExecutor) }
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    /**
     * 2026-12-14 **只有网页可后退时才拦返回**。
     *
     * 原来无条件 `BackHandler {}` 但内部不保证退出，
     * 表现就是「侧滑返回没反应，被困在页面里」。
     * 现在 enabled = canGoBack：不可后退时系统手势直接交给 NavHost。
     */
    BackHandler(enabled = canGoBack) {
        webView?.goBack()
    }

    Column(Modifier.fillMaxSize().background(iosBgColor())) {
        WebTopBar(
            title = title,
            loading = loading,
            progress = progress,
            onBack = {
                val wv = webView
                if (canGoBack && wv != null) wv.goBack() else onClose()
            },
            onClose = onClose,
            onReload = { webView?.reload() },
        )
        notice?.let {
            Text(
                it,
                fontSize = 12.sp,
                color = iosSecondaryColor(),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(iosCardColor())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        blocked?.let { reason ->
            ProxyBlockedPanel(
                reason = reason,
                onRetry = { blocked = null; attempt++ },
                onClose = onClose,
            )
        }
        /**
         * 2026-12-14 模块三：**嗅探悬浮按钮**。
         *
         * 只在确实嗅到链接时出现，压在网页右下角（避开导航栏）。
         * 所有尺寸都乘 `uiScale`，平板不显小、手机不臃肿。
         */
        if (sniffed.isNotEmpty()) {
            Box(
                Modifier.fillMaxWidth().padding(end = (16 * uiScale).dp, bottom = (18 * uiScale).dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((4 * uiScale).dp),
                    modifier = Modifier
                        .height((40 * uiScale).dp)
                        .clip(RoundedCornerShape((20 * uiScale).dp))
                        .background(iosBlueColor())
                        .clickable(enabled = !pushing) {
                            /**
                             * 只有 1 条 → 直接推（规范允许的「一键直接推送」）；
                             * 多条 → 先开列表面板，让用户选单条或全部。
                             */
                            if (sniffed.size == 1) {
                                val only = sniffed.values.first()
                                val sess = context.graph.sessions.current
                                if (sess == null) {
                                    android.widget.Toast.makeText(context, "未登录", android.widget.Toast.LENGTH_SHORT).show()
                                } else {
                                    pushing = true
                                    pushSummary = null
                                    scope.launch {
                                        val r = LinkPusher.pushAll(
                                            credentials = Credentials(sess.server, sess.token),
                                            found = listOf(only),
                                            tgToken = appSettings.tgBotToken,
                                            tgChannel = appSettings.tgChannelId,
                                            proxyEnabled = appSettings.webProxyEnabled,
                                            proxyRaw = appSettings.webProxyUrl,
                                            proxyUser = appSettings.webProxyUser,
                                            proxyPass = appSettings.webProxyPass,
                                        )
                                        pushState[only.url] = if (r.ok) "已推送" else r.message
                                        pushSummary = r.ok to r.message
                                        pushing = false
                                        android.widget.Toast
                                            .makeText(context, r.message, android.widget.Toast.LENGTH_LONG)
                                            .show()
                                    }
                                }
                            } else {
                                showPanel = true
                            }
                        }
                        .padding(horizontal = (14 * uiScale).dp),
                ) {
                    Text(
                        if (pushing) "…" else "推送 ${sniffed.size}",
                        fontSize = (14 * uiScale).sp,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (showPanel) {
            SniffPanel(
                scale = uiScale,
                found = sniffed.values.toList(),
                state = pushState,
                pushing = pushing,
                onDismiss = { showPanel = false },
                onPushOne = { item ->
                    val sess = context.graph.sessions.current
                    if (sess == null) {
                        android.widget.Toast.makeText(context, "未登录", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch {
                            pushState[item.url] = "推送中…"
                            val r = LinkPusher.pushAll(
                                credentials = Credentials(sess.server, sess.token),
                                found = listOf(item),
                                tgToken = appSettings.tgBotToken,
                                tgChannel = appSettings.tgChannelId,
                                proxyEnabled = appSettings.webProxyEnabled,
                                proxyRaw = appSettings.webProxyUrl,
                                proxyUser = appSettings.webProxyUser,
                                proxyPass = appSettings.webProxyPass,
                            )
                            pushState[item.url] = if (r.ok) "已推送" else r.message
                        }
                    }
                },
                onPushAllShares = {
                    val sess = context.graph.sessions.current
                    val list = sniffed.values.filter { it.kind == LinkSniffer.Kind.Share115 }
                    if (sess == null) {
                        android.widget.Toast.makeText(context, "未登录", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (list.isEmpty()) {
                        android.widget.Toast.makeText(context, "没有 115 链接", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch {
                            pushing = true
                            list.forEach { pushState[it.url] = "推送中…" }
                            val r = LinkPusher.pushAll(
                                credentials = Credentials(sess.server, sess.token),
                                found = list,
                                tgToken = appSettings.tgBotToken,
                                tgChannel = appSettings.tgChannelId,
                                proxyEnabled = appSettings.webProxyEnabled,
                                proxyRaw = appSettings.webProxyUrl,
                                proxyUser = appSettings.webProxyUser,
                                proxyPass = appSettings.webProxyPass,
                            )
                            list.forEach { pushState[it.url] = if (r.ok) "已推送" else "失败" }
                            pushing = false
                            pushSummary = r.ok to r.message
                        }
                    }
                },
                onPushAllMagnets = {
                    val sess = context.graph.sessions.current
                    val list = sniffed.values.filter { it.kind != LinkSniffer.Kind.Share115 }
                    if (sess == null) {
                        android.widget.Toast.makeText(context, "未登录", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (list.isEmpty()) {
                        android.widget.Toast.makeText(context, "没有磁力/ED2K", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (appSettings.tgBotToken.isBlank() || appSettings.tgChannelId.isBlank()) {
                        /**
                         * 规范要求：未配置 Bot/频道时**不能静默失败** ——
                         * 复制到剪贴板并明确引导去哪里填。
                         */
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "ETKN 链接",
                                list.joinToString("\n") { it.url },
                            ),
                        )
                        android.widget.Toast.makeText(
                            context,
                            "链接已复制。磁力/ED2K 需先到「我的 → 媒体库配置 → 频道推送」填写 Bot Token 与频道",
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        scope.launch {
                            pushing = true
                            list.forEach { pushState[it.url] = "推送中…" }
                            val r = LinkPusher.pushAll(
                                credentials = Credentials(sess.server, sess.token),
                                found = list,
                                tgToken = appSettings.tgBotToken,
                                tgChannel = appSettings.tgChannelId,
                                proxyEnabled = appSettings.webProxyEnabled,
                                proxyRaw = appSettings.webProxyUrl,
                                proxyUser = appSettings.webProxyUser,
                                proxyPass = appSettings.webProxyPass,
                            )
                            list.forEach { pushState[it.url] = if (r.ok) "已推送" else "失败" }
                            pushing = false
                            pushSummary = r.ok to r.message
                        }
                    }
                },
                summary = pushSummary,
            )
        }

        if (blocked == null) {
            AndroidView(
                /** 网页区占满剩余高度，并避开底部导航条与输入法。 */
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .navigationBarsPadding()
                    .imePadding(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        val self: WebView = this
                        // 显式 this@apply.settings：WebView.settings 会遮蔽同名外层变量。
                        this@apply.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            /**
                             * 2026-12-14 **去掉 UA 里的 `; wv)`**。
                             *
                             * Cloudflare 的 WAF 见到该标记就判成 WebView，
                             * 直接回 "Sorry, you have been blocked"。
                             * 换成标准 Android Chrome UA 才能正常打开。
                             */
                            userAgentString = userAgentString.replace("; wv)", ")")
                        }
                        /**
                         * 2026-12-14 模块三：注入嗅探桥。
                         *
                         * `LinkSniffer.scannerJs()` 用 MutationObserver + 定时扫描
                         * 抓 `a[href]` 与页面正文里的三类链接，命中后
                         * `EtknSniff.postMessage(json)` 回调到这里。
                         */
                        addJavascriptInterface(
                            object {
                                @android.webkit.JavascriptInterface
                                fun postMessage(json: String?) {
                                    if (json.isNullOrBlank()) return
                                    runCatching {
                                        val arr = org.json.JSONArray(json)
                                        for (i in 0 until arr.length()) {
                                            val u = arr.optString(i)
                                            if (u.isBlank()) continue
                                            LinkSniffer.classify(u)?.let { kind ->
                                                sniffed.getOrPut(u) { LinkSniffer.Found(u, kind) }
                                            }
                                        }
                                    }
                                }
                            },
                            "EtknSniff",
                        )
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            /** 第二参要 WebView 实例（this@apply 是 CookieManager）。 */
                            setAcceptThirdPartyCookies(self, true)
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, u, favicon)
                                loading = true
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onPageFinished(view: WebView?, u: String?) {
                                super.onPageFinished(view, u)
                                loading = false
                                canGoBack = view?.canGoBack() == true
                                runCatching { CookieManager.getInstance().flush() }
                                /**
                                 * 2026-12-14 两次机会：
                                 * ① 当前 URL 本身就是一条资源链接（用户点进来就是这个）
                                 * ② 注入扫描脚本，处理页面里的链接（含后续动态插入）
                                 */
                                u?.let { if (it.isNotBlank()) LinkSniffer.classify(it)?.let { k -> sniffed.getOrPut(it) { LinkSniffer.Found(it, k) } } }
                                view?.evaluateJavascript(LinkSniffer.scannerJs(), null)
                            }

                            /** 站内跳转（含单页路由 pushState）也要同步后退能力。 */
                            override fun doUpdateVisitedHistory(
                                view: WebView?,
                                u: String?,
                                isReload: Boolean,
                            ) {
                                super.doUpdateVisitedHistory(view, u, isReload)
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                /**
                                 * 2026-12-14 模块三：用户直接点 `magnet:` / `ed2k:`
                                 * 时浏览器自己打不开，也不能扔给系统去唤起别的 App。
                                 * 收进嗅探列表并提示，由用户决定推送。
                                 */
                                val kind = LinkSniffer.classify(target)
                                if (kind != null) {
                                    sniffed.getOrPut(target) { LinkSniffer.Found(target, kind) }
                                    if (kind != LinkSniffer.Kind.Share115) {
                                        android.widget.Toast.makeText(
                                            context,
                                            "已捕获${kind.label}链接，可点右下角推送",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                        return true
                                    }
                                }
                                return false
                            }

                            override fun onReceivedHttpAuthRequest(
                                view: WebView?,
                                handler: HttpAuthHandler?,
                                host: String?,
                                realm: String?,
                            ) {
                                val user = proxy?.user.orEmpty()
                                val pass = proxy?.pass.orEmpty()
                                if (handler == null) return
                                if (user.isEmpty() || authAttempts >= 2) {
                                    handler.cancel()
                                    return
                                }
                                authAttempts++
                                handler.proceed(user, pass)
                            }
                        }
                        /** 进度条走 WebChromeClient —— `onProgressChanged` 只在 chrome client 上。 */
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                super.onProgressChanged(view, newProgress)
                                progress = newProgress / 100f
                                if (newProgress >= 100) loading = false
                            }
                        }
                        webView = this
                    }
                },
            )
            /**
             * 2026-12-14 **代理就绪后才 loadUrl**（见上面的 LaunchedEffect）。
             * 不在 factory 里直接调，避免「先加载后配代理」。
             */
            LaunchedEffect(webView, proxyReady) {
                val wv = webView ?: return@LaunchedEffect
                if (!proxyReady) return@LaunchedEffect
                wv.loadUrl(currentUrl)
            }
        }
    }
}

/**
 * 2026-12-14 模块三：**嗅探列表面板**。
 *
 * 每条显示「类型 + 链接前缀 + 状态」，并给「推送」单条按钮；
 * 底部一组批量入口（全部 115 / 全部磁力与 ED2K）。
 * 所有尺寸走 `scale`，与播放器面板同一套分档，不写死 dp。
 */
@Composable
private fun SniffPanel(
    scale: Float,
    found: List<LinkSniffer.Found>,
    state: Map<String, String>,
    pushing: Boolean,
    summary: Pair<Boolean, String>?,
    onDismiss: () -> Unit,
    onPushOne: (LinkSniffer.Found) -> Unit,
    onPushAllShares: () -> Unit,
    onPushAllMagnets: () -> Unit,
) {
    val shares = found.count { it.kind == LinkSniffer.Kind.Share115 }
    val others = found.size - shares
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = (420 * scale).dp)
            .clip(RoundedCornerShape(topStart = (16 * scale).dp, topEnd = (16 * scale).dp))
            .background(iosCardColor())
            .padding(bottom = (12 * scale).dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = (16 * scale).dp,
                end = (12 * scale).dp,
                top = (14 * scale).dp,
                bottom = (8 * scale).dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "嗅探到 ${found.size} 条",
                fontSize = (16 * scale).sp,
                fontWeight = FontWeight.SemiBold,
                color = iosTextColor(),
                modifier = Modifier.weight(1f),
            )
            Text(
                "关闭",
                fontSize = (14 * scale).sp,
                color = iosBlueColor(),
                modifier = Modifier.clickable(onClick = onDismiss)
                    .padding(horizontal = (8 * scale).dp, vertical = (4 * scale).dp),
            )
        }
        Box(Modifier.fillMaxWidth().height((0.5).dp).background(iosSeparatorColor()))

        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(found, key = { it.url }) { item ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = (16 * scale).dp, vertical = (10 * scale).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${item.kind.label} · ${item.short}",
                            fontSize = (13 * scale).sp,
                            color = iosSecondaryColor(),
                            maxLines = 2,
                        )
                        state[item.url]?.let { st ->
                            Text(
                                st,
                                fontSize = (12 * scale).sp,
                                color = if (st == "已推送") Color(0xFF34C759) else iosBlueColor(),
                                modifier = Modifier.padding(top = (2 * scale).dp),
                            )
                        }
                    }
                    Text(
                        "推送",
                        fontSize = (14 * scale).sp,
                        color = if (pushing) iosSecondaryColor() else iosBlueColor(),
                        modifier = Modifier
                            .clickable(enabled = !pushing) { onPushOne(item) }
                            .padding(start = (10 * scale).dp, top = (6 * scale).dp, bottom = (6 * scale).dp),
                    )
                }
                Box(
                    Modifier.fillMaxWidth().padding(start = (16 * scale).dp)
                        .height((0.5).dp).background(iosSeparatorColor()),
                )
            }
        }

        summary?.let { (ok, msg) ->
            Text(
                msg,
                fontSize = (12 * scale).sp,
                color = if (ok) Color(0xFF34C759) else Color(0xFFFF3B30),
                modifier = Modifier.fillMaxWidth()
                    .padding(start = (16 * scale).dp, end = (16 * scale).dp, top = (6 * scale).dp),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(
                horizontal = (16 * scale).dp,
                vertical = (10 * scale).dp,
            ),
            horizontalArrangement = Arrangement.spacedBy((10 * scale).dp),
        ) {
            if (shares > 0) {
                Box(
                    Modifier.weight(1f).height((38 * scale).dp)
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(iosBlueColor())
                        .clickable(enabled = !pushing, onClick = onPushAllShares),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "推送全部 115（$shares）",
                        fontSize = (13 * scale).sp,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (others > 0) {
                Box(
                    Modifier.weight(1f).height((38 * scale).dp)
                        .clip(RoundedCornerShape((10 * scale).dp))
                        .background(iosFieldColor())
                        .clickable(enabled = !pushing, onClick = onPushAllMagnets),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "推送全部磁力/ED2K（$others）",
                        fontSize = (13 * scale).sp,
                        color = iosTextColor(),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** 代理未就绪时的阻断面板：不加载页面，给出原因与两个出口。 */
@Composable
private fun ProxyBlockedPanel(reason: String, onRetry: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "代理未就绪，已阻止直连",
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = iosTextColor(),
        )
        Text(
            reason,
            fontSize = 13.sp,
            color = iosSecondaryColor(),
            modifier = Modifier.padding(top = 10.dp),
        )
        Row(Modifier.padding(top = 16.dp)) {
            Text(
                "重试",
                fontSize = 15.sp,
                color = iosBlueColor(),
                modifier = Modifier.clickable(onClick = onRetry).padding(horizontal = 16.dp, vertical = 10.dp),
            )
            Text(
                "关闭",
                fontSize = 15.sp,
                color = iosBlueColor(),
                modifier = Modifier.clickable(onClick = onClose).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * 清掉代理覆写，把 WebView 恢复成直连。
 *
 * ★ **不能写成 suspend + `.get()`**：`DisposableEffect.onDispose` 不是协程上下文，
 *   suspend 调用直接编译不过（CI 报 "can only be called from a coroutine"）。
 *   这里只下发异步命令，不等结果 —— 清除是幂等的，晚几毫秒没有影响。
 */
private fun clearProxyOverride(executor: java.util.concurrent.Executor) {
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride(executor, Runnable { })
        }
    }
}

/**
 * 2026-12-14 内置浏览器顶栏。
 *
 * ★ `statusBarsPadding()` 不能省：工程开了 `enableEdgeToEdge()`，
 *   不加就会被系统状态栏（时间/电量/信号）压住，顶部按钮点不到。
 * ★ 三个按钮都是 48dp 热区（Material 最小可点尺寸）。
 * ★ 配色全走 iOS 语义色，浅色/深色自适应。
 */
@Composable
private fun WebTopBar(
    title: String,
    loading: Boolean,
    progress: Float,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onReload: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(iosCardColor())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", fontSize = 26.sp, fontWeight = FontWeight.Light, color = iosBlueColor())
            }
            Text(
                title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = iosTextColor(),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Box(
                Modifier.size(48.dp).clickable(onClick = onReload),
                contentAlignment = Alignment.Center,
            ) {
                Text("刷新", fontSize = 14.sp, color = iosBlueColor())
            }
            Box(
                Modifier.size(48.dp).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Text("关闭", fontSize = 14.sp, color = iosBlueColor())
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(iosSeparatorColor()))
        if (loading) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = iosBlueColor(),
                trackColor = iosSeparatorColor(),
            )
        }
    }
}
