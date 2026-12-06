package xyz.etkn.mobile.ui.screens.me

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.rounded.Close
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon

/**
 * 2026-12-05（豆瓣数据源接入）**MoviePilot 配置页**。
 *
 * 界面沿用设置二级页那套 iOS 分组卡：
 * ```
 * 第一张卡：MP 地址 / API Token 两个输入框
 * 第二张卡：测试并保存 / 清空配置两个动作
 * ```
 * 说明文案照 txt 要求只有一行小字，不加多余按钮或提示。
 *
 * 只有「测试并保存」连通成功才落盘 —— 填错地址也能保存的话，
 * 探索页会显示「豆瓣」但一点就报错，用户分不清是配置错还是服务挂。
 */
@Composable
internal fun MoviePilotSettings() {
    val context = LocalContext.current
    val graph = context.graph
    val client = graph.moviePilot
    val scope = rememberCoroutineScope()
    val saved by client.config.collectAsStateWithLifecycle()

    var url by remember { mutableStateOf(saved.url) }
    var token by remember { mutableStateOf(saved.token) }
    /** 正在测试；期间按钮变灰并显示「测试中…」，防止连点。 */
    var busy by remember { mutableStateOf(false) }
    /** 测试结果提示：成功绿色、失败红色。 */
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Column(
        Modifier.fillMaxWidth(),
    ) {
        // 2026-12-06：去掉顶部 Spacer —— 其它二级设置页都以 IosGroupTitle(first=true)
        // 自带的那点上边距开场，这里多 8dp 会让标题比别的页低一截。
        IosGroupTitle("连接", first = true)
        IosGroup {
            IosInputRow("MP 地址", url, "https://... 或 http://192.168.x.x:3000", KeyboardType.Uri) { url = it }
            IosDivider()
            IosInputRow("API Token", token, "25 位 Token，对应 MP app.env 的 API_TOKEN", KeyboardType.Text) { token = it }
        }
        Text(
            "配置后探索页将显示「豆瓣」数据源；清空后自动隐藏。",
            fontSize = 13.sp,
            color = iosSecondaryColor(),
            modifier = Modifier.padding(horizontal = Etkn.space.screen + 16.dp, vertical = 8.dp),
        )
        IosGroup {
            /** 测试并保存：连通才写盘。 */
            ActionRow(
                label = if (busy) "测试中…" else "测试并保存",
                color = if (busy) iosSecondaryColor().copy(alpha = 0.5f) else Color(0xFF007AFF),
                fontWeight = FontWeight.SemiBold,
            ) {
                if (busy) return@ActionRow
                busy = true
                message = null
                scope.launch {
                    val result = client.testConnection(url, token)
                    busy = false
                    result
                        .onSuccess {
                            client.save(url, token)
                            message = true to "连接成功，已保存"
                        }
                        .onFailure { message = false to (it.userMessage().ifEmpty { "连接失败" }) }
                }
            }
            IosDivider()
            ActionRow(label = "清空配置", color = if (saved.enabled) Color(0xFFFF3B30) else iosSecondaryColor().copy(alpha = 0.5f)) {
                if (!saved.enabled) return@ActionRow
                client.clear()
                url = ""
                token = ""
                message = null
            }
        }
        message?.let { (ok, text) ->
            Text(
                text,
                fontSize = 13.sp,
                color = if (ok) Color(0xFF34C759) else Color(0xFFFF3B30),
                modifier = Modifier.padding(horizontal = Etkn.space.screen + 16.dp, vertical = 6.dp),
            )
        }
        /**
         * 当前生效状态：用户改完能一眼确认"到底存上没有"，
         * 不必回探索页试一次。
         */
        Text(
            if (saved.enabled) "当前状态：已启用（${saved.url}）" else "当前状态：未配置",
            fontSize = 13.sp,
            color = iosSecondaryColor(),
            modifier = Modifier.padding(horizontal = Etkn.space.screen + 16.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(32.dp))
    }
}

/**
 * 一行输入框（iOS 设置里的「左标题 + 右输入」）。
 *
 * 2026-12-06 **改成原生 iOS 无框表单行**。
 *
 * 上一版右侧套了一个 `#E3E3E8` 的灰底小方框 —— iOS 设置页里的输入是
 * 「标题在左、值在右，整行就在卡片底上，不额外画框」。嵌套灰框会让
 * 一行里出现两个层次（卡片底 + 输入框底），也就跟着露出安卓味。
 *
 * 现在：整行就是白底上的文字，占位符只在空值时显示，有值时右侧给一个
 * 轻量清除叉号（iOS 的习惯做法，比清空整行手打更快）。
 */
@Composable
private fun IosInputRow(
    label: String,
    value: String,
    placeholder: String,
    keyboard: KeyboardType,
    onChange: (String) -> Unit,
) {
    val ink = iosTextColor()
    val muted = iosSecondaryColor()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧标签固定最小宽度，让上下两行的输入起点对齐
        Text(
            label,
            fontSize = 16.sp,
            color = ink,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 88.dp).padding(end = 12.dp),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 15.sp, color = muted, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, color = ink),
                cursorBrush = SolidColor(Color(0xFF007AFF)),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.None),
                modifier = Modifier.fillMaxWidth().padding(end = if (value.isEmpty()) 0.dp else 24.dp),
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(20.dp)
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { onChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close, "清空",
                    tint = muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 一张卡里的动作行（整行可点，居中文字，和 iOS 的「销毁」按钮同一套视觉）。 */
@Composable
private fun ActionRow(
    label: String,
    color: Color,
    fontWeight: FontWeight = FontWeight.Normal,
    onClick: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 2026-12-06：17 → 16sp，与页内其它文字同一档；去掉了 Material 圆形水波纹
        Text(label, fontSize = 16.sp, fontWeight = fontWeight, color = color)
    }
}
