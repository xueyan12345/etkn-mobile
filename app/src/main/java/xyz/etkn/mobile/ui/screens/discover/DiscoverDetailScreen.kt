package xyz.etkn.mobile.ui.screens.discover

import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.data.discover.DiscoverSeason
import xyz.etkn.mobile.ui.common.LocalWindowLayout
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.components.Artwork
import xyz.etkn.mobile.ui.components.CardShape
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.GlassDialog
import xyz.etkn.mobile.ui.components.InlineLoading
import xyz.etkn.mobile.ui.components.SectionHeader
import xyz.etkn.mobile.ui.components.formatRating
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.components.images
import xyz.etkn.mobile.ui.nav.CloudRoute
import xyz.etkn.mobile.ui.nav.DetailRoute
import xyz.etkn.mobile.ui.nav.DiscoverDetailRoute
import xyz.etkn.mobile.ui.nav.DiscoverPersonRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.theme.Etkn
import xyz.etkn.mobile.ui.theme.Corner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import xyz.etkn.mobile.ui.nav.WebViewRoute

@Composable
fun DiscoverDetailScreen(route: DiscoverDetailRoute) {
    val kind = DiscoverKind.entries.firstOrNull { it.wire == route.kind } ?: DiscoverKind.Movie
    val vm = graphViewModel(key = "discover-${route.kind}-${route.id}") { DiscoverDetailViewModel(it, route.id, kind, route.title) }
    val item by vm.item.collectAsStateWithLifecycle()
    val extras by vm.extras.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val collapsed by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val haze = rememberHazeState()
    var confirm by remember { mutableStateOf<ConfirmSubscribe?>(null) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    val missing = extras.seasons.count { it.subscribable }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().glassSource(haze)) {
            item(key = "header", contentType = "header") { DiscoverHeader(item) }
            item(key = "actions", contentType = "actions") {
                /**
                 * 2026-12-14 加了第 4 个按钮（MADREEL），窄屏一行放不下。
                 * 用 `FlowRow` 让它自动换行，绝不把按钮挤出屏幕右侧。
                 */
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    /**
                     * 2026-11-29（#301）**详情页按钮改成 iOS 语言**。
                     *
                     * 用户原话：「探索界面的影片点进去不好看，需要改，现在还是老安卓」
                     *
                     * 原来三个按钮都是 Material：`Button`（填色方块）+
                     * `FilledTonalButton`（浅色填充带 ripple），
                     * 圆角是 Material 的药丸形，和全 App 的 iOS 语言不搭。
                     *
                     * 现在统一用 [IosActionButton]：
                     * ```
                     * 主要操作  蓝底白字 17sp SemiBold / 10dp 圆角 / 40dp 高
                     * 次要操作  浅灰底 #E3E3E8 黑字 / 同样圆角高度
                     * ```
                     * 每个按钮内部布局与原来完全一致（图标 + 间距 + 文字），
                     * 只是换了外观。
                     */
                    if (item.mediaItemId.isNotEmpty()) {
                        IosActionButton(
                            text = "在片库观看",
                            icon = Icons.Rounded.PlayArrow,
                            primary = true,
                            onClick = { nav.to(DetailRoute(item.mediaItemId)) },
                        )
                    }
                    if (item.kind == DiscoverKind.Movie) {
                        val subscribeLabel = if (item.status != null) "再次订阅" else "订阅"
                        val primary = item.mediaItemId.isEmpty()
                        IosActionButton(
                            text = subscribeLabel,
                            primary = primary,
                            enabled = !busy,
                            onClick = { confirm = ConfirmSubscribe(null, false) },
                        )
                    } else if (missing > 0) {
                        IosActionButton(
                            text = "订阅缺失季",
                            primary = true,
                            enabled = !busy,
                            onClick = { confirm = ConfirmSubscribe(null, true) },
                        )
                    }
                    IosActionButton(
                        text = "云资源",
                        icon = Icons.Rounded.CloudDownload,
                        primary = false,
                        onClick = { nav.to(CloudRoute(item.id, item.kind.wire, item.title)) },
                    )
                    /**
                     * 2026-12-14 **MADREEL 一步直达资源页**。
                     *
                     * **2027-01-02 站点改版**：`/r/{key}` 的 key 不再是客户端可算的
                     * XOR-base64（旧 key 现在返「资源地址无效」），改成服务端下发的随机串。
                     * 现在打开站点首页后注入一段 JS（[MadreelJump]）：
                     * 走 v2 浏览器签名调 `/tmdb/search` 按 TMDB ID 取到 `detail_url` 再跳。
                     * `item.id` 就是 TMDB ID。
                     */
                    val madreelTmdbId = item.id.trim().toIntOrNull() ?: 0
                    IosActionButton(
                        text = "MADREEL",
                        icon = Icons.Rounded.Public,
                        primary = false,
                        onClick = {
                            nav.to(
                                WebViewRoute(
                                    title = "MADREEL",
                                    url = xyz.etkn.mobile.webview.MadreelJump.HOME,
                                    jumpTitle = item.title,
                                    jumpTmdbId = madreelTmdbId,
                                    jumpMediaType = item.kind.wire,
                                ),
                            )
                        },
                    )
                }
            }
            if (item.tagline.isNotEmpty() || item.overview.isNotEmpty()) {
                item(key = "overview") {
                    Column(Modifier.padding(horizontal = Etkn.space.screen, vertical = 4.dp)) {
                        if (item.tagline.isNotEmpty()) {
                            Text(item.tagline, fontSize = 15.sp, color = iosBlueColor())
                            Spacer(Modifier.height(6.dp))
                        }
                        if (item.overview.isNotEmpty()) ExpandableText(item.overview)
                    }
                }
            }
            if (item.kind == DiscoverKind.Series) {
                item(key = "seasons-head") { SectionHeader("季度", Modifier.padding(top = Etkn.space.section)) }
                if (extras.seasonsLoading) item(key = "seasons-loading") { InlineLoading() }
                items(extras.seasons, key = { "season-${it.number}" }) { season ->
                    SeasonRow(
                        season,
                        busy = busy,
                        onSubscribe = { confirm = ConfirmSubscribe(season, false) },
                        onResources = { nav.to(CloudRoute(item.id, item.kind.wire, item.title, season.number)) },
                    )
                }
            }
            if (extras.cast.isNotEmpty()) {
                item(key = "cast") {
                    Column(Modifier.padding(top = Etkn.space.section)) {
                        SectionHeader("演员")
                        LazyRow(contentPadding = PaddingValues(horizontal = Etkn.space.screen), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(extras.cast.take(40), key = { it.id + it.character }) { member ->
                                CastAvatar(member.name, member.character, member.profilePath) {
                                    if (member.id.isNotEmpty()) nav.to(DiscoverPersonRoute(member.id, member.name))
                                }
                            }
                        }
                    }
                }
            }
            item(key = "bottom") { Spacer(Modifier.height(LocalBottomInset.current + 24.dp)) }
        }
        GlassBackBar(item.title, collapsed, haze, nav::back)
    }

    confirm?.let { request ->
        val target = when {
            request.allMissing -> "${item.title} 的 $missing 个缺失季"
            request.season != null -> "${item.title} · 第 ${request.season.number} 季"
            else -> item.title
        }
        GlassDialog(
            onDismissRequest = { confirm = null },
            title = { Text("确认订阅") },
            text = { Text("订阅“$target”？服务端将按订阅配置自动获取资源。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        val result = if (request.allMissing) vm.subscribeMissing() else vm.subscribe(request.season)
                        message = result.fold({ "订阅已提交" to it }, { "订阅失败" to it.userMessage() })
                    }
                }) { Text("订阅") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
    message?.let { (title, body) ->
        GlassDialog(
            onDismissRequest = { message = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("知道了") } },
        )
    }
}

private data class ConfirmSubscribe(val season: DiscoverSeason?, val allMissing: Boolean)

@Composable
private fun DiscoverHeader(item: DiscoverItem) {
    val urls = images()
    val tokens = Etkn.tokens
    Box(Modifier.fillMaxWidth()) {
        Artwork(
            urls.tmdb(item.backdropPath, "w1280"),
            Modifier.fillMaxWidth().then(if (LocalWindowLayout.current.wide) Modifier.height(420.dp) else Modifier.aspectRatio(16f / 10f)),
            item.title,
            placeholder = Icons.Rounded.Movie,
        )
        Box(Modifier.fillMaxWidth().height(140.dp).background(tokens.heroTopScrim))
        Box(Modifier.matchParentSize().background(tokens.detailScrim))
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen), verticalAlignment = Alignment.Bottom) {
        Artwork(
            urls.tmdb(item.posterPath, "w342"),
            Modifier.width(108.dp).aspectRatio(2f / 3f).clip(CardShape),
            item.title,
            placeholder = Icons.Rounded.Movie,
        )
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            item.status?.let { StatusPill(it, Modifier.padding(bottom = 6.dp)) }
            Text(item.title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = iosTextColor(), maxLines = 3, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                item.year.ifEmpty { null },
                item.kind.label,
                formatRating(item.vote)?.let { "★ $it" },
            ).joinToString("  ·  ")
            Text(meta, fontSize = 13.sp, color = Color(0xFF8A8A8E), modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
internal fun ExpandableText(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Text(
        text,
        fontSize = 15.sp,
        color = Color(0xFF3C3C43),
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(CardShape).clickable { expanded = !expanded },
    )
}

@Composable
private fun SeasonRow(season: DiscoverSeason, busy: Boolean, onSubscribe: () -> Unit, onResources: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            images().tmdb(season.posterPath, "w185"),
            Modifier.width(48.dp).aspectRatio(2f / 3f).clip(Corner.small),
            season.name,
            placeholder = Icons.Rounded.Movie,
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                if (season.number == 0) "特别篇" else "第 ${season.number} 季" + if (season.name.isNotEmpty()) " · ${season.name}" else "",
                fontSize = 16.sp, fontWeight = FontWeight.Medium, color = iosTextColor(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${season.episodes} 集 · ${season.airDate.ifEmpty { "日期待定" }}",
                fontSize = 13.sp, color = Color(0xFF8A8A8E),
            )
            season.status?.let { StatusPill(it, Modifier.padding(top = 4.dp)) }
        }
        IconButton(onClick = onResources) { Icon(Icons.Rounded.CloudDownload, "搜索本季云资源") }
        if (season.subscribable) TextButton(onClick = onSubscribe, enabled = !busy) { Text("订阅") }
    }
}

@Composable
private fun CastAvatar(name: String, role: String, profilePath: String, onClick: () -> Unit) {
    // 用户口径（2026-11-23）：演员改成方形卡（和媒体库详情页的演职人员一致），不再是圆形头像。
    // 竖向圆角矩形 + 姓名 / 角色两行居中。
    Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(
            images().tmdb(profilePath, "w185"),
            Modifier.width(104.dp).aspectRatio(0.78f).clip(Corner.card).clickable(onClick = onClick),
            name,
            placeholder = Icons.Rounded.Person,
        )
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        if (role.isNotEmpty()) {
            Text(
                // 服务端 Role 已自带「饰 」前缀，直接用原文（否则「饰 饰 XXX」）
                role.trim().let { if (it.startsWith("饰")) it else "饰 $it" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
        }
    }
}


/**
 * iOS 风格的操作按钮（2026-11-29，#301）。
 *
 * 详情页「在片库观看 / 订阅 / 云资源」这类操作用它，
 * 替代 Material 的 `Button`（填色方块）与 `FilledTonalButton`（浅色填充）。
 *
 * ```
 * primary = true   蓝底 #007AFF + 白字 17sp SemiBold
 * primary = false  浅灰底 #E3E3E8 + 黑字 17sp Medium
 * 两者都是 10dp 圆角、40dp 高、图标 18dp
 * ```
 */
@Composable
private fun IosActionButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    enabled: Boolean = true,
) {
    val bg = when {
        !enabled -> Color(0xFFC7C7CC)
        primary -> iosBlueColor()
        else -> Color(0xFFE3E3E8)
    }
    val fg = if (primary && enabled) Color.White else iosTextColor()
    Row(
        Modifier.height(40.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = fg)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            fontSize = 17.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}
