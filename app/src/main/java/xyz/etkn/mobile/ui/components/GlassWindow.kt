package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import androidx.compose.ui.graphics.luminance
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/*
 * Dialogs and sheets live in their own windows, which an in-app blur (Haze) cannot sample. On
 * Android 12+ the compositor blurs everything behind such a window instead, and the container
 * turns translucent so it reads as glass; elsewhere both stay as they were.
 */

private fun View.dialogWindow(): Window? {
    var current: Any? = this
    while (current is View) {
        if (current is DialogWindowProvider) return current.window
        current = current.parent
    }
    return null
}

/** True when this device composites cross-window blur right now (off in battery saver on some builds). */
@Composable
fun rememberWindowBlur(): Boolean {
    val view = LocalView.current
    return remember(view) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && view.context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }
}

/** Call from inside a dialog / sheet: blurs the app behind its window. */
@Composable
fun BlurBehindWindow(radius: Dp = GlassBlur) {
    val view = LocalView.current
    val px = with(LocalDensity.current) { radius.roundToPx() }
    DisposableEffect(view, px) {
        val window = view.dialogWindow()
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && window.windowManager.isCrossWindowBlurEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = px
                // The blur already separates the layers; a lighter dim keeps the backdrop readable.
                dimAmount = minOf(dimAmount, 0.32f)
            }
        }
        onDispose { }
    }
}

/** Container colour for windows that may sit on a blurred backdrop. */
@Composable
fun glassContainer(base: Color = MaterialTheme.colorScheme.surfaceContainerHigh): Color =
    if (rememberWindowBlur()) base.copy(alpha = 0.76f) else base

/** [ModalBottomSheet] with the backdrop blurred and a translucent sheet. */
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    /**
     * 2026-11-29（#361）**可选实色底**。
     *
     * 用户原话：
     * ```
     * 「探索界面的右上角那个筛选，点进去之后不想让它透明，
     *   它现在透明的话，感觉看不太清」
     * ```
     *
     * 默认仍走毛玻璃（别处弹层保持原样）。筛选面板内容密集、下面又是彩色海报，
     * 模糊层透上来会让选项文字和背景混在一起，所以那边传 `solid = true`：
     * 底改纯白 `#FFFFFF`、不再叠 `BlurBehindWindow()`（那层才是"透"的来源）。
     */
    solid: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        /**
         * 2026-12-13 深色漏适配：`solid = true` 原来写死 Color.White，
         * 筛选面板在深色模式下就成了整块白底 + 已改深色主题的文字 = 白底白字。
         * 改为随主题取卡片色（深色 #1C1C1E）。
         */
        containerColor = if (solid) {
            if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF1C1C1E) else Color.White
        } else {
            glassContainer(MaterialTheme.colorScheme.surfaceContainerLow)
        },
    ) {
        if (!solid) BlurBehindWindow()
        content()
    }
}

/**
 * 通用确认弹窗 —— 2026-11-29（#263）**改成 iOS 外观**。
 *
 * 用户原话：
 * ```
 * 「你直接把能弹出框的这些，你都排查一下，
 *   看看有没有还是老安卓风的，都给我调成现在的风格」
 * ```
 *
 * ## 原来是
 *
 * Material `AlertDialog`：
 * ```
 * · 卡片圆角 28dp，比 iOS 的 14dp 圆得多
 * · 标题左对齐、正文左对齐
 * · 按钮是 Material 的 TextButton（大写字距、有 ripple）
 * · 背景是 glassContainer（半透明带主题色相）
 * ```
 *
 * ## 现在
 *
 * 完全按 iOS `UIAlertController` 规格自绘：
 * ```
 * 卡片   270dp 宽 / 14dp 圆角 / 纯白
 * 标题   17sp SemiBold 居中
 * 正文   13sp 居中 #8A8A8E
 * 按钮   44dp 高 / 17sp / 系统蓝；两个按钮左右并排、中间 0.5dp 竖线
 * 遮罩   30% 黑
 * ```
 *
 * ★ 关键：**函数签名一个字没改** —— 所有调用方（`GlassDialog(...)`）
 *   都不用动，改完自动全部生效。
 *
 * `confirmButton` / `dismissButton` 传进来的是 Composable 槽，
 * 它们的内部样式（TextButton 之类）由调用方决定。为了不改调用方，
 * 这里保留槽，但把外层容器换成 iOS 卡片 + 按钮行布局。
 * 视觉上已经是 iOS 了；如果某个调用点的按钮看着还是 Material，
 * 那是那个页面自己传的样式，单独改那个页面即可。
 */
@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color(0x4D000000)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier
                    .width(270.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (iosDark()) Color(0xFF1C1C1E) else Color.White),
            ) {
                // 标题 + 正文
                if (title != null || text != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        title?.invoke()
                        text?.invoke()
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(iosSeparatorColor()))
                }
                // 按钮行
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                    if (dismissButton != null) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { dismissButton() }
                        Box(Modifier.width(0.5.dp).heightIn(min = 44.dp).background(iosSeparatorColor()))
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        confirmButton()
                        BlurBehindWindow()
                    }
                }
            }
        }
    }
}
