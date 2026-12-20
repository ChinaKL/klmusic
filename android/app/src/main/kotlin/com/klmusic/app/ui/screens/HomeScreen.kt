package com.klmusic.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.KuwoApi
import com.klmusic.app.data.LocalPlaylist
import com.klmusic.app.data.Playlist
import com.klmusic.app.data.Song
import com.klmusic.app.ui.components.EmptyState
import com.klmusic.app.ui.components.Glyph
import com.klmusic.app.ui.components.IconButtonSoft
import com.klmusic.app.ui.components.KlmCard
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.PlaylistCard
import com.klmusic.app.ui.components.SectionHeader
import com.klmusic.app.ui.components.SoftButton
import com.klmusic.app.ui.components.pressedClickable
import com.klmusic.app.ui.components.scaledClickable
import com.klmusic.app.ui.theme.Klm
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.ui.components.CouiActionItem
import com.klmusic.app.ui.components.CouiGroupHeading
import com.klmusic.app.ui.components.CouiWhiteSearchBar
import com.klmusic.app.ui.components.CouiNoticeGroup
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.couiBleed
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    favorites: List<Song>,
    playlists: List<LocalPlaylist>,
    recent: List<Song>,
    onPlayRecent: (Song, List<Song>) -> Unit,
    onOpenRecent: () -> Unit = {},
    onOpenSearch: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenLocalPlaylist: (String) -> Unit,
    onOpenRemotePlaylist: (String) -> Unit,
    onCreatePlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    var recommend by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var recommendLoading by remember { mutableStateOf(true) }
    var recommendFailed by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    // 热门 + 新碟两串拼成一条推荐流，同名歌单只留先出现的那个
    LaunchedEffect(reloadKey) {
        if (reloadKey == 0) {
            val cachedHot = com.klmusic.app.data.MemoryCache.recommend("hot")
            val cachedNew = com.klmusic.app.data.MemoryCache.recommend("new")
            if (cachedHot != null && cachedNew != null) {
                recommend = mergeRecommendPlaylists(cachedHot, cachedNew)
                recommendLoading = false
                return@LaunchedEffect
            }
        }
        recommendLoading = true
        recommendFailed = false
        var hot: List<Playlist>? = null
        var fresh: List<Playlist>? = null
        var attempt = 0
        while (attempt < 3) {
            attempt += 1
            if (hot.isNullOrEmpty()) {
                hot = runCatching { KuwoApi.recommendPlaylists("hot") }.getOrNull()?.takeIf { it.isNotEmpty() }
            }
            if (fresh.isNullOrEmpty()) {
                fresh = runCatching { KuwoApi.recommendPlaylists("new") }.getOrNull()?.takeIf { it.isNotEmpty() }
            }
            if (!hot.isNullOrEmpty() && !fresh.isNullOrEmpty()) break
            kotlinx.coroutines.delay(600)
        }
        hot?.takeIf { it.isNotEmpty() }?.let { com.klmusic.app.data.MemoryCache.putRecommend("hot", it) }
        fresh?.takeIf { it.isNotEmpty() }?.let { com.klmusic.app.data.MemoryCache.putRecommend("new", it) }
        val merged = mergeRecommendPlaylists(hot.orEmpty(), fresh.orEmpty())
        recommend = merged
        recommendLoading = false
        recommendFailed = merged.isEmpty()
    }

    if (true) {
        CouiHomeBody(
            favorites = favorites,
            playlists = playlists,
            recent = recent,
            recommend = recommend,
            recommendLoading = recommendLoading,
            recommendFailed = recommendFailed,
            onReload = { reloadKey += 1 },
            onPlayRecent = onPlayRecent,
            onOpenRecent = onOpenRecent,
            onOpenSearch = onOpenSearch,
            onOpenFavorites = onOpenFavorites,
            onOpenLocalPlaylist = onOpenLocalPlaylist,
            onOpenRemotePlaylist = onOpenRemotePlaylist,
            onCreatePlaylist = onCreatePlaylist,
            modifier = modifier
        )
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 56.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
            bottom = 0.dp
        )
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(Klm.Primary, Klm.Sky))),
                    contentAlignment = Alignment.Center
                ) {
                    Glyph(Icons.Filled.MusicNote, size = 20.dp, tint = Color.White)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Label("KL音乐", size = 21.sp, weight = FontWeight.Bold, color = Klm.TextMain)
                    Label("发现属于你的声音", size = 11.5.sp, color = Klm.TextFaint)
                }

            }
        }

        item { Spacer(Modifier.height(16.dp)) }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(Klm.Corner))
                    .background(Klm.SkyLight)
                    .scaledClickable(scaleTo = 0.985f, onClick = onOpenSearch)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Glyph(Icons.Filled.Search, size = 19.dp, tint = Klm.Primary)
                Spacer(Modifier.width(10.dp))
                Label("搜索歌曲、歌手", size = 14.5.sp, color = Klm.TextFaint, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Label("搜索", size = 12.sp, color = Klm.Primary, weight = FontWeight.Medium)
                }
            }
        }

        item { Spacer(Modifier.height(22.dp)) }

        item {
            SectionHeader("我的歌单", subtitle = "${favorites.size + playlists.sumOf { it.songs.size }} 首")
        }

        item { Spacer(Modifier.height(12.dp)) }

        item {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(end = 8.dp)
            ) {
                item {
                    MyMusicCard(
                        title = "我喜欢的音乐",
                        subtitle = "${favorites.size} 首",
                        coverUrl = favorites.firstOrNull()?.coverUrl,
                        onClick = onOpenFavorites
                    )
                }
                items(playlists) { playlist ->
                    MyMusicCard(
                        title = playlist.name,
                        subtitle = "${playlist.songs.size} 首",
                        coverUrl = playlist.cover,
                        onClick = { onOpenLocalPlaylist(playlist.id) }
                    )
                }
                item {
                    Column(
                        modifier = Modifier
                            .width(112.dp)
                            .pressedClickable(onClick = onCreatePlaylist)
                            .padding(bottom = 6.dp)
                    ) {
                        Box(
                            Modifier
                                .size(112.dp)
                                .clip(RoundedCornerShape(Klm.Corner))
                                .background(Klm.Surface)
                                .border(1.dp, Klm.Line, RoundedCornerShape(Klm.Corner)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Klm.SkyLight),
                                contentAlignment = Alignment.Center
                            ) {
                                Glyph(Icons.Filled.Add, size = 20.dp, tint = Klm.Primary)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Label(
                            "新建歌单",
                            size = 12.5.sp,
                            weight = FontWeight.Medium,
                            color = Klm.TextMain,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Label(
                            "创建你的歌单",
                            size = 10.5.sp,
                            color = Klm.TextFaint,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
                        )
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            item { Spacer(Modifier.height(24.dp)) }
            item {
                com.itos.coui.layout.Group(modifier = Modifier.fillMaxWidth()) {
                    com.itos.coui.layout.Item(
                        modifier = Modifier.fillMaxWidth(),
                        icon = { Glyph(Icons.Filled.History, size = 20.dp, tint = Klm.Primary) },
                        summary = { Label("${recent.size} 首", size = 12.5.sp, color = Klm.TextSub) },
                        onClick = onOpenRecent
                    ) { Label("最近播放", size = 15.sp) }
                }
            }
        }

        item { Spacer(Modifier.height(26.dp)) }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("推荐歌单", modifier = Modifier.weight(1f), subtitle = "热门 + 新碟")
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        when {
            recommendLoading -> item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Box(
                        Modifier
                            .padding(vertical = 24.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                    ) {
                        com.klmusic.app.ui.components.LoadingDot()
                    }
                }
            }

            recommendFailed -> item {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    EmptyState(
                        title = "推荐歌单加载失败",
                        subtitle = "检查网络后重试",
                        icon = Icons.Filled.Refresh
                    )
                    SoftButton("重新加载", icon = Icons.Filled.Refresh) { reloadKey += 1 }
                    Spacer(Modifier.height(8.dp))
                }
            }

            recommend.isEmpty() -> item {
                EmptyState(title = "暂无推荐歌单")
            }

            else -> {
                items(recommend.chunked(2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { playlist ->
                            PlaylistCard(
                                name = playlist.name,
                                coverUrl = playlist.cover,
                                subtitle = if (playlist.songCount > 0) "${playlist.songCount} 首" else "歌单",
                                modifier = Modifier.weight(1f),
                                size = null,
                                onClick = { onOpenRemotePlaylist(playlist.id) }
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun MyMusicCard(
    title: String,
    subtitle: String,
    coverUrl: String?,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(112.dp)
            .pressedClickable(onClick = onClick)
            .padding(bottom = 6.dp)
    ) {
        Box {
            com.klmusic.app.ui.components.CoverImage(
                url = coverUrl,
                size = 112.dp,
                corner = 20.dp,
                fallbackText = title
            )
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0x66FFFFFF)),
                contentAlignment = Alignment.Center
            ) {
                Glyph(Icons.Filled.Favorite, size = 14.dp, tint = Color.White)
            }
        }
        Spacer(Modifier.height(8.dp))
        Label(
            title,
            size = 12.5.sp,
            weight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
        Spacer(Modifier.height(3.dp))
        Label(
            subtitle,
            size = 10.5.sp,
            color = Klm.TextFaint,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun OrderTabs(current: String, onChange: (String) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Klm.SkyLighter)
            .padding(3.dp)
    ) {
        listOf("hot" to "热门", "new" to "新碟").forEach { (key, label) ->
            val active = current == key
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) Color.White else Color.Transparent)
                    .scaledClickable(scaleTo = 0.93f) { onChange(key) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Label(
                    label,
                    size = 12.sp,
                    weight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Klm.Primary else Klm.TextSub,
                    align = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun RecentCard(song: Song, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(96.dp)
            .pressedClickable(onClick = onClick)
            .padding(bottom = 6.dp)
    ) {
        com.klmusic.app.ui.components.CoverImage(
            url = song.coverUrl,
            size = 96.dp,
            corner = 18.dp,
            fallbackText = song.title
        )
        Spacer(Modifier.height(6.dp))
        Label(
            song.title,
            size = 12.sp,
            weight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
        Spacer(Modifier.height(2.dp))
        Label(
            song.artist.ifBlank { "未知歌手" },
            size = 10.5.sp,
            color = Klm.TextFaint,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
    }
}

// ------------------------------------------------------------------ COUI 版首页

/**
 * COUI 首页：全部由官方 [Group] / [Item] / [Divider] 组合而成，宽度统一（16dp 内容边距 +
 * [couiBleed] 抵消 Group 自带的 16dp 外边距），没有任何自绘卡片、渐变或圆角背景。
 */
@Composable
private fun CouiHomeBody(
    favorites: List<Song>,
    playlists: List<LocalPlaylist>,
    recent: List<Song>,
    recommend: List<Playlist>,
    recommendLoading: Boolean,
    recommendFailed: Boolean,
    onReload: () -> Unit,
    onPlayRecent: (Song, List<Song>) -> Unit,
    onOpenRecent: () -> Unit = {},
    onOpenSearch: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenLocalPlaylist: (String) -> Unit,
    onOpenRemotePlaylist: (String) -> Unit,
    onCreatePlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CouiTheme.colorScheme
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 56.dp + topInset + 12.dp,
            bottom = 140.dp
        )
    ) {
        // 品牌行
        item {
            Group(modifier = Modifier.couiBleed(), footer = "发现属于你的声音") {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    iconSize = 32.dp,
                    icon = { Glyph(Icons.Filled.MusicNote, size = 26.dp, tint = colors.accent) }
                ) {
                    CouiText(
                        text = "KL音乐",
                        kind = CouiTextKind.HomeTitle,
                        color = colors.onSurface,
                        maxLines = 1
                    )
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        // 搜索：官方 SearchBar（白色凝光胶囊，模糊采样同一位置的页面底色），位置回到列表里
        item {
            val searchBackdrop = rememberCouiBackdrop(diagnosticName = "klmHomeSearch")
            Box(
                Modifier
                    .fillMaxWidth()
                    .couiBleed()
            ) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(colors.background)
                        .couiBackdrop(searchBackdrop)
                )
                CouiWhiteSearchBar(
                    backdrop = searchBackdrop,
                    modifier = Modifier.fillMaxWidth(),
                    query = "",
                    onQueryChange = { },
                    // 首页点一下就是"展开"：直接进搜索页，不在首页留输入态
                    onExpandedChange = { if (it) onOpenSearch() },
                    onSubmit = onOpenSearch,
                    expanded = false
                )
            }
        }

        // 我的歌单：单列列表（官方 Group + 逐行 Item，行间 Divider）
        item { Spacer(Modifier.height(18.dp)) }
        item { CouiGroupHeading("我的歌单") }
        item {
            Group(modifier = Modifier.couiBleed()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    iconSize = 44.dp,
                    icon = {
                        CoverImage(
                            url = favorites.firstOrNull()?.coverUrl,
                            size = 44.dp,
                            corner = 10.dp,
                            fallbackText = "我喜欢的音乐"
                        )
                    },
                    summary = {
                        CouiText(
                            text = "${favorites.size} 首",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    },
                    onClick = onOpenFavorites
                ) {
                    CouiText(
                        text = "我喜欢的音乐",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface,
                        maxLines = 1
                    )
                }
                playlists.forEach { playlist ->
                    Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        iconSize = 44.dp,
                        icon = {
                            CoverImage(
                                url = playlist.cover,
                                size = 44.dp,
                                corner = 10.dp,
                                fallbackText = playlist.name
                            )
                        },
                        summary = {
                            CouiText(
                                text = "${playlist.songs.size} 首",
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant,
                                maxLines = 1
                            )
                        },
                        onClick = { onOpenLocalPlaylist(playlist.id) }
                    ) {
                        CouiText(
                            text = playlist.name,
                            kind = CouiTextKind.ItemTitle,
                            color = colors.onSurface,
                            maxLines = 1
                        )
                    }
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    iconSize = 44.dp,
                    icon = {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Glyph(Icons.Filled.Add, size = 20.dp, tint = colors.accent)
                        }
                    },
                    summary = {
                        CouiText(
                            text = "创建你的歌单",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    },
                    onClick = onCreatePlaylist
                ) {
                    CouiText(
                        text = "新建歌单",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface,
                        maxLines = 1
                    )
                }
            }
        }

        // 最近播放：标题行 + 横向滑动卡片（官方 Group 作为卡片容器，LazyRow 横向滚动）
        if (recent.isNotEmpty()) {
            item { Spacer(Modifier.height(18.dp)) }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f)) { CouiGroupHeading("最近播放") }
                    CouiText(
                        text = "全部",
                        kind = CouiTextKind.GroupFooter,
                        color = colors.accent,
                        modifier = Modifier
                            .padding(start = 8.dp, end = 4.dp)
                            .clickable(onClick = onOpenRecent)
                    )
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
            item {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .couiBleed(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(recent.take(12)) { song ->
                        CouiRecentSongCard(
                            song = song,
                            onClick = { onPlayRecent(song, recent) }
                        )
                    }
                }
            }
        }

        // 推荐歌单
        item { Spacer(Modifier.height(18.dp)) }
        item { CouiGroupHeading("推荐歌单") }
        when {
            recommendLoading -> item {
                CouiNoticeGroup(text = "正在加载推荐歌单…")
            }

            recommendFailed -> item {
                Group(modifier = Modifier.couiBleed(), footer = "检查网络后重试") {
                    CouiActionItem(text = "推荐歌单加载失败", summary = "点击重新加载", accent = true, onClick = onReload)
                }
            }

            recommend.isEmpty() -> item {
                CouiNoticeGroup(text = "暂无推荐歌单")
            }

            else -> {
                recommend.chunked(2).forEach { rowCards ->
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .couiBleed()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowCards.forEach { playlist ->
                                CouiPlaylistGridCard(
                                    card = CouiPlaylistCardData(
                                        kind = CouiPlaylistCardData.KIND_PLAYLIST,
                                        id = playlist.id,
                                        name = playlist.name,
                                        summary = if (playlist.songCount > 0) "${playlist.songCount} 首" else "歌单",
                                        coverUrl = playlist.cover
                                    ),
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenRemotePlaylist(playlist.id) }
                                )
                            }
                            if (rowCards.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** 推荐歌单合并：热门在前、新碟补后，同名（忽略大小写与首尾空格）只留第一条。 */
private fun mergeRecommendPlaylists(hot: List<Playlist>, fresh: List<Playlist>): List<Playlist> {
    val seen = HashSet<String>()
    val out = ArrayList<Playlist>(hot.size + fresh.size)
    (hot + fresh).forEach { playlist ->
        val key = playlist.name.trim().lowercase()
        if (key.isNotEmpty() && seen.add(key)) out += playlist
    }
    return out
}

/** 「我的歌单」网格卡片的数据：卡片种类 + 歌单 id + 文案 + 封面。 */
private data class CouiPlaylistCardData(
    val kind: Int,
    val id: String,
    val name: String,
    val summary: String,
    val coverUrl: String?
) {
    companion object {
        const val KIND_FAVORITES = 0
        const val KIND_PLAYLIST = 1
        const val KIND_CREATE = 2
    }
}

/**
 * 「最近播放」横向卡片：容器用官方 [Group]（无自绘圆角/阴影），
 * 内容 = 96dp 方形封面（[CoverImage] fillWidth）+ 歌名 + 歌手，整卡可点播放。
 * 宽度 96dp 用 [couiBleed] 抵消 Group 自带的 16dp 水平外边距，让封面正好 96dp。
 */
@Composable
private fun CouiRecentSongCard(
    song: Song,
    onClick: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    Group(
        modifier = Modifier
            .width(96.dp)
            .couiBleed()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 8.dp)
        ) {
            CoverImage(
                url = song.coverUrl,
                fillWidth = true,
                corner = 16.dp,
                fallbackText = song.title
            )
            Spacer(Modifier.height(6.dp))
            CouiText(
                text = song.title.ifBlank { "未知歌曲" },
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(2.dp))
            CouiText(
                text = song.artist.ifBlank { "未知歌手" },
                kind = CouiTextKind.GroupFooter,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * 「我的歌单」网格卡片：容器用官方 [Group]，内容 = 方形封面（[CoverImage] fillWidth）+ 名称 + 数量，
 * 没有任何自绘圆角背景、渐变或阴影；点按整卡进入歌单。
 * 卡片底部留 8dp，所有文字 1 行省略，避免被裁切或互相遮挡。
 */
@Composable
private fun CouiPlaylistGridCard(
    card: CouiPlaylistCardData,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    Group(modifier = modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 8.dp)
        ) {
            if (card.kind == CouiPlaylistCardData.KIND_CREATE) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Glyph(Icons.Filled.Add, size = 36.dp, tint = colors.accent)
                }
            } else {
                CoverImage(
                    url = card.coverUrl,
                    fillWidth = true,
                    corner = 16.dp,
                    fallbackText = card.name
                )
            }
            Spacer(Modifier.height(8.dp))
            CouiText(
                text = card.name,
                kind = CouiTextKind.ItemTitle,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(2.dp))
            CouiText(
                text = card.summary,
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
