package xyz.etkn.mobile.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.session.SavedAccount
import xyz.etkn.mobile.ui.actions.PopupChoice
import xyz.etkn.mobile.ui.actions.rememberPopupAnchor
import xyz.etkn.mobile.ui.components.glass
import xyz.etkn.mobile.ui.theme.Etkn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.nav.AccountsRoute
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.sp

/**
 * Floating glass dock of the tab pager: a bar along the bottom, or a slim column at the side of
 * wide windows ([vertical]). The selected tab sits in one tonal pill that follows the pager.
 *
 * Tap a tab, or slide a finger along the dock: the pill and the pages follow the finger, and on
 * release they settle on the nearest tab (a flick goes on to the next one). Between two tabs the
 * pill stretches along the dock and slims across it, so it reads as one drop moving over.
 */
@Composable
internal fun Dock(
    tabs: List<TopLevel>,
    current: TopLevel?,
    nav: AppNav,
    pager: PagerState,
    vertical: Boolean,
    modifier: Modifier = Modifier,
    /** 用户口径（2026-11-22）：长按「我的」快捷切号所需数据与动作。 */
    storedAccounts: List<SavedAccount> = emptyList(),
    activeAccountKey: String? = null,
    onSwitchAccount: suspend (SavedAccount) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val pillShape = Corner.inPanel(6.dp)
    val last = (tabs.size - 1).coerceAtLeast(0).toFloat()
    val position = { (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, last) }
    var held by remember { mutableStateOf(false) }
    // 2026-11-29（#249）视频里的回弹很克制：1.03（上一版 1.06 太大）
    val lift by animateFloatAsState(if (held) 1.03f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "dockLift")
    val frame = if (vertical) Modifier.width(Etkn.space.sideDock) else Modifier.fillMaxWidth().height(68.dp)
    BoxWithConstraints(modifier.then(frame).glass(Corner.panel, elevation = 14.dp).padding(6.dp)) {
        val slot: Dp = if (vertical) SIDE_SLOT else maxWidth / tabs.size.coerceAtLeast(1)
        val slotPx = with(LocalDensity.current) { slot.toPx() }
        // 用户口径（2026-11-23）：禁止滑动底栏切换标签，只能点图标。
        // 之前 HorizontalPager 的 userScrollEnabled=false 只禁了页面本体，
        // 滑动底栏这条手势还在走 pager.dispatchRawDelta → 照样能换页。这里彻底去掉。
        val gestures = Modifier
        /**
         * 2026-11-29（#249）**恢复滑动胶囊，按参考视频规格**。
         *
         * #242 我把这块整个删了，理由写「iOS 标签栏没有色块」——
         * 用户发来参考视频后确认：**参考 App 恰恰有，而且做得很讲究**。
         * 原话：
         * ```
         * 「你就看底部的 Dock 栏就行，你看看他那个呼吸感看看他那个玻璃动画，
         *   没切换之前就是黑色图标感觉特别好看，切过去之后变成了那种蓝色，
         *   然后下边的字也挺大，咱们下边的字现在有点小」
         * ```
         *
         * 视频里量到的规格：
         * ```
         * 未选中图标/文字   近黑 #1C1C1E（不是灰）
         * 选中图标/文字     系统蓝 #007AFF
         * 选中胶囊底        极淡中性灰（6% 黑），不是蓝色
         * 胶囊行为          跟着选中项平滑滑动，有轻微拉伸回弹
         * 文字              高度约为图标的 55%
         * ```
         * 上一版那块是 12% 黑（0x1F）—— 太重，看着发灰。
         */
        if (current != null) {
            Box(
                Modifier.graphicsLayer {
                    val at = position()
                    val stretch = sin(PI * abs(at - floor(at))).toFloat()
                    val along = lift * (1f + 0.12f * stretch)
                    val across = lift * (1f - 0.04f * stretch)
                    transformOrigin = TransformOrigin.Center
                    if (vertical) {
                        translationY = slotPx * at
                        scaleY = along
                        scaleX = across
                    } else {
                        translationX = slotPx * at
                        scaleX = along
                        scaleY = across
                    }
                }
                    .then(if (vertical) Modifier.size(Etkn.space.sideDock - 12.dp, slot) else Modifier.width(slot).fillMaxHeight())
                    .padding(3.dp)
                    // 6% 黑：视频里那颗胶囊比白底深一点点，极淡
                    .background(Color(0x0F000000), pillShape),
            )
        }

        /**
         * 2026-11-29（#242）**删掉随页面滑动的选中胶囊**。
         *
         * 用户原话：「底部的Dock栏是不是没改」。
         *
         * 之前（v1.24.x）只把这块的颜色从 `secondaryContainer`（跟着主题变）
         * 改成了固定灰 —— 但**形态还是安卓那套**：一块 12% 黑的圆角方块
         * 在图标后面滑来滑去，还会随手指拉伸（scaleX/scaleY 动画）。
         *
         * iOS 的标签栏完全没有这东西：
         * ```
         * · 整条是半透明毛玻璃横条，无边框
         * · 选中的 tab 只是「图标+文字变蓝」
         * · 没有任何色块、没有滑动方块、没有形变
         * ```
         * 现在按 iOS 来：整条 glass 保持，去掉选中块和 `lift` 拉伸动画。
         * 选中反馈完全靠 tint 变色（见下方 items 里的 animateColorAsState）。
         */
        val items: @Composable (Modifier) -> Unit = { itemModifier ->
            tabs.forEach { tab ->
                val active = tab == current
                /**
                 * 2026-11-29（#242）**选中色改成固定 iOS 蓝**。
                 *
                 * 原来是 `onSecondaryContainer` / `onSurfaceVariant` —— 都是
                 * Material 语义色，会随 scheme 变。iOS 标签栏的选中态就是
                 * systemBlue（#007AFF），未选中是 systemGray（#8E8E93）。
                 */
                val tint by animateColorAsState(
                    // 未选中是近黑不是灰 —— 视频里量到的、用户也说「黑色图标特别好看」
                    if (active) androidx.compose.ui.graphics.Color(0xFF007AFF)
                    else androidx.compose.ui.graphics.Color(0xFF1C1C1E),
                    label = "dockTint",
                )
                // 用户口径（2026-11-22）：长按底栏「我的」弹快捷切号浮层（不跳页，就地切）。
                // 用户口径（2026-11-23）：账号管理整个搬到这里 ——「我的」页里那个
                // 「切换账号」模块已删除。浮层底部固定加一项「管理账号 / 添加账号」，
                // 进去就是原来的账号页（AccountsRoute）。单账号时也要能长按进去添加。
                val accountMenu = if (tab == TopLevel.Me) rememberPopupAnchor() else null
                val onLongClickTab: (() -> Unit)? = if (accountMenu != null) {
                    {
                        accountMenu.open(
                            buildList {
                                storedAccounts.forEach { acc ->
                                    add(
                                        PopupChoice(
                                            label = acc.userName,
                                            icon = Icons.Rounded.Person,
                                            /**
                                             * 用户口径（2026-11-23）：这个快捷切号浮层里的两个小人，
                                             * 换成各账号在 ETKN 服务器上设置的头像。
                                             * 「管理账号 / 添加」进去那一页本来就是头像，不用动。
                                             */
                                            avatarUrl = runCatching {
                                                xyz.etkn.mobile.data.api.ImageUrls(acc.serverUrl, acc.userId)
                                                    .user(acc.userId, acc.imageTag, 72)
                                            }.getOrNull(),
                                            selected = acc.key == activeAccountKey,
                                            trailing = if (acc.sealedToken == null) Icons.Rounded.Lock else null,
                                            onClick = { scope.launch { runCatching { onSwitchAccount(acc) } } },
                                        ),
                                    )
                                }
                                add(
                                    PopupChoice(
                                        label = "管理账号 / 添加",
                                        icon = Icons.Rounded.ManageAccounts,
                                        onClick = { nav.to(AccountsRoute) },
                                    ),
                                )
                            },
                        )
                    }
                } else null
                Column(
                    itemModifier.then(accountMenu?.modifier ?: Modifier)
                        .clip(pillShape)
                        .combinedClickable(
                            role = Role.Tab,
                            onClickLabel = tab.label,
                            onLongClickLabel = if (onLongClickTab != null) "切换账号" else null,
                            onLongClick = onLongClickTab,
                            onClick = { nav.top(tab) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    /**
                     * 2026-11-29（#242）**图标与文字按 iOS 标签栏规格**。
                     *
                     * iOS：图标 25pt、文字 10pt、两者间距 2pt，
                     * 选中/未选中字重一致（只变色不改粗细）——
                     * 原来是 labelMedium + SemiBold，字重会跳，视觉上"抖"。
                     */
                    Icon(
                        if (active) tab.selectedIcon else tab.icon, null,
                        tint = tint,
                        modifier = Modifier.size(25.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        tab.label, color = tint, maxLines = 1,
                        // 视频里文字高度约图标的 55%；25dp 图标 → 约 12sp
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        if (vertical) {
            Column(gestures.selectableGroup()) { items(Modifier.size(Etkn.space.sideDock - 12.dp, slot)) }
        } else {
            Row(gestures.fillMaxSize().selectableGroup()) { items(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

private val SIDE_SLOT = 64.dp

/** px/s past which a released slide goes on to the next tab. */
private const val FLICK = 600f
