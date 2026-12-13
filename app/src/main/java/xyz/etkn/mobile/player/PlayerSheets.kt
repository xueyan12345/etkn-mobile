package xyz.etkn.mobile.player

import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.scrollBy
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.etkn.mobile.data.cast.CastDevice
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.CardShape
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.components.px
import xyz.etkn.mobile.ui.screens.me.DanmakuControls
import java.util.Locale
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import xyz.etkn.mobile.data.model.MediaSource
import xyz.etkn.mobile.data.model.MediaStream
import xyz.etkn.mobile.ui.components.EtknLoading
import androidx.compose.foundation.lazy.itemsIndexed
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.RoundedCornerShape
import xyz.etkn.mobile.data.settings.DanmakuStyle
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.math.abs
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import xyz.etkn.mobile.ui.components.IosAlertDialog

/** 2026-12-05（在线字幕）面板内的交互蓝，与 iOS 链接色一致。 */
private val IosBlue = Color(0xFF0A84FF)

@Composable
internal fun PlayerSheet(
    sheet: Sheet,
    ui: VideoUi,
    session: VideoSession,
    onSheet: (Sheet) -> Unit,
    onDismiss: () -> Unit,
    /** 用户口径（2026-11-22）：横竖屏切换挪到「三点」菜单最上方。 */
    onRotate: () -> Unit = {},
    portrait: Boolean = false,
) {
    /**
     * 用户口径（2026-11-26）：不再需要 rotated 参数。
     * 面板由 PlayerScreen 直接渲染在「已旋转的画布」内部，
     * 画布坐标系等于用户看到的画面坐标系，方向自动正确。
     */
    // 2026-12-05（在线字幕）：字幕面板内的「列表 / 在线搜索」视图切换状态。
    var searchOpen by remember { mutableStateOf(false) }
    PlayerSidePanel(onDismiss) {
        when (sheet) {
            /**
             * 用户口径（#96/#98/#99）**三行固定不动，点任一行都在它下面浮出小菜单**。
             *
             * 三行：视频（画质/版本）/ 音频（音轨）/ 字幕。
             * 每行有选项就能点开，没选项就不显示箭头、点不动。
             * 浮层不是插进布局里，而是用 offset 叠在那一行下沿覆盖下层 ——
             * 三行的位置永远不动（第一版我做成了布局内展开，被指「整个三行跳起来」）。
             */
            /**
             * 用户口径（2026-11-28，#218）**点「音轨」就只给音轨选项**。
             *
             * 我在此之前把这里换成了 `AvSettingsPanel`（视频/音频/字幕三行一起），
             * 注释里还编了「用户点字幕按钮直接落在这一页，三行结构一致」——
             * 用户根本没提过这个要求，是我想当然改的。
             *
             * 用户原话：
             * 「右下角这俩图标打开是把详情页那三个媒体信息给弹出来了，
             *   原始版本不是这样的，点开字幕就是字幕的选项，点开音频就是音频的选项」
             *
             * 现在恢复：只列音轨。
             */
            Sheet.Audio -> OptionList(
                title = "音轨",
                options = ui.audio.map { it.label to it.selected },
            ) { i -> session.selectTrack(ui.audio[i]) }
            /**
             * 用户口径（2026-11-28，#218）**点「字幕」就只给字幕选项**（同 #218 音轨那条）。
             *
             * 字幕偏移是字幕专属功能，保留在顶部；下面只列字幕轨道。
             *
             * 2026-12-05（在线字幕）：顶部再加一个入口，进去是纯本地的多源字幕搜索。
             */
            Sheet.Subtitle -> Column {
                if (searchOpen) {
                    OnlineSubtitleSearch(
                        ui = ui,
                        session = session,
                        onBack = { searchOpen = false },
                        onLoaded = { onDismiss() },
                    )
                } else {
                    SubtitleSearchEntry { searchOpen = true }
                    /**
                     * 2026-12-05（字幕偏移 / 大小 / 位置）**字幕开着就给这三组控件**。
                     *
                     * 原来的偏移行只在「MPV + 服务端字幕带 offsetKey」时出现，
                     * 所以 Exo 内核和本机下载的字幕都没有调偏移的入口，用户找不到。
                     * 现在统一按「字幕是否开启」显示，内核差异由 VideoSession 内部消化。
                     */
                    if (ui.textEnabled) {
                        ui.subtitleOffset?.let { SubtitleOffsetRow(it, session) }
                        /** 2026-12-05：分组标题右侧放「恢复默认」，只在动过之后出现，避免常驻一个可点文字。 */
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("字幕显示", color = PanelMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (abs(ui.subtitleScale - 1.0f) > 0.02f || ui.subtitleBottomPct != 5) {
                                Text(
                                    "恢复默认",
                                    color = IosBlue,
                                    fontSize = 13.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { session.setSubtitleStyle(1.0f, 5) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        PanelSliderRow(
                            label = "字幕大小",
                            value = ui.subtitleScale,
                            valueText = "%.1f×".format(ui.subtitleScale),
                            min = 0.6f,
                            max = 1.8f,
                            onChange = { session.setSubtitleStyle(it, ui.subtitleBottomPct) },
                        )
                        PanelSliderRow(
                            label = "字幕位置",
                            value = ui.subtitleBottomPct.toFloat(),
                            valueText = "距底 ${ui.subtitleBottomPct}%",
                            min = 0f,
                            max = 35f,
                            showDivider = false,
                            onChange = { session.setSubtitleStyle(ui.subtitleScale, it.roundToInt()) },
                        )
                    }
                    OptionList(
                        title = "字幕",
                        options = listOf("关闭" to !ui.textEnabled) +
                            ui.text.map { it.label to (ui.textEnabled && it.selected) },
                    ) { i ->
                        if (i == 0) session.disableSubtitles() else session.selectTrack(ui.text[i - 1])
                    }
                }
            }
            Sheet.Speed -> OptionList("播放速度", Speeds.map { "${it}×" to (it == ui.speed) }) { i -> session.setSpeed(Speeds[i]); onDismiss() }
            Sheet.Versions -> OptionList("版本", ui.sources.mapIndexed { i, s -> s.name.ifEmpty { s.slotLabel } to (i == ui.sourceIndex) }) { i ->
                session.selectSource(i); onDismiss()
            }
            Sheet.Sleep -> OptionList("定时关闭", listOf("关闭" to (ui.sleep == null)) + SleepTimer.entries.map { it.label to (it == ui.sleep) }) { i ->
                session.setSleepTimer(SleepTimer.entries.getOrNull(i - 1))
                onDismiss()
            }
            Sheet.Cast -> CastSheet(ui, session, onDismiss)
            Sheet.Episodes -> EpisodeSheet(ui, session, onDismiss)
            Sheet.Danmaku -> DanmakuSheet(session)
            Sheet.None -> Unit
        }
    }
}

/**
 * **弹幕面板改成 iOS 风格**（2026-11-30）。
 *
 * 用户原话：「我又发现了五个界面没有改成ios风格」「都是播放界面」
 *
 * ## 为什么不再复用设置页的 DanmakuControls
 * 那个是**设置页**用的（白底浅色、iOS 浅色控件）——
 * 拿到播放器的深色面板里，白底开关和滑块会直接顶在暗色上，颜色对不上。
 * 所以这里用播放器自己的深色版控件，字段和取值范围跟设置页**完全一致**，
 * 只是换了色板。两边共用 [DanmakuStyle] 数据结构，改一边的默认值两边都生效。
 */
@Composable
private fun DanmakuSheet(session: VideoSession) {
    val style by session.danmakuStyle.collectAsStateWithLifecycle()
    PanelGroupTitle("弹幕")
    Column(Modifier.verticalScroll(rememberScrollState())) {
        PanelSwitchRow("显示弹幕", style.enabled) { session.setDanmakuStyle(style.copy(enabled = it)) }
        PanelSwitchRow("跟随主题", style.themeColor, showDivider = false) {
            session.setDanmakuStyle(style.copy(themeColor = it))
        }

        PanelGroupGap()
        PanelGroupTitle("样式")
        PanelSliderRow(
            label = "行数",
            value = style.rows.toFloat(),
            valueText = style.rows.toString(),
            min = DanmakuStyle.Rows.first.toFloat(),
            max = DanmakuStyle.Rows.last.toFloat(),
            onChange = { session.setDanmakuStyle(style.copy(rows = it.roundToInt().coerceIn(DanmakuStyle.Rows.first, DanmakuStyle.Rows.last))) },
        )

        PanelSliderRow(
            label = "密度",
            value = style.density.toFloat(),
            valueText = "${style.density}%",
            min = DanmakuStyle.Density.first.toFloat(),
            max = DanmakuStyle.Density.last.toFloat(),
            onChange = { session.setDanmakuStyle(style.copy(density = it.roundToInt().coerceIn(DanmakuStyle.Density.first, DanmakuStyle.Density.last))) },
        )

        PanelSliderRow(
            label = "字号",
            value = style.fontSize.toFloat(),
            valueText = style.fontSize.toString(),
            min = DanmakuStyle.FontSize.first.toFloat(),
            max = DanmakuStyle.FontSize.last.toFloat(),
            onChange = { session.setDanmakuStyle(style.copy(fontSize = it.roundToInt().coerceIn(DanmakuStyle.FontSize.first, DanmakuStyle.FontSize.last))) },
        )

        PanelSliderRow(
            label = "不透明度",
            value = style.opacity.toFloat(),
            valueText = "${style.opacity}%",
            min = DanmakuStyle.Opacity.first.toFloat(),
            max = DanmakuStyle.Opacity.last.toFloat(),
            onChange = { session.setDanmakuStyle(style.copy(opacity = it.roundToInt().coerceIn(DanmakuStyle.Opacity.first, DanmakuStyle.Opacity.last))) },
        )

        PanelSliderRow(
            label = "速度",
            value = style.speed,
            valueText = "${(style.speed * 100).roundToInt() / 100f}×",
            min = DanmakuStyle.Speed.start,
            max = DanmakuStyle.Speed.endInclusive,
            showDivider = false,
            onChange = { session.setDanmakuStyle(style.copy(speed = it)) },
        )
    }
}

/** Shift the shown subtitle in 0.1 s / 0.5 s steps; 保存 makes it this version's calibration everywhere. */
/**
 * **字幕偏移行改成 iOS 风格**（2026-11-30）。
 *
 * 用户原话：「我又发现了五个界面没有改成ios风格」「都是播放界面」
 *
 * ## 原来（Material）
 * ```
 * 四个 FilledTonalButton 胶囊排一排  ← 最典型的安卓观感
 * 还原 / 保存 两个 TextButton（大写、带 ripple）
 * ```
 * ## 现在（iOS）
 * ```
 * 行尾灰色数值（+0.5 秒）
 * 四个分段步进器：白字、极淡白底、10dp 圆角，等宽铺满
 * 还原 / 保存：iOS 的蓝色文字按钮，右对齐
 * ```
 */
@Composable
private fun SubtitleOffsetRow(offset: SubtitleOffset, session: VideoSession) {
    Column(Modifier.fillMaxWidth()) {
        /**
         * 2026-12-05（手动输入秒数）**差 10~30 秒时靠 +0.5 点太累**。
         *
         * 右侧数值胶囊改成可点：显示 `+0.0 秒 · ✎`，点开就是输入框，
         * 预填当前秒数、支持正负号与小数，另配 5 个快捷芯片。
         */
        var manualInput by remember { mutableStateOf(false) }
        PanelRow(
            label = "字幕偏移",
            showDivider = false,
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { manualInput = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        "%+.1f 秒".format(Locale.ROOT, offset.ms / 1000f),
                        color = if (offset.ms == offset.saved) PanelMuted else PanelAccent,
                        fontSize = 16.sp,
                    )
                    Text(
                        " · ✎",
                        color = PanelAccent,
                        fontSize = 14.sp,
                    )
                }
            },
        )
        if (manualInput) {
            ManualOffsetDialog(
                startMs = offset.ms,
                onDismiss = { manualInput = false },
                onConfirm = { ms ->
                    session.setSubtitleOffset(ms)
                    manualInput = false
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(-500, -100, 100, 500).forEach { step ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .background(Color(0x1FFFFFFF), RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { session.shiftSubtitles(step) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "%+.1f".format(Locale.ROOT, step / 1000f),
                        color = PanelText,
                        fontSize = 15.sp,
                    )
                }
            }
        }
        if (offset.ms != offset.saved) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    "还原",
                    color = PanelAccent,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clickable { session.shiftSubtitles(offset.saved - offset.ms) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Text(
                    "保存",
                    color = PanelAccent,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clickable { session.saveSubtitleOffset() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp)
                .height(0.5.dp)
                .background(PanelHairline),
        )
    }
}


/** 三点菜单的一行：图标 + 文字 +（可选）右侧状态值。 */
@Composable
private fun MoreMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    // 用户口径（2026-11-23）：照参考图实测比例
    //   行高 = 面板宽 24.5%（约 60dp）· 图标 = 面板宽 8.6%（约 24dp）
    //   左内边距 = 面板宽 3.9%（约 16dp）· 行尾值右内边距约 8dp · 无分隔线
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Text(
            label,
            color = Color.White,
            fontSize = 18.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (!trailing.isNullOrEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, color = Color.White.copy(alpha = 0.55f), fontSize = 15.sp, maxLines = 1)
        }
    }
}

@Composable
private fun MenuDivider() {
    // 用户口径（2026-11-23）：照参考图，菜单行之间不画分隔线，靠留白分隔。
}


/** DLNA renderers on the Wi-Fi; picking one hands the title over at the current position. */
@Composable
private fun CastSheet(ui: VideoUi, session: VideoSession, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    var devices by remember { mutableStateOf<List<CastDevice>?>(null) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        devices = null
        devices = runCatching { graph.cast.discover() }.getOrDefault(emptyList())
    }
    PanelGroupTitle("投屏")
    ui.castingTo?.let { name ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("正在投屏到 $name", color = PanelAccent, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(
                "停止",
                color = PanelAccent,
                fontSize = 16.sp,
                modifier = Modifier
                    .clickable { session.stopCast(); onDismiss() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
    when (val found = devices) {
        null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { EtknLoading() }
        else -> {
            if (found.isEmpty()) {
                Text("没有找到投屏设备", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
            }
            OptionList("可用设备", found.map { it.name to (it.name == ui.castingTo) }) { index ->
                session.castTo(found[index])
                onDismiss()
            }
            Text(
                "重新搜索",
                color = PanelAccent,
                fontSize = 16.sp,
                modifier = Modifier
                    .clickable { round++ }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * **选项列表改成 iOS 风格**（2026-11-30）。
 *
 * 用户原话：「我又发现了五个界面没有改成ios风格」「都是播放界面」
 *
 * ## 原来（Material）
 * ```
 * 标题  titleLarge（20sp 大字）
 * 行    圆角块 + secondaryContainer 选中底 + Material 勾
 * 列表  外面套 12dp 横向 padding，行是「一堆胶囊块」
 * ```
 * ## 现在（iOS 单选列表）
 * ```
 * 标题  13sp 灰字，缩进 16dp
 * 行    通栏、44dp 高、选中行极淡白底 + 右侧蓝色勾
 * 分隔  左侧留 16dp 的 hairline（iOS 惯例：线不顶到左边）
 * 间距  行与行贴合，不搞圆角块
 * ```
 */
@Composable
private fun OptionList(title: String, options: List<Pair<String, Boolean>>, onSelect: (Int) -> Unit) {
    PanelGroupTitle(title)
    if (options.isEmpty()) {
        Text(
            "没有可选项",
            color = PanelMuted,
            fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        return
    }
    LazyColumn(
        state = rememberLazyListState(options.indexOfFirst { it.second }.coerceAtLeast(0)),
    ) {
        itemsIndexed(options) { index, (label, selected) ->
            PanelRow(
                label = label,
                selected = selected,
                showDivider = index != options.lastIndex,
                onClick = { onSelect(index) },
            )
        }
    }
}

@Composable
private fun EpisodeSheet(ui: VideoUi, session: VideoSession, onDismiss: () -> Unit) {
    val current = ui.item ?: return
    val seriesId = current.seriesId ?: return
    val graph = LocalContext.current.graph
    /**
     * 用户口径（2026-11-26）**修「选集菜单打开定位不到当前集」**。
     *
     * 根因：原来固定 `start = 0, limit = 200` —— 只拉前 200 集。
     * 《蜡笔小新》有 1200+ 集，当前播到 1265，列表里根本没有它，
     * 所以 `indexOfFirst { it.id == current.id }` 返回 -1 → 定位到第 0 条。
     * 用户在截图里看到停在 1075-1081，就是「只加载了前 200 条」的后果。
     *
     * 修法：用服务端的 `AnchorId` 以当前集为锚点请求，
     * 拿到的是「当前集前后各若干集」，当前集一定在结果里，定位就准了。
     */
    /**
     * 用户口径（2026-11-26）**修「播放器选集只能看到当前集和后面的集，前面的看不到」**。
     *
     * 上一版为了「能定位到当前集」，用了服务端的 `AnchorId` 以当前集为锚点请求。
     * 但那个参数返回的是「从当前集开始往后」的一段 ——
     * 当前集之前的集根本不在列表里，所以无论怎么往上滑都看不到前面的集。
     * 用户看到的正是：第 29 集打开，列表从 29 开始，28 及以前全没有。
     *
     * 现在改成**取整季**（和详情页同一套做法）：
     *  · 一次请求拿全这一季，前面后面的集都在
     *  · 当前集只是「滚到那个位置」，不再影响列表内容
     *  · 和详情页保持一致，两边行为也就不会互相矛盾
     */
    var episodes by remember(current.seasonId, current.id) { mutableStateOf<List<Item>?>(null) }
    LaunchedEffect(current.seasonId, current.id) {
        /**
         * 用户口径（2026-11-26）**服务端单页硬上限 80 条**（实测传 100/2000 都只返 80），
         * 所以这里必须按 StartIndex 翻完整季，否则长剧（蜡笔小新 2377 集）
         * 只能看到前 80 集，当前集之前的集全都看不到。
         */
        /**
         * 注意：`runCatching` 的 lambda 不是 suspend 作用域，
         * 里面不能直接用 coroutineScope / async（编译会报
         * "Cannot infer type" / "'async' can not be called without the corresponding coroutine scope"）。
         * 所以外层用 try/catch，并发放在 suspend 的 coroutineScope 里。
         */
        episodes = try {
            val first = graph.api.episodePage(seriesId, current.seasonId, start = 0, limit = EPISODE_PAGE)
            val total = maxOf(first.total, first.items.size)
            val restStarts = (first.items.size until total step EPISODE_PAGE).toList()
            val rest: List<List<Item>> = if (restStarts.isEmpty()) {
                emptyList()
            } else {
                coroutineScope {
                    restStarts.map { start ->
                        async {
                            runCatching {
                                graph.api.episodePage(seriesId, current.seasonId, start = start, limit = EPISODE_PAGE).items
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll()
                }
            }
            (listOf(first.items) + rest)
                .filter { page -> page.isNotEmpty() }
                .sortedBy { page -> page.firstOrNull()?.indexNumber ?: Int.MAX_VALUE }
                .flatten()
                .let { all ->
                    val seen = HashSet<String>(all.size)
                    all.filter { seen.add(it.id) }
                }
        } catch (error: Exception) {
            emptyList()
        }
    }
    PanelGroupTitle(current.seasonName ?: "选集")
    val list = episodes
    if (list == null) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { EtknLoading() }
        return
    }
    val urls = images()
    /**
     * 用户口径（2026-11-26）：当前集不要顶在第 0 条，往上留几条，
     * 这样「当前集 + 它上面几集 + 下面几集」都能一眼看到。
     */
    val currentIndex = list.indexOfFirst { it.id == current.id }
    val listState = rememberLazyListState(
        (currentIndex - 3).coerceAtLeast(0),
    )
    /**
     * 2026-12-13 **当前播放集必须居中，且每次打开面板都要重新定位**。
     *
     * 修的问题（用户原话）：
     *  「当前正在播放 S1E23 时，点击右下角『选集』，列表停留在 20、21、22，
     *    正在播放的第 23 集掉在可视区域下方未显示」
     *
     * 两个根因：
     * ```text
     * ① rememberLazyListState 的初值只在**首次组合**时生效。
     *    同页切集（PlayerActivity 不重建）后面板再打开，状态早已 remember 住，
     *    初值被忽略 → 停在切集前那次的位置。
     * ② 原来的定位是 (currentIndex - 3)，即「当前集上方露 3 条」，
     *    是贴顶留白，不是居中。
     * ```
     *
     * 现在：面板每次打开（`open=true`）或当前集变化时，都重新计算一次，
     * 滚动到「当前集位于列表容器垂直正中」的偏移量。
     * 行高按最坏情况取「缩略图 96dp×9/16 + 上下 padding 16dp + 标题两行」≈ 96dp，
     * 用它算居中项数；实际行高不一时误差由 scrollBy 二次校正吃掉。
     */
    val rowHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }
    LaunchedEffect(current.id, list.size) {
        val index = list.indexOfFirst { it.id == current.id }
        if (index < 0) return@LaunchedEffect
        /**
         * 视口高度要等第一帧布局才有值。这里用 snapshotFlow 等它变正数，
         * 直接读一次拿到 0 就 return 的话，面板刚打开那次永远不居中。
         */
        val viewport = androidx.compose.runtime.snapshotFlow { listState.layoutInfo.viewportSize.height }
            .first { it > 0 }
        listState.scrollToItem(index)
        // 让目标条目的中心落在容器中心：滚到它之后回退「半个视口减半行高」。
        val centerOffset = (viewport / 2f - rowHeightPx / 2f).toInt()
        if (centerOffset > 0) listState.scrollBy(-centerOffset.toFloat())
    }
    /**
     * 用户口径（2026-11-26）：`Modifier.weight(1f)` 让列表在面板高度上限内
     * 占满剩余空间。不加 weight 时 LazyColumn 在「按内容包裹」的父容器里
     * 会被量成刚好装下全部内容，滚动与惯性都会失效（OPPO 平板上表现为只能一格格扒）。
     */
    /**
     * 用户口径（2026-11-26）：这里不能写 `Modifier.weight(1f)`
     * —— EpisodeSheet 不在 ColumnScope 里，weight 不可用（编译报 Unresolved reference）。
     * 面板本身已经用 `heightIn(max = 画布高 88%)` 给了高度上限，
     * 列表用 fillMaxSize 就会填满这个上限，从而恢复滚动与惯性。
     */
    /**
     * **选集列表改成 iOS 风格**（2026-11-30）。
     *
     * 用户原话：「我又发现了五个界面没有改成ios风格」「都是播放界面」
     *
     * ## 原来（Material）
     * ```
     * 每集是一个圆角块（clip(CardShape) + secondaryContainer 选中底）
     * 块与块之间 6dp 间距，整体像一列卡片
     * 已观看标记用 primary 色的勾（颜色跟主题走）
     * ```
     * ## 现在（iOS 列表）
     * ```
     * 通栏行、无圆角块、行间一条左缩进 hairline
     * 当前集：极淡白底 + 集号与标题变白、右侧蓝色勾
     * 已观看：右侧灰色小勾（区别于「正在播」的蓝勾）
     * ```
     * 缩略图尺寸、行内布局、点击行为一律不动。
     */
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(list, key = { _, e -> e.id }) { index, episode ->
            val selected = episode.id == current.id
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) PanelRowSelected else Color.Transparent)
                        .clickable { session.playEpisode(episode); onDismiss() }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(
                        urls.primary(episode, 240.dp.px()),
                        Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)),
                        episode.name, placeholder = Icons.Rounded.Movie,
                    )
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            listOfNotNull(episode.indexNumber?.let { "$it." }, episode.name).joinToString(" "),
                            color = if (selected) PanelText else PanelText.copy(alpha = 0.92f),
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        episode.overview?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it,
                                fontSize = 12.sp,
                                color = PanelMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    when {
                        selected -> Icon(Icons.Rounded.Check, "正在播放", tint = PanelAccent, modifier = Modifier.size(20.dp))
                        episode.userData.played -> Icon(Icons.Rounded.Check, "已观看", tint = PanelMuted, modifier = Modifier.size(18.dp))
                    }
                }
                if (index != list.lastIndex) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp)
                            .height(0.5.dp)
                            .background(PanelHairline),
                    )
                }
            }
        }
    }
}

/**
 * 用户口径（2026-11-26）：服务端 EpisodePage 单页硬上限是 80 条
 * （实测 Limit 传 100/200/500/2000 都只返 80），所以按 80 翻页。
 */
private const val EPISODE_PAGE = 80


/**
 * 用户口径（#96）**把 MediaSource 描述成参考图那种「4K HDR10 HEVC」**。
 *
 * 参考图第一行主文本就是这个格式：分辨率 + HDR + 编码。
 * 缺哪个就跳过哪个，不硬凑。
 */
internal fun describeQuality(source: MediaSource): String {
    val v = source.video
    val parts = mutableListOf<String>()
    /** 分辨率：优先用宽高判档，其次用服务端给的 height。 */
    val h = v?.height ?: 0
    val w = v?.width ?: 0
    parts += when {
        h >= 2000 || w >= 3500 -> "4K"
        h >= 1400 || w >= 2500 -> "2K"
        h >= 1000 || w >= 1800 -> "1080P"
        h >= 700 -> "720P"
        h > 0 -> "${h}P"
        else -> source.name.ifBlank { "视频" }
    }
    /** HDR：MediaStream 里有 videoRange / 颜色传输字段。 */
    val range = v?.videoRange.orEmpty()
    if (range.contains("HDR", true) || range.contains("PQ", true) || range.contains("HLG", true)) {
        parts += range.uppercase()
    }
    /** 编码：codec 里通常带 hevc / h264 / av1。 */
    val codec = v?.codec.orEmpty()
    parts += when {
        codec.contains("hevc", true) || codec.contains("h265", true) -> "HEVC"
        codec.contains("av1", true) -> "AV1"
        codec.contains("h264", true) || codec.contains("avc", true) -> "H.264"
        else -> codec.substringBefore('.').uppercase().takeIf { it.isNotBlank() } ?: ""
    }
    return parts.filter { it.isNotBlank() }.joinToString(" ")
}

/** 副标题：码率 / 文件大小，参考图是「3.6 GB / 13.1 Mbps」。 */
internal fun describeBitrate(source: MediaSource): String? {
    val out = mutableListOf<String>()
    if (source.size > 0) {
        val gb = source.size / 1024.0 / 1024 / 1024
        out += if (gb >= 1) String.format("%.1f GB", gb) else String.format("%.0f MB", source.size / 1024.0 / 1024)
    }
    if (source.bitrate > 0) out += String.format("%.1f Mbps", source.bitrate / 1_000_000.0)
    return out.joinToString(" / ").ifBlank { null }
}

/** 音轨副文本：编码 + 声道，参考图是「DDP5.1」。 */
internal fun describeAudioSub(track: MediaStream): String? {
    val codec = track.codec.orEmpty()
    val ch = track.channels ?: 0
    val c = when {
        codec.contains("eac3", true) || codec.contains("ddp", true) -> "DDP"
        codec.contains("ac3", true) -> "AC3"
        codec.contains("truehd", true) -> "TrueHD"
        codec.contains("dts", true) -> "DTS"
        codec.contains("aac", true) -> "AAC"
        else -> codec.substringBefore('.').uppercase().takeIf { it.isNotBlank() } ?: ""
    }
    val layout = when (ch) {
        8 -> "7.1"
        6 -> "5.1"
        2 -> "stereo"
        1 -> "mono"
        else -> ""
    }
    return (c + layout).ifBlank { null }
}

// ---------------------------------------------------------------------------
// 2026-12-05（在线字幕）播放器字幕面板内的「搜索在线字幕」入口与结果视图。
//
// 两个免 Key 的公开源（迅雷 / SubtitleCat），全部在本机完成，不经服务端。
// 关键一点：字幕的时长必须跟视频对得上，否则整片时间轴漂移，
// 所以每条结果都标出「与当前视频时长差几秒」，并按差值从小到大排。
// ---------------------------------------------------------------------------

/** 列表顶部的入口行，iOS 风格：左侧蓝字 + 右侧箭头。 */
@Composable
private fun SubtitleSearchEntry(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "搜索在线字幕",
            color = IosBlue,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text("迅雷 / SubtitleCat / A4K / Zimuku", color = PanelMuted, fontSize = 11.sp)
    }
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.12f)))
}

/**
 * 在线搜索视图。
 *
 * 流程：输关键词 → 并发打两个源 → 每条算「与视频时长差」→ 按时差排序 →
 * 点一条下载 → 解析字幕真实末尾时间二次校正 → 挂到当前播放。
 */
@Composable
private fun OnlineSubtitleSearch(
    ui: VideoUi,
    session: VideoSession,
    onBack: () -> Unit,
    onLoaded: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    val itemId = ui.item?.id.orEmpty()

    /** 2026-12-05：同详情页，AV 片名里能抽到番号就只搜番号。 */
    val defaultQuery = remember(itemId) {
        SubtitleSearch.buildDefaultQuery(
            seriesName = ui.item?.seriesName,
            title = ui.item?.name,
            episodeCode = ui.item?.episodeCode,
        )
    }
    var query by remember { mutableStateOf(defaultQuery) }
    var busy by remember { mutableStateOf(false) }
    var loadingItem by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<OnlineSubtitle>>(emptyList()) }
    val videoMs = session.currentDurationMs()

    fun fmt(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }

    Column(Modifier.fillMaxWidth()) {
        // 顶栏：返回 + 标题 + 视频时长
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = Color.White,
                modifier = Modifier.size(22.dp).clip(RoundedCornerShape(11.dp))
                    .clickable(onClick = onBack).padding(2.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text("搜索在线字幕", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            if (videoMs > 0) Text("视频时长 ${fmt(videoMs)}", color = PanelMuted, fontSize = 12.sp)
        }

        // 输入行
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f).height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text("输入番号或片名", color = PanelMuted, fontSize = 14.sp)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = Color.White),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.height(38.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (busy || query.isBlank()) Color.White.copy(alpha = 0.12f) else IosBlue)
                    .clickable(enabled = !busy && query.isNotBlank()) {
                        busy = true
                        error = null
                        results = emptyList()
                        scope.launch {
                            /**
                             * 2026-12-05（搜索提速）**流式收集**：
                             * 哪家先返回就先上屏，后面的继续往下追加，不再等最慢那家。
                             */
                            var got = 0
                            SubtitleSearch.searchStream(graph.http.external, query).collect { list ->
                                got = list.size
                                results = list.sortedBy {
                                    it.durationMs?.let { d -> abs(d - videoMs) } ?: Long.MAX_VALUE
                                }
                            }
                            if (got == 0) error = "四个源都没搜到，换个关键词试试"
                            busy = false
                        }
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    EtknLoading(size = 6.dp, tint = Color.White)
                } else {
                    Text("搜索", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        error?.let {
            Text(it, color = PanelMuted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }

        // 结果列表
        if (results.isEmpty() && !busy) {
            Text(
                "视频里没有字幕时可以从这里找一条挂上。\n搜来的字幕会存到本机，下次播放自动带出来。",
                color = PanelMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(results, key = { it.id }) { sub ->
                    val (_, label) = SubtitleSearch.matchScoreLabel(sub.durationMs, videoMs)
                    val precise = label.startsWith("时长精准")
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = loadingItem == null) {
                                    if (loadingItem != null) return@clickable
                                    loadingItem = sub.id
                                    scope.launch {
                                        val ok = downloadAndAttach(context, graph.http.external, sub, session, itemId, videoMs)
                                        loadingItem = null
                                        if (ok) {
                                            /**
                                             * 2026-12-05：下载成功就直接收起搜索页 + 整个字幕面板。
                                             * 用户要的是「点一下就出字幕」，不是再手动挑一次。
                                             * 这时候字幕已经由 attachLocalSubtitle 应用并重开播放源了。
                                             */
                                            onBack()
                                            onLoaded()
                                        } else {
                                            error = "下载失败，换一条试试"
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    sub.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "${sub.source} · ${sub.format} · ${sub.language}",
                                    color = PanelMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            if (loadingItem == sub.id) {
                                EtknLoading(size = 5.dp, tint = Color.White)
                            } else {
                                Text(
                                    label,
                                    color = if (precise) Color(0xFF30D158) else PanelMuted,
                                    fontSize = 12.sp,
                                    fontWeight = if (precise) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.10f)))
                    }
                }
            }
        }
    }
}

/**
 * 下载一条字幕并挂上去。
 *
 * 返回 true 表示真的挂上了。中途任何一步失败都返回 false，不抛给界面。
 * 下载后会重新读一遍文件末尾时间，用它和视频时长做第二次核对 ——
 * 源里标的 duration 不一定准（迅雷给的是上传者填的，不是文件真实长度）。
 */
private suspend fun downloadAndAttach(
    context: android.content.Context,
    client: okhttp3.OkHttpClient,
    sub: OnlineSubtitle,
    session: VideoSession,
    itemId: String,
    videoMs: Long,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        // SubtitleCat / A4K / Zimuku 都是「详情页再取直链」，迅雷直接给文件地址
        val url = when {
            sub.source == "SubtitleCat" && sub.detailUrl != null ->
                SubtitleSearch.resolveCatDownloadUrl(client, sub.detailUrl) ?: return@runCatching false
            else -> sub.downloadUrl
        }
        val referer = when (sub.source) {
            "SubtitleCat" -> "https://www.subtitlecat.com/"
            "A4K" -> "https://www.a4k.net/"
            "Zimuku" -> "https://srtku.com/"
            else -> null
        }
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .apply { if (referer != null) header("Referer", referer) }
            .build()
        var bytes = client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@runCatching false
            r.body?.bytes() ?: return@runCatching false
        }
        if (bytes.isEmpty()) return@runCatching false
        var text = String(bytes, Charsets.UTF_8)
        // 下回来是 HTML（错误页 / 详情页）就不是字幕
        if (text.trimStart().startsWith("<")) return@runCatching false

        val dir = SubtitleSearch.localSubDir(context, itemId)
        var ext = sub.format.lowercase().ifEmpty { "srt" }

        // 2026-12-05：字幕站常打包成 zip，解出里面真正那一份
        if (SubtitleSearch.looksLikeZip(bytes) || ext == "zip") {
            val picked = SubtitleSearch.extractSubtitleFromZip(bytes) ?: return@runCatching false
            bytes = picked.first
            ext = picked.second
            text = String(bytes, Charsets.UTF_8)
        }

        val safeName = sub.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60).ifBlank { "subtitle" }
        val file = File(dir, "$safeName.$ext")
        file.writeBytes(bytes)

        val realMs = SubtitleSearch.parseSubtitleDurationMs(text)
        val hint = if (realMs != null && videoMs > 0) {
            val diff = ((realMs - videoMs) / 1000L).toInt()
            "末尾差 ${if (diff >= 0) "+$diff" else "$diff"}s"
        } else {
            null
        }
        withContext(Dispatchers.Main) { session.attachLocalSubtitle(file, hint) }
        true
    }.getOrDefault(false)
}


/**
 * 2026-12-05（手动输入字幕偏移）**给差十几秒的场景一个直接输入的入口**。
 *
 * 用项目已有的 [IosAlertDialog] 承载，正文里放一个数字输入框 + 一排快捷芯片。
 * 解析规则：允许前置正负号与小数，空值/非法值当作 0（等同清零）。
 * 输入秒 × 1000 四舍五入成毫秒交给 [VideoSession.setSubtitleOffset]，
 * 越界由 session 内部按 ±600 秒夹紧。
 */
@Composable
private fun ManualOffsetDialog(
    startMs: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember { mutableStateOf("%.1f".format(Locale.ROOT, startMs / 1000f)) }

    fun commit() {
        val sec = text.trim().toFloatOrNull() ?: 0f
        onConfirm((sec * 1000f).roundToInt())
    }

    IosAlertDialog(
        title = "手动设置字幕偏移",
        message = "输入偏移秒数（正数推迟，负数提前，如 -12.5 或 8）",
        confirmText = "确定",
        onConfirm = { commit() },
        onDismiss = onDismiss,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(fontSize = 17.sp, color = PanelText, textAlign = TextAlign.Center),
            // Decimal 而非 Number：Number 键盘没有负号键，用户就没法直接输 -12.5
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x14000000))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(-5f, -1f, 0f, 1f, 5f).forEach { step ->
                val label = when {
                    step == 0f -> "清零"
                    step > 0f -> "+%ds".format(step.toInt())
                    else -> "%ds".format(step.toInt())
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x14000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            val base = text.trim().toFloatOrNull() ?: 0f
                            text = "%.1f".format(Locale.ROOT, base + step)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = PanelText, fontSize = 13.sp)
                }
            }
        }
    }
}
