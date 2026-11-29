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
    val softBg = background.copy(alpha = 0.55f)
    Box(
        modifier.background(
            Brush.verticalGradient(
                listOf(softBg, softBg.copy(alpha = 0.35f)),
            ),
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
            val request = remember(url) { ImageRequest.Builder(context).data(url).build() }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
