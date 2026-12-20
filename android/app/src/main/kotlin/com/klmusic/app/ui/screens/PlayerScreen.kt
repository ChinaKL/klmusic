package com.klmusic.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.LyricLine
import com.klmusic.app.data.LyricsApi
import com.klmusic.app.data.Song
import com.klmusic.app.player.PlayerState
import com.klmusic.app.player.RepeatMode
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.Glyph
import com.klmusic.app.ui.components.IconButtonSoft
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.LoadingDot
import com.klmusic.app.ui.components.scaledClickable
import com.klmusic.app.ui.theme.Klm
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures

@Composable
fun PlayerScreen(
    state: PlayerState,
    isFavorite: Boolean,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleShuffle: () -> Unit,
    onDownload: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    if (true) {
        CouiPlayerScreen(
            state = state,
            isFavorite = isFavorite,
            onClose = onClose,
            onToggle = onToggle,
            onNext = onNext,
            onPrevious = onPrevious,
            onSeek = onSeek,
            onToggleFavorite = onToggleFavorite,
            onCycleRepeat = onCycleRepeat,
            onToggleShuffle = onToggleShuffle,
            onDownload = onDownload,
            onAddToPlaylist = onAddToPlaylist,
            modifier = modifier
        )
        return
    }
    val song = state.current
    var showLyrics by remember { mutableStateOf(false) }
    var lyrics by remember(song?.rid) { mutableStateOf<List<LyricLine>>(emptyList()) }
    var lyricsLoading by remember(song?.rid) { mutableStateOf(false) }
    var lyricsKey by remember(song?.rid) { androidx.compose.runtime.mutableIntStateOf(0) }

    LaunchedEffect(song?.rid, lyricsKey) {
        val target = song ?: return@LaunchedEffect
        lyricsLoading = true
        if (lyricsKey == 0) lyrics = emptyList()
        lyrics = runCatching { LyricsApi.load(target) }.getOrDefault(emptyList())
        lyricsLoading = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Klm.SkyLight, Color(0xFFF8FBFF), Klm.Surface))
            )
            .padding(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButtonSoft(Icons.Filled.KeyboardArrowDown, size = 44.dp, onClick = onClose)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Label("正在播放", size = 12.sp, color = Klm.TextSub, weight = FontWeight.Medium)
                Label(
                    when (state.repeatMode) {
                        RepeatMode.ONE -> "单曲循环"
                        RepeatMode.ALL -> "列表循环"
                        RepeatMode.OFF -> "顺序播放"
                    } + if (state.shuffle) " · 随机" else "",
                    size = 10.5.sp,
                    color = Klm.TextFaint
                )
            }
            Spacer(Modifier.width(44.dp))
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            val side = minOf(maxWidth, maxHeight, 320.dp)
            if (showLyrics) {
                LyricsPane(
                    lines = lyrics,
                    positionMs = state.positionMs,
                    loading = lyricsLoading,
                    modifier = Modifier.fillMaxSize(),
                    onSeekToLine = { onSeek(it) },
                    onRetry = { lyricsKey += 1 }
                )
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(30.dp))
                            .background(Color(0x0F3B8BFF))
                            .padding(10.dp)
                    ) {
                        CoverImage(
                            url = song?.coverUrl,
                            size = side - 20.dp,
                            corner = 26.dp,
                            fallbackText = song?.title.orEmpty()
                        )
                    }
                    if (state.isBuffering) {
                        Box(
                            Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color(0xE6FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LoadingDot(size = 24.dp)
                                if (state.retryAttempt > 0) {
                                    Spacer(Modifier.height(4.dp))
                                    Label("重试 ${state.retryAttempt}/3", size = 9.sp, color = Klm.TextSub)
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 26.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(song?.title ?: "未在播放", size = 20.sp, weight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Label(
                        song?.subtitle?.ifBlank { "未知歌手" } ?: "",
                        size = 12.5.sp,
                        color = Klm.TextSub,
                        maxLines = 1
                    )
                    if (state.previewOnly) {
                        Spacer(Modifier.height(3.dp))
                        Label(
                            "仅试听片段（版权限制）",
                            size = 10.5.sp,
                            color = Klm.Danger.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }
                }
                IconButtonSoft(
                    icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    size = 44.dp,
                    tint = if (isFavorite) Klm.Primary else Klm.TextSub,
                    background = if (isFavorite) Klm.SkyLight else Color.Transparent,
                    onClick = onToggleFavorite
                )
            }

            Spacer(Modifier.height(14.dp))

            SeekBar(
                progress = state.progress,
                enabled = song != null,
                onSeek = { fraction ->
                    if (state.durationMs > 0) onSeek((fraction * state.durationMs).toLong())
                }
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(formatMs(state.positionMs), size = 11.sp, color = Klm.TextFaint)
                Label(formatMs(state.durationMs), size = 11.sp, color = Klm.TextFaint)
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButtonSoft(
                    icon = Icons.Filled.Shuffle,
                    size = 44.dp,
                    tint = if (state.shuffle) Klm.Primary else Klm.TextFaint,
                    background = if (state.shuffle) Klm.SkyLight else Color.Transparent,
                    onClick = onToggleShuffle
                )
                IconButtonSoft(Icons.Filled.SkipPrevious, size = 52.dp, tint = Klm.TextMain, onClick = onPrevious)
                Box(
                    Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Klm.Primary, Klm.PrimaryDeep)))
                        .scaledClickable(scaleTo = 0.92f, onClick = onToggle),
                    contentAlignment = Alignment.Center
                ) {
                    Glyph(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        size = 32.dp,
                        tint = Color.White
                    )
                }
                IconButtonSoft(Icons.Filled.SkipNext, size = 52.dp, tint = Klm.TextMain, onClick = onNext)
                IconButtonSoft(
                    icon = when (state.repeatMode) {
                        RepeatMode.ONE -> Icons.Filled.RepeatOne
                        else -> Icons.Filled.Repeat
                    },
                    size = 44.dp,
                    tint = if (state.repeatMode == RepeatMode.OFF) Klm.TextFaint else Klm.Primary,
                    background = if (state.repeatMode == RepeatMode.OFF) Color.Transparent else Klm.SkyLight,
                    onClick = onCycleRepeat
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FooterAction(
                    text = if (showLyrics) "封面" else "歌词",
                    icon = Icons.Filled.Subtitles,
                    active = showLyrics,
                    modifier = Modifier.weight(1f),
                    onClick = { showLyrics = !showLyrics }
                )
                FooterAction(
                    text = "下载",
                    icon = Icons.Filled.Download,
                    modifier = Modifier.weight(1f),
                    onClick = { song?.let(onDownload) }
                )
                FooterAction(
                    text = "加入歌单",
                    icon = Icons.Filled.PlaylistAdd,
                    modifier = Modifier.weight(1f),
                    onClick = { song?.let(onAddToPlaylist) }
                )
            }

            if (state.error != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFFFF1F1))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Label(state.error, size = 12.sp, color = Klm.Danger)
                }
            }
        }
    }
}

@Composable
private fun FooterAction(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) Klm.Primary else Color(0xFFE8F1FF))
            .scaledClickable(scaleTo = 0.95f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        val tint = if (active) Color.White else Klm.PrimaryDeep
        Glyph(icon, size = 16.dp, tint = tint)
        Spacer(Modifier.width(6.dp))
        Label(text, size = 12.5.sp, weight = FontWeight.Medium, color = tint, maxLines = 1)
    }
}

@Composable
private fun LyricsPane(
    lines: List<LyricLine>,
    positionMs: Long,
    loading: Boolean,
    modifier: Modifier = Modifier,
    onSeekToLine: (Long) -> Unit,
    onRetry: () -> Unit = {}
) {
    if (loading) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LoadingDot(size = 24.dp)
                Spacer(Modifier.height(8.dp))
                Label("歌词加载中…", size = 12.sp, color = Klm.TextFaint)
            }
        }
        return
    }
    if (lines.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label("暂无歌词", size = 13.sp, color = Klm.TextFaint, align = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                com.klmusic.app.ui.components.SoftButton(
                    "重新加载",
                    icon = Icons.Filled.Refresh,
                    onClick = onRetry
                )
            }
        }
        return
    }
    val listState = rememberLazyListState()
    val currentIndex = remember(lines, positionMs) {
        lines.indexOfLast { it.timeMs <= positionMs + 150 }.coerceAtLeast(0)
    }
    LaunchedEffect(currentIndex, lines) {
        runCatching { listState.animateScrollToItem(currentIndex) }
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(vertical = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        itemsIndexed(lines) { index, line ->
            val active = index == currentIndex
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .scaledClickable(scaleTo = 0.99f) { onSeekToLine(line.timeMs) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Label(
                    line.text,
                    size = if (active) 17.sp else 14.sp,
                    weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Klm.PrimaryDeep else Klm.TextSub.copy(alpha = 0.75f),
                    maxLines = 3,
                    align = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SeekBar(
    progress: Float,
    enabled: Boolean,
    onSeek: (Float) -> Unit
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragValue else progress

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    onSeek((offset.x / widthPx).coerceIn(0f, 1f))
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragValue = (offset.x / widthPx).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragging = false
                        onSeek(dragValue)
                    },
                    onHorizontalDrag = { change, _ ->
                        dragValue = (change.position.x / widthPx).coerceIn(0f, 1f)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val centerY = size.height / 2f
            val trackHeight = 4.dp.toPx()
            drawRoundRect(
                color = Klm.SkyLight,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f)
            )
            val filled = size.width * shown.coerceIn(0f, 1f)
            if (filled > 0f) {
                drawRoundRect(
                    color = Klm.Primary,
                    topLeft = Offset(0f, centerY - trackHeight / 2f),
                    size = Size(filled, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f)
                )
                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(filled, centerY))
                drawCircle(color = Klm.Primary, radius = 4.5.dp.toPx(), center = Offset(filled, centerY))
            }
        }
    }
}

fun formatMs(ms: Long): String {
    if (ms <= 0) return "00:00"
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}
