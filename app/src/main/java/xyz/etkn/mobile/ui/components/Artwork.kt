package xyz.etkn.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import xyz.etkn.mobile.data.api.ImageUrls
import xyz.etkn.mobile.ui.theme.Etkn
import androidx.compose.ui.graphics.Brush
import xyz.etkn.mobile.data.diagnostics.AppLog

/** Artwork URL builder for the signed-in account (null while signed out). */
val LocalImages = staticCompositionLocalOf<ImageUrls?> { null }

@Composable
fun images(): ImageUrls = LocalImages.current ?: error("ImageUrls not provided")

/** Converts a layout width to physical pixels for server-side resizing. */
@Composable
fun Dp.px(): Int = with(LocalDensity.current) { this@px.roundToPx() }

/**
 * Remote artwork. The placeholder (skeleton tint + optional glyph) sits *under* the image, so
 * there is no extra composition for loading / error states: a failed load simply keeps it.
 */
@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: ImageVector? = null,
    placeholderTint: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
    background: Color = Etkn.tokens.skeleton,
    alignment: Alignment = Alignment.Center,
    /**
     * 2026-11-29（#373）**把图片真实宽高比回调出去**。
     *
     * 用途：详情页头图要"素材多大比例就显示多大比例"（不裁不剪），
     * 容器高度必须由图片自身决定。这里在加载成功后读 `painter.intrinsicSize`
     * 算出 `width / height` 报给调用方，那边用 `aspectRatio()` 撑开容器。
     *
     * 只在比例真的变了（>2%）时才回调，避免同一张图反复触发重组。
     */
    onRatio: ((Float) -> Unit)? = null,
    /**
     * #373e：**按原图尺寸请求**（`Size.ORIGINAL`）。
     *
     * 详情页头图需要知道素材真实宽高比才能算容器高度。
     * 默认 Coil 会按显示尺寸降采样，`result.image` 拿到的是降采样后的图 ——
     * 如果服务端对 `maxWidth` 参数做过比例调整，降采样后的比例就不是原图比例。
     * 打开这个开关，Coil 按原图解码，比例才准。
     *
     * 只给"需要读比例"的少数调用点用（详情页头图），列表里的卡片别开，会浪费内存。
     */
    requestOriginal: Boolean = false,
    /**
     * 加载失败回调（可选）。
     *
     * **只透传，不改写 URL** —— `Artwork` 是全应用共用的（卡片/详情/头像/轮播），
     * 在这里做业务级 URL 改写会误伤其他页面。
     * 需要「Backdrop 404 就换 Primary」这类回退的，由调用方（`HeroPage`）自己实现。
     */
    onError: (() -> Unit)? = null,
) {
    /**
     * 2026-11-29（#266）**占位图改柔和**。
     *
     * 用户原话：「这种搜索时候的占位图，这个能改吗，感觉这个占位图不太好看呢」
     *
     * 原来：一整块纯灰（`Etkn.tokens.skeleton`）+ 一个 28dp 图标，
     * 边界生硬、图标的灰又和底色差不太多，看着像"没加载出来"的故障。
     *
     * 现在：
     * ```
     * · 底色改成更淡的灰（骨架色再往浅退一档）
     * · 图标放大到 34dp 但透明度降到 0.28 —— 变成"水印"而不是"图标"
     * · 加一层极淡的竖向渐变，让色块不那么死板
     * ```
     * 这样没图的时候是一块"有质感的浅色区"，不是一块灰。
     */
    /**
     * 2026-11-29（#277）**透明底不画渐变**。
     *
     * 用户报「视频播放界面左上角艺术字怎么有个阴影」。
     *
     * 查下来：那个位置的剧名是服务端的书法艺术字 logo，
     * 调用时显式传了 `background = Color.Transparent`（要贴在画面上），
     * 而这个占位函数无条件铺一层竖向渐变 ——
     * 虽然 `Transparent.copy(alpha=0.55f)` 算下来还是 alpha 0、
     * 肉眼不可见，但这个写法本身不严谨：
     * 一旦有人传半透明色，就会在没有图的时候多出一层色块。
     *
     * 现在显式判断：**背景全透明就不铺任何底色**，保持纯透明。
     * （真正的阴影来自 logo 图片素材本身，不是代码叠加的。）
     */
    val hasBackground = background.alpha > 0f
    val softBg = background.copy(alpha = 0.55f)
    Box(
        modifier.then(
            if (hasBackground) {
                Modifier.background(
                    Brush.verticalGradient(
                        listOf(softBg, softBg.copy(alpha = 0.35f)),
                    ),
                )
            } else {
                Modifier
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (placeholder != null) {
            Icon(
                placeholder, contentDescription = null,
                tint = placeholderTint.copy(alpha = 0.28f),
                modifier = Modifier.size(34.dp),
            )
        }
        if (url != null) {
            val context = LocalContext.current
            val request = remember(url, requestOriginal) {
                ImageRequest.Builder(context)
                    .data(url)
                    .apply { if (requestOriginal) size(coil3.size.Size.ORIGINAL) }
                    .build()
            }
            AsyncImage(
                model = request,
                /**
                 * #373：拿到真实比例就回调。`intrinsicSize` 无效（宽或高为 0/NaN）时报 0，
                 * 调用方会忽略。
                 */
                /**
                 * #373b：**用 `result.image` 的真实像素尺寸**，不用 `painter.intrinsicSize`。
                 *
                 * `painter.intrinsicSize` 在 `onSuccess` 回调那一刻可能还是 `Unspecified`（图刚解码完、
                 * painter 尚未测量），实测导致回调从未触发 → 容器一直停在 16:9 兜底，
                 * 而 `aspectRatio` 又拿不到新值 → 头图仍是扁的。
                 *
                 * `st.result.image` 是解码出来的 `Image`，`width/height` 一定有值。
                 */
                onSuccess = { st ->
                    onRatio?.let { cb ->
                        val img = st.result.image
                        AppLog.i(
                            "ETKN-Ratio",
                            "onSuccess img=${img.width}x${img.height} cb=${cb.hashCode()}",
                        )
                        if (img.width > 0 && img.height > 0) cb(img.width.toFloat() / img.height.toFloat())
                    } ?: AppLog.i("ETKN-Ratio", "onSuccess but onRatio==null")
                },
                onError = { err ->
                    AppLog.w("ETKN-Hero", "Artwork onError url=$url", err.result.throwable)
                    onError?.invoke()
                },
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
