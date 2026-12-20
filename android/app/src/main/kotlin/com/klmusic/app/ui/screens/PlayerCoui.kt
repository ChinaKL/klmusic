package com.klmusic.app.ui.screens
import androidx.compose.foundation.interaction.MutableInteractionSource

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.ProvideCouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.chip.ChipTabButton
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.SpotlightPreset
import com.itos.coui.effect.rememberCouiSpotlight
import com.itos.coui.floatingactionbutton.Fab
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.motion.couiPressMotion
import com.itos.coui.motion.couiTouchMotion
import com.itos.coui.motion.rememberCouiPressMotion
import com.itos.coui.motion.rememberCouiTouchMotion
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.slider.Slider
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.LyricLine
import com.klmusic.app.data.LyricsApi
import com.klmusic.app.data.Song
import com.klmusic.app.player.PlayerEngine
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign
import com.klmusic.app.player.PlayerState
import com.klmusic.app.player.RepeatMode
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.Glyph

/**
 * 播放页（歌词页）的 COUI 版，仿酷狗布局，自上而下：
 * 1. 顶部一行：返回 + 56dp 圆角小封面（12dp）+ 紧挨着的歌名/歌手 + 右侧三点；
 * 2. 中部：歌词区占据主要高度，默认直接展示，当前行 accent 高亮 + 字号放大 + 弹簧缩放，
 *    上下 DstOut 渐隐，点击行 seek；
 * 3. 底部：进度条（官方 Slider）+ 左右时间 → 控制行（上一首 / 官方 Fab 播放 / 下一首）
 *    → 一行 5 个操作（收藏 / 播放设置 / 加入歌单 / 下载 / 播放列表），下载前弹官方确认框。
 *
 * 随机、循环、歌词字号、重新加载歌词全部收进「播放列表」弹窗，主界面不再堆一块 Group 列表。
 * 没有大封面，所有按钮只用官方组件：ChipTabButton（或官方 motion + spotlight 组合）、Fab、Item。
 * 页面自己持有唯一采样源 [pageBackdrop]，源节点只画不透明背景并与所有消费者互为兄弟，避免自采样。
 */
@Composable
internal fun CouiPlayerScreen(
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
    val dark = CouiTheme.isDark
    val colors = CouiTheme.colorScheme
    val song = state.current
    var lyrics by remember(song?.rid) { mutableStateOf<List<LyricLine>>(emptyList()) }
    var lyricsLoading by remember(song?.rid) { mutableStateOf(false) }
    var lyricsKey by remember(song?.rid) { mutableIntStateOf(0) }
    var queueOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    // 下载前先确认：非空时弹官方 Dialog，确认后才走原下载逻辑
    var downloadTarget by remember { mutableStateOf<Song?>(null) }
    // 队列行里的收藏状态与切换：直接用本地音乐库，行级操作不影响当前曲目的入参口径
    val context = LocalContext.current
    val library = remember(context) { com.klmusic.app.data.LibraryRepo.get(context) }
    val favorites by library.favorites.collectAsState()
    // 0=小 1=中 2=大
    val lyricContext = LocalContext.current
    val lyricPrefs = remember { lyricContext.getSharedPreferences("klmusic_player", android.content.Context.MODE_PRIVATE) }
    // 冷启动要沿用上次选择的字号（默认用大档，原来默认档偏小）
    var lyricScale by remember { mutableIntStateOf(lyricPrefs.getInt("lyric_scale", 2)) }
    LaunchedEffect(lyricScale) { lyricPrefs.edit().putInt("lyric_scale", lyricScale).apply() }
    var dragValue by remember { mutableFloatStateOf(-1f) }

    LaunchedEffect(song?.rid, lyricsKey) {
        val target = song ?: return@LaunchedEffect
        lyricsLoading = true
        if (lyricsKey == 0) lyrics = emptyList()
        lyrics = runCatching { LyricsApi.load(target) }.getOrDefault(emptyList())
        lyricsLoading = false
    }

    // 本页唯一背景采样源：只画渐变，不包含任何采样方（按钮 / Fab），彼此为兄弟节点。
    val pageBackdrop = rememberCouiBackdrop()
    val pageBrush = remember(colors.background, colors.accent, dark) {
        Brush.verticalGradient(
            0f to colors.accent.copy(alpha = if (dark) 0.24f else 0.15f).compositeOver(colors.background),
            0.55f to colors.background,
            1f to colors.background
        )
    }

    Box(modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().couiBackdrop(pageBackdrop)) {
            Box(Modifier.matchParentSize().background(pageBrush))
        }

        ProvideCouiBackdrop(pageBackdrop) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(vertical = 12.dp)
            ) {

                // 1. 顶部一行：返回 + 56dp 小封面 + 歌名/歌手 + 三点
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CouiIconAction(
                        icon = Icons.Filled.KeyboardArrowDown,
                        tint = colors.onSurface,
                        description = "收起播放页",
                        backdrop = pageBackdrop,
                        dark = dark,
                        onClick = onClose
                    )
                    Spacer(Modifier.size(6.dp))
                    CoverImage(
                        url = song?.coverUrl,
                        size = 56.dp,
                        corner = 12.dp,
                        fallbackText = song?.title.orEmpty()
                    )
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        CouiText(
                            text = song?.title?.ifBlank { "正在播放" } ?: "未在播放",
                            kind = CouiTextKind.ItemTitle,
                            color = colors.onSurface,
                            maxLines = 1
                        )
                        Spacer(Modifier.height(2.dp))
                        CouiText(
                            text = song?.subtitle?.ifBlank { "未知歌手" } ?: "未知歌手",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    CouiIconAction(
                        icon = Icons.Filled.MoreVert,
                        tint = colors.onSurface,
                        description = "播放设置",
                        backdrop = pageBackdrop,
                        dark = dark,
                        onClick = { settingsOpen = true }
                    )
                }

                // 播放状态提示（缓冲 / 试听 / 失败）：只在需要时出现一行，不占常驻高度
                val statusText = when {
                    state.error != null -> state.error
                    state.previewOnly -> "仅试听片段（版权限制）"
                    state.isBuffering -> if (state.retryAttempt > 0) "缓冲中 · 重试 ${state.retryAttempt}/3" else "缓冲中…"
                    else -> null
                }
                if (statusText != null) {
                    CouiText(
                        text = statusText,
                        kind = CouiTextKind.ItemSummary,
                        color = if (state.error != null) PlayerErrorColor else colors.accent,
                        maxLines = 2,
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .padding(top = 6.dp)
                    )
                }

                // 2. 歌词区：占主要高度，默认直接显示
                CouiLyricPane(
                    lines = lyrics,
                    positionMs = state.positionMs,
                    loading = lyricsLoading,
                    lyricScale = lyricScale,
                    dark = dark,
                    onSeekToLine = onSeek,
                    onRetry = { lyricsKey += 1 },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                )

                // 3. 进度条 + 左右时间
                val shown = if (dragValue >= 0f) dragValue else state.progress
                Slider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    value = shown.coerceIn(0f, 1f),
                    onValueChange = { dragValue = it },
                    enabled = song != null,
                    dark = dark,
                    onValueChangeFinished = {
                        if (dragValue >= 0f && state.durationMs > 0) {
                            onSeek((dragValue * state.durationMs).toLong())
                        }
                        dragValue = -1f
                    }
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CouiText(
                        text = formatMs(
                            if (dragValue >= 0f && state.durationMs > 0) (dragValue * state.durationMs).toLong()
                            else state.positionMs
                        ),
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant
                    )
                    CouiText(
                        text = formatMs(state.durationMs),
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 4a. 控制行：上一首 / 播放（官方 Fab，最大最醒目）/ 下一首
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CouiCircleAction(
                        icon = Icons.Filled.SkipPrevious,
                        selected = false,
                        description = "上一首",
                        dark = dark,
                        boxSize = 52.dp,
                        iconSize = 24.dp,
                        onClick = onPrevious
                    )
                    CouiPlayAction(
                        isPlaying = state.isPlaying,
                        backdrop = pageBackdrop,
                        dark = dark,
                        onClick = onToggle
                    )
                    CouiCircleAction(
                        icon = Icons.Filled.SkipNext,
                        selected = false,
                        description = "下一首",
                        dark = dark,
                        boxSize = 52.dp,
                        iconSize = 24.dp,
                        onClick = onNext
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 4b. 一行 5 个操作：收藏 / 播放设置 / 加入歌单 / 下载 / 播放列表
                // 随机播放与循环模式已合并进「播放设置」入口（CouiPlayerSettingsDialog），主界面不再单独开键。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CouiCircleAction(
                        icon = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        selected = isFavorite,
                        description = "收藏",
                        dark = dark,
                        onClick = onToggleFavorite
                    )
                    CouiCircleAction(
                        icon = Icons.Filled.Shuffle,
                        selected = state.shuffle || state.repeatMode != RepeatMode.OFF,
                        description = "播放设置",
                        dark = dark,
                        onClick = { settingsOpen = true }
                    )
                    CouiCircleAction(
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        selected = false,
                        description = "加入歌单",
                        dark = dark,
                        onClick = { song?.let(onAddToPlaylist) }
                    )
                    CouiCircleAction(
                        icon = Icons.Filled.Download,
                        selected = false,
                        description = "下载",
                        dark = dark,
                        onClick = { song?.let { downloadTarget = it } }
                    )
                    CouiCircleAction(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        selected = queueOpen,
                        description = "播放列表",
                        dark = dark,
                        onClick = { queueOpen = true }
                    )
                }
            }
        }
    }

    val pendingDownload = downloadTarget
    if (pendingDownload != null) {
        Dialog(
            onDismissRequest = { downloadTarget = null },
            title = "下载歌曲",
            message = "确定下载《${pendingDownload.title.ifBlank { "未知歌曲" }}》？",
            confirmAction = CouiDialogAction(
                text = "下载",
                style = CouiDialogActionStyle.Primary,
                colors = CouiDialogDefaults.primaryActionColors(colors.accent),
                onClick = {
                    downloadTarget = null
                    onDownload(pendingDownload)
                }
            ),
            dismissAction = CouiDialogAction(
                text = "取消",
                style = CouiDialogActionStyle.Secondary,
                onClick = { downloadTarget = null }
            )
        )
    }

    if (queueOpen) {
        CouiQueueSheet(
            state = state,
            favorites = favorites,
            onDismiss = { queueOpen = false },
            onToggleFavoriteOf = { target ->
                val nowFavorite = library.toggleFavorite(target)
                com.klmusic.app.ui.components.AppEvents.toast(
                    if (nowFavorite) "已加入我喜欢的音乐" else "已取消收藏"
                )
            },
            onAddToPlaylist = { target -> onAddToPlaylist(target) }
        )
    }

    if (settingsOpen) {
        CouiPlayerSettingsDialog(
            state = state,
            lyricScale = lyricScale,
            onLyricScale = { lyricScale = it },
            onDismiss = { settingsOpen = false },
            onToggleShuffle = onToggleShuffle,
            onCycleRepeat = onCycleRepeat,
            onReloadLyrics = { lyricsKey += 1 }
        )
    }
}

private val PlayerErrorColor = Color(0xFFE5484D)

/**
 * 播放列表面板：官方 Dialog 的 Bottom 放置 + 固定 3/4 屏高容器，贴底弹出。
 * 面板里只有歌曲列表（封面 + 歌名 + 歌手），每行右侧三个官方图标操作：立刻播放 / 收藏 / 加入歌单。
 * 随机 / 循环 / 歌词字号 / 重新加载歌词不再混在这里，统一收进右上角三点的 [CouiPlayerSettingsDialog]。
 */
@Composable
private fun CouiQueueSheet(
    state: PlayerState,
    favorites: List<Song>,
    onDismiss: () -> Unit,
    onToggleFavoriteOf: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val screenHeight = LocalConfiguration.current.screenHeightDp
    Dialog(
        onDismissRequest = onDismiss,
        title = "播放列表 · ${state.queue.size} 首",
        placement = CouiDialogPlacement.Bottom,
        confirmAction = CouiDialogAction(
            text = "关闭",
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = onDismiss
        )
    ) {
        if (state.queue.isEmpty()) {
            CouiText(
                text = "播放列表是空的",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((screenHeight * 0.75f).dp)
            ) {
                itemsIndexed(state.queue) { index, item ->
                    val active = item.rid == state.current?.rid
                    if (index > 0) Divider(startIndent = 64.dp)
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        icon = {
                            CoverImage(
                                url = item.coverUrl,
                                size = 40.dp,
                                corner = 10.dp,
                                fallbackText = item.title
                            )
                        },
                        iconSize = 40.dp,
                        summary = {
                            CouiText(
                                text = item.subtitle.ifBlank { "未知歌手" },
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant,
                                maxLines = 1
                            )
                        },
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CouiRowAction(
                                    icon = Icons.Filled.PlayArrow,
                                    tint = if (active) colors.accent else colors.onSurfaceVariant,
                                    description = "播放这首",
                                    dark = dark,
                                    onClick = { PlayerEngine.playList(state.queue, index) }
                                )
                                val favored = favorites.any { it.rid == item.rid }
                                CouiRowAction(
                                    icon = if (favored) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    tint = if (favored) colors.accent else colors.onSurfaceVariant,
                                    description = if (favored) "取消收藏" else "收藏",
                                    dark = dark,
                                    onClick = { onToggleFavoriteOf(item) }
                                )
                                CouiRowAction(
                                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                                    tint = colors.onSurfaceVariant,
                                    description = "加入歌单",
                                    dark = dark,
                                    onClick = {
                                        onDismiss()
                                        onAddToPlaylist(item)
                                    }
                                )
                            }
                        },
                        onClick = {
                            PlayerEngine.playList(state.queue, index)
                            onDismiss()
                        }
                    ) {
                        CouiText(
                            text = item.title.ifBlank { "未知歌曲" },
                            kind = CouiTextKind.ItemTitle,
                            color = if (active) colors.accent else colors.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * 播放设置：歌词页右上角三点弹出的官方 Dialog。
 * 随机播放 / 循环模式 / 歌词字号 / 重新加载歌词四行配置都在这里。
 */
@Composable
private fun CouiPlayerSettingsDialog(
    state: PlayerState,
    lyricScale: Int,
    onLyricScale: (Int) -> Unit,
    onDismiss: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onReloadLyrics: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        title = "播放设置",
        confirmAction = CouiDialogAction(
            text = "关闭",
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = onDismiss
        )
    ) {
        Column(Modifier.fillMaxWidth()) {
            Group(modifier = Modifier.fillMaxWidth()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onToggleShuffle
                ) {
                    CouiText(
                        text = if (state.shuffle) "随机播放 · 已开启" else "随机播放 · 已关闭",
                        kind = CouiTextKind.ItemTitle,
                        color = if (state.shuffle) colors.accent else colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleRepeat
                ) {
                    CouiText(
                        text = when (state.repeatMode) {
                            RepeatMode.OFF -> "循环模式 · 顺序播放"
                            RepeatMode.ALL -> "循环模式 · 列表循环"
                            RepeatMode.ONE -> "循环模式 · 单曲循环"
                        },
                        kind = CouiTextKind.ItemTitle,
                        color = if (state.repeatMode == RepeatMode.OFF) colors.onSurface else colors.accent
                    )
                }
                Divider()
                // 歌词字号：官方 SegmentedControl 放在 Item 行里
                Item(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        CouiText(
                            text = "歌词字号",
                            kind = CouiTextKind.ItemTitle,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        SegmentedControl(
                            modifier = Modifier.fillMaxWidth(),
                            labels = listOf("小", "中", "大"),
                            selectedIndex = lyricScale,
                            onSelected = onLyricScale
                        )
                    }
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    icon = { Glyph(Icons.Filled.Refresh, size = 20.dp, tint = colors.accent) },
                    onClick = onReloadLyrics
                ) {
                    CouiText(text = "重新加载歌词", kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                }
            }
        }
    }
}

/**
 * 圆形图标按钮：官方触摸跟手形变 [rememberCouiTouchMotion] + 官方按压回弹 [rememberCouiPressMotion]
 * + 官方凝光 [rememberCouiSpotlight]，全部在绘制阶段读 state，不做重组。
 * 选中 = accent 实心圆底 + 白图标；未选中 = outlineVariant 灰圆底。
 * 缩放用增量相加（touch 跟手形变 + press 按压回弹 - 1f），不做相乘。
 */
@Composable
private fun CouiCircleAction(
    icon: ImageVector,
    selected: Boolean,
    description: String,
    dark: Boolean,
    boxSize: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit
) {
    val colors = CouiTheme.colorSchemeFor(dark)
    val container = if (selected) colors.accent else colors.outlineVariant
    val tint = if (selected) Color.White else colors.onSurfaceVariant
    val motion = rememberCouiTouchMotion(expanded = true)
    val press = rememberCouiPressMotion()
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = true,
        preset = SpotlightPreset.OpaqueSmall1,
        dark = false
    )
    Box(
        Modifier
            .size(boxSize)
            .graphicsLayer {
                translationX = motion.translationX.value
                translationY = motion.translationY.value
                scaleX = motion.scaleX.value + press.scale.value - 1f
                scaleY = motion.scaleY.value + press.scale.value - 1f
            }
            .couiTouchMotion(motion, expanded = true, targetSize = null)
            .couiPressMotion(press)
            .clip(CircleShape)
            .background(container)
            .then(lightInput)
            .drawBehind { drawLight?.invoke(this) }
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, size = iconSize, tint = tint)
    }
}

/**
 * 面板行内的小图标操作：官方 motion 按压回弹 + 官方凝光，无底色。
 * 弹窗是独立窗口，不接页面的 backdrop 采样源，所以固定走 motion + spotlight 这套官方原语。
 */
@Composable
private fun CouiRowAction(
    icon: ImageVector,
    tint: Color,
    description: String,
    dark: Boolean,
    boxSize: Dp = 32.dp,
    onClick: () -> Unit
) {
    val press = rememberCouiPressMotion()
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = true,
        preset = SpotlightPreset.OpaqueSmall1,
        dark = dark
    )
    Box(
        Modifier
            .size(boxSize)
            .clip(CircleShape)
            .graphicsLayer {
                scaleX = press.scale.value
                scaleY = press.scale.value
            }
            .couiPressMotion(press)
            .then(lightInput)
            .drawBehind { drawLight?.invoke(this) }
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, size = 20.dp, tint = tint)
    }
}

/** 官方 Fab 做播放键（最大、最醒目）；API 34 以下退回官方 motion + spotlight 的图标按压。 */
@Composable
private fun CouiPlayAction(
    isPlaying: Boolean,
    backdrop: CouiBackdrop,
    dark: Boolean,
    onClick: () -> Unit
) {
    if (Build.VERSION.SDK_INT >= 34) {
        Fab(
            modifier = Modifier.size(72.dp),
            backdrop = backdrop,
            onClick = onClick,
            dark = dark,
            contentColor = Color.White
        ) {
            Glyph(
                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                size = 32.dp,
                tint = Color.White
            )
        }
    } else {
        CouiIconAction(
            icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            tint = CouiTheme.colorSchemeFor(dark).accent,
            description = if (isPlaying) "暂停" else "播放",
            backdrop = backdrop,
            dark = dark,
            boxSize = 72.dp,
            iconSize = 32.dp,
            onClick = onClick
        )
    }
}

/** 官方 ChipTabButton（图标，自带按压缩放 + 凝光 + 玻璃材质）；低版本退回同款 motion 组合。 */
@Composable
private fun CouiIconAction(
    icon: ImageVector,
    tint: Color,
    description: String,
    backdrop: CouiBackdrop,
    dark: Boolean,
    boxSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit
) {
    if (Build.VERSION.SDK_INT >= 34) {
        ChipTabButton(
            onClick = onClick,
            contentDescription = description,
            backdrop = backdrop,
            dark = dark,
            contentColor = tint,
            icon = { Glyph(icon, size = iconSize, tint = tint) }
        )
    } else {
        val press = rememberCouiPressMotion()
        val (lightInput, drawLight) = rememberCouiSpotlight(
            interactive = true,
            preset = SpotlightPreset.OpaqueSmall1,
            dark = dark
        )
        Box(
            Modifier
                .size(boxSize)
                .clip(CircleShape)
                .graphicsLayer {
                    scaleX = press.scale.value
                    scaleY = press.scale.value
                }
                .couiPressMotion(press)
                .then(lightInput)
                .drawBehind { drawLight?.invoke(this) }
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Glyph(icon, size = iconSize, tint = tint)
        }
    }
}

/**
 * 歌词列表：官方 Item 行（点击跳句），当前行 accent 高亮 + 完全不透明 + 字号放大，
 * 自动滚到视口约 35% 处；只在上下各 36dp 用 DstOut 淡出，中间保持清晰。
 */
@Composable
private fun CouiLyricPane(
    lines: List<LyricLine>,
    positionMs: Long,
    loading: Boolean,
    lyricScale: Int,
    dark: Boolean,
    onSeekToLine: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CouiTheme.colorScheme
    if (loading) {
        CouiText(
            text = "歌词加载中…",
            kind = CouiTextKind.ItemSummary,
            color = colors.onSurfaceVariant,
            modifier = modifier.padding(horizontal = 4.dp, vertical = 16.dp)
        )
        return
    }
    if (lines.isEmpty()) {
        Column(modifier.padding(horizontal = 4.dp)) {
            CouiText(
                text = "暂无歌词",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
            )
            Group(modifier = Modifier.fillMaxWidth()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    icon = { Glyph(Icons.Filled.Refresh, size = 20.dp, tint = colors.accent) },
                    onClick = onRetry
                ) {
                    CouiText(text = "重新加载", kind = CouiTextKind.ItemTitle, color = colors.accent)
                }
            }
        }
        return
    }
    val listState = rememberLazyListState()
    // 有真实时间轴才做自动跟随；整首歌词时间全是 0（未同步 LRC）时固定从第一句看起，
    // 避免 indexOfLast 把「最后一句」当成当前行导致一进页面就滚到底部。
    val hasTimeline = remember(lines) { lines.count { it.timeMs > 0 } >= 2 }
    val currentIndex = remember(lines, positionMs, hasTimeline) {
        if (!hasTimeline) {
            0
        } else {
            // 命中最后一句已开始的台词；还没到第一句（或时间轴对不上）就取最近的第一句
            val hit = lines.indexOfLast { it.timeMs > 0 && it.timeMs <= positionMs + 200 }
            if (hit >= 0) hit else lines.indexOfFirst { it.timeMs > 0 }.coerceAtLeast(0)
        }
    }
    val viewportHeight by remember {
        derivedStateOf { listState.layoutInfo.viewportSize.height }
    }
    val density = LocalDensity.current
    // 首次进入：以当前正在唱的那句作为列表顶部，不要从第一句贴顶开始。
    var firstLocate by remember { mutableStateOf(true) }
    // 首次贴顶定位完成后，跳过紧跟着的那一次回弹，否则会被拉回 35% 位置
    var skipNextBounce by remember { mutableStateOf(false) }
    LaunchedEffect(lines.size, hasTimeline, viewportHeight) {
        if (!firstLocate || !hasTimeline || lines.isEmpty() || viewportHeight <= 0) return@LaunchedEffect
        firstLocate = false
        skipNextBounce = true
        listState.scrollToItem(currentIndex.coerceAtLeast(0), 0)
    }
    // 换句两段式回弹：①保持惯性匀速上行、冲过「目标位置上方 24dp」；
    // ②spring 拉回，先反向加速、接近目标减速，最终停在视口 35% 处。
    LaunchedEffect(currentIndex, viewportHeight, lines.size, hasTimeline) {
        if (viewportHeight <= 0) return@LaunchedEffect
        // 用户正在手动拖动歌词时不抢滚动
        if (listState.isScrollInProgress) return@LaunchedEffect
        if (skipNextBounce) { skipNextBounce = false; return@LaunchedEffect }
        val targetTop = viewportHeight * 0.35f
        val overshootPx = with(density) { 10.dp.toPx() }
        val itemTop = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == currentIndex }?.offset
        if (itemTop == null) {
            // 目标行远在视口外，直接定位，避免长距离惯性抖动
            runCatching { listState.scrollToItem(currentIndex, -targetTop.toInt()) }
            return@LaunchedEffect
        }
        runCatching {
            // 第一段：惯性上行，全程速度不减（1500 px/s），冲到目标上方 24dp 的过冲点
            val stop = targetTop - overshootPx
            val delta = itemTop - stop
            if (abs(delta) > 0.5f) {
                scrollAtConstantSpeed(listState, delta, 800f)
            }
            if (listState.isScrollInProgress) return@runCatching
            // 第二段：从过冲点拉回，spring 先反向加速、接近目标减速，天然弹性落位。
            // Animatable 的动画块不是 suspend，所以动画在子协程里跑，主协程逐帧把位移滚出去。
            val pull = Animatable(0f)
            val anim = launch {
                pull.animateTo(
                    targetValue = -overshootPx,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 300f)
                )
            }
            var applied = 0f
            while (anim.isActive) {
                withFrameNanos { }
                val step = pull.value - applied
                applied = pull.value
                if (step != 0f) listState.scrollBy(step)
            }
            val tail = pull.value - applied
            if (tail != 0f) listState.scrollBy(tail)
        }
    }
    val sizeScale = when (lyricScale) {
        0 -> 0.9f
        2 -> 1.18f
        else -> 1f
    }
    val anchorColor = colors.accent
    val normalColor = colors.onSurfaceVariant
    Box(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val h = size.height
                if (h > 2f) {
                    // 只在上下各 36dp 做淡出，中间完全不遮
                    val fade = 36.dp.toPx().coerceAtMost(h / 3f) / h
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            fade to Color.Transparent,
                            (1f - fade) to Color.Transparent,
                            1f to Color.Black
                        ),
                        blendMode = BlendMode.DstOut
                    )
                }
            }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            itemsIndexed(lines) { index, line ->
                val active = index == currentIndex
                // 超长歌词限制放大倍率，避免放大后左右溢出屏幕
                val activeScale = if (line.text.length > 18) 1.04f else 1.16f
                val scale by animateFloatAsState(
                    targetValue = sizeScale * if (active) activeScale else 1f,
                    animationSpec = spring(dampingRatio = 0.5f, stiffness = 420f),
                    label = "lyricScale"
                )
                // 水滴涟漪：换句时每行按与高亮行的距离延迟回弹，像水波一圈推一圈
                val rippleY = remember { Animatable(0f) }
                val rowDistance = kotlin.math.abs(index - currentIndex)
                // 越靠近高亮行行距越疏、越远越密；换句涟漪的延迟也随距离拉长
                val rowSpacing = (16f - rowDistance * 0.95f).coerceIn(2f, 16f).dp
                LaunchedEffect(currentIndex) {
                    if (rowDistance == 0 || rowDistance > 15) return@LaunchedEffect
                    rippleY.snapTo(-(16f - rowDistance).coerceAtLeast(2f))
                    kotlinx.coroutines.delay(rowDistance * 70L)
                    rippleY.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.35f, stiffness = 240f))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = (scale - 1f) * 48f
                            translationY = rippleY.value
                            alpha = if (active) 1f else 0.72f
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSeekToLine(line.timeMs) }
                        .padding(horizontal = 0.dp, vertical = rowSpacing),
                    contentAlignment = Alignment.Center
                ) {
                    CouiText(
                        text = line.text.ifBlank { "♪" },
                        kind = if (active) CouiTextKind.ItemTitle else CouiTextKind.ItemSummary,
                        color = if (active) anchorColor else normalColor,
                        maxLines = 3,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * 以恒定速度（px/s）滚动歌词列表：用于换句动画的第一段「惯性上行」，
 * 速度全程不减，滚到 delta（正=向前/内容上移）处立刻停下，交给第二段弹簧拉回。
 */
private suspend fun scrollAtConstantSpeed(state: LazyListState, delta: Float, pxPerSecond: Float) {
    var remaining = delta
    var last = withFrameNanos { it }
    while (abs(remaining) > 0.5f) {
        val now = withFrameNanos { it }
        val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
        last = now
        val step = min(pxPerSecond * dt, abs(remaining)) * sign(remaining)
        if (step == 0f) continue
        state.scrollBy(step)
        remaining -= step
    }
}
