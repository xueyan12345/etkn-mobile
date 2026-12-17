package xyz.etkn.mobile.ui.screens.connect

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.etkn.mobile.R
import xyz.etkn.mobile.data.model.ServerIdentity
import xyz.etkn.mobile.data.session.SavedAccount
import xyz.etkn.mobile.data.session.StoredSessions
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.EtknLoading
import xyz.etkn.mobile.ui.screens.me.IosGroup
import xyz.etkn.mobile.ui.screens.me.IosGroupTitle

/**
 * 2026-12-01（#APP-ICON）**登录页从 Material 迁到 iOS 分组样式**。
 *
 * 背景：App 全站（我的 / 设置 / 发现）早已统一成 iOS `insetGrouped` 语言
 * （[IosGroup] + [iosBgColor()]），只有这个登录页还是老样子——
 * Material 的 `OutlinedTextField`（大描边框）+ 实心 `Button` + 顶部一层
 * 主题色发光渐变。用户截图指出「这个登录的界面还是原的老界面」。
 *
 * 现在改成和设置页同一套：
 * · 背景 #F2F2F7（iOS grouped background）
 * · 白色 22dp 圆角分组卡片，行内 56dp 高
 * · 输入框不用描边框，改成 iOS 的「小标签 + 大字输入」内嵌行
 * · 提交按钮是卡片里的蓝色文字行（#007AFF），不是实心色块
 *
 * 逻辑一行没动：服务器解析 / 已存账号切换 / 登录 / 忘记账号，
 * 全部沿用原来的回调，只换了皮。
 */

// ── iOS 系统色 ──
//
// 2026-12-13 这三个颜色改成 `@Composable get()` 属性：
// 原来是顶层 `private val = iosBlueColor()`，而 iosBlueColor() 本身是
// @Composable —— 顶层属性初始化不在 Compose 上下文里，编译直接报
// 「@Composable invocations can only happen from the context of a @Composable function」。
// 改成 getter 后，每次读取都在 Composable 调用点求值，深浅主题都能跟上。
private val IosBlue: Color @Composable get() = iosBlueColor()
private val IosText: Color @Composable get() = iosTextColor()
private val IosLabel = Color(0xFF8A8A8E)
private val IosPlaceholder = Color(0xFFC7C7CC)
private val IosSeparator: Color @Composable get() = iosSeparatorColor()
private val IosRed = Color(0xFFFF3B30)
private val IosDisabled = Color(0xFFC7C7CC)

private sealed interface Step {
    data object Server : Step
    data class Login(val server: ServerIdentity, val username: String = "", val lanUrl: String? = null) : Step
}

@Composable
fun ConnectScreen(onDone: (() -> Unit)? = null, onCancel: (() -> Unit)? = null) {
    val graph = LocalContext.current.graph
    val stored by graph.sessions.accounts.collectAsStateWithLifecycle(initialValue = StoredSessions())
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Server) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(iosBgColor())) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (onCancel != null) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    IconButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = IosBlue)
                    }
                }
            }

            // ── 品牌头 ──
            Spacer(Modifier.height(12.dp))
            Image(
                painter = painterResource(R.drawable.ic_launcher_plain),
                contentDescription = null,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(19.dp)),
            )
            Spacer(Modifier.height(14.dp))
            Text("OSM", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = IosText)
            Spacer(Modifier.height(4.dp))
            Text(
                when (val s = step) {
                    Step.Server -> "连接到你的媒体服务器"
                    is Step.Login -> s.server.name
                },
                fontSize = 15.sp,
                color = IosLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 32.dp),
            )

            Spacer(Modifier.height(28.dp))

            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "connect-step",
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            ) { current ->
                when (current) {
                    Step.Server -> ServerStep(
                        initial = stored.lastServer.orEmpty(),
                        initialLan = stored.lastLanServer.orEmpty(),
                        accounts = stored.accounts,
                        busy = busy,
                        error = error,
                        onSubmit = { address, lanAddress ->
                            busy = true; error = null
                            scope.launch {
                                val cleanLan = lanAddress.trim().takeIf { it.isNotEmpty() }
                                runCatching { graph.sessions.resolveServer(address) }
                                    .onSuccess { step = Step.Login(it, lanUrl = cleanLan) }
                                    .onFailure { error = it.message ?: "连接失败" }
                                busy = false
                            }
                        },
                        onAccount = { account ->
                            busy = true; error = null
                            scope.launch {
                                val ok = runCatching { graph.sessions.switchTo(account) }.getOrDefault(false)
                                if (ok) onDone?.invoke()
                                else step = Step.Login(
                                    ServerIdentity(account.serverUrl, account.serverName, account.serverId),
                                    account.userName,
                                    lanUrl = account.lanServerUrl,
                                )
                                busy = false
                            }
                        },
                        onForget = { account -> scope.launch { graph.sessions.forget(account) } },
                    )
                    is Step.Login -> LoginStep(
                        server = current.server,
                        initialUser = current.username,
                        busy = busy,
                        error = error,
                        onBack = { error = null; step = Step.Server },
                        onSubmit = { user, password ->
                            busy = true; error = null
                            scope.launch {
                                runCatching { graph.sessions.login(current.server, user, password, current.lanUrl) }
                                    .onSuccess { onDone?.invoke() }
                                    .onFailure { error = it.message ?: "登录失败" }
                                busy = false
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ServerStep(
    initial: String,
    initialLan: String,
    accounts: List<SavedAccount>,
    busy: Boolean,
    error: String?,
    onSubmit: (String, String) -> Unit,
    onAccount: (SavedAccount) -> Unit,
    onForget: (SavedAccount) -> Unit,
) {
    var address by rememberSaveable(initial) { mutableStateOf(initial) }
    var lanAddress by rememberSaveable(initialLan) { mutableStateOf(initialLan) }
    Column {
        if (accounts.isNotEmpty()) {
            IosGroupTitle("已保存的账号", first = true)
            IosGroup {
                accounts.forEachIndexed { index, account ->
                    AccountRow(
                        account = account,
                        enabled = !busy,
                        isLast = index == accounts.lastIndex,
                        onClick = { onAccount(account) },
                        onForget = { onForget(account) },
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }
        IosGroupTitle("服务器", first = accounts.isEmpty())
        IosGroup {
            IosFieldRow(
                label = "地址",
                value = address,
                onValueChange = { address = it },
                placeholder = "https://your-domain.com",
                enabled = !busy,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            )
            IosFieldRow(
                label = "内网地址",
                value = lanAddress,
                onValueChange = { lanAddress = it },
                placeholder = "可选，如 http://192.168.1.10:8097",
                enabled = !busy,
                isLast = true,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                onImeAction = { if (address.isNotBlank()) onSubmit(address, lanAddress) },
            )
        }
        if (error != null) {
            Text(
                error,
                fontSize = 13.sp,
                color = IosRed,
                modifier = Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 8.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        IosGroup {
            IosButtonRow(
                label = "连接",
                enabled = address.isNotBlank(),
                busy = busy,
                onClick = { onSubmit(address, lanAddress) },
            )
        }
    }
}

@Composable
private fun AccountRow(
    account: SavedAccount,
    enabled: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    onForget: () -> Unit,
) {
    // 2026-12-13 drawBehind 里不能读 @Composable 属性，先取好。
    val separatorColor = IosSeparator
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            /**
             * 2026-12-13 drawBehind 的 lambda 不是 @Composable，
             * 里面不能读 @Composable 属性 IosSeparator，先在外面取。
             */
            .drawBehind {
                if (isLast) return@drawBehind
                val y = size.height - 0.5.dp.toPx()
                drawLine(
                    color = separatorColor,
                    start = Offset(16.dp.toPx() + 34.dp.toPx() + 12.dp.toPx(), y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.5.dp.toPx(),
                )
            }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(IosBlue),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Person, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(
                account.userName,
                fontSize = 17.sp,
                color = IosText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                account.serverName + if (account.sealedToken == null) " · 需要密码" else "",
                fontSize = 12.sp,
                color = IosLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onForget, enabled = enabled) {
            Icon(Icons.Rounded.Close, "移除", tint = IosLabel, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun LoginStep(
    server: ServerIdentity,
    initialUser: String,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var user by rememberSaveable(server.id) { mutableStateOf(initialUser) }
    var password by rememberSaveable(server.id) { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }

    Column {
        IosGroupTitle("登录到 " + server.name, first = true)
        IosGroup {
            IosFieldRow(
                label = "用户名",
                value = user,
                onValueChange = { user = it },
                enabled = !busy,
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
            )
            IosFieldRow(
                label = "密码",
                value = password,
                onValueChange = { password = it },
                enabled = !busy,
                isLast = true,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
                onImeAction = { if (user.isNotBlank()) onSubmit(user, password) },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            if (visible) "隐藏密码" else "显示密码",
                            tint = IosLabel,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
            )
        }
        if (error != null) {
            Text(
                error,
                fontSize = 13.sp,
                color = IosRed,
                modifier = Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 8.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        IosGroup {
            IosButtonRow(
                label = "登录",
                enabled = user.isNotBlank(),
                busy = busy,
                onClick = { onSubmit(user, password) },
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth()) {
            Text(
                "换个服务器",
                fontSize = 15.sp,
                color = IosBlue,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !busy, onClick = onBack)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * iOS 内嵌输入行：小灰标签在上、17sp 大字输入在下。
 * 没有描边框 —— 边框是 Material 语言，和设置页的白色卡片不搭。
 */
@Composable
private fun IosFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    enabled: Boolean = true,
    isError: Boolean = false,
    isLast: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    // 2026-12-13 drawBehind 的 lambda 不是 @Composable，分隔线色先取好。
    val separatorColor = IosSeparator
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                if (isLast) return@drawBehind
                val y = size.height - 0.5.dp.toPx()
                drawLine(
                    color = separatorColor,
                    start = Offset(16.dp.toPx(), y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.5.dp.toPx(),
                )
            }
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Text(label, fontSize = 12.sp, color = if (isError) IosRed else IosLabel)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        placeholder,
                        fontSize = 17.sp,
                        color = IosPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 17.sp, color = IosText),
                    cursorBrush = SolidColor(IosBlue),
                    visualTransformation = visualTransformation,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                    keyboardActions = KeyboardActions(
                        onNext = { onImeAction() },
                        onGo = { onImeAction() },
                        onDone = { onImeAction() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(4.dp))
                trailing()
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

/** iOS 风格的提交行：白卡片里居中一行蓝字，禁用时变灰。 */
@Composable
private fun IosButtonRow(label: String, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(54.dp)
            .clickable(enabled = enabled && !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            EtknLoading(Modifier.size(24.dp), size = 5.dp, tint = IosBlue)
        } else {
            Text(
                label,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) IosBlue else IosDisabled,
            )
        }
    }
}
