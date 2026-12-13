package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosTextColor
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
import androidx.compose.ui.window.DialogProperties

/**
 * iOS **动作表**（Action Sheet）。
 *
 * 2026-11-29（#382，待办 10）新建。用户原话：
 * ```
 * 「这个长按我的界面不是弹出来账号切换吗，这个没有改成ios」
 * ```
 *
 * ## 和 Material `DropdownMenu` 的区别
 * ```
 * Material：贴着触发点弹一张小卡、带图标、行高紧凑
 * iOS     ：屏幕底部（或居中）一整块白卡，无图标，
 *           标题在上、动作在中间、取消单独一块，行高 56dp
 * ```
 *
 * ## 这里用的形态
 * 居中白卡（不是底部弹出）—— 账号菜单只有一个动作，
 * 底部弹一整屏太夸张；居中 270dp 宽的白卡更贴近 iOS 的
 * 「Alert + 动作」折中形态，也和 App 里其他弹窗一致。
 *
 * 圆角 14dp、标题 13sp 灰、动作 17sp 黑（危险动作红 `#FF3B30`）、
 * 取消单独一条并有 hairline 分隔。
 */
data class IosAction(
    val label: String,
    /** 危险操作（删除/退出）→ 红字。 */
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
fun IosActionSheet(
    /** 顶部标题（通常是账号名/对象名），可空。 */
    title: String? = null,
    /** 副标题/说明，可空。 */
    message: String? = null,
    actions: List<IosAction>,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .width(270.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (iosDark()) Color(0xFF1C1C1E) else Color.White)
                    /** 阻断点击穿透到外层遮罩 */
                    .clickable(enabled = false) {},
            ) {
                // 标题区
                if (title != null || message != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        title?.let {
                            Text(
                                it,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = iosTextColor(),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                        message?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                it,
                                fontSize = 13.sp,
                                color = iosSecondaryColor(),
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8)))
                }

                // 动作列表
                actions.forEachIndexed { i, action ->
                    if (i > 0) {
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8)))
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                action.onClick()
                            }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        Text(
                            action.label,
                            fontSize = 17.sp,
                            color = if (action.destructive) Color(0xFFFF3B30) else Color(0xFF007AFF),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
