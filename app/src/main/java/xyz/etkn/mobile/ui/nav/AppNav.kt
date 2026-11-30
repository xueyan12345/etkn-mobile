package xyz.etkn.mobile.ui.nav

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import xyz.etkn.mobile.data.model.Item
import xyz.etkn.mobile.graph
import xyz.etkn.mobile.player.PlayerLauncher
import kotlinx.coroutines.launch
import xyz.etkn.mobile.ui.screens.detail.DetailSeed

/** Thin navigation facade so screens never touch the NavController directly. */
@Stable
class AppNav(
    private val controller: NavHostController,
    private val context: Context,
    /** 点击时查续播用（不阻塞 UI 线程）。由 MainShell 传入 composition 的 scope。 */
    private val scope: kotlinx.coroutines.CoroutineScope,
) {

    fun back() {
        controller.popBackStack()
    }

    /** Tabs in the pager and how to move it; set by MainShell. */
    internal var tabs: List<TopLevel> = emptyList()
    internal var selectTab: (TopLevel) -> Unit = {}

    /** A tab in the pager is shown there (over pages are closed); any other opens as a page. */
    fun top(destination: TopLevel) {
        if (destination !in tabs) {
            to(destination.route)
            return
        }
        if (controller.currentDestination?.hasRoute<TabsRoute>() != true) controller.popBackStack<TabsRoute>(inclusive = false)
        selectTab(destination)
    }

    fun to(route: Any) = controller.navigate(route) { launchSingleTop = true }

    /**
     * **进详情页前预取头图**（2026-11-30 修「进详情页头图闪一下」）。
     *
     * 用户原话：
     * ```
     * 「直接点击就直接取图，没有图，就灰色，图有了直接就覆盖就完事了呗」
     * 「不闪就行」
     * ```
     *
     * ## 闪的根因
     * 详情页头图请求的是 **1080 宽**那张（bucket 1080）；
     * 列表卡片请求的是 **480 宽**（bucket 480）。
     * ```
     * URL 不同 → Coil 磁盘/内存都命中不了 → 进页面后必须重新下载
     * → 那 0.3~0.5 秒只能看到灰底 → 用户以为"闪了一下"
     * ```
     *
     * ## 修法：点下去的那一瞬间就开始下载
     * 用户从列表页看到点击卡片 → 手指抬起 → 导航 → 详情页首帧。
     * 这中间有 200~400ms，足够发起请求并解析一部分。
     * 所以在**导航之前**用同一套 URL 规则把图请求进 Coil 缓存，
     * 等详情页真正要画的时候，内存/磁盘里大概率已经有了 → 首帧就是图，不闪。
     *
     * ## 注意
     * ```
     * · 只是预取，**不阻塞导航** —— 用户点击依然零延迟跳转
     * · 失败也不影响任何功能（图到时候照常加载）
     * · 宽度用 1080，与详情页头图完全一致，才能真正命中
     * ```
     */
    private fun prefetchHero(item: Item) {
        runCatching {
            val session = context.graph.sessions.current ?: return
            val urls = xyz.etkn.mobile.data.api.ImageUrls(session.server, session.userId)
            /**
             * 详情页头图的实际算法（见 DetailScreen）：
             * ```
             * stableId = artFor.seriesId ?: artFor.id
             * 优先 Backdrop + tag，其次 Primary + tag
             * ```
             * 宽度取 1080（详情页手机端 bucket），保证 URL 完全一致。
             */
            val stableId = item.seriesId?.takeIf { it.isNotBlank() } ?: item.id
            /**
             * **宽度必须和详情页算出来的完全一致**，否则 URL 不同、缓存命中不了。
             * 详情页用 `maxWidth.px()`（屏幕宽度像素），再经 `bucket()` 归档。
             * 这里照同样规则算：屏幕宽 → bucket。
             */
            // 详情页的 widthPx 就是屏幕宽度像素；image() 内部会再 bucket 归档，
            // 这里传屏幕真实宽度即可，两边的最终 URL 因此完全一致。
            val targetPx = context.resources.displayMetrics.widthPixels
            val url = item.backdropTags.firstOrNull()?.let { tag ->
                runCatching { urls.image(stableId, "Backdrop", targetPx, tag) }.getOrNull()
            } ?: item.imageTags["Primary"]?.let { tag ->
                runCatching { urls.image(stableId, "Primary", targetPx, tag) }.getOrNull()
            } ?: return
            scope.launch {
                runCatching {
                    coil3.SingletonImageLoader.get(context).enqueue(
                        coil3.request.ImageRequest.Builder(context)
                            .data(url)
                            .build(),
                    )
                }
            }
        }
    }

    /** The title an item belongs to: an episode opens its series, anything else itself. */
    fun openTitle(item: Item) {
        val series = item.seriesId
        if (item.isEpisode && series != null) {
            DetailSeed.put(item)          // 先存种子，详情页首帧就能画出标题/封面
            to(DetailRoute(series))
        } else open(item)
    }

    /**
     * 用户口径（2026-11-23，列表页点击行为）：
     * · 这部剧有播放记录 → 直接进续播那一集的单集详情页（第二层）
     * · 没有播放记录 → 进剧集详情页（第一层）
     *
     * ⚠️ 曾经写成「点击时 await 网络请求查续播再跳」，实测后果是点击全部没反应：
     * 列表接口 LIST_FIELDS 本来就带 UserData，续播进度本地就有；再发一次请求不但慢，
     * 失败一次还让整次点击静默失效（严重 bug）。现在改成「先立刻跳，再后台补正」：
     *   1. 同步判断本地是否有播放记录 → 立即 navigate（点击零延迟，绝不会没反应）
     *   2. 只有确实有播放记录、但不知道是哪一集时，才后台查一次，拿到后替换成那一集
     */
    /**
     * 用户口径（2026-11-23）：点剧集 → 有播放记录就进「上次看到的那一集」，没有就进剧集详情页。
     *
     * ⚠️ 这个函数**绝不能发网络请求**。前两轮的教训：
     *  · 第一轮把跳转包在 scope.launch{ 请求; 跳转 } 里 → 请求失败就静默不跳，点了没反应
     *  · 第二轮虽然查到了，但是「先跳第一层再替换成第二层」两次导航 → 闪跳 / 被 singleTop 拦下
     *
     * 现在：首页手里本来就有续播列表（data.resume，每条是 Episode，自带 SeriesId），
     * 直接本地匹配 → 立刻同步导航。零请求、零延迟、绝不会点不动。
     *
     * @param resume 首页/列表页已经拿到的续播条目（提供不了就传空，走剧集详情页）
     */
    fun openSmart(item: Item, resume: List<Item> = emptyList()) {
        if (!item.isSeries) { open(item); return }
        // 本地找：这部剧是否有正在看的单集
        val watching = resume.firstOrNull { it.seriesId == item.id || it.id == item.id }
        /**
         * 用户口径（2026-11-28，#155）**点进去内容立刻在，不要白屏**。
         *
         * 用户原话：
         * ```
         * 「进详情页还是没有人家 HILS 快、丝滑，人家那个好像有提前占位似的……
         *   人家那个不用转圈，也不用闪一下白屏」
         * ```
         *
         * 这里拿到的 `watching`（续播单集）或 `item`（剧集）
         * 本身就带标题/封面/简介/年份 —— 存成种子，
         * 详情页首帧直接画出来，网络回来再静默补全。
         */
        DetailSeed.put(watching ?: item)
        prefetchHero(watching ?: item)
        to(DetailRoute(watching?.id ?: item.id))
    }

    fun open(item: Item) {
        when {
            item.isMusicGroup -> to(MusicListRoute(parentId = musicParent(), tab = item.kind ?: "albums", key = item.key ?: "", title = item.name))
            item.isAudio -> context.graph.music.play(listOf(item), 0, null)
            item.type == "Person" -> to(PersonRoute(item.id, item.name))
            item.type == "CollectionFolder" || item.type == "UserView" -> openLibrary(item)
            item.type == "Folder" || item.type == "BoxSet" -> to(LibraryRoute(item.id, item.name, "folder"))
            else -> {
                DetailSeed.put(item)      // 同上：先播种再导航
                prefetchHero(item)        // 预取头图：进页面就能直接出图，不闪
                to(DetailRoute(item.id))
            }
        }
    }

    fun openLibrary(library: Item) {
        if (library.collectionType == "music") {
            context.graph.music.selectLibrary(library.id)
            top(TopLevel.Music)
        } else {
            to(LibraryRoute(library.id, library.name, if (library.isLibraryGroup) "group" else library.collectionType))
        }
    }

    /** [startMs] 非空时从该毫秒起播（章节点击用），优先级高于续播进度。 */
    fun play(
        item: Item,
        resume: Boolean = true,
        sourceId: String? = null,
        startMs: Long? = null,
        /** 用户口径（2026-11-27，#16）详情页选的音轨/字幕，播放时优先使用。 */
        audioIndex: Int? = null,
        subtitleIndex: Int? = null,
    ) {
        PlayerLauncher.play(context, item, resume, sourceId, startMs, audioIndex, subtitleIndex)
    }

    private fun musicParent(): String = context.graph.music.libraryId.value ?: ""
}

val LocalNav = staticCompositionLocalOf<AppNav> { error("AppNav not provided") }
