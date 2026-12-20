package com.klmusic.app.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.klmusic.app.data.Song
import com.klmusic.app.ui.theme.Klm
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

// ------------------------------------------------------------------ 全局提示

object AppEvents {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun toast(message: String) {
        _messages.tryEmit(message)
    }
}

@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        AppEvents.messages.collect { incoming ->
            message = incoming
        }
    }
    LaunchedEffect(message) {
        if (message != null) {
            delay(2200)
            message = null
        }
    }
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 }
        ) {
            Box(
                Modifier
                    .padding(bottom = 12.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xF01B2A42))
                    .padding(horizontal = 18.dp, vertical = 11.dp)
            ) {
                Label(
                    message.orEmpty(),
                    size = 13.sp,
                    color = Color.White,
                    maxLines = 2,
                    align = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 歌曲行

@Composable
fun SongRow(
    song: Song,
    modifier: Modifier = Modifier,
    rank: Int? = null,
    highlighted: Boolean = false,
    isFavorite: Boolean = false,
    showFavorite: Boolean = true,
    onClick: () -> Unit,
    onFavorite: () -> Unit = {},
    onMore: () -> Unit = {},
    onCoverFailed: () -> Unit = {}
) {
    if (true) {
        // COUI 皮肤：整行交给官方 Item（图标 = 封面，正文 = 歌名，summary = 歌手，trailing = 收藏 + 更多）
        val colors = com.itos.coui.theme.CouiTheme.colorScheme
        com.itos.coui.layout.Item(
            modifier = modifier.fillMaxWidth(),
            iconSize = 46.dp,
            icon = {
                CoverImage(
                    url = song.coverUrl,
                    size = 46.dp,
                    corner = 12.dp,
                    fallbackText = song.title,
                    onFailed = onCoverFailed
                )
            },
            summary = {
                com.itos.coui.text.Text(
                    text = song.subtitle.ifBlank { "未知歌手" },
                    kind = com.itos.coui.text.CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                    maxLines = 1
                )
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showFavorite) {
                        CouiGlyphButton(
                            icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            tint = if (isFavorite) colors.accent else colors.onSurfaceVariant,
                            onClick = onFavorite
                        )
                    }
                    CouiGlyphButton(
                        icon = Icons.Filled.MoreVert,
                        tint = colors.onSurfaceVariant,
                        onClick = onMore
                    )
                }
            },
            onClick = onClick
        ) {
            com.itos.coui.text.Text(
                text = song.title.ifBlank { "未知歌曲" },
                kind = com.itos.coui.text.CouiTextKind.ItemTitle,
                color = if (highlighted) colors.accent else colors.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Klm.CornerSmall))
            .pressedClickable(onClick = onClick)
            .background(if (highlighted) Klm.SkyLight else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (rank != null) {
            Label(
                rank.toString().padStart(2, '0'),
                size = 13.sp,
                weight = FontWeight.Medium,
                color = if (rank <= 3) Klm.Primary else Klm.TextFaint,
                modifier = Modifier.width(26.dp),
                align = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        CoverImage(
            url = song.coverUrl,
            size = 50.dp,
            corner = 14.dp,
            fallbackText = song.title,
            onFailed = onCoverFailed
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(
                song.title.ifBlank { "未知歌曲" },
                size = 15.sp,
                weight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                color = if (highlighted) Klm.PrimaryDeep else Klm.TextMain,
                maxLines = 1
            )
            Spacer(Modifier.height(3.dp))
            Label(
                song.subtitle.ifBlank { "未知歌手" },
                size = 12.5.sp,
                color = Klm.TextSub,
                maxLines = 1
            )
        }
        if (showFavorite) {
            IconButtonSoft(
                icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                size = 34.dp,
                tint = if (isFavorite) Klm.Primary else Klm.TextFaint,
                onClick = onFavorite
            )
        }
        IconButtonSoft(
            icon = Icons.Filled.MoreVert,
            size = 34.dp,
            tint = Klm.TextFaint,
            onClick = onMore
        )
    }
}

// ------------------------------------------------------------------ 迷你播放器

@Composable
fun MiniPlayer(
    title: String,
    artist: String,
    backdrop: com.itos.coui.backdrop.CouiBackdrop? = null,
    coverUrl: String?,
    isPlaying: Boolean,
    progress: Float,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit
) {
    if (true) {
        // COUI 版迷你播放条：官方凝光浮动表面（材质 + 投影 + caustic 外光晕 + 跟手形变 + 按压回弹），
        // 装配见 CouiMiniPlayer；这里不再有任何毛玻璃 / blur / 纯色底板。
        CouiMiniPlayer(
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            isPlaying = isPlaying,
            progress = progress,
            backdrop = backdrop,
            modifier = modifier.fillMaxWidth(),
            onOpen = onOpen,
            onToggle = onToggle,
            onNext = onNext
        )
        return
    }
    KlmCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        corner = Klm.Corner,
        onClick = onOpen
    ) {
        Column {
            ThinProgress(progress = progress, height = 2.dp, color = Klm.Primary, track = Klm.SkyLight)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverImage(url = coverUrl, size = 38.dp, corner = 10.dp, fallbackText = title)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Label(title.ifBlank { "未在播放" }, size = 13.5.sp, weight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    Label(artist, size = 11.5.sp, color = Klm.TextSub, maxLines = 1)
                }
                IconButtonSoft(
                    icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    size = 36.dp,
                    tint = Klm.Primary,
                    onClick = onToggle
                )
                IconButtonSoft(
                    icon = Icons.Filled.SkipNext,
                    size = 36.dp,
                    tint = Klm.TextMain,
                    onClick = onNext
                )
            }
        }
    }
}

/** 迷你播放条的「播放列表」弹窗：官方 Dialog + Group + Item 行。 */
@Composable
internal fun CouiMiniQueueDialog(
    songs: List<Song>,
    currentRid: String?,
    onDismiss: () -> Unit
) {
    val colors = com.itos.coui.theme.CouiTheme.colorScheme
    com.itos.coui.dialog.Dialog(
        onDismissRequest = onDismiss,
        title = "播放列表 · ${songs.size} 首",
        confirmAction = com.itos.coui.dialog.CouiDialogAction(
            text = "关闭",
            style = com.itos.coui.dialog.CouiDialogActionStyle.Primary,
            colors = com.itos.coui.dialog.CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = onDismiss
        )
    ) {
        if (songs.isEmpty()) {
            com.itos.coui.text.Text(
                text = "队列为空",
                kind = com.itos.coui.text.CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )
            return@Dialog
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
        ) {
            com.itos.coui.layout.Group(modifier = Modifier.fillMaxWidth()) {
                songs.forEachIndexed { index, item ->
                    if (index > 0) com.itos.coui.layout.Divider()
                    val active = item.rid == currentRid
                    com.itos.coui.layout.Item(
                        modifier = Modifier.fillMaxWidth(),
                        summary = {
                            com.itos.coui.text.Text(
                                text = item.subtitle.ifBlank { "未知歌手" },
                                kind = com.itos.coui.text.CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant,
                                maxLines = 1
                            )
                        },
                        onClick = {
                            com.klmusic.app.player.PlayerEngine.playList(songs, index)
                            onDismiss()
                        }
                    ) {
                        com.itos.coui.text.Text(
                            text = item.title.ifBlank { "未知歌曲" },
                            kind = com.itos.coui.text.CouiTextKind.ItemTitle,
                            color = if (active) colors.accent else colors.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 底部动作面板

@Composable
fun SheetScaffold(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.spring(
                dampingRatio = 0.72f,
                stiffness = 380f
            )
        )
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f * progress.value))
            )
            Column(
                Modifier
                    .padding(14.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = (1f - progress.value) * 260.dp.toPx()
                        val s = 0.92f + 0.08f * progress.value
                        scaleX = s
                        scaleY = s
                        alpha = progress.value.coerceIn(0f, 1f)
                    }
                    .clip(RoundedCornerShape(Klm.CornerLarge))
                    .background(Color.White)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(vertical = 12.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
fun ActionSheet(
    title: String? = null,
    actions: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit
) {
    SheetScaffold(onDismiss = onDismiss) {
        if (title != null) {
            Label(
                title,
                size = 14.sp,
                weight = FontWeight.SemiBold,
                color = Klm.TextSub,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                maxLines = 1
            )
        }
        actions.forEach { (text, action) ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .scaledClickable(scaleTo = 0.98f) {
                        onDismiss()
                        action()
                    }
                    .padding(horizontal = 20.dp, vertical = 13.dp)
            ) {
                Label(text, size = 15.sp, color = Klm.TextMain)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

// ------------------------------------------------------------------ 歌单卡片

@Composable
fun PlaylistCard(
    name: String,
    coverUrl: String?,
    subtitle: String,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp? = null,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Klm.Corner))
            .pressedClickable(onClick = onClick)
    ) {
        Box(Modifier.fillMaxWidth()) {
            CoverImage(
                url = coverUrl,
                modifier = if (size != null) Modifier.size(size) else Modifier.fillMaxWidth(),
                size = size ?: 160.dp,
                corner = Klm.Corner,
                fillWidth = size == null,
                fallbackText = name
            )
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x66101C2C))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Label(subtitle, size = 10.5.sp, color = Color.White, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        Label(
            name,
            size = 12.5.sp,
            weight = FontWeight.Medium,
            maxLines = 2,
            color = Klm.TextMain,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Spacer(Modifier.height(2.dp))
    }
}

// ------------------------------------------------------------------ 顶部导航

@Composable
fun SimpleTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    if (true) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButtonSoft(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                size = 42.dp,
                onClick = onBack
            )
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Label(title, size = 19.sp, weight = FontWeight.Bold, color = Klm.TextMain, maxLines = 1)
            if (subtitle != null) {
                Label(subtitle, size = 11.5.sp, color = Klm.TextFaint, maxLines = 1)
            }
        }
        actions()
    }
}
