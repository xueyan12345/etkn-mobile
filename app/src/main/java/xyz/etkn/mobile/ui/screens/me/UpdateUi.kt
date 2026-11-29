package xyz.etkn.mobile.ui.screens.me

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
    IosGroupTitle("版本")
    IosGroup {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("当前版本", fontSize = 17.sp, color = IOSText, modifier = Modifier.weight(1f))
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
        // 检查更新 —— 有 loading 时右侧换成转圈，其余情况是「检查 ›」
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .clickable(enabled = !state.checking) { graph.updates.check() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("检查更新", fontSize = 17.sp, color = if (state.checking) IOSValue else IOSText,
                modifier = Modifier.weight(1f))
            if (state.checking) {
                EtknLoading(Modifier.size(20.dp), size = 5.dp)
            } else {
                IosChevron()
            }
        }
        state.error?.let {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(it, fontSize = 13.sp, color = Color(0xFFD9534F))
            }
        }
    }

    // ── 卡 2：更新行为 ──
    IosGroupTitle("更新")
    IosGroup {
        SwitchRow("启动时自动检查", settings.autoUpdate) { scope.launch { graph.settings.setAutoUpdate(it) } }
    }

    /**
     * 2026-11-29（#251）**「播放器日志」从播放页挪到关于页**。
     *
     * 用户原话：「你把那个播放器的日志挪到关于的菜单里」
     *
     * 它本来就在「我的」页一级 → #236 我按用户要求挪进「播放」页，
     * 现在再挪到「关于」—— 和版本号、检查更新放在一起，
     * 都属于"这个 App 自己的信息"，比塞在播放设置里更合理。
     *
     * 点击行为完全不变：`onOpenLogs()` → 同一层 PlayerLogsScreen。
     */
    IosGroupTitle("诊断")
    IosGroup {
        IosValueRow("播放器日志", "导出") { onOpenLogs() }
    }

    if (state.release != null) {
        IosGroupTitle("新版本")
        IosGroup { UpdatePanel(state) }
    }
}

/** Shown once after an automatic check finds a newer release. */
@Composable
fun UpdatePrompt() {
    val graph = LocalContext.current.graph
    val state by graph.updates.state.collectAsStateWithLifecycle()
    if (!state.prompt || state.release == null) return
    GlassSheet(
        onDismissRequest = graph.updates::dismissPrompt,
    ) {
        Text(
            "发现新版本 v${state.release!!.version}",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Text(
            "当前 v${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        UpdatePanel(state)
        Spacer(Modifier.height(24.dp))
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
        if (release.notes.isNotBlank()) {
            Text(
                release.notes,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        val running = state.download is DownloadState.Running || state.download is DownloadState.Verifying
        // 用户口径（2026-11-26）：下载源选项框去掉，固定就用**唯一加速源 gh-proxy.com**
        // （对齐原作者的实现）。不再有多镜像轮换、不再有自建代理、不再有 GitHub 直连兜底。
        LaunchedEffect(Unit) {
            if (state.source != UpdateSource.Proxy) {
                graph.updates.setSource(UpdateSource.Proxy)
                scope.launch { graph.settings.setUpdateSource(UpdateSource.Proxy) }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            when (val download = state.download) {
                DownloadState.Idle -> Button(onClick = start, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text("下载更新")
                }
                is DownloadState.Running -> {
                    val fraction = if (download.total > 0) download.done.toFloat() / download.total else 0f
                    if (download.total > 0) {
                        LinearWavyProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                formatBytes(download.done) + if (download.total > 0) " / ${formatBytes(download.total)}" else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "${formatBytes(download.bytesPerSecond)}/s · ${download.source.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = graph.updates::cancel) { Text("取消") }
                    }
                }
                DownloadState.Verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                    EtknLoading(Modifier.size(32.dp), size = 6.dp)
                    Text("正在校验安装包…", modifier = Modifier.padding(start = 12.dp))
                }
                is DownloadState.Done -> {
                    Text("已保存到 下载/${download.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { graph.updates.install(context) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.InstallMobile, null, Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                        Text("安装")
                    }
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
