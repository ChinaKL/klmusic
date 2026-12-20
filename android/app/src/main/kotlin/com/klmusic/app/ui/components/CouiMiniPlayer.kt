package com.klmusic.app.ui.components

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.CouiFloatingSurface
import com.itos.coui.effect.LocalCouiContourGlowEnabled
import com.itos.coui.effect.couiFloatingSurface
import com.itos.coui.floatingactionbutton.CouiFabDefaults
import com.itos.coui.motion.couiPressMotion
import com.itos.coui.motion.couiTouchMotion
import com.itos.coui.motion.rememberCouiPressMotion
import com.itos.coui.motion.rememberCouiTouchMotion
import com.itos.coui.shape.CouiShape
import com.itos.coui.theme.CouiTheme

/**
 * COUI 迷你播放条的凝光表面。
 *
 * 完全照官方 [com.itos.coui.floatingactionbutton.Fab] 的装配：材质 [CouiFabDefaults.material] +
 * 投影／caustic 外光晕 [CouiFabDefaults.shadow] + 跟手拉扯形变（couiTouchMotion）+ 按压回弹
 * （couiPressMotion），内容由本节点的 contentLayer 录制后交给浮动表面着色。
 *
 * 注意：外层不能加 clip，否则投影和外光晕会被裁掉；renderer 与 contentLayer 都是单节点资源，
 * 不能跨节点复用；[backdrop] 必须是页面内容背景源，与本节点是兄弟关系。
 */
@Composable
fun CouiMiniPlayer(
    title: String,
    artist: String,
    coverUrl: String?,
    isPlaying: Boolean,
    progress: Float,
    backdrop: CouiBackdrop?,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit
) {
    // 单主体绘制器：每个节点独立创建，创建失败（老设备 / 着色器不兼容）则退回朴素行
    val rendering = remember {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { CouiFloatingRenderer.standalone() }
        } else {
            Result.failure(IllegalStateException("凝光材质需要 Android 14+"))
        }
    }
    val renderer = rendering.getOrNull()
    var queueOpen by remember { mutableStateOf(false) }
    if (renderer == null || backdrop == null || Build.VERSION.SDK_INT < 34) {
        CouiMiniPlayerFallback(
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            isPlaying = isPlaying,
            modifier = modifier,
            onOpen = onOpen,
            onToggle = onToggle,
            onNext = onNext,
            onQueue = { queueOpen = true }
        )
    } else {
        CouiMiniPlayerSurface(
            backdrop = backdrop,
            renderer = renderer,
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            isPlaying = isPlaying,
            modifier = modifier,
            onOpen = onOpen,
            onToggle = onToggle,
            onNext = onNext,
            onQueue = { queueOpen = true }
        )
    }
    if (queueOpen) {
        val engineState by com.klmusic.app.player.PlayerEngine.state.collectAsState()
        CouiMiniQueueDialog(
            songs = engineState.queue,
            currentRid = engineState.current?.rid,
            onDismiss = { queueOpen = false }
        )
    }
}

@RequiresApi(34)
@Composable
private fun CouiMiniPlayerSurface(
    backdrop: CouiBackdrop,
    renderer: CouiFloatingRenderer,
    title: String,
    artist: String,
    coverUrl: String?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    val accent = colors.accent
    val contourGlowEnabled = LocalCouiContourGlowEnabled.current
    val density = LocalDensity.current
    // 液态玻璃：跟随深浅色。黑色外观用半透明深色材质（浅色字），白色外观保持原来的半透明白
    val dark = com.klmusic.app.ui.theme.Klm.isDark
    val material = remember(dark) {
        CouiFabDefaults
            .material(
                if (dark) Color(0xFF1C1C1E).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.55f),
                dark = dark
            )
            .copy(themeTint = Color.Transparent)
    }
    val shadow = remember(accent, density.density, contourGlowEnabled, dark) {
        CouiFabDefaults.shadow(
            if (dark) Color(0xFF1C1C1E) else Color.White,
            density.density,
            contourGlowEnabled
        )
    }
    val shape = remember { CouiShape(999.dp, cornerWeight = 2f) }
    val contentLayer = rememberGraphicsLayer()
    val motion = rememberCouiTouchMotion(expanded = true)
    val press = rememberCouiPressMotion()
    val interactionSource = remember { MutableInteractionSource() }
    var bounds by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier
            .onSizeChanged { bounds = it }
            .couiFloatingSurface(
                backdrop = backdrop,
                renderer = renderer,
                material = material,
                shadow = shadow,
                shape = shape,
                contentLayer = contentLayer,
                contourGlowEnabled = contourGlowEnabled
            ) {
                CouiFloatingSurface(
                    bounds = Rect(
                        Offset(motion.translationX.value, motion.translationY.value),
                        Size(bounds.width.toFloat(), bounds.height.toFloat())
                    ),
                    scaleX = motion.scaleX.value + press.scale.value - 1f,
                    scaleY = motion.scaleY.value + press.scale.value - 1f,
                    cornerWeight = 2f
                )
            }
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = motion.translationX.value
                    translationY = motion.translationY.value
                    scaleX = motion.scaleX.value + press.scale.value - 1f
                    scaleY = motion.scaleY.value + press.scale.value - 1f
                }
                .couiTouchMotion(motion, expanded = true, targetSize = null)
                .couiPressMotion(press)
                .drawWithContent { contentLayer.record { this@drawWithContent.drawContent() } }
                .clip(shape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onOpen
                )
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(start = 16.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverImage(url = coverUrl, size = 40.dp, corner = 10.dp, fallbackText = title)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    com.itos.coui.text.Text(
                        text = title.ifBlank { "未在播放" },
                        kind = com.itos.coui.text.CouiTextKind.ItemTitle,
                        color = colors.onSurface,
                        maxLines = 1
                    )
                    com.itos.coui.text.Text(
                        text = artist.ifBlank { "未知歌手" },
                        kind = com.itos.coui.text.CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                MiniPlayerActionButton(
                    icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    description = if (isPlaying) "暂停" else "播放",
                    tint = accent,
                    onClick = onToggle
                )
                MiniPlayerActionButton(
                    icon = Icons.Filled.SkipNext,
                    description = "下一首",
                    tint = colors.onSurfaceVariant,
                    onClick = onNext
                )
                MiniPlayerActionButton(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    description = "播放列表",
                    tint = colors.onSurfaceVariant,
                    onClick = onQueue
                )
            }
        }
    }
}

/**
 * 播放条右侧的操作按钮：普通点击区（不做凝光），避免与播放条的浮动表面叠加冲突。
 */
@Composable
private fun MiniPlayerActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(42.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, size = 22.dp, tint = tint)
    }
}

/**
 * 低版本 / renderer 创建失败时的朴素行：官方 Group + Item，无材质、无投影、无外光晕。
 */
@Composable
private fun CouiMiniPlayerFallback(
    title: String,
    artist: String,
    coverUrl: String?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    com.itos.coui.layout.Group(modifier = modifier) {
        com.itos.coui.layout.Item(
            modifier = Modifier.fillMaxWidth(),
            iconSize = 40.dp,
            icon = { CoverImage(url = coverUrl, size = 40.dp, corner = 10.dp, fallbackText = title) },
            summary = {
                com.itos.coui.text.Text(
                    text = artist.ifBlank { "未知歌手" },
                    kind = com.itos.coui.text.CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                    maxLines = 1
                )
            },
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    MiniPlayerActionButton(
                        icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        description = if (isPlaying) "暂停" else "播放",
                        tint = colors.accent,
                        onClick = onToggle
                    )
                    MiniPlayerActionButton(
                        icon = Icons.Filled.SkipNext,
                        description = "下一首",
                        tint = colors.onSurfaceVariant,
                        onClick = onNext
                    )
                    MiniPlayerActionButton(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        description = "播放列表",
                        tint = colors.onSurfaceVariant,
                        onClick = onQueue
                    )
                }
            },
            onClick = onOpen
        ) {
            com.itos.coui.text.Text(
                text = title.ifBlank { "未在播放" },
                kind = com.itos.coui.text.CouiTextKind.ItemTitle,
                color = colors.onSurface,
                maxLines = 1
            )
        }
    }
}
