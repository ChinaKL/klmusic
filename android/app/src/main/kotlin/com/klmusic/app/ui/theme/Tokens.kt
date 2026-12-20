package com.klmusic.app.ui.theme

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 外观：跟随系统 / 黑色（深色）/ 白色（浅色）。 */
enum class UiTheme(val label: String, val description: String) {
    SYSTEM("跟随系统", "跟随系统的深色 / 浅色"),
    DARK("黑色", "深色外观：黑色底 + 蓝色主色"),
    LIGHT("白色", "浅色外观：白色底 + 蓝色主色")
}

data class KlmPalette(
    val primary: Color,
    val primaryDeep: Color,
    val sky: Color,
    val skyLight: Color,
    val skyLighter: Color,
    val background: Color,
    val surface: Color,
    val textMain: Color,
    val textSub: Color,
    val textFaint: Color,
    val line: Color,
    val accentSoft: Color,
    val cornerLarge: Int,
    val corner: Int,
    val cornerSmall: Int
)

private val kluiPalette = KlmPalette(
    primary = Color(0xFF3B8BFF),
    primaryDeep = Color(0xFF2A6FE8),
    sky = Color(0xFF7FC3FF),
    skyLight = Color(0xFFEAF3FF),
    skyLighter = Color(0xFFF4F9FF),
    background = Color(0xFFF7FAFF),
    surface = Color(0xFFFFFFFF),
    textMain = Color(0xFF0F1B2D),
    textSub = Color(0xFF6B7B93),
    textFaint = Color(0xFF9AA9BC),
    line = Color(0xFFE9F0F9),
    accentSoft = Color(0xFFE8F1FF),
    cornerLarge = 24,
    corner = 18,
    cornerSmall = 12
)

private val couiPalette = KlmPalette(
    primary = Color(0xFF0080FF),
    primaryDeep = Color(0xFF0069D9),
    sky = Color(0xFF66B2FF),
    skyLight = Color(0xFFEAF3FF),
    skyLighter = Color(0xFFF3F7FF),
    background = Color(0xFFF0F1F2),
    surface = Color(0xFFFFFFFF),
    textMain = Color(0xFF1A1A1A),
    textSub = Color(0xFF7A7A7A),
    textFaint = Color(0xFFA8A8A8),
    line = Color(0xFFEFEFEF),
    accentSoft = Color(0xFFE6F1FF),
    cornerLarge = 18,
    corner = 14,
    cornerSmall = 10
)

private val couiDarkPalette = KlmPalette(
    primary = Color(0xFF0A84FF),
    primaryDeep = Color(0xFF0A6FD9),
    sky = Color(0xFF5AB0FF),
    skyLight = Color(0xFF10233D),
    skyLighter = Color(0xFF0E1B2E),
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    textMain = Color(0xFFF2F2F7),
    textSub = Color(0xFF9B9BA1),
    textFaint = Color(0xFF6E6E73),
    line = Color(0xFF2C2C2E),
    accentSoft = Color(0xFF10233D),
    cornerLarge = 18,
    corner = 14,
    cornerSmall = 10
)

/** 颜色与圆角都走 Compose 状态，切换主题时整棵界面会自动重组。 */
object Klm {

    private val themeState = mutableStateOf(UiTheme.LIGHT)
    /** 当前是否深色（由外观选项 + 系统深浅色决定，SkinRoot 里更新） */
    private val darkState = mutableStateOf(false)
    private val paletteOverride = mutableStateOf<KlmPalette?>(null)

    /** Miuix / COUI 皮肤下，直接用组件库主题里的真实配色，而不是自绘调色板。 */
    fun setPaletteOverride(palette: KlmPalette?) {
        if (paletteOverride.value != palette) paletteOverride.value = palette
    }

    val theme: UiTheme get() = themeState.value

    val isDark: Boolean get() = darkState.value

    fun setDark(value: Boolean) {
        if (darkState.value != value) darkState.value = value
    }

    fun apply(theme: UiTheme) {
        themeState.value = theme
    }

    private val palette: KlmPalette
        get() = paletteOverride.value ?: if (darkState.value) couiDarkPalette else couiPalette

    val Primary: Color get() = palette.primary
    val PrimaryDeep: Color get() = palette.primaryDeep
    val Sky: Color get() = palette.sky
    val SkyLight: Color get() = palette.skyLight
    val SkyLighter: Color get() = palette.skyLighter
    val Background: Color get() = palette.background
    val Surface: Color get() = palette.surface
    val TextMain: Color get() = palette.textMain
    val TextSub: Color get() = palette.textSub
    val TextFaint: Color get() = palette.textFaint
    val Line: Color get() = palette.line
    val AccentSoft: Color get() = palette.accentSoft
    val Danger: Color get() = Color(0xFFE5484D)
    val Success: Color get() = Color(0xFF2FBF71)

    val CornerLarge get() = palette.cornerLarge.dp
    val Corner get() = palette.corner.dp
    val CornerSmall get() = palette.cornerSmall.dp

    val TitleSize = 28.sp
    val SectionSize = 18.sp
    val BodySize = 15.sp
    val SubSize = 13.sp
    val TinySize = 11.sp
}
