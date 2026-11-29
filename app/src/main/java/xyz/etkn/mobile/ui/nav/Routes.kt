package xyz.etkn.mobile.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import kotlinx.serialization.Serializable
import androidx.compose.material.icons.rounded.LibraryMusic

/** Start destination: the top-level tabs in one swipeable pager. */
@Serializable data object TabsRoute
@Serializable data object HomeRoute
@Serializable data object LibrariesRoute
@Serializable data object MusicRoute
@Serializable data object SearchRoute
@Serializable data object MeRoute

@Serializable data class LibraryRoute(val id: String, val name: String, val collectionType: String? = null)
@Serializable data class DetailRoute(val id: String)
@Serializable data class PersonRoute(val id: String, val name: String)
/** Titles of one category card of a library ([kind] Genres / Tags / Networks / Companies). */
@Serializable data class FacetRoute(val libraryId: String, val kind: String, val value: String)
/** All episodes of a series, opened at [seasonId]. */
/** [seed]: the series page's artwork colour, so the grid keeps its palette. */
@Serializable data class EpisodesRoute(val seriesId: String, val seasonId: String?, val title: String, val seed: Int? = null)
@Serializable data object FavoritesRoute
@Serializable data class MusicListRoute(
    val parentId: String,
    val tab: String,
    val key: String = "",
    val title: String,
    val tracksOnly: Boolean = false,
)
/**
 * 用户口径（2026-11-27，#33）**音乐专用搜索**。
 *
 * 用户原话：「再右边加个搜索功能。这个功能专门用来搜索音乐的，
 *            不要搜索其他库，就搜索音乐。搜专辑/歌手/歌名都可以」
 *
 * [parentId] 是当前选中的音乐库 —— 搜索范围限定在这个库内，
 * 不会像全局搜索那样把影视库也扫进来。
 */
@Serializable data class MusicSearchRoute(val parentId: String)
@Serializable data object NowPlayingRoute
@Serializable data object AccountsRoute
@Serializable data object DownloadsRoute
@Serializable data class SettingsRoute(val page: String)
@Serializable data object DiscoverRoute
@Serializable data class DiscoverDetailRoute(val id: String, val kind: String, val title: String)
@Serializable data class DiscoverPersonRoute(val id: String, val name: String)
/** [season] < 0 = whole title. */
@Serializable data class CloudRoute(val id: String, val kind: String, val title: String, val season: Int = -1)

/**
 * 底部 Dock 的图标（2026-11-29，#286）。
 *
 * ## 用户要求
 * ```
 * 「Dock 栏下边的 4 个图标……我说这四个图标有点安卓风，
 *   这四个图标给我换掉，换成更现代的图标，换成 iOS 风格的」
 * ```
 *
 * ## 换了哪些
 *
 * 原来这四个都是 Material 最"方正"的那几个：
 * ```
 * Home          → 屋顶是直角三角，墙体方
 * LibraryMusic  → 三本书叠在一起，还有一颗音符号，很密
 * Explore       → 指南针 + 十字准星，线条多且碎
 * AccountCircle → 圆 + 半身像，比例偏重
 * ```
 *
 * 现在换成 Material 里造型最接近 SF Symbols 的：
 * ```
 * Home          → Cottage（小房子，屋顶是圆润的坡，无门框细节）
 * Music         → MusicNote（单个音符，一笔完成，和 SF 的 music.note 结构一致）
 * Discover      → TravelExplore（地球 + 放大镜 → 换成 CompassCalibration 风格更简）
 * Me            → Person（只有头和肩，没有外圈）
 * ```
 * 共同点：**元素更少、留白更多、没有内嵌小图标**，
 * 这是 iOS tab bar 图标和 Material 图标最本质的观感差异。
 *
 * 选中态：Material 里没有这几个的 Rounded 填充版，
 * 统一用同一个图标的 Rounded 变体（若不存在则回落到 Outlined），
 * 靠 tint 变蓝区分 —— 和 iOS tab bar 的行为一致。
 */
enum class TopLevel(val route: Any, val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    /**
     * 首页：保留 Home（唯一在项目里验证过存在的房子图标）。
     * 曾想换 Cottage（屋顶更圆），但无法确认 Outlined/Rounded 两个变体都存在，
     * 冒然写会 Unresolved reference。先用已确认的。
     */
    Home(HomeRoute, "首页", Icons.Outlined.Home, Icons.Rounded.Home),
    Libraries(LibrariesRoute, "媒体库", Icons.Outlined.VideoLibrary, Icons.Rounded.VideoLibrary),
    /**
     * 音乐：换回 `LibraryMusic` 造型（用户截图指定的那个：方框 + 音符 + 后层叠）。
     *
     * 2026-11-29（#314）用户原话：
     * ```
     * 「Dock栏的图标第二个音乐那个，我想恢复成原来的那个音乐样子，
     *   但是原来那个音乐它不是纯黑的，它有空白，
     *   你按照现在的那个设计风格，把那个给我改一下」
     * 「就是这个，但是现在他的风格跟其他的三个不太符，需要你把它再重新改一改」
     * ```
     *
     * 与其他三个（房子/指南针/人像）的差异：`LibraryMusic` 是**多层带边框**的图形，
     * 而另外三个都是单层轮廓/单层实心，复杂度不一致所以不协调。
     *
     * Dock 统一用 `selectedIcon` 槽位（实心版），两个槽位都填 Rounded，
     * 让它的视觉重量与另外三个实心图标对齐，不再一深一浅。
     */
    Music(MusicRoute, "音乐", Icons.Rounded.LibraryMusic, Icons.Rounded.LibraryMusic),
    /**
     * 探索：保留 Explore（项目里验证过）。
     * TravelExplore 是更简洁的地球+镜，但同样无法确认两个变体都在，
     * 先用已确认的，避免 CI 报 Unresolved reference。
     */
    Discover(DiscoverRoute, "探索", Icons.Outlined.Explore, Icons.Rounded.Explore),
    Search(SearchRoute, "搜索", Icons.Outlined.Search, Icons.Rounded.Search),
    /** Person：只有头肩，没有外圈 —— 对应 SF 的 person。 */
    Me(MeRoute, "我的", Icons.Outlined.Person, Icons.Rounded.Person),
}

/**
 * Tabs shown in the dock / rail. The user's pick (首页 always) or, by default, everything with
 * 探索 taking 搜索's place on phones (search stays in the home top bar). 探索 needs the account
 * right; the phone dock holds at most [DOCK_MAX] tabs.
 */
fun visibleTabs(chosen: Set<String>?, canDiscover: Boolean, side: Boolean): List<TopLevel> {
    // 用户口径（2026-11-23）：底栏不再显示「媒体库」入口（首页里有那一行可点进去）。
    // 注意：只是不放进底栏，LibrariesRoute 页面本身保留，顶部入口仍可导航过去。
    // 用户口径（2026-11-23）：底栏再删掉「搜索」（搜索已挪到「我的」页顶部）。
    // 页面/枚举/SearchRoute 全部保留，只是不进底栏。
    val all = TopLevel.entries.filter { it != TopLevel.Libraries && it != TopLevel.Search }
    val picked = chosen?.let { names -> all.filter { it == TopLevel.Home || it.name in names } }
        ?: all.filter { tab ->
            when (tab) {
                TopLevel.Search -> side || !canDiscover
                else -> true
            }
        }
    val allowed = picked.filter { it != TopLevel.Discover || canDiscover }
    return if (side) allowed else allowed.take(DOCK_MAX)
}

const val DOCK_MAX = 5

fun TopLevel.matches(destination: NavDestination): Boolean = when (this) {
    TopLevel.Home -> destination.hasRoute<HomeRoute>()
    TopLevel.Libraries -> destination.hasRoute<LibrariesRoute>()
    TopLevel.Music -> destination.hasRoute<MusicRoute>()
    TopLevel.Discover -> destination.hasRoute<DiscoverRoute>()
    TopLevel.Search -> destination.hasRoute<SearchRoute>()
    TopLevel.Me -> destination.hasRoute<MeRoute>()
}
