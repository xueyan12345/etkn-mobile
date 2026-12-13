package xyz.etkn.mobile.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeTonalSpot
import xyz.etkn.mobile.data.settings.ColorSource
import xyz.etkn.mobile.data.settings.Settings
import xyz.etkn.mobile.data.settings.ThemeMode

/** TV defaults when the server has no theme colour configured. */
/**
 * 2026-11-29（#240）**默认种子色换成 iOS 系统蓝**。
 *
 * 原来是青绿（#087F70 / #55C7B0）—— 这是 Material 3 从壁纸取色时代的产物，
 * 用户连着说了三次：
 *   「没有人家那种自然的感觉，感觉咱们这不像是一套的东西」
 *   「如果现在有问题的话，可能是这两个的问题」（指主题/配色）
 *   「可以不用跟随什么服务器啥的」「这个颜色可以随便改，无所谓，就是改成咱想要的样子就行」
 *
 * iOS 系统设置页的强调色就是 #007AFF（systemBlue），
 * 从开关、箭头、选中态到按钮全都用它，全 App 一套色。
 */
private const val DEFAULT_DARK_SEED = 0xFF0A84FF.toInt()   // iOS systemBlue (dark)
private const val DEFAULT_LIGHT_SEED = 0xFF007AFF.toInt()  // iOS systemBlue (light)

fun parseSeed(value: String?): Int? {
    val text = value?.trim()?.removePrefix("#") ?: return null
    return when (text.length) {
        6 -> text.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() }
        8 -> text.toLongOrNull(16)?.toInt()
        else -> null
    }
}

/** HCT tonal-spot scheme (2025 spec) from a single seed colour. */
fun seedColorScheme(seed: Int, dark: Boolean, amoled: Boolean): ColorScheme {
    val s: DynamicScheme = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0, ColorSpec.SpecVersion.SPEC_2025)
    fun c(argb: Int) = Color(argb)
    val scheme = if (dark) darkColorScheme(
            primary = c(s.primary), onPrimary = c(s.onPrimary),
            primaryContainer = c(s.primaryContainer), onPrimaryContainer = c(s.onPrimaryContainer),
            inversePrimary = c(s.inversePrimary),
            secondary = c(s.secondary), onSecondary = c(s.onSecondary),
            secondaryContainer = c(s.secondaryContainer), onSecondaryContainer = c(s.onSecondaryContainer),
            tertiary = c(s.tertiary), onTertiary = c(s.onTertiary),
            tertiaryContainer = c(s.tertiaryContainer), onTertiaryContainer = c(s.onTertiaryContainer),
            background = c(s.background), onBackground = c(s.onBackground),
            surface = c(s.surface), onSurface = c(s.onSurface),
            surfaceVariant = c(s.surfaceVariant), onSurfaceVariant = c(s.onSurfaceVariant),
            surfaceTint = c(s.surfaceTint),
            inverseSurface = c(s.inverseSurface), inverseOnSurface = c(s.inverseOnSurface),
            error = c(s.error), onError = c(s.onError),
            errorContainer = c(s.errorContainer), onErrorContainer = c(s.onErrorContainer),
            outline = c(s.outline), outlineVariant = c(s.outlineVariant), scrim = c(s.scrim),
            surfaceBright = c(s.surfaceBright), surfaceContainer = c(s.surfaceContainer),
            surfaceContainerHigh = c(s.surfaceContainerHigh), surfaceContainerHighest = c(s.surfaceContainerHighest),
            surfaceContainerLow = c(s.surfaceContainerLow), surfaceContainerLowest = c(s.surfaceContainerLowest),
            surfaceDim = c(s.surfaceDim),
        ) else lightColorScheme(
            primary = c(s.primary), onPrimary = c(s.onPrimary),
            primaryContainer = c(s.primaryContainer), onPrimaryContainer = c(s.onPrimaryContainer),
            inversePrimary = c(s.inversePrimary),
            secondary = c(s.secondary), onSecondary = c(s.onSecondary),
            secondaryContainer = c(s.secondaryContainer), onSecondaryContainer = c(s.onSecondaryContainer),
            tertiary = c(s.tertiary), onTertiary = c(s.onTertiary),
            tertiaryContainer = c(s.tertiaryContainer), onTertiaryContainer = c(s.onTertiaryContainer),
            background = c(s.background), onBackground = c(s.onBackground),
            surface = c(s.surface), onSurface = c(s.onSurface),
            surfaceVariant = c(s.surfaceVariant), onSurfaceVariant = c(s.onSurfaceVariant),
            surfaceTint = c(s.surfaceTint),
            inverseSurface = c(s.inverseSurface), inverseOnSurface = c(s.inverseOnSurface),
            error = c(s.error), onError = c(s.onError),
            errorContainer = c(s.errorContainer), onErrorContainer = c(s.onErrorContainer),
            outline = c(s.outline), outlineVariant = c(s.outlineVariant), scrim = c(s.scrim),
            surfaceBright = c(s.surfaceBright), surfaceContainer = c(s.surfaceContainer),
            surfaceContainerHigh = c(s.surfaceContainerHigh), surfaceContainerHighest = c(s.surfaceContainerHighest),
            surfaceContainerLow = c(s.surfaceContainerLow), surfaceContainerLowest = c(s.surfaceContainerLowest),
            surfaceDim = c(s.surfaceDim),
        )
    return if (dark && amoled) scheme.toAmoled() else scheme
}

/**
 * A page themed by its artwork (detail pages): accents from the image's colour, and surfaces
 * tinted with its hue a little more than the tonal-spot neutrals so the page reads as that
 * title, not as plain black or white. Light / dark follows the app.
 */
@Composable
fun ArtworkTheme(seed: Int?, content: @Composable () -> Unit) {
    if (seed == null) {
        content()
        return
    }
    val dark = Etkn.tokens.isDark
    // ArtworkTheme 保留「按画面取色」的老本事（详情页已不用），palette 跟随外层主题。
    val palette = Etkn.tokens.palette
    val scheme = remember(seed, dark) { seedColorScheme(seed, dark, amoled = false).tintedSurfaces(Hct.fromInt(seed).hue, dark) }
    val tokens = remember(scheme, dark, palette) { etknTokens(scheme, dark, palette) }
    CompositionLocalProvider(LocalEtknTokens provides tokens) {
        MaterialExpressiveTheme(colorScheme = scheme, content = content)
    }
}

private fun ColorScheme.tintedSurfaces(hue: Double, dark: Boolean): ColorScheme {
    fun tone(t: Double) = Color(Hct.from(hue, if (dark) 14.0 else 8.0, t).toInt())
    val steps = if (dark) listOf(10.0, 8.0, 12.0, 15.0, 18.0, 22.0) else listOf(96.0, 98.0, 95.0, 93.0, 91.0, 89.0)
    return copy(
        background = tone(steps[0]),
        surface = tone(steps[0]),
        surfaceContainerLowest = tone(steps[1]),
        surfaceContainerLow = tone(steps[2]),
        surfaceContainer = tone(steps[3]),
        surfaceContainerHigh = tone(steps[4]),
        surfaceContainerHighest = tone(steps[5]),
    )
}

/**
 * 2026-12-13 **把 5 选 1 的色板套到 ColorScheme 上**。
 *
 * 为什么不用 seed 推导：HCT 从同一个蓝 seed 推出的暗色，
 * 「高级炭灰 #141416」和「午夜蓝灰 #111827」的色相差只有几度，
 * 出来几乎一模一样，用户切换看不出区别。
 *
 * 所以背景/卡片/输入框/分割线这四层直接用枚举里写死的值，
 * 只让 primary（强调蓝）继续走 HCT 推导，保证按钮/选中态的风格统一。
 *
 * `surfaceContainer*` 由 [card] 按固定亮度阶梯推出来：
 * 卡片 #1E1E22 往上叠 4 层用来做「弹窗里再套一层」的层次。
 */
private fun ColorScheme.withPalette(mode: ThemeMode): ColorScheme {
    fun c(v: Long) = Color(v.toInt())
    val bg = c(mode.bg)
    val card = c(mode.card)
    val onBg = if (mode.isDark) Color.White else Color(0xFF000000)
    val onBgVariant = if (mode.isDark) Color(0xFF9A9AA0) else Color(0xFF6B6B70)
    return copy(
        background = bg,
        onBackground = onBg,
        surface = bg,
        onSurface = onBg,
        /**
         * 2026-12-13（第 3 版）**onPrimary 固定白**。
         *
         * 主色按钮（播放、继续播放、各种主题色实心胶囊）底色都是 `primary` 蓝。
         * 深色 scheme 推出来的 `onPrimary` 是深色，蓝底压深字 = 看不清
         * （用户报的「▶ 播放」图标和文字呈深黑就是这个）。
         * 蓝底白字在 5 种主题下都成立，所以直接锁白。
         */
        onPrimary = Color.White,
        onSecondary = Color.White,
        onTertiary = Color.White,
        surfaceDim = bg,
        surfaceBright = if (mode.isDark) card else Color.White,
        surfaceContainerLowest = bg,
        surfaceContainerLow = card,
        surfaceContainer = card,
        surfaceContainerHigh = card,
        surfaceContainerHighest = card,
        surfaceVariant = c(mode.field),
        onSurfaceVariant = onBgVariant,
        outline = c(mode.sep),
        outlineVariant = c(mode.sep),
    )
}

private fun ColorScheme.toAmoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0D),
    surfaceContainer = Color(0xFF121215),
    surfaceContainerHigh = Color(0xFF1A1A1E),
    surfaceContainerHighest = Color(0xFF232328),
)

/** Material's shape roles folded onto [Corner]'s scale, so stock components round like the rest. */
val EtknShapes = Shapes(
    extraSmall = Corner.small,
    small = Corner.small,
    medium = Corner.card,
    large = Corner.card,
    largeIncreased = Corner.card,
    extraLarge = Corner.panel,
    extraLargeIncreased = Corner.panel,
    extraExtraLarge = Corner.panel,
)

private val Base = Typography()

/** Editorial hierarchy: heavier display/headline weights, slightly tighter tracking for CJK titles. */
val EtknTypography = Typography(
    displayLarge = Base.displayLarge.copy(fontWeight = FontWeight.Bold),
    displayMedium = Base.displayMedium.copy(fontWeight = FontWeight.Bold),
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall,
    bodyLarge = Base.bodyLarge,
    bodyMedium = Base.bodyMedium,
    bodySmall = Base.bodySmall,
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium,
    labelSmall = Base.labelSmall,
)

@Composable
fun isAppDark(settings: Settings): Boolean = settings.themeMode.isDark

/** The app settings the theme was built from, for screens that only read a preference. */
val LocalSettings = compositionLocalOf { Settings() }

@Composable
fun EtknTheme(
    settings: Settings,
    forceDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = forceDark || isAppDark(settings)
    /**
     * 2026-11-29（#240）**配色锁定成一套固定色，不再跟随壁纸/服务器**。
     *
     * 用户原话：
     *   「没有人家那种自然的感觉，感觉咱们这不像是一套的东西」
     *   「如果现在有问题的话，可能是这两个的问题」（指主题 / 配色）
     *   「可以不用跟随什么服务器啥的」
     *   「这个颜色可以随便改，无所谓，就是改成咱想要的样子就行」
     *
     * ★ 为什么必须在这里改，而不能只改默认值：
     *   `settings.colorSource` / `settings.serverThemeColor` 是**持久化的**。
     *   老用户机器上已经存着 `Server` 模式和服务器下发的那个青绿色，
     *   只改 `DEFAULT_*_SEED` 对他们完全无效 —— 他们看到的还是旧色，
     *   然后会说「你给我改了吗」。必须在渲染入口直接忽略这两个字段。
     *
     * 字段本身保留：`ColorSource` 枚举、`setColorSource()`、
     * `serverThemeColor` 的读写全都没删，不影响任何其它逻辑，
     * 将来想恢复只要把下面这几行还原。
     */
    val seed = if (dark) DEFAULT_DARK_SEED else DEFAULT_LIGHT_SEED
    /**
     * 2026-12-13（第 3 版）**浅色 / 深色两套色板**。
     *
     * 先按 seed 推出强调色（primary/error 等），再用 `withPalette` 把
     * 背景、卡片、输入框、分割线替换成当前主题枚举里写死的那四层。
     * `amoled = false`：纯黑那套已经去掉，深色就是炭灰配色。
     */
    /**
     * forceDark 的页面（播放器 / 音乐播放页）：用户选浅色时也用深色色板，
     * 这些页面本来就是全屏画面 + 半透明控件，浅色会看不清。
     */
    val mode = if (forceDark) ThemeMode.Dark else settings.themeMode
    val scheme = remember(dark, seed, mode) {
        seedColorScheme(seed, dark, amoled = false).withPalette(mode)
    }
    val tokens = remember(scheme, dark, mode) { etknTokens(scheme, dark, mode) }
    /**
     * 2026-12-13 **系统状态栏 / 导航栏图标随主题反色**。
     *
     * 之前全 App 没有任何一处设置 `isAppearanceLightStatusBars`，
     * 于是深色模式下状态栏时间/电量/信号仍是黑色图标，压在纯黑背景上看不清。
     *
     * 浅色 → 深色图标（`isAppearanceLight = true`）；深色 → 浅色图标。
     * 放在 `EtknTheme` 里统一处理，页面与弹窗不用各自操心。
     */
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(
        LocalEtknTokens provides tokens,
        LocalSettings provides settings,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = EtknShapes,
            typography = EtknTypography,
            content = content,
        )
    }
}

/** Shortcut for the hero / title text drawn over artwork. */
val HeroTitleStyle: TextStyle
    @Composable get() = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black)
