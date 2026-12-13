package xyz.etkn.mobile.ui.screens.discover

import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import xyz.etkn.mobile.data.api.AcquireOutcome
import xyz.etkn.mobile.data.discover.ChipTone
import xyz.etkn.mobile.data.discover.CloudProvider
import xyz.etkn.mobile.data.discover.CloudResource
import xyz.etkn.mobile.data.discover.CloudResources
import xyz.etkn.mobile.data.discover.DiscoverItem
import xyz.etkn.mobile.data.discover.DiscoverKind
import xyz.etkn.mobile.data.discover.PtSort
import xyz.etkn.mobile.data.net.arr
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.str
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.ui.common.Load
import xyz.etkn.mobile.ui.common.graphViewModel
import xyz.etkn.mobile.ui.common.userMessage
import xyz.etkn.mobile.ui.components.GlassBackBar
import xyz.etkn.mobile.ui.components.InlineLoading
import xyz.etkn.mobile.ui.components.IosAction
import xyz.etkn.mobile.ui.components.IosActionSheet
import xyz.etkn.mobile.ui.components.IosAlertDialog
import xyz.etkn.mobile.ui.components.IosSegmentedCapsule
import xyz.etkn.mobile.ui.components.glassSource
import xyz.etkn.mobile.ui.nav.CloudRoute
import xyz.etkn.mobile.ui.nav.LocalBottomInset
import xyz.etkn.mobile.ui.nav.LocalNav
import xyz.etkn.mobile.ui.screens.me.IosSwitch
import xyz.etkn.mobile.ui.screens.me.iosBgColor
import xyz.etkn.mobile.ui.screens.me.iosCardColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosSecondaryColor
import xyz.etkn.mobile.ui.screens.me.iosSeparatorColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import xyz.etkn.mobile.ui.theme.Etkn

private val IosBlue = Color(0xFF007AFF)
private val IosGreen = Color(0xFF34C759)
private val IosOrange = Color(0xFFFF9500)
private val IosRed = Color(0xFFFF3B30)
private val IosCardShape = RoundedCornerShape(12.dp)
private val IosPillShape = RoundedCornerShape(8.dp)

@Composable
fun CloudScreen(route: CloudRoute) {
    val graph = LocalContext.current.graph
    val kind = DiscoverKind.entries.firstOrNull { it.wire == route.kind } ?: DiscoverKind.Movie
    val season = route.season.takeIf { it >= 0 }
    val vm = graphViewModel(key = "cloud-${route.kind}-${route.id}-${route.season}") {
        val item = graph.discover.get(kind, route.id) ?: DiscoverItem(
            JsonObject(mapOf("id" to JsonPrimitive(route.id), "title" to JsonPrimitive(route.title), "media_type" to JsonPrimitive(kind.mediaType))),
            kind,
        )
        CloudViewModel(it, item, season)
    }
    val results by vm.results.collectAsStateWithLifecycle()
    val ptStarted by vm.ptStarted.collectAsStateWithLifecycle()
    val ptProgress by vm.ptProgress.collectAsStateWithLifecycle()
    val ptSiteStatuses by vm.ptSiteStatuses.collectAsStateWithLifecycle()
    val submitted by vm.submitted.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val haze = rememberHazeState()

    var source by remember { mutableStateOf(CloudProvider.SharedPool) }
    var confirm by remember { mutableStateOf<CloudResource?>(null) }
    var picking by remember { mutableStateOf<CloudResource?>(null) }
    var pickingChildren by remember { mutableStateOf<List<CloudResource>?>(null) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }

    // PT 筛选与排序状态（仅前端对已搜到的 PT 结果做多维筛选）
    var ptSort by remember { mutableStateOf(PtSort.Recommended) }
    var ptSelectedSites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ptSelectedEpisodes by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ptSelectedDiscounts by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ptSelectedBadges by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ptSelectedGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var ptFreeOnly by remember { mutableStateOf(false) }
    var ptCompleteOnly by remember { mutableStateOf(false) }
    var ptShowRejected by remember { mutableStateOf(false) }

    var showSortSheet by remember { mutableStateOf(false) }
    var showEpisodeDialog by remember { mutableStateOf(false) }
    var showMoreFilterDialog by remember { mutableStateOf(false) }

    val title = route.title + if (season == null) "" else " · 第 $season 季"
    val bgColor = iosBgColor()
    val cardColor = iosCardColor()
    val textColor = iosTextColor()
    val secondaryColor = iosSecondaryColor()
    val sepColor = iosSeparatorColor()
    val dark = iosDark()

    val ptRawRows = (results[CloudProvider.Pt] as? Load.Ready)?.value.orEmpty()
    val ptFilteredRows = remember(
        ptRawRows, ptSelectedSites, ptSelectedEpisodes, ptSelectedDiscounts,
        ptSelectedBadges, ptSelectedGroups, ptFreeOnly, ptCompleteOnly, ptShowRejected, ptSort,
    ) {
        CloudResources.sortPt(
            CloudResources.filterPt(
                rows = ptRawRows,
                siteKeys = ptSelectedSites,
                episodes = ptSelectedEpisodes,
                discounts = ptSelectedDiscounts,
                badges = ptSelectedBadges,
                releaseGroups = ptSelectedGroups,
                freeOnly = ptFreeOnly,
                completeOnly = ptCompleteOnly,
                showRejected = ptShowRejected,
            ),
            sort = ptSort,
        )
    }

    val episodeOptions = remember(ptRawRows) {
        ptRawRows.map { it.source.str("episode_label") }.filter { it.isNotEmpty() }.distinct()
    }
    val discountOptions = remember(ptRawRows) {
        ptRawRows.map { CloudResources.ptDiscountFilterLabel(it.source) }.distinct()
    }
    val badgeOptions = remember(ptRawRows) {
        ptRawRows.flatMap { row ->
            row.source.obj("meta")?.arr("badges")
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content?.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        }.distinct()
    }
    val groupOptions = remember(ptRawRows) {
        ptRawRows.mapNotNull { row ->
            row.source.obj("meta")?.str("release_group")?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
    }
    val siteOptions = remember(ptRawRows, ptSiteStatuses) {
        if (ptSiteStatuses.isNotEmpty()) {
            ptSiteStatuses.map { it.siteKey to it.siteName }
        } else {
            ptRawRows.map { it.source.str("site_key") to it.source.str("site_name") }
                .filter { it.first.isNotEmpty() }
                .distinctBy { it.first }
        }
    }
    val rejectedCount = remember(ptRawRows) {
        ptRawRows.count { ((it.source["passed"] as? JsonPrimitive)?.booleanOrNull ?: true).not() }
    }

    Box(Modifier.fillMaxSize().background(bgColor)) {
        LazyColumn(
            Modifier.fillMaxSize().glassSource(haze),
            contentPadding = PaddingValues(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp,
                bottom = LocalBottomInset.current + 20.dp,
            ),
        ) {
            item(key = "segmented-tabs") {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    IosSegmentedCapsule(
                        items = CloudProvider.enabled,
                        selected = source,
                        label = { provider ->
                            val count = (results[provider] as? Load.Ready)?.value?.size
                            when {
                                provider == CloudProvider.SharedPool -> if (count != null) "共享池 $count" else "共享池"
                                ptStarted && count != null -> "PT $count"
                                else -> "PT"
                            }
                        },
                        onSelect = { source = it },
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                    )
                }
            }

            if (source == CloudProvider.SharedPool) {
                val state = results[CloudProvider.SharedPool] ?: Load.Loading
                item(key = "head-shared") {
                    SectionStatusHeader(
                        title = "共享池",
                        status = when (state) {
                            Load.Loading -> "搜索中…"
                            is Load.Failed -> state.message
                            is Load.Ready -> if (state.value.isEmpty()) "暂无匹配资源" else "${state.value.size} 个版本"
                        },
                        isError = state is Load.Failed,
                        textColor = textColor,
                        secondaryColor = secondaryColor,
                    )
                }
                if (state is Load.Ready) {
                    val bySeason = kind == DiscoverKind.Series
                    val groups: List<Pair<Int?, List<CloudResource>>> = if (bySeason) {
                        state.value.groupBy { CloudResources.season(it.source) }.entries
                            .sortedWith(compareBy(nullsLast<Int>()) { it.key }).map { it.key to it.value }
                    } else {
                        listOf(null to state.value)
                    }
                    groups.forEach { (number, rows) ->
                        if (bySeason) {
                            item(key = "season-shared-$number") {
                                Text(
                                    when (number) { null -> "未标注季"; 0 -> "特别篇"; else -> "第 $number 季" } + " · ${rows.size} 个版本",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = IosBlue,
                                    modifier = Modifier.padding(start = Etkn.space.screen + 4.dp, top = 12.dp, bottom = 4.dp),
                                )
                            }
                        }
                        itemsIndexed(rows, key = { index, _ -> "shared-$number-$index" }) { _, row ->
                            ResourceCard(
                                row = row,
                                submitted = row in submitted,
                                cardColor = cardColor,
                                textColor = textColor,
                                secondaryColor = secondaryColor,
                                dark = dark,
                            ) {
                                if (row.provider != CloudProvider.SharedPool) {
                                    confirm = row
                                    return@ResourceCard
                                }
                                picking = row
                                pickingChildren = null
                                scope.launch {
                                    val kids = vm.children(row)
                                    if (kids.isEmpty()) {
                                        picking = null
                                        confirm = row
                                    } else {
                                        pickingChildren = kids
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val state = results[CloudProvider.Pt]
                item(key = "pt-switch-card") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Etkn.space.screen, vertical = 6.dp)
                            .clip(IosCardShape)
                            .background(cardColor),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("开启 PT 搜索", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = textColor)
                                Text(
                                    when {
                                        !ptStarted -> "默认关闭以防站点限流，打开开关后开始搜索"
                                        ptProgress != null -> "正在搜索站点 (${ptProgress!!.first}/${ptProgress!!.second})…"
                                        state is Load.Failed -> state.message
                                        state is Load.Ready -> "已搜到 ${state.value.size} 条，当前显示 ${ptFilteredRows.size} 条"
                                        else -> "搜索中…"
                                    },
                                    fontSize = 12.sp,
                                    color = if (state is Load.Failed) IosRed else secondaryColor,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            IosSwitch(
                                checked = ptStarted,
                                onChange = { enabled ->
                                    if (enabled) {
                                        vm.searchPt()
                                    } else {
                                        vm.resetPt()
                                        ptSelectedSites = emptySet()
                                        ptSelectedEpisodes = emptySet()
                                        ptSelectedDiscounts = emptySet()
                                        ptSelectedBadges = emptySet()
                                        ptSelectedGroups = emptySet()
                                        ptFreeOnly = false
                                        ptCompleteOnly = false
                                        ptShowRejected = false
                                    }
                                },
                            )
                        }
                    }
                }

                if (ptStarted) {
                    if (ptSiteStatuses.isNotEmpty()) {
                        item(key = "pt-site-statuses") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = Etkn.space.screen, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                item(key = "site-all") {
                                    val active = ptSelectedSites.isEmpty()
                                    FilterChipPill(
                                        text = "全部站点 (${ptRawRows.size})",
                                        selected = active,
                                        toneColor = IosBlue,
                                        dark = dark,
                                        onClick = { ptSelectedSites = emptySet() },
                                    )
                                }
                                items(ptSiteStatuses, key = { it.siteKey }) { st ->
                                    val selected = st.siteKey in ptSelectedSites
                                    val label = when {
                                        st.pending -> "${st.siteName} 搜索中…"
                                        st.rateLimited -> "${st.siteName}: 限流"
                                        st.error.isNotEmpty() -> "${st.siteName}: 失败"
                                        st.elapsedMs > 0 -> "${st.siteName}: ${st.count} (${st.elapsedMs}ms)"
                                        else -> "${st.siteName}: ${st.count}"
                                    }
                                    val tone = when {
                                        st.rateLimited -> IosOrange
                                        st.error.isNotEmpty() -> IosRed
                                        else -> IosBlue
                                    }
                                    FilterChipPill(
                                        text = label,
                                        selected = selected,
                                        toneColor = tone,
                                        dark = dark,
                                        onClick = {
                                            ptSelectedSites = if (selected) ptSelectedSites - st.siteKey else ptSelectedSites + st.siteKey
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (ptRawRows.isNotEmpty()) {
                        item(key = "pt-filter-bar") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = Etkn.space.screen, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (episodeOptions.isNotEmpty()) {
                                    item(key = "filter-episode") {
                                        FilterChipPill(
                                            text = if (ptSelectedEpisodes.isEmpty()) "季/集 ▾" else "季/集 (${ptSelectedEpisodes.size}) ▾",
                                            selected = ptSelectedEpisodes.isNotEmpty(),
                                            toneColor = IosBlue,
                                            dark = dark,
                                            onClick = { showEpisodeDialog = true },
                                        )
                                    }
                                }
                                item(key = "filter-free") {
                                    FilterChipPill(
                                        text = "仅 Free",
                                        selected = ptFreeOnly,
                                        toneColor = IosGreen,
                                        dark = dark,
                                        onClick = { ptFreeOnly = !ptFreeOnly },
                                    )
                                }
                                item(key = "filter-complete") {
                                    FilterChipPill(
                                        text = "仅全季",
                                        selected = ptCompleteOnly,
                                        toneColor = IosBlue,
                                        dark = dark,
                                        onClick = { ptCompleteOnly = !ptCompleteOnly },
                                    )
                                }
                                item(key = "filter-sort") {
                                    FilterChipPill(
                                        text = "排序: ${ptSort.label} ▾",
                                        selected = ptSort != PtSort.Recommended,
                                        toneColor = IosBlue,
                                        dark = dark,
                                        onClick = { showSortSheet = true },
                                    )
                                }
                                item(key = "filter-more") {
                                    val extraCount = ptSelectedDiscounts.size + ptSelectedBadges.size + ptSelectedGroups.size +
                                        (if (ptShowRejected) 1 else 0)
                                    FilterChipPill(
                                        text = if (extraCount == 0) "综合筛选 ▾" else "综合筛选 ($extraCount) ▾",
                                        selected = extraCount > 0,
                                        toneColor = IosBlue,
                                        dark = dark,
                                        onClick = { showMoreFilterDialog = true },
                                    )
                                }
                            }
                        }
                    }

                    if (state is Load.Ready) {
                        if (ptFilteredRows.isEmpty()) {
                            item(key = "pt-empty") {
                                Box(
                                    Modifier.fillMaxWidth().padding(horizontal = Etkn.space.screen, vertical = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (ptRawRows.isEmpty()) "暂无匹配的 PT 种子" else "当前筛选条件下没有匹配结果",
                                        fontSize = 14.sp,
                                        color = secondaryColor,
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(ptFilteredRows, key = { index, row -> row.source.str("unique_id").ifEmpty { "pt-$index" } }) { _, row ->
                                ResourceCard(
                                    row = row,
                                    submitted = row in submitted,
                                    cardColor = cardColor,
                                    textColor = textColor,
                                    secondaryColor = secondaryColor,
                                    dark = dark,
                                ) {
                                    confirm = row
                                }
                            }
                        }
                    } else if (state is Load.Loading) {
                        item(key = "pt-loading") {
                            Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                InlineLoading()
                            }
                        }
                    }
                }
            }
        }

        GlassBackBar(title, collapsed = true, haze = haze, onBack = nav::back)
    }

    // 共享池选集弹窗（iOS 风格）
    picking?.let { row ->
        val kids = pickingChildren
        var chosen by remember(row) { mutableStateOf<Set<Int>>(emptySet()) }
        IosAlertDialog(
            title = "选择要转存的集",
            message = CloudResources.label(row),
            confirmText = if (chosen.isEmpty()) "整季全转" else "转存选中 ${chosen.size} 集",
            confirmEnabled = kids != null,
            onDismiss = { picking = null; pickingChildren = null },
            onConfirm = {
                val picked = kids.orEmpty().filter { ep ->
                    val n = ep.source.int("episode_number")
                    n > 0 && n in chosen
                }
                picking = null
                pickingChildren = null
                scope.launch {
                    val result = if (picked.isEmpty()) {
                        vm.acquire(row)
                    } else {
                        var ok = 0
                        var fail = 0
                        var lastRun = 0L
                        picked.forEach { ep ->
                            vm.acquire(row, ep).fold(
                                { outcome -> ok++; if (outcome.runId > 0) lastRun = outcome.runId },
                                { fail++ },
                            )
                        }
                        if (fail == 0) Result.success(AcquireOutcome(lastRun))
                        else if (ok > 0) Result.success(AcquireOutcome(lastRun)).also {
                            message = "部分提交失败" to "成功 $ok 集，失败 $fail 集。"
                        } else Result.failure(IllegalStateException("全部提交失败"))
                    }
                    message = result.fold(
                        { outcome -> "获取任务已提交" to ((if (outcome.runId > 0) "任务 #${outcome.runId} 已创建，" else "获取任务已创建，") + "入库完成或失败时服务端会发送通知。") },
                        { "获取提交失败" to it.userMessage() },
                    )
                }
            },
        ) {
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                when {
                    kids == null -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { InlineLoading() }
                    kids.isEmpty() -> Text("这个资源没有分集信息，只能整季转存。", fontSize = 13.sp, color = secondaryColor)
                    else -> {
                        Text(
                            "共 ${kids.size} 集，点集号多选；不选 = 整季全转",
                            fontSize = 12.sp,
                            color = secondaryColor,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        kids.chunked(5).forEach { line ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                line.forEach { ep ->
                                    val n = ep.source.int("episode_number")
                                    val on = n > 0 && n in chosen
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(IosPillShape)
                                            .background(if (on) IosBlue else iosFieldColor())
                                            .clickable { if (n > 0) chosen = if (on) chosen - n else chosen + n },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (n > 0) n.toString().padStart(2, '0') else "?",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (on) Color.White else textColor,
                                        )
                                    }
                                }
                                repeat(5 - line.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }

    // 确认推送 / 获取弹窗（iOS 风格）
    confirm?.let { row ->
        val isPt = row.provider == CloudProvider.Pt
        val bodyText = if (isPt) {
            val s = row.source
            val siteName = s.str("site_name").ifEmpty { "PT" }
            val size = CloudResources.sizeText(s).ifEmpty { "未知" }
            val seeders = s.int("seeders")
            val discount = CloudResources.ptDiscountLabel(s)
            val passed = (s["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
            val rejectReason = s.str("reject_reason")
            buildString {
                append("确认推送“${row.title}”？\n\n")
                append("站点：$siteName · 大小：$size · 做种：$seeders")
                if (discount.isNotEmpty()) append("\n促销：$discount")
                if (s["hit_and_run"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) {
                    append("\n⚠️ 注意：该种子带有 H&R 考核标记，请确认保种要求。")
                }
                if (!passed && rejectReason.isNotEmpty()) {
                    append("\n⚠️ 过滤提示：$rejectReason")
                }
            }
        } else {
            CloudResources.label(row) + "\n\n将按 ETKN 配置转存或获取并入库；可能消耗服务端资源积分。"
        }
        IosAlertDialog(
            title = if (isPt) "确认推送 PT 种子下载" else "确认获取此版本",
            message = bodyText,
            confirmText = if (isPt) "确认推送" else "确认获取",
            onDismiss = { confirm = null },
            onConfirm = {
                confirm = null
                scope.launch {
                    message = vm.acquire(row).fold(
                        { outcome ->
                            if (isPt) {
                                val target = outcome.downloader.takeIf { it.isNotEmpty() }?.let { "下载器「$it」" } ?: "默认下载器"
                                "PT 种子已推送" to "PT 种子已推送至${target}，下载完成后将自动整理入库"
                            } else {
                                "获取任务已提交" to ((if (outcome.runId > 0) "任务 #${outcome.runId} 已创建，" else "获取任务已创建，") + "入库完成或失败时服务端会发送通知。")
                            }
                        },
                        { (if (isPt) "推送下载失败" else "获取提交失败") to it.userMessage() },
                    )
                }
            },
        )
    }

    message?.let { (head, body) ->
        IosAlertDialog(
            title = head,
            message = body,
            confirmText = "知道了",
            dismissText = null,
            onDismiss = { message = null },
            onConfirm = { message = null },
        )
    }

    if (showSortSheet) {
        IosActionSheet(
            title = "排序方式",
            actions = PtSort.entries.map { mode ->
                IosAction(label = if (mode == ptSort) "✓ ${mode.label}" else mode.label) {
                    ptSort = mode
                    showSortSheet = false
                }
            },
            onDismiss = { showSortSheet = false },
        )
    }

    if (showEpisodeDialog) {
        PtMultiSelectDialog(
            title = "季 / 集筛选",
            options = episodeOptions,
            selected = ptSelectedEpisodes,
            cardColor = cardColor,
            textColor = textColor,
            secondaryColor = secondaryColor,
            sepColor = sepColor,
            dark = dark,
            onDismiss = { showEpisodeDialog = false },
            onConfirm = {
                ptSelectedEpisodes = it
                showEpisodeDialog = false
            },
        )
    }

    if (showMoreFilterDialog) {
        PtComprehensiveFilterDialog(
            siteOptions = siteOptions,
            episodeOptions = episodeOptions,
            discountOptions = discountOptions,
            badgeOptions = badgeOptions,
            groupOptions = groupOptions,
            rejectedCount = rejectedCount,
            selectedSites = ptSelectedSites,
            selectedEpisodes = ptSelectedEpisodes,
            selectedDiscounts = ptSelectedDiscounts,
            selectedBadges = ptSelectedBadges,
            selectedGroups = ptSelectedGroups,
            showRejected = ptShowRejected,
            cardColor = cardColor,
            textColor = textColor,
            secondaryColor = secondaryColor,
            sepColor = sepColor,
            dark = dark,
            onDismiss = { showMoreFilterDialog = false },
            onApply = { sites, eps, discounts, badges, groups, rejected ->
                ptSelectedSites = sites
                ptSelectedEpisodes = eps
                ptSelectedDiscounts = discounts
                ptSelectedBadges = badges
                ptSelectedGroups = groups
                ptShowRejected = rejected
                showMoreFilterDialog = false
            },
        )
    }
}

@Composable
private fun SectionStatusHeader(
    title: String,
    status: String,
    isError: Boolean,
    textColor: Color,
    secondaryColor: Color,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = Etkn.space.screen + 4.dp, end = Etkn.space.screen + 4.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = textColor, modifier = Modifier.weight(1f))
        Text(status, fontSize = 13.sp, color = if (isError) IosRed else secondaryColor)
    }
}

@Composable
private fun FilterChipPill(
    text: String,
    selected: Boolean,
    toneColor: Color,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) toneColor else iosCardColor()
    val fg = if (selected) Color.White else iosTextColor()
    val border = if (selected) toneColor else iosSeparatorColor()
    Box(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(0.8.dp, border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = fg, maxLines = 1)
    }
}

@Composable
private fun ResourceCard(
    row: CloudResource,
    submitted: Boolean,
    cardColor: Color,
    textColor: Color,
    secondaryColor: Color,
    dark: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Etkn.space.screen, vertical = 5.dp)
            .clip(IosCardShape)
            .background(cardColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                row.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            CloudResources.versionLabel(row).takeIf { it.isNotEmpty() }?.let { IosTonePill(it, ChipTone.Default, dark) }
            CloudResources.transferLabel(row).takeIf { it.isNotEmpty() }?.let { IosTonePill(it, if (it == "可转存") ChipTone.Info else ChipTone.Success, dark) }
            if (submitted) IosTonePill("已提交", ChipTone.Success, dark)
        }
        val chips = CloudResources.chips(row)
        if (chips.isNotEmpty()) {
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chips.forEach { IosTonePill(it.text, it.tone, dark) }
            }
        }
        if (row.provider == CloudProvider.Pt) {
            val subtitle = row.source.str("subtitle")
            if (subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = 12.sp, color = secondaryColor, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
            /**
             * 2026-12-13 **发布时间固定展示在副标题下方**。
             *
             * 刻意不塞进 `chips`：那里有 10 个 tag 上限，一旦赛季/促销/制作组
             * 等标签占满，发布时间就会被截掉，等于没加。
             * 这里是一条独立文本，只要服务端给了 published_at 就一定可见。
             */
            val publishedAt = CloudResources.ptPublishedLabel(row.source.str("published_at"))
            if (publishedAt.isNotEmpty()) {
                Text(
                    "发布 $publishedAt",
                    fontSize = 12.sp,
                    color = secondaryColor,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val washingLevel = row.source.int("washing_level")
            val washingLabel = row.source.str("washing_label")
            if (washingLevel > 0 && washingLabel.isNotEmpty()) {
                Text("🎯 $washingLabel", fontSize = 12.sp, color = IosBlue, modifier = Modifier.padding(top = 4.dp))
            }
            val passed = (row.source["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
            val rejectReason = row.source.str("reject_reason")
            if (!passed && rejectReason.isNotEmpty()) {
                Text("⚠ 已过滤：$rejectReason", fontSize = 12.sp, color = IosRed, modifier = Modifier.padding(top = 4.dp))
            }
        } else {
            val remark = (row.source["remark"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim().orEmpty()
            if (row.provider != CloudProvider.SharedPool && remark.isNotEmpty()) {
                Text(remark, fontSize = 12.sp, color = secondaryColor, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun IosTonePill(text: String, tone: ChipTone, dark: Boolean) {
    val (bg, fg) = when (tone) {
        ChipTone.Success -> if (dark) Color(0x2E34C759) to Color(0xFF30D158) else Color(0x1F34C759) to Color(0xFF1F8A3D)
        ChipTone.Warning -> if (dark) Color(0x2EFF9500) to Color(0xFFFF9F0A) else Color(0x1FFF9500) to Color(0xFFB25E00)
        ChipTone.Info -> if (dark) Color(0x2E007AFF) to Color(0xFF0A84FF) else Color(0x1A007AFF) to Color(0xFF0066CC)
        ChipTone.Default -> iosFieldColor() to Color(0xFFAEAEB2)
    }
    Box(
        Modifier.clip(IosPillShape).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

@Composable
private fun PtMultiSelectDialog(
    title: String,
    options: List<String>,
    selected: Set<String>,
    cardColor: Color,
    textColor: Color,
    secondaryColor: Color,
    sepColor: Color,
    dark: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var draft by remember(selected) { mutableStateOf(selected) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(cardColor),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = textColor, modifier = Modifier.weight(1f))
                Text(
                    if (draft.size == options.size && options.isNotEmpty()) "清空" else "全选",
                    fontSize = 14.sp,
                    color = IosBlue,
                    modifier = Modifier.clickable {
                        draft = if (draft.size == options.size) emptySet() else options.toSet()
                    },
                )
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(sepColor))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                if (options.isEmpty()) {
                    Text("当前结果暂无可筛选项", fontSize = 13.sp, color = secondaryColor)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        options.forEach { opt ->
                            val on = opt in draft
                            FilterChipPill(
                                text = opt,
                                selected = on,
                                toneColor = IosBlue,
                                dark = dark,
                                onClick = { draft = if (on) draft - opt else draft + opt },
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(sepColor))
            Row(Modifier.fillMaxWidth().height(46.dp)) {
                Box(
                    Modifier.weight(1f).fillMaxSize().clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text("取消", fontSize = 16.sp, color = IosBlue) }
                /**
                 * 2026-12-13 **中间竖线必须给固定宽度**。
                 *
                 * 原来只有 height + padding，内层 `fillMaxSize()` 在 Row 里
                 * 会先占满「剩余宽度」——而它又不是 weight 子项，测量时拿到的是
                 * 整行可用宽度，于是两个 `weight(1f)` 的「取消 / 确定」被挤成 0dp，
                 * 弹窗底部只剩一条空灰条（按钮完全点不到）。
                 */
                Box(Modifier.width(0.5.dp).height(46.dp).padding(vertical = 8.dp)) {
                    Box(Modifier.fillMaxSize().background(sepColor))
                }
                Box(
                    Modifier.weight(1f).fillMaxSize().clickable { onConfirm(draft) },
                    contentAlignment = Alignment.Center,
                ) { Text("确定", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = IosBlue) }
            }
        }
    }
}

@Composable
private fun PtComprehensiveFilterDialog(
    siteOptions: List<Pair<String, String>>,
    episodeOptions: List<String>,
    discountOptions: List<String>,
    badgeOptions: List<String>,
    groupOptions: List<String>,
    rejectedCount: Int,
    selectedSites: Set<String>,
    selectedEpisodes: Set<String>,
    selectedDiscounts: Set<String>,
    selectedBadges: Set<String>,
    selectedGroups: Set<String>,
    showRejected: Boolean,
    cardColor: Color,
    textColor: Color,
    secondaryColor: Color,
    sepColor: Color,
    dark: Boolean,
    onDismiss: () -> Unit,
    onApply: (Set<String>, Set<String>, Set<String>, Set<String>, Set<String>, Boolean) -> Unit,
) {
    var dSites by remember(selectedSites) { mutableStateOf(selectedSites) }
    var dEpisodes by remember(selectedEpisodes) { mutableStateOf(selectedEpisodes) }
    var dDiscounts by remember(selectedDiscounts) { mutableStateOf(selectedDiscounts) }
    var dBadges by remember(selectedBadges) { mutableStateOf(selectedBadges) }
    var dGroups by remember(selectedGroups) { mutableStateOf(selectedGroups) }
    var dRejected by remember(showRejected) { mutableStateOf(showRejected) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(cardColor),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("综合筛选", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = textColor, modifier = Modifier.weight(1f))
                Text(
                    "重置",
                    fontSize = 14.sp,
                    color = IosBlue,
                    modifier = Modifier.clickable {
                        dSites = emptySet()
                        dEpisodes = emptySet()
                        dDiscounts = emptySet()
                        dBadges = emptySet()
                        dGroups = emptySet()
                        dRejected = false
                    },
                )
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(sepColor))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (siteOptions.isNotEmpty()) {
                    FilterSection("站点", siteOptions.map { it.second }, dSites.mapNotNull { k -> siteOptions.firstOrNull { it.first == k }?.second }.toSet(), secondaryColor, dark) { label ->
                        val key = siteOptions.firstOrNull { it.second == label }?.first ?: return@FilterSection
                        dSites = if (key in dSites) dSites - key else dSites + key
                    }
                }
                if (episodeOptions.isNotEmpty()) {
                    FilterSection("季 / 集", episodeOptions, dEpisodes, secondaryColor, dark) { opt ->
                        dEpisodes = if (opt in dEpisodes) dEpisodes - opt else dEpisodes + opt
                    }
                }
                if (discountOptions.isNotEmpty()) {
                    FilterSection("促销状态", discountOptions, dDiscounts, secondaryColor, dark) { opt ->
                        dDiscounts = if (opt in dDiscounts) dDiscounts - opt else dDiscounts + opt
                    }
                }
                if (badgeOptions.isNotEmpty()) {
                    FilterSection("质量 / 编码 / 分辨率", badgeOptions, dBadges, secondaryColor, dark) { opt ->
                        dBadges = if (opt in dBadges) dBadges - opt else dBadges + opt
                    }
                }
                if (groupOptions.isNotEmpty()) {
                    FilterSection("制作组", groupOptions, dGroups, secondaryColor, dark) { opt ->
                        dGroups = if (opt in dGroups) dGroups - opt else dGroups + opt
                    }
                }
                if (rejectedCount > 0) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示已过滤种子 ($rejectedCount)", fontSize = 14.sp, color = textColor, modifier = Modifier.weight(1f))
                        IosSwitch(checked = dRejected, onChange = { dRejected = it })
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(sepColor))
            Row(Modifier.fillMaxWidth().height(46.dp)) {
                Box(
                    Modifier.weight(1f).fillMaxSize().clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text("取消", fontSize = 16.sp, color = IosBlue) }
                /** 2026-12-13：与 PtMultiSelectDialog 统一，中间加一条 0.5dp 细竖线。 */
                Box(Modifier.width(0.5.dp).height(46.dp).padding(vertical = 8.dp)) {
                    Box(Modifier.fillMaxSize().background(sepColor))
                }
                Box(
                    Modifier.weight(1f).fillMaxSize().clickable {
                        onApply(dSites, dEpisodes, dDiscounts, dBadges, dGroups, dRejected)
                    },
                    contentAlignment = Alignment.Center,
                ) { Text("确定", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = IosBlue) }
            }
        }
    }
}

@Composable
private fun FilterSection(
    title: String,
    options: List<String>,
    selected: Set<String>,
    secondaryColor: Color,
    dark: Boolean,
    onToggle: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = secondaryColor)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { opt ->
                FilterChipPill(
                    text = opt,
                    selected = opt in selected,
                    toneColor = IosBlue,
                    dark = dark,
                    onClick = { onToggle(opt) },
                )
            }
        }
    }
}
