package xyz.etkn.mobile.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import kotlinx.serialization.Serializable
import androidx.compose.ui.unit.dp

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
 * 2026-12-14 用户口径：**内置浏览器页**（探索页右侧 MADREEL 入口）。
 *
 * 用路线参数带标题和地址，避免在页面里写死站点 ——
 * 以后再加别的内置站点不用动导航层。
 */
/**
 * 2026-12-14 内置浏览器路由。
 *
 * **2027-01-02 改**：站点把 `/r/{key}` 的 key 换成服务端下发的随机串了，
 * 客户端算不出来（旧 XOR 算法现在返「资源地址无效」）。
 * 所以改成：打开站点首页后注入一段 JS，走 v2 浏览器签名调 `/tmdb/search`
 * 拿到 `detail_url` 再跳（见 [xyz.etkn.mobile.webview.MadreelJump]）。
 *
 * 路由里只放短参数（标题/TMDB ID/类型），JS 在页面里现拼 ——
 * 别把 3KB 的脚本塞进导航 route。
 */
@Serializable data class WebViewRoute(
    val title: String,
    val url: String,
    val jumpTitle: String = "",
    val jumpTmdbId: Int = 0,
    val jumpMediaType: String = "",
)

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
/**
 * 2026-12-05（方案 1：苹果媒体精致剪影风）**Dock 四个图标改为自绘矢量**。
 *
 * 原来用 Material 的 Outlined/Rounded 两套，视觉重量不统一（音乐那个是多层带边框，
 * 另外三个是单层轮廓/单层实心）。这里统一成 24×24 单层实心剪影，
 * 内部细节靠 `EvenOdd` 填充规则镂空出来，不依赖任何额外图标库。
 */
private fun buildSolidIcon(name: String, pathData: String, evenOdd: Boolean = false): ImageVector =
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(pathData).toNodes(),
            pathFillType = if (evenOdd) {
                androidx.compose.ui.graphics.PathFillType.EvenOdd
            } else {
                androidx.compose.ui.graphics.PathFillType.NonZero
            },
            fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
        )
    }.build()

/** 首页：场记板外形 + 打板斜条 + 内部镂空播放三角。 */
private val DockHomeIcon: ImageVector by lazy {
    buildSolidIcon(
        "DockHome",
        "M5,4 H19 C20.66,4 22,5.34 22,7 V17 C22,18.66 20.66,20 19,20 H5 C3.34,20 2,18.66 2,17 V7 C2,5.34 3.34,4 5,4 Z " +
            "M6.5,4 L8.5,8 H10.5 L8.5,4 Z M11.5,4 L13.5,8 H15.5 L13.5,4 Z M16.5,4 L18.5,8 H20.5 L18.5,4 Z " +
            "M3.5,8.2 H20.5 V9.5 H3.5 Z " +
            "M10.2,11.6 L15.6,14.5 L10.2,17.4 Z",
        evenOdd = true,
    )
}

/** 音乐：双音符实心剪影（符头 + 符干 + 符杠）。 */
private val DockMusicIcon: ImageVector by lazy {
    buildSolidIcon(
        "DockMusic",
        "M19,3 L9,5.2 C8.45,5.32 8,5.81 8,6.38 V15.55 C7.38,15.2 6.66,15 5.9,15 C3.75,15 2,16.57 2,18.5 " +
            "C2,20.43 3.75,22 5.9,22 C8.05,22 9.8,20.43 9.8,18.5 V9.8 L18.2,7.95 V13.55 " +
            "C17.58,13.2 16.86,13 16.1,13 C13.95,13 12.2,14.57 12.2,16.5 C12.2,18.43 13.95,20 16.1,20 " +
            "C18.25,20 20,18.43 20,16.5 V4.2 C20,3.42 19.65,2.85 19,3 Z",
    )
}

/** 探索：圆盘指南针 + 镂空指针（EvenOdd 让指针区域透出底色）。 */
private val DockDiscoverIcon: ImageVector by lazy {
    buildSolidIcon(
        "DockDiscover",
        "M12,2 C17.52,2 22,6.48 22,12 C22,17.52 17.52,22 12,22 C6.48,22 2,17.52 2,12 C2,6.48 6.48,2 12,2 Z " +
            "M16.24,7.76 L10.2,10.2 L7.76,16.24 L13.8,13.8 Z M12,11.1 A0.9,0.9 0 1,0 12,12.9 A0.9,0.9 0 1,0 12,11.1 Z",
        evenOdd = true,
    )
}

/**
 * 2026-12-06（第 4 个标签改成「设置」）**苹果 SF Symbols 风格的实心圆润齿轮**。
 *
 * 与前面三个（场记板 / 双音符 / 指南针）保持同一套语言：24×24 单层实心剪影，
 * 中心圆孔靠 EvenOdd 镂空；八个齿做得圆润，不是 Material Settings 那种硬角。
 * 枚举名仍是 `TopLevel.Me`，只换显示文案与图标 —— 路由、长按切账号全部不受影响。
 */
private val DockSettingsIcon: ImageVector by lazy {
    buildSolidIcon(
        "DockSettings",
        "M19.14,12.94 C19.18,12.64 19.2,12.33 19.2,12 C19.2,11.68 19.18,11.36 19.13,11.06 L21.16,9.48 " +
            "C21.34,9.34 21.39,9.07 21.28,8.86 L19.36,5.54 C19.24,5.33 18.99,5.26 18.77,5.33 L16.38,6.29 " +
            "C15.88,5.91 15.35,5.59 14.76,5.35 L14.4,2.81 C14.36,2.57 14.16,2.4 13.92,2.4 H10.08 " +
            "C9.84,2.4 9.65,2.57 9.61,2.81 L9.25,5.35 C8.66,5.59 8.12,5.92 7.63,6.29 L5.24,5.33 " +
            "C5.02,5.25 4.77,5.33 4.65,5.54 L2.74,8.86 C2.62,9.08 2.66,9.34 2.86,9.48 L4.89,11.06 " +
            "C4.84,11.36 4.8,11.69 4.8,12 C4.8,12.31 4.82,12.64 4.87,12.94 L2.84,14.52 " +
            "C2.66,14.66 2.61,14.93 2.72,15.14 L4.64,18.46 C4.76,18.67 5.01,18.74 5.23,18.67 L7.62,17.71 " +
            "C8.12,18.09 8.65,18.41 9.24,18.65 L9.6,21.19 C9.65,21.43 9.84,21.6 10.08,21.6 H13.92 " +
            "C14.16,21.6 14.36,21.43 14.39,21.19 L14.75,18.65 C15.34,18.41 15.88,18.09 16.37,17.71 " +
            "L18.76,18.67 C18.98,18.75 19.23,18.67 19.35,18.46 L21.27,15.14 C21.39,14.92 21.34,14.66 21.15,14.52 " +
            "L19.14,12.94 Z " +
            "M12,15.6 C10.01,15.6 8.4,13.99 8.4,12 C8.4,10.01 10.01,8.4 12,8.4 " +
            "C13.99,8.4 15.6,10.01 15.6,12 C15.6,13.99 13.99,15.6 12,15.6 Z",
        evenOdd = true,
    )
}

/** 我的：圆润人像剪影（头 + 肩，重心比 Material Person 略低更稳）。 */
private val DockMeIcon: ImageVector by lazy {
    buildSolidIcon(
        "DockMe",
        "M12,11.2 C14.32,11.2 16.2,9.32 16.2,7 C16.2,4.68 14.32,2.8 12,2.8 C9.68,2.8 7.8,4.68 7.8,7 " +
            "C7.8,9.32 9.68,11.2 12,11.2 Z " +
            "M12,13.4 C7.7,13.4 4.2,15.65 4.2,18.9 C4.2,19.85 4.95,20.5 6.0,20.5 H18.0 C19.05,20.5 19.8,19.85 19.8,18.9 " +
            "C19.8,15.65 16.3,13.4 12,13.4 Z",
    )
}

enum class TopLevel(val route: Any, val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    /**
     * 首页：保留 Home（唯一在项目里验证过存在的房子图标）。
     * 曾想换 Cottage（屋顶更圆），但无法确认 Outlined/Rounded 两个变体都存在，
     * 冒然写会 Unresolved reference。先用已确认的。
     */
    Home(HomeRoute, "首页", DockHomeIcon, DockHomeIcon),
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
    Music(MusicRoute, "音乐", DockMusicIcon, DockMusicIcon),
    /**
     * 探索：保留 Explore（项目里验证过）。
     * TravelExplore 是更简洁的地球+镜，但同样无法确认两个变体都在，
     * 先用已确认的，避免 CI 报 Unresolved reference。
     */
    Discover(DiscoverRoute, "探索", DockDiscoverIcon, DockDiscoverIcon),
    Search(SearchRoute, "搜索", Icons.Outlined.Search, Icons.Rounded.Search),
    /** Person：只有头肩，没有外圈 —— 对应 SF 的 person。 */
    Me(MeRoute, "设置", DockSettingsIcon, DockSettingsIcon),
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
