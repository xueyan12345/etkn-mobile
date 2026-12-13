package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.ui.nav.LocalStartInset
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size

/**
 * 区块标题。
 *
 * 用户口径（2026-11-23）：
 * · 字号比上一版小一丢丢（titleLarge → titleMedium），上一版偏大
 * · **所有**媒体库区块（媒体库 / 国产剧集 / 华语电影 …）都带 > 且整行可点，
 *   点进去就是对应库；原来只有「媒体库」能点，其他点不了
 * · 上下留白保持紧凑
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
    /** 有 onMore 就显示 > 并整行可点；没有就不显示箭头。 */
    showChevron: Boolean = true,
    /** 2026-12-09：行尾附加控件（如「媒体库」右侧的搜索图标）。默认 null 不影响现有调用。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    val arrow = showChevron && onMore != null
    val clickable = if (arrow) Modifier.clickable(onClick = onMore!!) else Modifier
    Row(
        modifier.fillMaxWidth().padding(start = LocalStartInset.current + Etkn.space.screen, end = 8.dp).then(clickable),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            /**
             * 用户口径（2026-11-27，#117）**标题降到 17sp SemiBold**。
             *
             * 用户原话：「标题改成17」
             *
             * 配合胶囊提到 19sp Medium：胶囊比标题大 2sp（用户要的层级），
             * 标题靠 SemiBold 字重维持"区块标题"的身份，不再是 19sp Bold 压全场。
             */
            /**
             * 用户口径（2026-11-27，#126）**区块标题要加粗**。
             *
             * 用户原话：
             * ```
             * 「首页我画圈的标题好像不是加粗的效果不好，给我加粗」
             * ```
             * 指「媒体库」「继续观看」「国产剧集」「华语电影」这些区块标题。
             * SemiBold → Bold，17sp 不变（字号上次已经定过）。
             */
            /**
             * 2026-11-29（#346）**区块标题改成 iOS 分组标题语言**。
             *
             * 用户问「这个主界面，是ios风格吗」，确认不是之后选了「第一类优化」。
             *
             * ## 原来为什么不像 iOS
             * ```
             * 17sp Bold 纯黑 + 右侧粗箭头 —— 这是安卓内容平台「货架标题」的写法，
             * 标题本身在抢视觉。iOS 的分组标题（Settings / App Store）是
             * 13sp、灰色 #8E8E93、SemiBold，只做"分区提示"，不当主角。
             * ```
             * ## 现在
             * ```
             * 13sp / #8E8E93 / SemiBold / 字距略放宽 0.2sp
             * 箭头缩到 16dp、颜色 #C7C7CC（iOS 的 chevron 灰），不再抢视线
             * ```
             * 留白节奏由外层控制：`topPadding` 已从 18dp 提到 24dp（见 [Shelf]），
             * 标题到内容的间距反而收紧（4dp），形成"上松下紧"的分组感。
             */
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp,
                letterSpacing = (-0.2).sp,
            ),
            fontWeight = FontWeight.Bold,
            color = iosTextColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (arrow) Modifier else Modifier.weight(1f),
        )
        if (arrow) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "查看全部",
                tint = iosSecondaryColor(),
                modifier = Modifier.size(20.dp).padding(start = 2.dp, top = 1.dp),
            )
        }
        if (trailing != null) {
            if (arrow) Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/** Horizontally scrolling shelf with a header; items are keyed for stable scrolling. */
@Composable
fun Shelf(
    title: String,
    items: List<Item>,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
    showChevron: Boolean = true,
    /**
     * 用户口径（2026-11-26）**「继续观看」刷新后要回到最左端**。
     *
     * 传一个「数据版本号」进来：值一变就把横条滚回位置 0，
     * 这样刚播完同步过来的那部一定出现在最左边、直接可见，
     * 不用再往右划才能看到。
     *
     * 其它 shelf 不传（null）→ 行为完全不变，用户手动滚到哪就停在哪。
     */
    resetKey: Any? = null,
    /**
     * 顶部间距。模块之间统一 18dp；**首页第一个「媒体库」传 0**。
     *
     * 2026-11-29（#295）：用户说「首页媒体库那仨字上面好像有一行空行，可以稍微往上提一提」。
     * 原因是这个 18dp 是给"模块之间"的，第一个区块照吃就多出一行空白。
     */
    topPadding: androidx.compose.ui.unit.Dp = 20.dp,
    /** 2026-12-09：透传给 SectionHeader 的行尾控件。 */
    trailing: (@Composable () -> Unit)? = null,
    itemContent: @Composable (Item) -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = topPadding)) {
        SectionHeader(title, onMore = onMore, showChevron = showChevron, trailing = trailing)
        val listState = rememberLazyListState()
        if (resetKey != null) {
            LaunchedEffect(resetKey) {
                // 回到最左端；没有动画，避免看到横条「划回去」的过程。
                listState.scrollToItem(0)
            }
        }
        LazyRow(
            state = listState,
            // Starts clear of the side dock but scrolls on under its glass.
            contentPadding = PaddingValues(start = LocalStartInset.current + Etkn.space.screen, end = Etkn.space.screen),
            horizontalArrangement = Arrangement.spacedBy(Etkn.space.item),
            modifier = Modifier.padding(top = 10.dp),
        ) {
            items(items, key = { it.id.ifEmpty { it.key ?: it.name } }, contentType = { it.type }) { itemContent(it) }
        }
    }
}

fun LazyListScope.shelf(
    key: String,
    title: String,
    items: List<Item>,
    onMore: (() -> Unit)? = null,
    showChevron: Boolean = true,
    /** 见 [Shelf]：非空时数据一变就滚回最左端。 */
    resetKey: Any? = null,
    /** 见 [Shelf]：第一个区块传 0 可去掉顶部多出的空行。 */
    topPadding: androidx.compose.ui.unit.Dp = 24.dp,
    /** 2026-12-09：透传给 Shelf / SectionHeader 的行尾控件。 */
    trailing: (@Composable () -> Unit)? = null,
    itemContent: @Composable (Item) -> Unit,
) {
    if (items.isEmpty()) return
    item(key = key, contentType = "shelf") {
        Shelf(title, items, onMore = onMore, showChevron = showChevron, resetKey = resetKey, topPadding = topPadding, trailing = trailing, itemContent = itemContent)
    }
}
