package com.klmusic.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.klmusic.app.data.DownloadRecord
import com.klmusic.app.data.LibraryRepo
import com.klmusic.app.data.Song
import com.klmusic.app.download.DownloadManager
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.ActionSheet
import com.klmusic.app.ui.components.CouiActionDialog
import com.klmusic.app.ui.components.CouiNewPlaylistDialog
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.Glyph
import com.klmusic.app.ui.components.IconButtonSoft
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.MiniPlayer
import com.klmusic.app.ui.components.PrimaryButton
import com.klmusic.app.ui.components.SoftButton
import com.klmusic.app.ui.components.ToastHost
import com.klmusic.app.ui.skins.couiGlass
import com.klmusic.app.ui.components.scaledClickable
import com.klmusic.app.ui.screens.DownloadsScreen
import com.klmusic.app.ui.screens.HomeScreen
import com.klmusic.app.ui.screens.LocalSongListScreen
import com.klmusic.app.ui.screens.PlayerScreen
import com.klmusic.app.ui.screens.RemotePlaylistScreen
import com.klmusic.app.ui.screens.SearchScreen
import com.klmusic.app.ui.screens.SettingsScreen
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.effect.drawCouiGradientBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.backdrop.ProvideCouiBackdrop
import com.klmusic.app.ui.theme.Klm

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("首页", Icons.Filled.Home),
    Downloads("下载", Icons.Filled.Download),
    Settings("设置", Icons.Filled.Settings)
}

private sealed interface Sheet {
    data class SongMenu(val song: Song) : Sheet
    data class AddToPlaylist(val song: Song) : Sheet
    data class NewPlaylist(val song: Song? = null) : Sheet
}

private sealed interface Overlay {
    data object Search : Overlay
    data object Favorites : Overlay
    data object Recent : Overlay
    data class RemotePlaylist(val id: String) : Overlay
    data class LocalPlaylist(val id: String) : Overlay
}

@Composable
fun KlmApp() {
    val context = LocalContext.current
    val library = remember { LibraryRepo.get(context) }
    val downloadManager = remember { DownloadManager.get(context) }

    val favorites by library.favorites.collectAsState()
    val playlists by library.playlists.collectAsState()
    val history by library.history.collectAsState()
    val downloadRecords by library.downloads.collectAsState()
    val playbackQuality by library.playbackQuality.collectAsState()
    val downloadQuality by library.downloadQuality.collectAsState()
    val uiTheme by library.uiTheme.collectAsState()
    val player by PlayerEngine.state.collectAsState()
    val playHistory = remember { com.klmusic.app.data.PlayHistory.get(context) }
    val recentEntries by playHistory.entries.collectAsState()

    var tab by remember { mutableStateOf(Tab.Home) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var playerOpen by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val scrollAmount = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val scrollConnection = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                scrollAmount.floatValue = (scrollAmount.floatValue + consumed.y).coerceAtLeast(0f)
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    // 切换页面时重置滚动进度
    LaunchedEffect(tab, overlay) { scrollAmount.floatValue = 0f }

    LaunchedEffect(uiTheme) {
        com.klmusic.app.ui.theme.Klm.apply(uiTheme)
    }

    LaunchedEffect(Unit) {
        PlayerEngine.attach(context)
        PlayerEngine.qualityProvider = { LibraryRepo.get(context).playbackQuality.value }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    val onPlay: (Song, List<Song>) -> Unit = { song, queue ->
        ensureNotificationPermission()
        PlayerEngine.playSong(song, queue)
    }

    val onFavorite: (Song) -> Unit = { song ->
        val nowFavorite = library.toggleFavorite(song)
        AppEvents.toast(if (nowFavorite) "已加入我喜欢的音乐" else "已取消收藏")
    }

    val isRootScreen = overlay == null
    val showBottomBar = isRootScreen && !playerOpen

    BackHandler(enabled = playerOpen || overlay != null) {
        if (playerOpen) playerOpen = false else overlay = null
    }

    val couiBackdrop = rememberCouiBackdrop()
    ProvideCouiBackdrop(couiBackdrop) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Klm.Background)
    ) {
        if (!playerOpen) {
            Column(
                Modifier
                    .fillMaxSize()
                    .couiBackdrop(couiBackdrop)
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Klm.Background)
                ) {
                    val currentOverlay = overlay
                    when (currentOverlay) {
                        is Overlay.Search -> SearchScreen(
                            history = history,
                            favorites = favorites,
                            onBack = { overlay = null },
                            onSearch = { library.recordSearch(it) },
                            onRemoveHistory = { library.removeSearch(it) },
                            onClearHistory = { library.clearHistory() },
                            onPlay = onPlay,
                            onFavorite = onFavorite,
                            onMore = { sheet = Sheet.SongMenu(it) }
                        )

                        is Overlay.RemotePlaylist -> RemotePlaylistScreen(
                            playlistId = currentOverlay.id,
                            favorites = favorites,
                            onBack = { overlay = null },
                            onPlay = onPlay,
                            onFavorite = onFavorite,
                            onMore = { sheet = Sheet.SongMenu(it) }
                        )

                        is Overlay.LocalPlaylist -> {
                            val playlist = playlists.firstOrNull { it.id == currentOverlay.id }
                            LocalSongListScreen(
                                title = playlist?.name ?: "歌单",
                                songs = playlist?.songs.orEmpty(),
                                favorites = favorites,
                                onBack = { overlay = null },
                                onPlay = onPlay,
                                onFavorite = onFavorite,
                                onMore = { sheet = Sheet.SongMenu(it) },
                                onRemoveSong = { song ->
                                    val id = currentOverlay.id
                                    val playlistName = playlist?.name.orEmpty()
                                    if (library.removeSongFromPlaylist(id, song)) {
                                        AppEvents.toast("已从「$playlistName」移除 ${song.title}")
                                    } else {
                                        AppEvents.toast("这首歌已不在歌单里")
                                    }
                                },
                                onDeletePlaylist = playlist?.let { target ->
                                    {
                                        if (library.deletePlaylist(target.id)) {
                                            AppEvents.toast("已删除歌单「${target.name}」")
                                            overlay = null
                                        } else {
                                            AppEvents.toast("歌单不存在或已删除")
                                        }
                                    }
                                }
                            )
                        }

                        is Overlay.Favorites -> LocalSongListScreen(
                            title = "我喜欢的音乐",
                            songs = favorites,
                            favorites = favorites,
                            onBack = { overlay = null },
                            onPlay = onPlay,
                            onFavorite = onFavorite,
                            onMore = { sheet = Sheet.SongMenu(it) }
                        )

                        is Overlay.Recent -> LocalSongListScreen(
                            title = "最近播放",
                            songs = recentEntries.map { Song(rid = it.rid, title = it.title, artist = it.artist, coverUrl = it.cover) },
                            favorites = favorites,
                            onBack = { overlay = null },
                            onPlay = onPlay,
                            onFavorite = onFavorite,
                            onMore = { sheet = Sheet.SongMenu(it) }
                        )

                        null -> AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                val forward = targetState.ordinal > initialState.ordinal
                                val spec = spring<androidx.compose.ui.unit.IntOffset>(
                                    dampingRatio = 0.82f,
                                    stiffness = 320f
                                )
                                (
                                    slideInHorizontally(spec) { width ->
                                        if (forward) width / 3 else -width / 3
                                    } + fadeIn(spring(stiffness = 500f))
                                ) togetherWith (
                                    slideOutHorizontally(spec) { width ->
                                        if (forward) -width / 4 else width / 4
                                    } + fadeOut(spring(stiffness = 500f))
                                )
                            },
                            label = "tab"
                        ) { target ->
                            androidx.compose.foundation.layout.Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(Klm.Background)
                            ) {
                            when (target) {
                                Tab.Home -> HomeScreen(
                                    favorites = favorites,
                                    playlists = playlists,
                                    recent = recentEntries.map {
                                        Song(rid = it.rid, title = it.title, artist = it.artist, coverUrl = it.cover)
                                    },
                                    onPlayRecent = onPlay,
                                    onOpenRecent = { overlay = Overlay.Recent },
                                    onOpenSearch = { overlay = Overlay.Search },
                                    onOpenFavorites = { overlay = Overlay.Favorites },
                                    onOpenLocalPlaylist = { overlay = Overlay.LocalPlaylist(it) },
                                    onOpenRemotePlaylist = { overlay = Overlay.RemotePlaylist(it) },
                                    onCreatePlaylist = { sheet = Sheet.NewPlaylist() }
                                )

                                Tab.Downloads -> DownloadsScreen(
                                    records = downloadRecords,
                                    onBack = { tab = Tab.Home },
                                    onOpen = { record: DownloadRecord -> downloadManager.open(record) },
                                    onCancel = { downloadManager.cancel(it) },
                                    onRetry = { downloadManager.retry(it) },
                                    onRemove = { downloadManager.remove(it) },
                                    onClearAll = {
                                        library.clearDownloads(deleteFiles = true)
                                        AppEvents.toast("下载记录已清空")
                                    }
                                )

                                Tab.Settings -> SettingsScreen(
                                    playbackQuality = playbackQuality,
                                    downloadQuality = downloadQuality,
                                    versionName = com.klmusic.app.BuildConfig.VERSION_NAME,
                                    historyCount = history.size,
                                    downloadCount = downloadRecords.count { it.isDone },
                                    playHistoryCount = recentEntries.size,
                                    uiTheme = uiTheme,
                                    onBack = { tab = Tab.Home },
                                    onPlaybackQuality = { library.setPlaybackQuality(it) },
                                    onDownloadQuality = { library.setDownloadQuality(it) },
                                    onClearHistory = { library.clearHistory() },
                                    onClearDownloads = { library.clearDownloads(deleteFiles = true) },
                                    onClearPlayHistory = { playHistory.clear() },
                                    onUiTheme = { library.setUiTheme(it) }
                                )
                            }
                            }
                        }
                    }
                }

            }
        }

        // 底部悬浮层：迷你播放条 + 导航栏，共用同一个 CouiBackdrop，叠在内容之上
        if (!playerOpen) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(
                        bottom = 8.dp +
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (player.current != null) {
                    MiniPlayer(
                        backdrop = couiBackdrop,
                        title = player.current?.title.orEmpty(),
                        artist = player.current?.artist.orEmpty(),
                        coverUrl = player.current?.coverUrl,
                        isPlaying = player.isPlaying,
                        progress = player.progress,
                        modifier = Modifier.fillMaxWidth(),
                        onOpen = { playerOpen = true },
                        onToggle = { PlayerEngine.toggle() },
                        onNext = { PlayerEngine.next() }
                    )
                }
                if (showBottomBar) {
                    BottomNav(
                        current = tab,
                        backdrop = couiBackdrop,
                        modifier = Modifier,
                        onSelect = { tab = it }
                    )
                }
            }
        }

        if (true && !playerOpen && overlay !is Overlay.Search) {
            val title = when (val ov = overlay) {
                is Overlay.Search -> "搜索"
                is Overlay.Favorites -> "我喜欢的音乐"
                is Overlay.Recent -> "最近播放"
                is Overlay.RemotePlaylist -> "歌单"
                is Overlay.LocalPlaylist -> playlists.firstOrNull { it.id == ov.id }?.name ?: "歌单"
                null -> when (tab) {
                    Tab.Home -> ""
                    Tab.Downloads -> "下载"
                    Tab.Settings -> "设置"
                }
            }
            com.itos.coui.topappbar.TopAppBar(
                modifier = Modifier.align(Alignment.TopCenter),
                title = { Label(title, size = 17.sp, weight = FontWeight.SemiBold, color = Klm.TextMain) },
                navigationIcon = {
                    if (overlay != null) {
                        IconButtonSoft(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            size = 40.dp,
                            onClick = { overlay = null }
                        )
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = playerOpen,
            enter = slideInVertically(
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 300f)
            ) { it } + fadeIn(),
            exit = slideOutVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f)
            ) { it } + fadeOut()
        ) {
            PlayerScreen(
                state = player,
                isFavorite = player.current?.let { song -> favorites.any { it.rid == song.rid } } == true,
                onClose = { playerOpen = false },
                onToggle = { PlayerEngine.toggle() },
                onNext = { PlayerEngine.next() },
                onPrevious = { PlayerEngine.previous() },
                onSeek = { PlayerEngine.seekTo(it) },
                onToggleFavorite = { player.current?.let(onFavorite) },
                onCycleRepeat = {
                    PlayerEngine.cycleRepeatMode()
                    val mode = PlayerEngine.state.value.repeatMode
                    AppEvents.toast(
                        when (mode) {
                            com.klmusic.app.player.RepeatMode.ONE -> "单曲循环"
                            com.klmusic.app.player.RepeatMode.ALL -> "列表循环"
                            com.klmusic.app.player.RepeatMode.OFF -> "顺序播放"
                        }
                    )
                },
                onToggleShuffle = {
                    PlayerEngine.toggleShuffle()
                    AppEvents.toast(if (PlayerEngine.state.value.shuffle) "已开启随机播放" else "已关闭随机播放")
                },
                onDownload = { song ->
                    downloadManager.start(song, downloadQuality)
                    AppEvents.toast("已加入下载：${song.title}")
                },
                onAddToPlaylist = { sheet = Sheet.AddToPlaylist(it) }
            )
        }

        val currentSheet = sheet
        if (currentSheet != null) {
            // COUI：所有操作面板都换成官方 Dialog，不再用自绘底部面板
            when (currentSheet) {
                is Sheet.SongMenu -> {
                    val song = currentSheet.song
                    val isFav = favorites.any { it.rid == song.rid }
                    CouiActionDialog(
                        title = song.title,
                        actions = buildList {
                            add((if (isFav) "取消收藏" else "收藏到我喜欢") to { onFavorite(song) })
                            add("下载（${downloadQuality.shortLabel}）" to {
                                downloadManager.start(song, downloadQuality)
                                AppEvents.toast("已加入下载：${song.title}")
                                sheet = null
                            })
                            add("加入歌单" to { sheet = Sheet.AddToPlaylist(song) })
                            add("立即播放" to {
                                onPlay(song, listOf(song))
                                sheet = null
                            })
                        },
                        onDismiss = { sheet = null }
                    )
                }

                is Sheet.AddToPlaylist -> {
                    val song = currentSheet.song
                    CouiActionDialog(
                        title = "加入歌单",
                        actions = buildList {
                            playlists.forEach { playlist ->
                                add("${playlist.name}（${playlist.songs.size} 首）" to {
                                    val added = library.addSongToPlaylist(playlist.id, song)
                                    AppEvents.toast(if (added) "已加入 ${playlist.name}" else "该歌单已有这首歌")
                                    sheet = null
                                })
                            }
                            add("新建歌单并加入" to { sheet = Sheet.NewPlaylist(song) })
                            add("返回" to { sheet = Sheet.SongMenu(song) })
                        },
                        onDismiss = { sheet = null }
                    )
                }

                is Sheet.NewPlaylist -> CouiNewPlaylistDialog(
                    song = currentSheet.song,
                    onCreate = { name ->
                        val created = library.createPlaylist(name)
                        currentSheet.song?.let { library.addSongToPlaylist(created.id, it) }
                        AppEvents.toast("已创建歌单：$name")
                        sheet = null
                    },
                    onCancel = { sheet = currentSheet.song?.let { Sheet.SongMenu(it) } }
                )
            }
        }

        // Toast 宿主已上移到 AuthGate（登录页也要能看到提示），这里不再重复放置
    }
    }
}

@Composable
private fun BottomNav(
    current: Tab,
    modifier: Modifier = Modifier,
    backdrop: com.itos.coui.backdrop.CouiBackdrop? = null,
    onSelect: (Tab) -> Unit
) {
    if (true) {
        if (backdrop == null) return
        val renderer = remember { com.itos.coui.effect.CouiFloatingRenderer() }
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            com.itos.coui.navigation.NavigationBar(
            modifier = Modifier,
            backdrop = backdrop,
            renderer = renderer,
            items = Tab.entries.map { CouiNavigationItem(it.label, it.icon) },
            selectedIndex = current.ordinal,
            lightColor = Color.White,
            themeTint = Klm.Primary.copy(alpha = 0.18f),
            onSelection = { index -> onSelect(Tab.entries[index]) }
            )
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Klm.CornerLarge))
            .background(Color.White)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Tab.entries.forEach { tab ->
            val active = current == tab
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) Klm.SkyLight else Color.Transparent)
                    .scaledClickable(scaleTo = 0.94f) { onSelect(tab) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Glyph(tab.icon, size = 19.dp, tint = if (active) Klm.Primary else Klm.TextFaint)
                Spacer(Modifier.width(5.dp))
                Label(
                    tab.label,
                    size = 12.sp,
                    weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Klm.PrimaryDeep else Klm.TextSub
                )
            }
        }
    }
}

@Composable
private fun SheetAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .scaledClickable(scaleTo = 0.98f, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp)
    ) {
        Label(text, size = 15.sp, color = Klm.TextMain)
    }
}

@Composable
private fun NewPlaylistSheet(
    song: Song?,
    onCreate: (String) -> Unit,
    onCancel: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Label(if (song != null) "新建歌单并加入" else "新建歌单", size = 16.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Klm.SkyLight)
                .padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            if (text.isEmpty()) Label("给歌单起个名字", size = 13.5.sp, color = Klm.TextFaint)
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                singleLine = true,
                textStyle = TextStyle(color = Klm.TextMain, fontSize = 14.sp),
                cursorBrush = SolidColor(Klm.Primary)
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton("返回", modifier = Modifier.weight(1f), tint = Klm.TextSub, onClick = onCancel)
            PrimaryButton(
                "创建",
                modifier = Modifier.weight(1f),
                enabled = text.isNotBlank(),
                onClick = { onCreate(text.trim()) }
            )
        }
        Spacer(Modifier.height(6.dp))
    }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
}
