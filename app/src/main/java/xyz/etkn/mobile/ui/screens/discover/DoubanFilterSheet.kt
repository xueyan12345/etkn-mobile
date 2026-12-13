package xyz.etkn.mobile.ui.screens.discover

import xyz.etkn.mobile.ui.screens.me.iosFieldColor
import xyz.etkn.mobile.ui.screens.me.iosDark
import xyz.etkn.mobile.ui.screens.me.iosBlueColor
import xyz.etkn.mobile.ui.screens.me.iosTextColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.etkn.mobile.ui.components.GlassSheet
import xyz.etkn.mobile.ui.components.PillGap

/**
 * 2026-12-05（豆瓣数据源接入）**豆瓣筛选面板**。
 *
 * 与 TMDb 那套 `FilterSheet` 分开写，因为豆瓣的筛选语义完全不同：
 * ```
 * 排序  单选：U 综合热度 / R 最新上映 / S 评分最高 / T 标记最多
 * 风格  多选：喜剧 爱情 动作 科幻 动画 悬疑 犯罪 惊悚 冒险 音乐 剧情 奇幻 恐怖 纪录片
 * 地区  多选：华语 欧美 韩国 日本 中国大陆 美国 中国香港 中国台湾 英国
 * 年代  多选：2026 2025 2024 2023 2022 2021 2020年代 2010年代 2000年代
 * ```
 * 标签全部按豆瓣 `tags` 原样逗号拼接传给服务端（不做本地映射）。
 *
 * 复用 `FilterSheet` 里的视觉组件（`FilterGroup` / `IosSegmented` / `IosFilterChip` /
 * `IosSegmented`），保证两个面板看起来是同一套东西。
 */
@Composable
internal fun DoubanFilterSheet(
    sort: String,
    tags: List<String>,
    onDismiss: () -> Unit,
    onApply: (String, List<String>) -> Unit,
) {
    var draftSort by remember { mutableStateOf(sort.ifEmpty { "U" }) }
    var draftTags by remember { mutableStateOf(tags) }
    GlassSheet(onDismissRequest = onDismiss, solid = true) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        ) {
            Text(
                "豆瓣筛选",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = iosTextColor(),
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )
            FilterGroup("排序") {
                IosSegmented(
                    options = DOUBAN_SORTS.map { it.second },
                    selectedIndex = DOUBAN_SORTS.indexOfFirst { it.first == draftSort },
                    onPick = { index -> DOUBAN_SORTS.getOrNull(index)?.let { draftSort = it.first } },
                )
            }
            DoubanTagGroup("风格", DOUBAN_GENRES, draftTags) { draftTags = it }
            DoubanTagGroup("地区", DOUBAN_REGIONS, draftTags) { draftTags = it }
            DoubanTagGroup("年代", DOUBAN_YEARS, draftTags) { draftTags = it }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.weight(1f).height(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iosFieldColor())
                        .clickable {
                            draftSort = "U"
                            draftTags = emptyList()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("重置", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = iosTextColor())
                }
                Box(
                    Modifier.weight(1f).height(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(iosBlueColor())
                        .clickable { onApply(draftSort, draftTags) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("应用", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 一组豆瓣标签（多选，选中蓝字蓝底）。 */
@Composable
private fun DoubanTagGroup(
    title: String,
    values: List<String>,
    selected: List<String>,
    onChange: (List<String>) -> Unit,
) {
    FilterGroup(title) {
        // FilterGroup 内部已经是 FlowRow，这里直接放 chip，不要再套一层（嵌套会错乱换行）
        values.forEach { value ->
            IosFilterChip(
                checked = value in selected,
                onClick = { onChange(if (value in selected) selected - value else selected + value) },
            ) { Text(value) }
        }
    }
}

/** 排序代码 → 显示名（顺序即面板里的顺序）。 */
internal val DOUBAN_SORTS = listOf(
    "U" to "综合热度",
    "R" to "最新上映",
    "S" to "评分最高",
    "T" to "标记最多",
)

internal val DOUBAN_GENRES = listOf(
    "喜剧", "爱情", "动作", "科幻", "动画", "悬疑", "犯罪", "惊悚",
    "冒险", "音乐", "剧情", "奇幻", "恐怖", "纪录片",
)

internal val DOUBAN_REGIONS = listOf(
    "华语", "欧美", "韩国", "日本", "中国大陆", "美国", "中国香港", "中国台湾", "英国",
)

internal val DOUBAN_YEARS = listOf(
    "2026", "2025", "2024", "2023", "2022", "2021", "2020年代", "2010年代", "2000年代",
)
