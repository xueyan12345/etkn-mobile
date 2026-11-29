package xyz.etkn.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.Spacer

/**
 * iOS 风格弹窗组件（2026-11-29，#263）。
 *
 * ## 为什么
 *
 * 用户原话：
 * ```
 * 「主题这个菜单选项也是老安卓风，你这样，你直接把能弹出框的这些，
 *   你都排查一下，看看有没有还是老安卓风的，都给我调成现在的风格」
 * 「退出登录的界面还是老安卓风」
 * 「有更新的时候弹出那个窗，也是老安卓风，也需要改一下」
 * 「这个也是老安卓风」（播放器日志）
 * ```
 *
 * 现在 App 里的弹窗种类很杂：Material `AlertDialog`、`Dialog` + 自绘、
 * 底部 `ModalBottomSheet`… 每种视觉都不一样，而且都是 Material 那套
 * （圆角 28dp、标题左对齐、按钮填色）。
 *
 * ## iOS 的规格（UIAlertController / 系统 sheet）
 *
 * ```
 * 居中卡片      宽 270dp、圆角 14dp、白底
 * 内边距        上下 20dp / 左右 16dp
 * 标题          17sp SemiBold 居中、黑色
 * 正文          13sp 居中、灰色 #8A8A8E
 * 分割线        0.5dp #E5E5EA，横贯整宽
 * 按钮          44dp 高、17sp、蓝色 #007AFF；
 *               危险操作用红色 #FF3B30；
 *               两个按钮时左右并排、中间一条竖线
 * 遮罩          30% 黑，点遮罩关闭
 * ```
 *
 * ## 用法
 *
 * ```kotlin
 * IosAlertDialog(
 *     title = "退出登录？",
 *     message = "将退出 xy 在 ETKN 上的登录",
 *     confirmText = "退出",
 *     destructive = true,
 *     onConfirm = { ... },
 *     onDismiss = { ... },
 * )
 * ```
 */

/** iOS 里遮罩层的颜色：30% 黑。 */
private val IosScrim = Color(0x4D000000)
private val IosBlue = Color(0xFF007AFF)
private val IosRed = Color(0xFFFF3B30)
private val IosSeparator = Color(0xFFE5E5EA)
private val IosCardWhite = Color(0xFFFFFFFF)
private val IosTitleText = Color(0xFF000000)
private val IosBodyText = Color(0xFF8A8A8E)

/**
 * iOS 确认弹窗（一个或两个按钮）。
 *
 * @param title         标题（17sp SemiBold 居中）
 * @param message       正文（13sp 居中灰字），可空
 * @param confirmText   主按钮文字
 * @param dismissText   次按钮文字；传 null 表示只有主按钮
 * @param destructive   主按钮是否用红色（删除/退出这类危险操作）
 * @param onConfirm     点主按钮
 * @param onDismiss     点次按钮或遮罩
 */
@Composable
fun IosAlertDialog(
    title: String,
    message: String? = null,
    confirmText: String,
    dismissText: String? = "取消",
    destructive: Boolean = false,
    /**
     * 2026-11-29（#374）**确认按钮是否可点**。
     *
     * 下载选集弹窗在"一集都没选"时要禁用确认，原来这个组件不能表达。
     * 禁用时文字变浅灰（iOS 惯例）。
     */
    confirmEnabled: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /**
     * #374：**可选的正文区**（放在标题下方、按钮上方）。
     *
     * 给下载选集这种"标题 + 一长串复选项"的场景用 ——
     * 原来这个组件只有纯文字 message，装不下列表。
     * 内容宽度跟着弹窗（270dp），高度由内容自己决定，超出的在内部滚。
     */
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(270.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(IosCardWhite),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ── 标题 + 正文 ──
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = IosTitleText,
                    textAlign = TextAlign.Center,
                )
                if (!message.isNullOrBlank()) {
                    Text(
                        message,
                        fontSize = 13.sp,
                        color = IosBodyText,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            // #374：可选正文区（列表等），放在按钮上方
            content?.let {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Column(content = it)
                }
                Spacer(Modifier.height(8.dp))
            }
            // ── 按钮区 ──
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(IosSeparator))
            Row(Modifier.fillMaxWidth().height(44.dp)) {
                if (dismissText != null) {
                    IosDialogButton(
                        text = dismissText,
                        color = IosBlue,
                        weight = 1f,
                        onClick = onDismiss,
                    )
                    Box(Modifier.width(0.5.dp).height(44.dp).background(IosSeparator))
                }
                IosDialogButton(
                    text = confirmText,
                    color = if (!confirmEnabled) Color(0xFFC7C7CC)
                            else if (destructive) IosRed else IosBlue,
                    weight = 1f,
                    bold = !destructive && dismissText == null,
                    enabled = confirmEnabled,
                    onClick = onConfirm,
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.IosDialogButton(
    text: String,
    color: Color,
    weight: Float,
    bold: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .weight(weight)
            .heightIn(min = 44.dp)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 17.sp,
            color = color,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/**
 * iOS 风格的选择弹窗（UIActionSheet 样式）。
 *
 * 用于「主题选择」这类**单选项**列表：标题 + 若干选项 + 取消按钮。
 * 每个选项 44dp 高，选中项右侧一个蓝色 ✓。
 *
 * 和 [IosAlertDialog] 的区别：这个是"选一个"，那个是"确认/取消"。
 */
@Composable
fun IosChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(270.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(IosCardWhite),
        ) {
            // 标题
            Text(
                title,
                fontSize = 13.sp,
                color = IosBodyText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(IosSeparator))
            options.forEachIndexed { index, option ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .clickable { onPick(index) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        option,
                        fontSize = 17.sp,
                        color = IosTitleText,
                        modifier = Modifier.weight(1f),
                    )
                    if (index == selectedIndex) {
                        Text(
                            "✓",
                            fontSize = 19.sp,
                            color = IosBlue,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (index < options.lastIndex) {
                    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(IosSeparator))
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(IosSeparator))
            // 取消
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Text("取消", fontSize = 17.sp, color = IosBlue, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * iOS 风格的底部弹出面板（sheet）卡片容器。
 *
 * 用于播放器日志这类内容较多的面板：
 * ```
 * 顶部一条 36×5 的拖拽条（灰色圆角）
 * 标题 17sp SemiBold 居中
 * 内容区
 * ```
 * 外框是白底 + 顶部 16dp 圆角。
 */
@Composable
fun IosSheetCard(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(IosCardWhite),
    ) {
        // 拖拽条
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFD1D1D6)))
        }
        // 标题
        Text(
            title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = IosTitleText,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
        )
        content()
    }
}
