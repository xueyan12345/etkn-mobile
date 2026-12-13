package xyz.etkn.mobile.ui.screens.me

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.etkn.mobile.data.diagnostics.Diagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 播放器日志面板 —— 2026-11-29（#263/#264）**改成 iOS 底部面板**。
 *
 * ## 用户两条要求
 *
 * ```
 * 「这个也是老安卓风」
 * 「把这个保存播放日志提到关于的里边，就是不点播放日志就能看到
 *   这个保存播放日志的这个按钮……把这个按钮放外边」
 * ```
 *
 * ## 本版
 *
 * ```
 * · 「保存播放日志」开关已搬到「关于」页 —— 这里删掉（逻辑也一起搬走）
 * · 面板换成 iOS sheet：白底 + 顶部 16dp 圆角 + 拖拽条 + 标题居中
 * · 文件行：文件名 15sp + 灰色 13sp（大小 · 时间），右侧蓝色下载图标
 * · 「完成」「清空日志」改成 iOS 纯文字按钮（不填色）
 * ```
 *
 * 逻辑一行没改：`Diagnostics.sessionFiles/exportFile/clear` 全部原样调用。
 */
@Composable
fun PlayerLogsScreen(
    onDismiss: () -> Unit,
    graph: xyz.etkn.mobile.AppGraph,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var exporting by remember { mutableStateOf<File?>(null) }

    fun refresh() {
        scope.launch {
            files = withContext(Dispatchers.IO) { Diagnostics.sessionFiles(context) }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        val file = exporting
        if (target != null && file != null) scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Diagnostics.exportFile(context, target, file) } }
            Toast.makeText(context, if (result.isSuccess) "日志已导出" else "导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0x4D000000)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(iosCardColor())
                    .padding(bottom = 8.dp),
            ) {
                // 拖拽条
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.width(36.dp).height(5.dp)
                            .clip(RoundedCornerShape(3.dp)).background(Color(0xFFD1D1D6)),
                    )
                }
                // 标题行：左「清空日志」/ 中「播放器日志」/ 右「完成」
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "清空日志",
                        fontSize = 15.sp,
                        color = if (files.isEmpty()) Color(0xFFB0B0B5) else Color(0xFFFF3B30),
                        modifier = Modifier.clickable(enabled = files.isNotEmpty()) {
                            scope.launch {
                                withContext(Dispatchers.IO) { Diagnostics.clear(context) }
                                refresh()
                                Toast.makeText(context, "已清空", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "播放器日志",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = iosTextColor(),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "完成",
                        fontSize = 15.sp,
                        color = iosBlueColor(),
                        modifier = Modifier.clickable(onClick = onDismiss),
                    )
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(iosSeparatorColor()))

                if (files.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        Text("暂无日志文件", fontSize = 15.sp, color = Color(0xFF8A8A8E))
                    }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(files, key = { it.absolutePath }) { file ->
                            LogFileRow(file) { exporting = file; save.launch(file.name) }
                            Box(
                                Modifier.fillMaxWidth().padding(start = 16.dp)
                                    .height(0.5.dp).background(iosSeparatorColor()),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogFileRow(file: File, onExport: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(onClick = onExport)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                file.name,
                fontSize = 15.sp,
                color = iosTextColor(),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${fmtSize(file.length())} · ${fmtTime(file.lastModified())}",
                fontSize = 13.sp,
                color = Color(0xFF8A8A8E),
            )
        }
        Icon(
            Icons.Rounded.Download, "导出",
            tint = iosBlueColor(),
            modifier = Modifier.size(22.dp),
        )
    }
}

private fun fmtSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun fmtTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(ms))
