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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import java.util.concurrent.Executors

/**
 * 2026-12-14 用户口径：**内置浏览器（MADREEL）**。
 *
 * ## 为什么用 WebView 而不是外部浏览器
 *
 * MADREEL（`m.dian115.com`）要登录才看得到内容。
 * 外部浏览器登录态与被 App 内的代理设置都对不上，等于每次重新登录。
 * 内置 WebView + 持久 Cookie 才能「登一次，以后一直用」。
 *
 * ## 代理只作用于这一页
 *
 * 硬约束：**不得影响主 App 网络链路**。
 * 这里用 `ProxyController`（只对进程内 WebView 生效），
 * 页面退出 `clearProxyOverride` 复原 —— `ApiClient` / 播放器完全不经过它。
 *
 * ## SOCKS5 为什么要本地转发
 *
 * Chromium 的代理栈能配 `socks5://host:port`，
 * 但**不支持 SOCKS5 用户名密码认证**（RFC 1929），带认证会连不上。
 * 因此「SOCKS5 + 账号密码」走本机转发：[LocalForwardProxy] 只监听 127.0.0.1，
 * 由它完成到上游的握手，WebView 只认本地这个 HTTP 代理。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MadreelWebScreen(title: String, url: String) {
    val context = LocalContext.current
    /** ★ 不能叫 settings：`WebView.settings` 同名，在 apply 块里会被遮蔽成 WebSettings。 */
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
    var notice by remember { mutableStateOf<String?>(null) }
    /** 认证次数上限 2：密码错时不再无限弹认证。 */
    var authAttempts by remember { mutableIntStateOf(0) }
    /** ProxyController 的异步回调线程（必须给一个 Executor，不能传主线程的）。 */
    val proxyExecutor = remember { Executors.newFixedThreadPool(2) }
    var localProxyPort by remember { mutableStateOf(-1) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    /**
     * SOCKS5 带认证 → 起本地转发；其它情况不需要。
     * `DisposableEffect(proxy)` 保证代理一变就停旧的、页面销毁一定停掉，
     * 不会残留监听端口或线程。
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

    /** 代理配置（或本地端口）变化时重建覆写；页面退出时清除。 */
    LaunchedEffect(proxy, localProxyPort) {
        if (proxy == null) {
            clearProxyOverride(proxyExecutor)
            return@LaunchedEffect
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            notice = "当前系统 WebView 不支持代理覆写，代理设置在本页不生效"
            return@LaunchedEffect
        }
        val target = when {
            proxy.needsLocalForwarder -> {
                if (localProxyPort <= 0) return@LaunchedEffect
                "http://127.0.0.1:$localProxyPort"
            }
            else -> proxy.cleanUrl
        }
        /**
         * 下发代理配置。
         *
         * 这个重载返回 **Unit**（不是 ListenableFuture），内部把命令交给传入的 executor 执行。
         */
        notice = runCatching {
            val config = ProxyConfig.Builder().addProxyRule(target).addDirect().build()
            /**
             * 这个重载返回 Unit（不是 Future）—— CI 实测：
             * `Initializer type mismatch: expected 'Future<Unit>', actual 'Unit'`。
             * 它内部把命令丢给传入的 executor 异步执行，所以不需要也不该 get()。
             */
            ProxyController.getInstance().setProxyOverride(config, proxyExecutor, Runnable { })
            null
        }.getOrElse { "代理设置失败：${it.message ?: it.javaClass.simpleName}" }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            runCatching { clearProxyOverride(proxyExecutor) }
            proxyExecutor.shutdownNow()
        }
    }

    BackHandler {
        val wv = webView
        if (wv != null && wv.canGoBack()) wv.goBack()
        // 不能后退时不拦：交给外层 NavHost 的返回处理回探索页。
    }

    Column(Modifier.fillMaxSize().background(iosBgColor())) {
        WebTopBar(
            title = title,
            loading = loading,
            progress = progress,
            canGoBack = webView?.canGoBack() == true,
            onBack = { webView?.let { if (it.canGoBack()) it.goBack() } },
            onClose = {
                (context as? androidx.activity.ComponentActivity)
                    ?.onBackPressedDispatcher?.onBackPressed()
            },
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
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    // 显式写 this@apply.settings：WebView.settings（WebSettings）会遮蔽外层同名变量。
                    this@apply.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                    /**
                     * Cookie：登录态全靠它。
                     * `setAcceptThirdPartyCookies(webView, true)` 必须显式开 ——
                     * 登录跳转常跨域，默认在部分 WebView 版本上是关的。
                     */
                    val self: WebView = this
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        /**
                         * 第二个参数要 **WebView 实例**。
                         * 在 CookieManager.apply{} 里 `this@apply` 是 CookieManager，
                         * 传进去就是类型不匹配（CI 实测）。用外面先存好的 self。
                         */
                        setAcceptThirdPartyCookies(self, true)
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            loading = true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            loading = false
                            /** 落盘 Cookie：只在页面完成时刷一次就够。 */
                            runCatching { CookieManager.getInstance().flush() }
                        }

                        /** http/https 一律留在内置浏览器，不交给外部应用。 */
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean = false

                        /**
                         * HTTP 代理需要认证时由 WebView 发起。
                         * 失败两次就 cancel，避免密码错时无限弹框。
                         */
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
                    /**
                     * 进度条走 WebChromeClient —— `onProgressChanged` 只在 chrome client 上，
                     * 写在 WebViewClient 里是「overrides nothing」（CI 实测）。
                     */
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            super.onProgressChanged(view, newProgress)
                            progress = newProgress / 100f
                            if (newProgress >= 100) loading = false
                        }
                    }
                    loadUrl(url)
                    webView = this
                }
            },
        )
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
 * 2026-12-14 内置浏览器顶栏：返回 + 标题 + 刷新 / 关闭，加载时下方一条进度。
 *
 * 配色全部走 iOS 语义色（`iosCardColor` / `iosTextColor` / `iosBlueColor`），
 * 浅色与「深色」自适应，不写死。
 */
@Composable
private fun WebTopBar(
    title: String,
    loading: Boolean,
    progress: Float,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onReload: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(iosCardColor())) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clickable(enabled = canGoBack, onClick = onBack),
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
                Modifier.size(40.dp).clickable(onClick = onReload),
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
