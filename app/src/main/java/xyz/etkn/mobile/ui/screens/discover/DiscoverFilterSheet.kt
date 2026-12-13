package xyz.etkn.mobile.ui.screens.discover

import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.etkn.mobile.data.discover.DiscoverFilter
import xyz.etkn.mobile.data.discover.DiscoverOption
import xyz.etkn.mobile.data.discover.DiscoverOptions
import xyz.etkn.mobile.data.discover.DiscoverSort
import xyz.etkn.mobile.data.discover.PersonMatch
import xyz.etkn.mobile.data.discover.best
import xyz.etkn.mobile.ui.components.GlassSheet
import xyz.etkn.mobile.ui.theme.Corner
import xyz.etkn.mobile.ui.components.PillGap
import xyz.etkn.mobile.ui.components.PillToggle
import xyz.etkn.mobile.ui.components.EtknLoading
import xyz.etkn.mobile.ui.components.IosSlider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.PaddingValues

/** [department] = TMDb department a typed name is matched in (people pickers only). */
private enum class Picker(val title: String, val department: String = "") {
    Countries("地区"), Language("语言"), Studios("工作室"), Keywords("关键词"), Actors("演员", "Acting"), Directors("导演", "Directing"),
}

/**
 * Every filter the Web 影视探索 panel has. Short vocabularies are chips; long ones (地区, 语言,
 * 工作室, 关键词) open a searchable picker; 演员 / 导演 search TMDb people by name.
 */
@Composable
internal fun FilterSheet(
    initial: DiscoverFilter,
    options: DiscoverOptions,
    findPeople: suspend (String) -> List<PersonMatch>,
    onDismiss: () -> Unit,
    onApply: (DiscoverFilter) -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    var picker by remember { mutableStateOf<Picker?>(null) }
    GlassSheet(onDismissRequest = onDismiss, solid = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            /**
             * 2026-11-29（#317）**筛选面板重新设计**。
             *
             * 用户原话：
             * ```
             * 「探索的筛选界面，还有没有办法不让它这么乱呀，能不能重新给它设计一下啊」
             * ```
             *
             * ## 原来为什么"乱"
             * ```
             * · 排序/风格/分级 三组全是平铺标签，视觉重量完全一样
             * · 风格有十几个，一屏灰块，找不到重点
             * · 单选和多选长得一模一样，分不出哪个能多选
             * · 「包含/排除」小控件挤在标题右边
             * ```
             *
             * ## 现在
             * ```
             * 排序     → iOS 分段控件（一行，单选，白滑块）
             * 分级     → iOS 分段控件（一行，单选）
             * 风格     → 标签块，默认只显示 8 个 + 「更多」展开
             * 地区/语言 → iOS 值行（左标题 / 右值 / 蓝色箭头）
             * ```
             * 单选走分段控件、多选走标签，一眼能分出行为差异。
             */
            FilterGroup("排序") {
                IosSegmented(
                    options = DiscoverSort.entries.map { it.label },
                    selectedIndex = DiscoverSort.entries.indexOf(draft.sort),
                    onPick = { draft = draft.copy(sort = DiscoverSort.entries[it]) },
                )
            }
            if (options.genres.isNotEmpty()) {
                FilterGroup("风格", trailing = {
                    /**
                     * 2026-11-29（#310）：包含/排除做成一个 iOS 分段控件（底槽 + 白色滑块），
                     * 原来渲染成两个独立标签，看不出是"二选一"。
                     */
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp))
                            .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
                            .padding(2.dp),
                    ) {
                        listOf(false to "包含", true to "排除").forEach { (exclude, label) ->
                            val sel = draft.excludeGenres == exclude
                            Box(
                                Modifier.clip(RoundedCornerShape(6.dp))
                                    .then(if (sel) Modifier.background(if (iosDark()) Color(0xFF1C1C1E) else Color.White) else Modifier)
                                    .clickable { draft = draft.copy(excludeGenres = exclude) }
                                    .padding(horizontal = 12.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 13.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (sel) iosTextColor() else Color(0xFF3C3C43),
                                )
                            }
                        }
                    }
                }) {
                    var genresExpanded by remember { mutableStateOf(false) }
                    // 已选中的项永远显示（否则收起后会看不见自己选了什么）
                    val visible = if (genresExpanded) options.genres
                        else options.genres.filterIndexed { i, g -> i < 8 || g.value in draft.genres }
                    visible.forEach { genre ->
                        val selected = genre.value in draft.genres
                        IosFilterChip(
                            checked = selected,
                            onClick = { draft = draft.copy(genres = if (selected) draft.genres - genre.value else draft.genres + genre.value) },
                        ) { Text(genre.label) }
                    }
                    if (!genresExpanded && options.genres.size > visible.size) {
                        IosFilterChip(checked = false, onClick = { genresExpanded = true }) {
                            Text("更多 +${options.genres.size - visible.size}")
                        }
                    }
                }
            }
            if (options.ratings.isNotEmpty()) {
                FilterGroup("分级") {
                    // #317：单选也用分段控件，和多选的风格标签区分开
                    val labels = options.ratings.map { it.label.substringAfter(". ") }
                    IosSegmented(
                        options = labels,
                        selectedIndex = options.ratings.indexOfFirst { it.value == draft.rating },
                        onPick = { idx ->
                            val v = options.ratings.getOrNull(idx)?.value
                            draft = draft.copy(rating = if (v == draft.rating) null else v)
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            PickerRow(Picker.Countries.title, labels(options.countries, draft.countries)) { picker = Picker.Countries }
            PickerRow(Picker.Language.title, labels(options.languages, setOfNotNull(draft.language))) { picker = Picker.Language }
            PickerRow(Picker.Studios.title, draft.studios.toList()) { picker = Picker.Studios }
            PickerRow(Picker.Keywords.title, draft.keywords.toList()) { picker = Picker.Keywords }
            PickerRow(Picker.Actors.title, draft.actors.map { it.label }) { picker = Picker.Actors }
            PickerRow(Picker.Directors.title, draft.directors.map { it.label }) { picker = Picker.Directors }
            FilterGroup("发行年份") {}
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                YearField("从", draft.yearFrom, Modifier.weight(1f)) { draft = draft.copy(yearFrom = it) }
                YearField("到", draft.yearTo, Modifier.weight(1f)) { draft = draft.copy(yearTo = it) }
            }
            val vote = draft.minVote ?: 0f
            FilterGroup("最低评分 · ${if (vote > 0f) "%.1f".format(vote) else "不限"}") {}
            val voteState = remember { SliderState(vote, 19, 0f..9.5f) }
            voteState.value = vote
            // 2026-11-29（#255）：换 iOS 造型，与设置页滑块统一
            IosSlider(
                state = voteState,
                valueRange = 0f..9.5f,
                steps = 19,
                onValueChange = { draft = draft.copy(minVote = it.takeIf { v -> v > 0f }) },
            )
            Row(
                Modifier.fillMaxWidth().clickable { draft = draft.copy(hideInLibrary = !draft.hideInLibrary) }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("隐藏已入库", fontSize = 17.sp, color = iosTextColor(), modifier = Modifier.weight(1f))
                xyz.etkn.mobile.ui.screens.me.IosSwitch(
                    checked = draft.hideInLibrary,
                    onChange = { draft = draft.copy(hideInLibrary = it) },
                )
            }
            /**
             * #300：`OutlinedButton` 描边 + `Button` 填色 → iOS 一对按钮。
             * 重置 = 灰底浅色块（次要），应用 = 蓝底白字（主要）。
             */
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.weight(1f).height(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
                        .clickable { draft = DiscoverFilter(query = initial.query) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("重置", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = iosTextColor())
                }
                Box(
                    Modifier.weight(1f).height(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iosBlueColor())
                        .clickable { onApply(draft) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("应用", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    when (val open = picker) {
        Picker.Countries -> OptionPickerSheet(open.title, options.countries, draft.countries, multiple = true, onDismiss = { picker = null }) { draft = draft.copy(countries = it) }
        Picker.Language -> OptionPickerSheet(open.title, options.languages, setOfNotNull(draft.language), multiple = false, onDismiss = { picker = null }) { draft = draft.copy(language = it.firstOrNull()) }
        Picker.Studios -> OptionPickerSheet(open.title, options.studios, draft.studios, multiple = true, onDismiss = { picker = null }) { draft = draft.copy(studios = it) }
        Picker.Keywords -> OptionPickerSheet(open.title, options.keywords, draft.keywords, multiple = true, onDismiss = { picker = null }) { draft = draft.copy(keywords = it) }
        Picker.Actors -> PeoplePickerSheet(open, draft.actors, findPeople, onDismiss = { picker = null }) { draft = draft.copy(actors = it) }
        Picker.Directors -> PeoplePickerSheet(open, draft.directors, findPeople, onDismiss = { picker = null }) { draft = draft.copy(directors = it) }
        null -> Unit
    }
}

private fun labels(options: List<DiscoverOption>, values: Set<String>): List<String> =
    values.map { value -> options.firstOrNull { it.value == value }?.label ?: value }

@Composable
internal fun FilterGroup(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    /**
     * 2026-11-29（#300）：分组标题改 iOS 灰字。
     * 原来 `titleSmall` + `colorScheme.primary` 是主题色的 Material 小标题，
     * 用户报「筛选界面现在还是老安卓风」。
     */
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF8A8A8E),
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Row(horizontalArrangement = Arrangement.spacedBy(PillGap)) { trailing() }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(PillGap), verticalArrangement = Arrangement.spacedBy(PillGap)) { content() }
}

/** One line per long vocabulary: its name, what is chosen, and a tap to change it. */
@Composable
private fun PickerRow(title: String, chosen: List<String>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Corner.card).clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // #300：Material 排版 → iOS 值行（左标题 17sp 黑、右值 17sp 灰/蓝、尾部灰箭头）
        Text(title, fontSize = 17.sp, color = iosTextColor(), modifier = Modifier.width(80.dp))
        Text(
            chosen.joinToString("、").ifEmpty { "不限" },
            fontSize = 17.sp,
            color = if (chosen.isEmpty()) Color(0xFF8A8A8E) else iosBlueColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
            tint = Color(0xFFC7C7CC),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun YearField(label: String, value: Int?, modifier: Modifier, onChange: (Int?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.toString().orEmpty()) }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val digits = input.filter(Char::isDigit).take(4)
            text = digits
            onChange(digits.toIntOrNull()?.takeIf { digits.length == 4 && it in 1874..2100 })
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

/** Searchable list of one vocabulary; [multiple] = checkboxes, else picking one closes it. */
@Composable
private fun OptionPickerSheet(
    title: String,
    options: List<DiscoverOption>,
    selected: Set<String>,
    multiple: Boolean,
    onDismiss: () -> Unit,
    onChange: (Set<String>) -> Unit,
) {
    var chosen by remember { mutableStateOf(selected) }
    var search by remember { mutableStateOf("") }
    val shown = remember(options, search) { options.filter { search.isBlank() || it.label.contains(search.trim(), ignoreCase = true) } }
    GlassSheet(onDismissRequest = { onChange(chosen); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (chosen.isNotEmpty()) TextButton(onClick = { chosen = emptySet() }) { Text("清除") }
            }
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                placeholder = { Text("搜索") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(shown, key = { it.value }) { option ->
                    val on = option.value in chosen
                    OptionRow(option.label, on) {
                        if (multiple) {
                            chosen = if (on) chosen - option.value else chosen + option.value
                        } else {
                            chosen = if (on) emptySet() else setOf(option.value)
                            onChange(chosen)
                            onDismiss()
                        }
                    }
                }
            }
            if (multiple) {
                Button(onClick = { onChange(chosen); onDismiss() }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) { Text("完成") }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/**
 * Actors / directors: search TMDb people by name and tap to pick several. Confirming with a name
 * typed but nobody tapped picks the most likely person for it ([best]), so 完成 or the
 * keyboard's search key right after typing a name does what it says.
 */
@Composable
private fun PeoplePickerSheet(
    picker: Picker,
    selected: List<DiscoverOption>,
    findPeople: suspend (String) -> List<PersonMatch>,
    onDismiss: () -> Unit,
    onChange: (List<DiscoverOption>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(selected) }
    var search by remember { mutableStateOf("") }
    // Results belong to [answered]; [tapped] = someone was picked from them since the last edit.
    var results by remember { mutableStateOf<List<PersonMatch>>(emptyList()) }
    var answered by remember { mutableStateOf("") }
    var tapped by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var notFound by remember { mutableStateOf(false) }
    val query = search.trim()

    LaunchedEffect(query) {
        tapped = false
        notFound = false
        if (query.isEmpty()) {
            results = emptyList()
            answered = ""
            return@LaunchedEffect
        }
        delay(300)
        loading = true
        results = findPeople(query)
        answered = query
        loading = false
    }

    fun toggle(person: DiscoverOption) {
        chosen = if (chosen.any { it.value == person.value }) chosen.filterNot { it.value == person.value } else chosen + person
    }

    fun confirm() = scope.launch {
        if (query.isNotEmpty() && !tapped) {
            val matches = if (answered == query) results else findPeople(query)
            val person = matches.best(query, picker.department)
            if (person == null) {
                notFound = true
                return@launch
            }
            if (chosen.none { it.value == person.id }) chosen = chosen + person.option
        }
        onChange(chosen)
        onDismiss()
    }

    GlassSheet(onDismissRequest = { onChange(chosen); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Text(picker.title, style = MaterialTheme.typography.titleLarge)
            if (chosen.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(PillGap),
                    verticalArrangement = Arrangement.spacedBy(PillGap),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    chosen.forEach { person ->
                        IosFilterChip(checked = true, onClick = { toggle(person) }) {
                            Text(person.label)
                            Icon(Icons.Rounded.Close, "移除", Modifier.padding(start = 6.dp).size(16.dp))
                        }
                    }
                }
            }
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                placeholder = { Text("输入姓名") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (loading) EtknLoading(Modifier.size(24.dp), size = 4.dp) },
                isError = notFound,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { confirm() }),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            if (notFound) {
                Text("没有找到“$query”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(results, key = { it.id }) { person ->
                    OptionRow(person.name, chosen.any { it.value == person.id }, detail = personDetail(person)) {
                        tapped = true
                        toggle(person.option)
                    }
                }
            }
            Button(onClick = { confirm() }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) { Text("完成") }
        }
    }
}

private fun personDetail(person: PersonMatch): String {
    val role = when (person.department) {
        "Acting" -> "演员"
        "Directing" -> "导演"
        "Writing" -> "编剧"
        "Production" -> "制片"
        else -> person.department
    }
    return listOf(role, person.knownFor).filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
private fun OptionRow(label: String, checked: Boolean, detail: String = "", onClick: () -> Unit) {
    val color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().clip(Corner.card).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (checked) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
}


/**
 * iOS 风格的筛选标签（2026-11-29，#310）。
 *
 * 替代 Material 的 `PillToggle`（胶囊形 ToggleButton，选中态是主题色填充 +
 * 涟漪动画），后者是筛选面板里最扎眼的"安卓味"。
 *
 * ## 样式（对齐 iOS 系统「筛选」控件）
 * ```
 * 未选中   浅灰底 #E3E3E8 + #3C3C43 文字，7dp 圆角、32dp 高
 * 选中     蓝底 #007AFF + 白字，同样圆角高度
 * 文字     14sp Medium
 * 无涟漪、无边框
 * ```
 *
 * ## 为什么不直接改 PillToggle
 *
 * `PillToggle` 是全项目共用的（设置页、选集区间等都用），
 * 改它会连带影响那些页面。这里只给筛选面板做一份。
 */
@Composable
internal fun IosFilterChip(
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier.height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    !enabled -> Color(0xFFEDEDF0)
                    checked -> iosBlueColor()
                    else -> Color(0xFFE3E3E8)
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}


/**
 * iOS 分段控件（2026-11-29，#317）。
 *
 * 用于筛选面板里的**单选**组（排序、分级）。
 * ```
 * 底槽 #E3E3E8 / 9dp 圆角 / 2dp 内边距
 * 选中块 纯白 / 7dp 圆角
 * 文字 13sp，选中 SemiBold 黑，未选中 #3C3C43
 * ```
 * 和多选的 [IosFilterChip] 形成明确区分：分段=单选，标签=多选。
 */
@Composable
internal fun IosSegmented(
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (iosDark()) Color(0xFF2C2C2E) else Color(0xFFE3E3E8))
            .padding(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val sel = index == selectedIndex
            Box(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .then(if (sel) Modifier.background(if (iosDark()) Color(0xFF1C1C1E) else Color.White) else Modifier)
                    .clickable { onPick(index) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sel) iosTextColor() else Color(0xFF3C3C43),
                    maxLines = 1,
                )
            }
        }
    }
}
