package com.klmusic.app.ui.screens

import androidx.compose.foundation.background
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.layout.Item
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.ui.components.couiBleed
import com.klmusic.app.ui.components.CouiActionDialog
import com.klmusic.app.ui.components.CouiActionItem
import com.klmusic.app.ui.components.CouiConfirmDialog
import com.klmusic.app.ui.components.CouiGroupHeading
import com.klmusic.app.ui.components.CouiNoticeGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.KuwoApi
import com.klmusic.app.data.Playlist
import com.klmusic.app.data.Song
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.EmptyState
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.LoadingDot
import com.klmusic.app.ui.components.PrimaryButton
import com.klmusic.app.ui.components.SimpleTopBar
import com.klmusic.app.ui.components.SoftButton
import com.klmusic.app.ui.components.SongRow
import com.klmusic.app.ui.theme.Klm
import kotlinx.coroutines.delay

/** 远程歌单详情：加载失败自动重试 3 次。 */
@Composable
fun RemotePlaylistScreen(
    playlistId: String,
    favorites: List<Song>,
    onBack: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onMore: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    var playlist by remember(playlistId) { mutableStateOf<Playlist?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(playlistId, reloadKey) {
        if (reloadKey == 0) {
            com.klmusic.app.data.MemoryCache.playlist(playlistId)?.let {
                playlist = it
                loading = false
                return@LaunchedEffect
            }
        }
        loading = true
        failed = false
        var attempt = 0
        while (attempt < 3) {
            attempt += 1
            val detail = runCatching { KuwoApi.playlistDetail(playlistId) }.getOrNull()
            if (detail != null && detail.songs.isNotEmpty()) {
                playlist = detail
                com.klmusic.app.data.MemoryCache.putPlaylist(detail)
                loading = false
                return@LaunchedEffect
            }
            delay(600)
        }
        loading = false
        failed = true
    }

    Column(modifier = modifier.fillMaxSize()) {
        SimpleTopBar(title = playlist?.name ?: "歌单", onBack = onBack)
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingDot(28.dp) }
            failed || playlist == null -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EmptyState(title = "歌单加载失败", subtitle = "已自动重试 3 次", icon = Icons.Filled.Refresh)
                SoftButton("重新加载", icon = Icons.Filled.Refresh) { reloadKey += 1 }
            }
            else -> SongListBody(
                title = playlist!!.name,
                subtitle = buildString {
                    playlist!!.creator?.let { append("$it · ") }
                    append("${playlist!!.songs.size} 首")
                },
                description = playlist!!.desc,
                coverUrl = playlist!!.cover,
                songs = playlist!!.songs,
                favorites = favorites,
                onPlay = onPlay,
                onFavorite = onFavorite,
                onMore = onMore
            )
        }
    }
}

/** 本地歌单 / 收藏列表。 */
@Composable
fun LocalSongListScreen(
    title: String,
    songs: List<Song>,
    favorites: List<Song>,
    onBack: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onMore: (Song) -> Unit,
    modifier: Modifier = Modifier,
    onRemoveSong: ((Song) -> Unit)? = null,
    onDeletePlaylist: (() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxSize()) {
        SimpleTopBar(title = title, onBack = onBack)
        SongListBody(
            title = title,
            subtitle = "${songs.size} 首",
            description = null,
            coverUrl = songs.firstOrNull()?.coverUrl,
            songs = songs,
            favorites = favorites,
            onPlay = onPlay,
            onFavorite = onFavorite,
            onMore = onMore,
            onRemoveSong = onRemoveSong,
            onDeletePlaylist = onDeletePlaylist
        )
    }
}

@Composable
private fun SongListBody(
    title: String,
    subtitle: String,
    description: String?,
    coverUrl: String?,
    songs: List<Song>,
    favorites: List<Song>,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onMore: (Song) -> Unit,
    onRemoveSong: ((Song) -> Unit)? = null,
    onDeletePlaylist: (() -> Unit)? = null
) {
    if (true) {
        CouiSongListBody(
            title = title,
            subtitle = subtitle,
            description = description,
            coverUrl = coverUrl,
            songs = songs,
            favorites = favorites,
            onPlay = onPlay,
            onFavorite = onFavorite,
            onRemoveSong = onRemoveSong,
            onDeletePlaylist = onDeletePlaylist
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = 56.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
            bottom = 0.dp
        )
    ) {
        item {
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            val appear = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.68f, stiffness = 360f)

            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.verticalGradient(listOf(Klm.SkyLight, Klm.SkyLighter)))
                    .padding(16.dp)
            ) {
                val targetSize = if (maxWidth < 340.dp) 84.dp else 104.dp
                val coverSize by animateDpAsState(
                    targetValue = if (entered) targetSize else maxWidth * 0.72f,
                    animationSpec = appear,
                    label = "cover-size"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CoverImage(url = coverUrl, size = coverSize, corner = 20.dp, fallbackText = title)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Label(title, size = 17.sp, weight = FontWeight.Bold, maxLines = 2)
                        Spacer(Modifier.height(4.dp))
                        Label(subtitle, size = 11.5.sp, color = Klm.TextSub, maxLines = 1)
                        if (description != null && description.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Label(description, size = 11.sp, color = Klm.TextFaint, maxLines = 2)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val contentAlpha by animateFloatAsState(
                targetValue = if (entered) 1f else 0f,
                animationSpec = androidx.compose.animation.core.tween(260),
                label = "content-alpha"
            )
            val contentShift by animateDpAsState(
                targetValue = if (entered) 0.dp else 22.dp,
                animationSpec = appear,
                label = "content-shift"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = contentAlpha
                        translationY = contentShift.toPx()
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrimaryButton(
                    text = "播放全部",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.PlayArrow
                ) {
                    songs.firstOrNull()?.let { onPlay(it, songs) }
                }
                SoftButton(
                    text = "随机播放",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.Shuffle
                ) {
                    if (songs.isNotEmpty()) {
                        PlayerEngine.toggleShuffle()
                        onPlay(songs.random(), songs)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (songs.isEmpty()) {
            item { EmptyState(title = "这里还没有歌曲") }
        } else {
            itemsIndexed(songs, key = { index, song -> "${song.rid}_$index" }) { index, song ->
                SongRow(
                    song = song,
                    rank = index + 1,
                    isFavorite = favorites.any { it.rid == song.rid },
                    onClick = { onPlay(song, songs) },
                    onFavorite = { onFavorite(song) },
                    onMore = { onMore(song) }
                )
            }
        }
    }
}

// ------------------------------------------------------------------ COUI 版歌单详情

@Composable
private fun CouiSongListBody(
    title: String,
    subtitle: String,
    description: String?,
    coverUrl: String?,
    songs: List<Song>,
    favorites: List<Song>,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onRemoveSong: ((Song) -> Unit)?,
    onDeletePlaylist: (() -> Unit)? = null
) {
    val colors = CouiTheme.colorScheme
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var removeTarget by remember { mutableStateOf<Song?>(null) }
    var deleteOpen by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 56.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp,
            bottom = 140.dp
        )
    ) {
        item {
            Group(modifier = Modifier.couiBleed(), footer = subtitle) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    iconSize = 72.dp,
                    icon = {
                        CoverImage(url = coverUrl, size = 72.dp, corner = 14.dp, fallbackText = title)
                    },
                    summary = if (description.isNullOrBlank()) null else {
                        {
                            CouiText(
                                text = description,
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                ) {
                    CouiText(text = title, kind = CouiTextKind.TopBar, color = colors.onSurface, maxLines = 2)
                }
            }
        }

        if (songs.isNotEmpty()) {
            item { Spacer(Modifier.height(12.dp)) }
            item {
                Group(modifier = Modifier.couiBleed()) {
                    CouiActionItem(
                        text = "播放全部",
                        summary = "${songs.size} 首",
                        accent = true,
                        onClick = { onPlay(songs.first(), songs) }
                    )
                    Divider()
                    CouiActionItem(
                        text = "随机播放",
                        onClick = {
                            PlayerEngine.toggleShuffle()
                            onPlay(songs.random(), songs)
                        }
                    )
                    if (onDeletePlaylist != null) {
                        Divider()
                        CouiActionItem(
                            text = "删除歌单",
                            accent = true,
                            onClick = { deleteOpen = true }
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(18.dp)) }
        item { CouiGroupHeading("歌曲") }

        if (songs.isEmpty()) {
            item { CouiNoticeGroup(text = "这里还没有歌曲") }
        } else {
            itemsIndexed(songs, key = { index, song -> "${song.rid}_$index" }) { index, song ->
                SongRow(
                    song = song,
                    rank = index + 1,
                    isFavorite = favorites.any { it.rid == song.rid },
                    onClick = { onPlay(song, songs) },
                    onFavorite = { onFavorite(song) },
                    onMore = { menuSong = song }
                )
            }
        }
    }

    val menu = menuSong
    if (menu != null) {
        val isFav = favorites.any { it.rid == menu.rid }
        CouiActionDialog(
            title = menu.title,
            actions = buildList {
                add((if (isFav) "取消收藏" else "收藏到我喜欢") to { onFavorite(menu) })
                if (onRemoveSong != null) {
                    add("从歌单移除" to { removeTarget = menu })
                }
            },
            onDismiss = { menuSong = null }
        )
    }

    if (deleteOpen && onDeletePlaylist != null) {
        CouiConfirmDialog(
            title = "删除歌单",
            message = "确定删除歌单「$title」？删除后本地与云端都会移除，歌曲本身不受影响。",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                deleteOpen = false
                onDeletePlaylist.invoke()
            },
            onDismiss = { deleteOpen = false }
        )
    }

    val pendingRemove = removeTarget
    if (pendingRemove != null) {
        CouiConfirmDialog(
            title = "从歌单移除",
            message = "确定把「${pendingRemove.title}」从这个歌单移除？",
            confirmText = "移除",
            destructive = true,
            onConfirm = {
                removeTarget = null
                onRemoveSong?.invoke(pendingRemove)
            },
            onDismiss = { removeTarget = null }
        )
    }
}
