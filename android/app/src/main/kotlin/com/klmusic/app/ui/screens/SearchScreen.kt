package com.klmusic.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.KuwoApi
import com.klmusic.app.data.Song
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.EmptyState
import com.klmusic.app.ui.components.Glyph
import com.klmusic.app.ui.components.IconButtonSoft
import com.klmusic.app.ui.components.KeywordChip
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.LoadingDot
import com.klmusic.app.ui.components.SectionHeader
import com.klmusic.app.ui.components.SongRow
import com.klmusic.app.ui.components.pageEnter
import com.klmusic.app.ui.components.scaledClickable
import com.klmusic.app.ui.theme.Klm
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    history: List<String>,
    favorites: List<Song>,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onMore: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var hotWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var hotLoading by remember { mutableStateOf(true) }
    var coverFailureNotified by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }

    LaunchedEffect(Unit) {
        hotLoading = true
        hotWords = runCatching { KuwoApi.hotKeywords() }.getOrDefault(emptyList())
        hotLoading = false
    }

    fun runSearch(keyword: String) {
        val text = keyword.trim()
        if (text.isEmpty()) {
            AppEvents.toast("输入不能为空")
            return
        }
        query = text
        onSearch(text)
        com.klmusic.app.data.MemoryCache.searchResult(text)?.let { cached ->
            results = cached.songs
            searched = true
            loading = false
            failed = false
            return
        }
        scope.launch {
            loading = true
            searched = true
            failed = false
            results = emptyList()
            var attempt = 0
            var loaded: List<Song>? = null
            while (attempt < 3) {
                attempt += 1
                val page = runCatching { KuwoApi.search(text, rn = 60) }.getOrNull()
                if (page != null && page.songs.isNotEmpty()) {
                    loaded = page.songs
                    val incomplete = page.songs.count { it.incomplete }
                    if (incomplete == 0) break
                    // 歌名 / 歌手缺失：等 3 秒后重新读取，最多 3 次
                    if (attempt < 3) delay(3000)
                } else if (attempt < 3) {
                    delay(800)
                }
            }
            results = loaded.orEmpty()
            if (!loaded.isNullOrEmpty()) {
                com.klmusic.app.data.MemoryCache.putSearch(text, com.klmusic.app.data.SongPage(loaded, loaded.size))
            }
            loading = false
            if (loaded == null || loaded.isEmpty()) {
                failed = true
            } else if (loaded.any { it.incomplete } && attempt >= 3) {
                AppEvents.toast("部分歌曲信息读取失败，已重试 3 次")
            }
        }
    }

    if (true) {
        CouiSearchBody(
            query = query,
            onQueryChange = { query = it },
            onCancel = onBack,
            onSubmit = { runSearch(query) },
            hotWords = hotWords,
            hotLoading = hotLoading,
            history = history,
            onHotWord = { runSearch(it) },
            onRemoveHistory = onRemoveHistory,
            onClearHistory = onClearHistory,
            searched = searched,
            loading = loading,
            failed = failed,
            results = results,
            favorites = favorites,
            onPlay = onPlay,
            onFavorite = onFavorite,
            onMore = onMore
        )
        return
    }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val barHeight = 56.dp + topInset

    Column(
        modifier = modifier
            .fillMaxSize()
            .pageEnter(fromRight = true)
            .padding(top = barHeight)
    ) {
        // 顶部：搜索框（COUI/MIUiX 用各自风格的搜索条 + 取消）
        val nonKlui = true
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (nonKlui) 16.dp else 6.dp,
                    end = 14.dp,
                    top = if (nonKlui) 10.dp else 6.dp,
                    bottom = 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!nonKlui) {
                IconButtonSoft(Icons.AutoMirrored.Filled.ArrowBack, size = 42.dp, onClick = onBack)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(if (nonKlui) 999.dp else Klm.CornerSmall))
                    .background(
                        if (Klm.isDark) Color(0xFF1C1C1E) else Color.White
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Glyph(Icons.Filled.Search, size = 18.dp, tint = Klm.TextFaint)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Label("搜索歌曲、歌手", size = 14.sp, color = Klm.TextFaint)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        singleLine = true,
                        textStyle = TextStyle(color = Klm.TextMain, fontSize = 14.sp),
                        cursorBrush = SolidColor(Klm.Primary),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text.input.ImeAction.Search
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSearch = { runSearch(query) }
                        )
                    )
                }
                if (query.isNotEmpty()) {
                    Glyph(
                        Icons.Filled.Close,
                        modifier = Modifier.scaledClickable(scaleTo = 0.85f) { query = "" },
                        size = 17.dp,
                        tint = Klm.TextFaint
                    )
                }
            }
            if (nonKlui) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .scaledClickable(scaleTo = 0.92f) { onBack() }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    Label("取消", size = 15.sp, color = Klm.Primary)
                }
            } else {
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Klm.Primary)
                        .scaledClickable(scaleTo = 0.93f) { runSearch(query) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Label("搜索", size = 13.sp, color = Color.White, weight = FontWeight.SemiBold)
                }
            }
        }

        if (!searched) {
            LazyColumn(
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 0.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Glyph(Icons.Filled.Whatshot, size = 17.dp, tint = Color(0xFFFF7043))
                        Spacer(Modifier.width(6.dp))
                        Label("热搜", size = 16.sp, weight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        if (hotLoading) LoadingDot(size = 14.dp)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (hotWords.isNotEmpty()) {
                    items(hotWords.chunked(2)) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { word ->
                                KeywordChip(
                                    text = word,
                                    highlighted = true,
                                    modifier = Modifier.weight(1f),
                                    onClick = { runSearch(word) }
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                item { Spacer(Modifier.height(18.dp)) }
                if (history.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Glyph(Icons.Filled.History, size = 16.dp, tint = Klm.TextSub)
                            Spacer(Modifier.width(6.dp))
                            Label("历史记录", size = 16.sp, weight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .scaledClickable(scaleTo = 0.9f, onClick = onClearHistory)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Glyph(Icons.Filled.Delete, size = 15.dp, tint = Klm.TextFaint)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    items(history) { keyword ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .scaledClickable(scaleTo = 0.99f) { runSearch(keyword) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Glyph(Icons.Filled.History, size = 15.dp, tint = Klm.TextFaint)
                            Spacer(Modifier.width(10.dp))
                            Label(keyword, size = 14.sp, color = Klm.TextSub, modifier = Modifier.weight(1f))
                            Glyph(
                                Icons.Filled.Close,
                                size = 14.dp,
                                tint = Klm.TextFaint,
                                modifier = Modifier.scaledClickable(scaleTo = 0.85f) { onRemoveHistory(keyword) }
                            )
                        }
                    }
                }
            }
        } else {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LoadingDot(size = 28.dp)
                        Spacer(Modifier.height(10.dp))
                        Label("正在搜索…", size = 13.sp, color = Klm.TextFaint)
                    }
                }

                failed -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(title = "没有找到相关歌曲", subtitle = "换个关键词试试", icon = Icons.Filled.Search)
                    com.klmusic.app.ui.components.SoftButton("重新搜索", icon = Icons.Filled.Refresh) { runSearch(query) }
                }

                else -> LazyColumn(
                    contentPadding = PaddingValues(
                    start = 10.dp,
                    end = 10.dp,
                    top = 4.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                    bottom = 0.dp
                )
                ) {
                    item {
                        SectionHeader(
                            title = "搜索结果",
                            subtitle = "${results.size} 首",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                        )
                    }
                    itemsIndexed(results) { _, song ->
                        SongRow(
                            song = song,
                            isFavorite = favorites.any { it.rid == song.rid },
                            onClick = { onPlay(song, results) },
                            onFavorite = { onFavorite(song) },
                            onMore = { onMore(song) },
                            onCoverFailed = {
                                if (!coverFailureNotified) {
                                    coverFailureNotified = true
                                    AppEvents.toast("部分封面加载失败，已自动重试 3 次")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
