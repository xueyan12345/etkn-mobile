package xyz.etkn.mobile.ui.components

import xyz.etkn.mobile.ui.screens.me.iosBgColor
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.nav.LocalStartInset
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.HeroTitleStyle
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection

/**
 * Home hero: one focal point per screen. Full-bleed backdrop that fades into the page, centred
 * logo (or title), one meta line, a short overview and two actions; page dots sit underneath.
 * Parallax is a pure graphicsLayer transform clipped to the hero, so scrolling never relayouts
 * and the artwork can never slide out below its own scrim.
 */
@Composable
fun HeroCarousel(
    items: List<Item>,
    height: Dp,
    scrollOffsetPx: () -> Int,
    onPlay: (Item) -> Unit,
    onOpen: (Item) -> Unit,
    modifier: Modifier = Modifier,
    autoAdvance: Boolean = true,
    /**
     * 用户口径（2026-11-27）**页数固定，先占位后填充**（用户原话「曲线救国」）。
     *
     * 需求：打开首页的瞬间就要看到 10 个圆点，不能先 6 个再跳成 10 个；
     * 但也绝不能为了凑数让首屏空着等 3 秒。
     *
     * 做法：pager 的总页数恒等于 [pageCount]（=10）。
     *  · 数据够的页正常画
     *  · 数据还没到的页画占位（同色深底，不出字）
     *  · 后续 [items] 变长时，对应页自动变成真内容 —— 圆点数量自始至终不变
     *
     * 用户自己说了「我也不能马上就去滑动那个轮播图」，所以前几页先有内容、
     * 后面几页稍后填上是完全可以接受的。
     */
    pageCount: Int = items.size,
    /**
     * 2026-12-03（#363）**切账号时把轮播重置回第 1 页**。
     *
     * 用户反馈：「切账号后第一眼看到的不是继续播放那部」。
     * 原因：`HeroCarousel` 在切账号时不会销毁重建，
     * 自动翻页如果停在第 2/3 页，切完账号还停在那页 ——
     * 而第 0 页才是「继续播放」。
     *
     * 传账号 key（或 hero 首个 id）进来，值一变就滚回第 0 页。
     */
    resetKey: Any? = null,
) {
    if (items.isEmpty() && pageCount <= 0) return
    /**
     * 用户口径（2026-11-27，#26）**轮播逻辑回到 v1.9.6，只把数量 10 改成 8**。
     *
     * 历史：
     *  · v1.9.6 —— 页数写死 `pageCount`（10），数据不足时最后一页是空白（用户报的问题）
     *  · v1.10.0 —— 改成「按实际条数 + 先占位后填充」，结果变成「先几个、然后跳出来好多」
     *  · 现在 —— **回到 v1.9.6 的写法，只把 10 改成 8**
     *
     * 用户原话：「就是把轮播图的逻辑改成 1.9.6 那版的，1.9.6 那版的第 10 个不是空白吗，
     *            你直接在 1.9.6 那版的基础上，把轮播图 10 个改成 8 个，
     *            舍掉现在最新版本 1.10.0 的轮播图逻辑」
     *
     * 空白页的问题靠 HomeViewModel 保证「一定凑满 8 个才发布」来解决，
     * 而不是靠这里动态缩页数 —— 那会带来「数量跳变」的新问题。
     */
    /**
     * 2026-12-05（豆瓣榜单）**轮播图改为双向无限循环**。
     *
     * 原来页数就是 `totalPages`，滑到最后一页/第一页就到底（`animateScrollToPage` 还做取模
     * 直接跳回 0，视觉上是硬切）。现在用「虚拟大页数 + 居中起点」：
     * ```
     * virtualPages = totalPages * 1000
     * startPage    = totalPages * 500   ← 起点在正中间，往前后都还有 500 圈
     * ```
     * 页号在渲染时按 `((page % totalPages) + totalPages) % totalPages` 映射回真实页，
     * 所以最后一页的下一页就是第 1 页、第 1 页的上一页就是最后一页，两个方向都无缝。
     *
     * 两件原功能必须保住：
     *  · 从详情页返回记住当前页 —— `rememberPagerState` 自己会记；
     *  · 切账号回到第一页 —— `resetKey` 变了才 `scrollToPage(startPage)`。
     */
    val totalPages = maxOf(pageCount, items.size)
    val looping = totalPages > 1
    val loopFactor = 1000
    val virtualPages = if (looping) totalPages * loopFactor else totalPages
    val startPage = if (looping) totalPages * (loopFactor / 2) else 0
    val pager = rememberPagerState(initialPage = startPage) { virtualPages }
    /**
     * 2026-12-03（#363）**只在 resetKey 真正变化（切账号）时才回到初始页**。
     * 从详情页返回主页重新组合时，resetKey 未变，保留 rememberPagerState 记忆的当前页。
     */
    var lastResetKey by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf(resetKey as? String)
    }
    LaunchedEffect(resetKey) {
        val currentKey = resetKey as? String
        if (currentKey != lastResetKey) {
            lastResetKey = currentKey
            if (pager.currentPage != startPage) pager.scrollToPage(startPage)
        }
    }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(totalPages, dragged, autoAdvance) {
        if (!autoAdvance || dragged || totalPages < 2) return@LaunchedEffect
        while (true) {
            delay(7_000)
            // 虚拟页数足够大，直接 +1 就是「无缝到下一页」，包括末页 → 首页
            pager.animateScrollToPage(pager.currentPage + 1)
        }
    }
    /** 虚拟页号 → 真实页号（负数也正确回绕）。 */
    fun realPageOf(page: Int): Int = if (totalPages > 0) ((page % totalPages) + totalPages) % totalPages else 0
    val widthPx = LocalWindowInfo.current.containerSize.width
    /**
     * #340：**轮播图铺满整宽，去掉与其他元素之间的边界**。
     *
     * 用户原话：「这个轮播图和下边会有一个明显的边界线，这个你看怎么给它搞一下」
     * 选定方案 1：**卡与卡粘连** —— 去掉中间缝和左右边距，让轮播图铺满整宽，
     * 只保留底部圆角，视觉上成为一整块。
     *
     * 这里保持 `fillMaxWidth()` 满宽（本来就没有水平 padding），
     * 不再额外加边距；底部圆角由外层 `heroShape` 负责，见下面的 clip。
     */
    Box(
        modifier.fillMaxWidth().height(height)
            .clipToBounds(),
    ) {
        // 用户口径（2026-11-23）：
        //  · 轮播图必须能左右滑（之前我为了堵手势泄漏把它关了，滑不动了 —— 这是改坏了）
        //  · 但滑到头之后，多余的水平位移不能漏给外层 TabPager（否则整个首页被拖成两页并排）
        // 解法：Pager 恢复手势，外面再套一层「只消费水平方向」的 pointerInput。
        // 内层 Pager 先拿到手势正常翻页；只有它走到边界不再消费的残余位移，
        // 才被这层拦下来吃掉，不漏到外层。
        HorizontalPager(
            state = pager,
            // 用户口径（2026-11-23）：恢复轮播图左右滑动（v1.1.9 我为了堵手势泄漏把它关了，滑不动）。
            //
            // 之前「整个首页被拖成两页并排」的真正原因不是这里，而是外层 TabPager 也在响应横滑；
            // 这里用 nestedScroll 声明「本区域的横向滚动由我处理完就不再往上抛」，
            // 既保留轮播可滑，又不会把残余位移漏给 TabPager。
            modifier = Modifier.fillMaxSize().nestedScroll(object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: androidx.compose.ui.geometry.Offset,
                    available: androidx.compose.ui.geometry.Offset,
                    source: NestedScrollSource,
                ): androidx.compose.ui.geometry.Offset {
                    // 把水平方向的剩余量全部吃掉，只让垂直方向继续传（首页竖向滚动不受影响）
                    return if (available.x != 0f) androidx.compose.ui.geometry.Offset(available.x, 0f)
                    else androidx.compose.ui.geometry.Offset.Zero
                }
            }),
            /**
             * **key 用页序号，不用 item.id**（2026-12-01 重做）。
             *
             * ## 之前为什么「修了好几版还是闪」
             *
             * 原来这里写的是：
             * ```kotlin
             * key = { page -> items.getOrNull(page)?.id ?: "hero-placeholder-$page" }
             * ```
             * 轮播内容一换，这一页的 id 就从 `item-2987` 变成 `item-1234` ——
             * Compose 认为「这是另一个元素」，于是**销毁旧页、重建新页**：
             * 图片要重新下载（ImageLoader 缓存命中也要重新走解码 + 上屏），
             * 用户看到的就是「图整个换掉、还闪一下」。
             *
             * 更糟的是：第 1 页 id 变了 → Pager 的页面状态跟着重置 →
             * 正在看的那一页被顶回第 1 页，视觉上又跳一次。
             *
             * ## 现在
             * key 只跟「第几页」有关，跟内容无关。
             * 内容变了只是同一页里的 Composable 重新读参数（Coil 换 URL），
             * 元素本身不销毁、不重建，图片也能走内存缓存直接上屏。
             */
            key = { page -> "hero-page-$page" },
        ) { page ->
            // 虚拟页号 → 真实页号，末页的下一页自然回到第 1 页（双向无缝）
            val item = items.getOrNull(realPageOf(page))
            if (item != null) {
                HeroPage(item, widthPx, scrollOffsetPx, onPlay, onOpen)
            } else {
                /**
                 * 占位页：用页面底色铺满，不出图不出字。
                 * 用户滑到这里看到的是纯色块（很快就填上了），
                 * 但圆点数量从第一帧起就是 10 个，不会跳变。
                 */
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow),
                )
            }
        }
        if (totalPages > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val currentRealPage = realPageOf(pager.currentPage)
                repeat(totalPages) { index ->
                    val selected = index == currentRealPage
                    val w by animateDpAsState(if (selected) 18.dp else 6.dp, label = "dot")
                    Box(
                        Modifier.height(6.dp).width(w).background(
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                            CircleShape,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroPage(
    item: Item,
    widthPx: Int,
    scrollOffsetPx: () -> Int,
    onPlay: (Item) -> Unit,
    onOpen: (Item) -> Unit,
) {
    val urls = images()
    val tokens = Etkn.tokens
    val scheme = MaterialTheme.colorScheme
    // Phones centre the copy under the artwork; tablets anchor it bottom-left over a side scrim.
    val wide = LocalWindowLayout.current.wide
    val align = if (wide) Alignment.Start else Alignment.CenterHorizontally
    val textAlign = if (wide) TextAlign.Start else TextAlign.Center
    /**
     * 2026-12-03（#354）**轮播背景图按顺序回退**。
     *
     * ## 问题
     * h 账号「继续观看」里的条目，`BackdropImageTags` 有值，但服务端
     * `/Items/{id}/Images/Backdrop` 实际返回 **404**（文件不存在），
     * 而 `Images/Primary` 是 200。
     *
     * 原来写的是 `backdrop(...) ?: poster(...)` —— 只在 backdrop **为 null** 时兜底，
     * 返回 404 不算 null，于是第 1 页（固定从继续观看抽）永远是空背景。
     *
     * ## 做法
     * 候选按优先级排好，`Artwork` 加载失败时换下一个：
     * ```
     * Backdrop → Poster(Primary/系列海报) → Primary
     * ```
     * 回退状态按 `item.id` 记忆 —— 同一页换片时重置，不会串到别的条目。
     */
    val bgCandidates = androidx.compose.runtime.remember(item.id, widthPx) {
        listOfNotNull(
            urls.backdrop(item, widthPx),
            urls.poster(item, widthPx),
            urls.primary(item, widthPx),
        ).distinct()
    }
    var bgAttempt by androidx.compose.runtime.remember(item.id, widthPx) { mutableIntStateOf(0) }
    val bgUrl = bgCandidates.getOrNull(bgAttempt)
    Box(Modifier.fillMaxSize().clickable(onClick = { onOpen(item) })) {
        Artwork(
            bgUrl,
            Modifier.fillMaxSize().graphicsLayer {
                val offset = scrollOffsetPx().toFloat()
                translationY = offset * 0.45f
                val scale = 1f + (offset / size.height.coerceAtLeast(1f)) * 0.08f
                scaleX = scale
                scaleY = scale
            },
            heroTitle(item),
            contentScale = ContentScale.Crop,
            /**
             * **轮播占位色改深色**（2026-12-01）。
             *
             * 用户口径：「给我的感觉就是整个轮播图的刷新逻辑混乱」
             * 「还是闪」——视频逐帧量亮度，闪的瞬间是 **YAVG≈240（接近纯白）**。
             *
             * 根因：Artwork 默认 `background = Etkn.tokens.skeleton`（浅灰骨架色）。
             * 切换账号 / 换一批轮播时图片要重新解码上屏，
             * 这中间几十毫秒露出的就是那块浅灰 —— 在深色首页上等于白闪一下。
             *
             * 轮播是整屏大图，底下的内容色本来就该是深色（图上有白色标题和渐变遮罩），
             * 所以这里显式传深色底：没图时是「深色留白」而不是「白块」，
             * 图片到了直接覆盖上去，视觉上就不会有白闪。
             */
            background = Color(0xFF14161C),
            /**
             * 服务端缺图时逐级回退（见上方 `bgCandidates` 的说明）。
             * 全部候选都失败就停在最后一张，保持深色底，不再无限重试。
             */
            onError = {
                if (bgAttempt + 1 < bgCandidates.size) bgAttempt++
            },
        )
        Box(Modifier.fillMaxWidth().height(160.dp).background(tokens.heroTopScrim))
        if (wide) Box(Modifier.fillMaxSize().background(tokens.heroSideScrim))
        val bottomFade = iosBgColor()
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.62f).background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.55f to bottomFade.copy(alpha = 0.78f),
                    1f to bottomFade,
                )
            )
        )
        Column(
            Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter)
                .then(if (wide) Modifier.padding(start = LocalStartInset.current + 40.dp).widthIn(max = 560.dp) else Modifier)
                .fillMaxWidth()
                .padding(horizontal = Etkn.space.screen).padding(bottom = 30.dp),
            horizontalAlignment = align,
        ) {
            /**
             * 2027-01-01（轮播标题不回退到剧名）**Logo 也要按顺序回退**。
             *
             * 现象（用户截图）：继续播放位只显示「S01E334」，没有剧名。
             *
             * 根因：`urls.logo(item)` 先取本集自己的 `imageTags["Logo"]` ——
             * 服务端给 Episode 也塞了 Logo tag，但 `media.image_assets` 里
             * 那条文件不存在，`/Items/<id>/Images/Logo` 实测 **404**；
             * 父级（剧集）的 Logo 是 200 正常的。
             * Artwork 加载失败后留空，又没有兜底文字 → 标题区空白。
             *
             * 现在：本集 Logo → 父级 Logo（seriesLogo）→ 都失败画文字标题（=剧名）。
             */
            val logoCandidates = androidx.compose.runtime.remember(item.id) {
                listOfNotNull(urls.logo(item, 720), urls.seriesLogo(item, 720)).distinct()
            }
            var logoAttempt by androidx.compose.runtime.remember(item.id) { mutableIntStateOf(0) }
            val logo = logoCandidates.getOrNull(logoAttempt)
            if (logo != null) {
                Artwork(
                    logo,
                    Modifier.fillMaxWidth(if (wide) 0.8f else 0.72f).height(96.dp),
                    heroTitle(item),
                    contentScale = ContentScale.Fit,
                    background = Color.Transparent,
                    onError = {
                        if (logoAttempt + 1 < logoCandidates.size) logoAttempt++
                        else logoAttempt = logoCandidates.size
                    },
                )
            } else {
                /**
                 * 用户口径（2026-11-27）**轮播标题必须是剧名，不是集号**。
                 *
                 * 问题（用户截图）：继续播放位显示的是「S01E0645」，
                 * 用户原话「这个剧叫啥它不显示啊，正常它应该有一个剧集的名，
                 * 比如现在显示的这个应该是《乌拉精选》这个剧名你得放上啊」。
                 *
                 * 原因：分集 item.name 就是集号（S01E0645），
                 * 而剧名在 item.seriesName 里。
                 * 判断写法与 DetailScreen 保持一致（那里已经这么做了）。
                 */
                Text(
                    heroTitle(item),
                    style = HeroTitleStyle.copy(shadow = Shadow(Color.Black.copy(alpha = 0.35f), blurRadius = 16f)),
                    color = scheme.onSurface,
                    textAlign = textAlign,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            /**
             * 用户口径（2026-11-27）**分集要在剧名下面补一行集号**。
             *
             * 主标题改成剧名后，用户就不知道是第几集了，
             * 所以在标题下方用一行小字显示集号（如 S01E0645）。
             * 电影 / 剧集本身没有集号 → 不显示这一行。
             */
            episodeLabel(item)?.let { label ->
                Spacer(Modifier.height(4.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface.copy(alpha = 0.86f),
                    textAlign = textAlign,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(12.dp))
            HeroMeta(item)
            item.overview?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = scheme.onSurfaceVariant, textAlign = textAlign, modifier = Modifier.fillMaxWidth(0.9f),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onPlay(item) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("播放")
                }
                FilledTonalButton(onClick = { onOpen(item) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Icon(Icons.Rounded.Info, null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("详情")
                }
            }
        }
    }
}

/** ★ rating · year · genres · age rating — one centred line. */
@Composable
private fun HeroMeta(item: Item) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelLarge
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        formatRating(item.bestRating)?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Star, null, Modifier.size(16.dp), tint = Etkn.tokens.rating)
                Spacer(Modifier.width(2.dp))
                Text(rating, style = style, color = scheme.onSurface)
            }
        }
        item.productionYear?.let { Text(it.toString(), style = style, color = scheme.onSurface) }
        item.genres.take(3).joinToString("/").takeIf { it.isNotEmpty() }?.let {
            Text(it, style = style, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        item.officialRating?.takeIf { it.isNotBlank() }?.let {
            Text(
                it, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface, maxLines = 1,
                modifier = Modifier.border(1.dp, scheme.onSurface.copy(alpha = 0.6f), Corner.small).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

/**
 * 用户口径（2026-11-27）**轮播主标题：分集显示剧名，其余显示自己的名字**。
 *
 * 分集的 item.name 是集号（如 S01E0645），剧名在 seriesName。
 * 与 DetailScreen 的判断完全一致，避免两处口径不同。
 */
private fun heroTitle(item: Item): String =
    item.seriesName?.takeIf { (item.isEpisode || item.isSeason) && it.isNotBlank() } ?: item.name

/**
 * 分集的集号（S01E0645）；非分集返回 null。
 * 主标题已经换成剧名，这里补回「是第几集」的信息。
 */
private fun episodeLabel(item: Item): String? =
    item.name.takeIf { (item.isEpisode || item.isSeason) && it.isNotBlank() }


/**
 * 只有底角是圆的形状（#340）。
 *
 * 轮播图顶部要顶到状态栏（有图时状态栏白条透明），所以上方不能有圆角；
 * 底部给 12dp 圆角，让图和下面的「媒体库」区块之间有个自然收口，
 * 而不是一条硬邦邦的直线。
 */
private fun BottomRoundedShape(radius: androidx.compose.ui.unit.Dp = 12.dp) =
    androidx.compose.foundation.shape.RoundedCornerShape(
        topStart = 0.dp, topEnd = 0.dp,
        bottomStart = radius, bottomEnd = radius,
    )
