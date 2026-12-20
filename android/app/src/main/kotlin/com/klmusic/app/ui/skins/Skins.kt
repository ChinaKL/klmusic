package com.klmusic.app.ui.skins

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiPresets
import com.itos.coui.backdrop.drawCouiBackdrop
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.ui.theme.Klm
import com.klmusic.app.ui.theme.KlmPalette
import com.klmusic.app.ui.theme.UiTheme

/**
 * 三套皮肤：
 *  - KLUI：本工程自绘组件；
 *  - COUI：GitHub ItosEO/COUI-Kit（ColorOS 风格组件）。
 */
@Composable
fun SkinRoot(content: @Composable () -> Unit) {
    val dark = when (Klm.theme) {
        UiTheme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        UiTheme.DARK -> true
        UiTheme.LIGHT -> false
    }
    CouiTheme(
        darkTheme = dark,
        colorScheme = if (dark) CouiPresets.Dark else CouiPresets.Light,
        content = {
            val c = CouiTheme.colorScheme
            SideEffect {
                Klm.setDark(dark)
                Klm.setPaletteOverride(
                    KlmPalette(
                        primary = c.accent,
                        primaryDeep = c.accent,
                        sky = c.accentOnSurface,
                        skyLight = c.container,
                        skyLighter = c.background,
                        background = c.background,
                        surface = c.surface,
                        textMain = c.onSurface,
                        textSub = c.onSurfaceVariant,
                        textFaint = c.onSurfaceVariant.copy(alpha = 0.65f),
                        line = c.outlineVariant,
                        accentSoft = c.container,
                        cornerLarge = 20,
                        corner = 16,
                        cornerSmall = 12
                    )
                )
            }
            content()
        }
    )
}

/** 文本：COUI 用 CouiText（按字号映射官方字阶），KLUI 自绘。 */
@Composable
fun SkinText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 15.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Klm.TextMain,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    when (Klm.theme) {
        UiTheme.SYSTEM, UiTheme.DARK, UiTheme.LIGHT -> CouiText(
            modifier = modifier,
            text = text,
            kind = couiKind(size),
            color = color,
            textAlign = align,
            maxLines = maxLines,
            overflow = overflow
        )

        UiTheme.SYSTEM, UiTheme.DARK, UiTheme.LIGHT -> androidx.compose.foundation.text.BasicText(
            text = text,
            modifier = modifier,
            style = androidx.compose.ui.text.TextStyle(
                color = color,
                fontSize = size,
                fontWeight = weight,
                textAlign = align,
                lineHeight = if (lineHeight == TextUnit.Unspecified) size * 1.35f else lineHeight
            ),
            maxLines = maxLines,
            overflow = overflow
        )
    }
}

/** 小节标题：COUI 用官方 GroupTitle 字阶 + 分隔线，KLUI 自绘。 */
@Composable
fun SkinSectionTitle(text: String, modifier: Modifier = Modifier) {
    Column {
        CouiText(
                modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
                text = text,
                kind = CouiTextKind.GroupTitle,
                color = CouiTheme.colorScheme.onSurfaceVariant
            )
            androidx.compose.foundation.layout.Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(CouiTheme.colorScheme.outlineVariant)
            )
    }
}

private fun couiKind(size: TextUnit): CouiTextKind = when {
    size >= 22.sp -> CouiTextKind.HomeTitle
    size >= 18.sp -> CouiTextKind.TopBar
    size >= 14.sp -> CouiTextKind.ItemTitle
    size >= 12.5.sp -> CouiTextKind.ItemSummary
    else -> CouiTextKind.GroupFooter
}

/**
 * COUI 毛玻璃：blur 参数是**像素**，必须 Dp.toPx()；
 * onDrawSurface 只叠加低透明度 tint，不能有纯色底板。
 */
@Composable
fun Modifier.couiGlass(
    backdrop: com.itos.coui.backdrop.CouiBackdrop?,
    shape: Shape,
    blurRadius: androidx.compose.ui.unit.Dp = 28.dp,
    tint: Color = Color.White.copy(alpha = 0.14f)
): Modifier {
    if (backdrop == null || true) {
        return this.clip(shape).background(tint)
    }
    return this.drawCouiBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = { blur(blurRadius.toPx()) },
        onDrawSurface = { drawRect(tint) }
    )
}
