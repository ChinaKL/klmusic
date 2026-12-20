package com.klmusic.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.search.CouiSearchBarDefaults
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme

/**
 * COUI 皮肤下用到的公共小工具：全部基于官方 layout.Group / Item / Divider / text.Text 与 dialog.Dialog，
 * 不画自绘背景、圆角卡片和阴影。只被 `true` 分支引用。
 */

/** COUI 官方 Group 硬编码的水平外边距。 */
val CouiGroupHorizontalMargin = 16.dp

/**
 * 把 [amount] 宽度的水平外边距「外溢」到父容器可视区外：
 * 子节点按「左右各多 [amount]」的宽度测量再整体左移 [amount]，自身尺寸仍等于父容器给的宽度。
 */
fun Modifier.couiBleed(amount: Dp = CouiGroupHorizontalMargin): Modifier = this.layout { measurable, constraints ->
    val extra = amount.roundToPx().coerceAtLeast(0)
    val child = measurable.measure(
        constraints.copy(
            minWidth = 0,
            maxWidth = (constraints.maxWidth + extra * 2).coerceAtLeast(0)
        )
    )
    layout((child.width - extra * 2).coerceAtLeast(0), child.height) {
        child.place(-extra, 0)
    }
}

/** 组标题（官方 GroupTitle 字阶 + 官方分隔线），用于列表顶部的「分组标题」。 */
@Composable
fun CouiGroupHeading(text: String, modifier: Modifier = Modifier) {
    val colors = CouiTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        CouiText(
            text = text,
            kind = CouiTextKind.GroupTitle,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 6.dp)
        )
        Divider()
    }
}

/** 纯图标点击区：只有图标本身，不带背景、圆角或阴影。 */
@Composable
fun CouiGlyphButton(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    boxSize: Dp = 32.dp,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(boxSize)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, size = iconSize, tint = tint)
    }
}

/** 官方二次确认弹窗。 */
@Composable
fun CouiConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "取消",
    destructive: Boolean = false
) {
    val colors = CouiTheme.colorScheme
    val accent = if (destructive) Color(0xFFE5484D) else colors.accent
    Dialog(
        onDismissRequest = onDismiss,
        title = title,
        message = message,
        confirmAction = CouiDialogAction(
            text = confirmText,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(accent),
            onClick = { onConfirm() }
        ),
        dismissAction = CouiDialogAction(text = dismissText, onClick = { onDismiss() })
    )
}

/** 官方弹窗 + 官方 Item 行组成的操作菜单（替代自绘底部动作面板）。 */
@Composable
fun CouiActionDialog(
    title: String?,
    actions: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        title = title.orEmpty().ifBlank { " " },
        confirmAction = CouiDialogAction(
            text = "关闭",
            style = CouiDialogActionStyle.Secondary,
            onClick = { onDismiss() }
        )
    ) {
        actions.forEachIndexed { index, pair ->
            if (index > 0) Divider()
            Item(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    onDismiss()
                    pair.second()
                }
            ) {
                CouiText(
                    text = pair.first,
                    kind = CouiTextKind.ItemTitle,
                    color = colors.onSurface
                )
            }
        }
    }
}

/** 只有一行文字的操作行（打开页面、执行动作）。 */
@Composable
fun CouiActionItem(
    text: String,
    onClick: () -> Unit,
    accent: Boolean = false,
    enabled: Boolean = true,
    summary: String? = null
) {
    val colors = CouiTheme.colorScheme
    Item(
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        onClick = onClick
    ) {
        Column {
            CouiText(
                text = text,
                kind = CouiTextKind.ItemTitle,
                color = if (accent) colors.accent else colors.onSurface
            )
            if (summary != null) {
                Spacer(Modifier.height(2.dp))
                CouiText(
                    text = summary,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

/** 空状态 / 加载提示：官方 Group 里放一行说明。 */
@Composable
fun CouiNoticeGroup(
    text: String,
    summary: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier
) {
    val colors = CouiTheme.colorScheme
    Group(modifier = modifier, footer = footer) {
        Item(modifier = Modifier.fillMaxWidth()) {
            Column {
                CouiText(text = text, kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                if (summary != null) {
                    Spacer(Modifier.height(2.dp))
                    CouiText(
                        text = summary,
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** 细进度条：轨道用官方 outlineVariant，进度用官方 accent。 */
@Composable
fun CouiProgress(progress: Float, modifier: Modifier = Modifier) {
    val colors = CouiTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(colors.outlineVariant)
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(3.dp)
                .background(colors.accent)
        )
    }
}

/**
 * 官方 SearchBar 的白色悬浮搜索条（直接照抄组件默认装配：材质、投影进度、caustic、触控聚光、
 * 按压与跟手拖动形变、分裂式「取消」胶囊都由 COUI 提供）。
 *
 * 只做两件事：钉白色配色（白色染色 + 白色回退底色、深色前景），
 * 以及把 [backdrop] 显式传给组件采样（必须是只含页面内容、不含本节点的兄弟源）。
 * shadowProgress 走默认 0f，即不加阴影。
 */
@Composable
fun CouiWhiteSearchBar(
    backdrop: com.itos.coui.backdrop.CouiBackdrop,
    query: String,
    onQueryChange: (String) -> Unit,
    onExpandedChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索歌曲、歌手",
    expanded: Boolean = true,
    /** 非空时整条只当入口（首页用）：Initial 阶段截走点击，不进焦点、不弹键盘。 */
    tapToOpen: (() -> Unit)? = null
) {
    // 跟随深浅色：黑色外观下用官方深色搜索条配色（浅色字 + 深色底），白色外观保持原来的白底
    val dark = com.klmusic.app.ui.theme.Klm.isDark
    val base = CouiSearchBarDefaults.colors(dark = dark)
    val colors = remember(base, dark) {
        // 只把文字/图标调深保证可读，底色沿用 COUI 默认的灰白，不再铺纯白
        base.copy(
            foreground = if (dark) Color(0xFFFFFFFF) else Color(0xFF17171A),
            secondary = if (dark) Color(0xFFB8B8BE) else Color(0xFF6E6E73),
            clear = if (dark) Color(0xFFB8B8BE) else Color(0xFF6E6E73)
        )
    }
    val state = rememberCouiSearchBarState(expanded = expanded)
    Box(modifier) {
        SearchBar(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            query = query,
            onQueryChange = onQueryChange,
            onExpandedChange = onExpandedChange,
            placeholder = placeholder,
            cancelText = "取消",
            clearDescription = "清空搜索内容",
            dark = dark,
            backdrop = backdrop,
            onSearch = onSubmit,
            colors = colors,
            themeTint = if (dark) Color.Transparent else Color.White
        )
        if (tapToOpen != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(tapToOpen) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.any { it.changedToDown() }) {
                                    event.changes.forEach { it.consume() }
                                    tapToOpen()
                                }
                            }
                        }
                    }
            )
        }
    }
}
