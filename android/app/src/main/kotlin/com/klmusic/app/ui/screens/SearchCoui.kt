package com.klmusic.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.Song
import com.klmusic.app.ui.components.CouiGlyphButton
import com.klmusic.app.ui.components.CouiGroupHeading
import com.klmusic.app.ui.components.CouiWhiteSearchBar
import com.klmusic.app.ui.components.CouiNoticeGroup
import com.klmusic.app.ui.components.SongRow
import com.klmusic.app.ui.components.couiBleed

/**
 * 搜索页的 COUI 版：搜索框是「官方 Group 里的一行 Item + BasicTextField」，
 * 取消是同一张卡片里的 Item，热搜/历史/结果都是 Group + Item + Divider。
 * 没有自绘胶囊搜索条、没有自绘按钮。
 */
@Composable
internal fun CouiSearchBody(
    query: String,
    onQueryChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
    hotWords: List<String>,
    hotLoading: Boolean,
    history: List<String>,
    onHotWord: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    searched: Boolean,
    loading: Boolean,
    failed: Boolean,
    results: List<Song>,
    favorites: List<Song>,
    onPlay: (Song, List<Song>) -> Unit,
    onFavorite: (Song) -> Unit,
    onMore: (Song) -> Unit
) {
    val colors = CouiTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    // 悬浮搜索栏的采样源：只含页面内容（列表），搜索栏是它的兄弟节点，避免自采样递归
    val pageBackdrop = rememberCouiBackdrop(diagnosticName = "klmSearchPage")
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 56.dp + topInset + 12.dp + 56.dp, start = 16.dp, end = 16.dp)
                .couiBackdrop(pageBackdrop)
        ) {

        if (!searched) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 140.dp)
            ) {
                item { CouiGroupHeading("热搜") }
                item { Spacer(Modifier.height(4.dp)) }
                if (hotWords.isEmpty()) {
                    item {
                        CouiNoticeGroup(
                            text = if (hotLoading) "热搜加载中…" else "暂无热搜",
                            modifier = Modifier.couiBleed()
                        )
                    }
                } else {
                    item {
                        Group(modifier = Modifier.couiBleed()) {
                            hotWords.forEachIndexed { index, word ->
                                if (index > 0) Divider()
                                Item(
                                    modifier = Modifier.fillMaxWidth(),
                                    icon = {
                                        com.klmusic.app.ui.components.Glyph(
                                            Icons.Filled.Whatshot,
                                            size = 18.dp,
                                            tint = colors.accent
                                        )
                                    },
                                    onClick = { onHotWord(word) }
                                ) {
                                    CouiText(
                                        text = word,
                                        kind = CouiTextKind.ItemTitle,
                                        color = colors.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                if (history.isNotEmpty()) {
                    item { CouiGroupHeading("历史记录") }
                    item { Spacer(Modifier.height(4.dp)) }
                    item {
                        Group(modifier = Modifier.couiBleed()) {
                            history.forEachIndexed { index, keyword ->
                                if (index > 0) Divider()
                                Item(
                                    modifier = Modifier.fillMaxWidth(),
                                    icon = {
                                        com.klmusic.app.ui.components.Glyph(
                                            Icons.Filled.History,
                                            size = 16.dp,
                                            tint = colors.onSurfaceVariant
                                        )
                                    },
                                    trailing = {
                                        CouiGlyphButton(
                                            icon = Icons.Filled.Close,
                                            tint = colors.onSurfaceVariant,
                                            onClick = { onRemoveHistory(keyword) }
                                        )
                                    },
                                    onClick = { onHotWord(keyword) }
                                ) {
                                    CouiText(
                                        text = keyword,
                                        kind = CouiTextKind.ItemTitle,
                                        color = colors.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                            Divider()
                            Item(modifier = Modifier.fillMaxWidth(), onClick = onClearHistory) {
                                CouiText(
                                    text = "清空搜索历史",
                                    kind = CouiTextKind.ItemTitle,
                                    color = colors.accent
                                )
                            }
                        }
                    }
                }
            }
        } else if (loading) {
            CouiNoticeGroup(text = "正在搜索…", modifier = Modifier.couiBleed())
        } else if (failed) {
            Column {
                CouiNoticeGroup(
                    text = "没有找到相关歌曲",
                    summary = "换个关键词试试",
                    modifier = Modifier.couiBleed()
                )
                Group(modifier = Modifier.couiBleed()) {
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        icon = {
                            com.klmusic.app.ui.components.Glyph(
                                Icons.Filled.Refresh,
                                size = 18.dp,
                                tint = colors.accent
                            )
                        },
                        onClick = onSubmit
                    ) {
                        CouiText(text = "重新搜索", kind = CouiTextKind.ItemTitle, color = colors.accent)
                    }
                }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 140.dp)) {
                item { CouiGroupHeading("搜索结果 · ${results.size} 首") }
                itemsIndexed(results) { _, song ->
                    SongRow(
                        song = song,
                        isFavorite = favorites.any { it.rid == song.rid },
                        onClick = { onPlay(song, results) },
                        onFavorite = { onFavorite(song) },
                        onMore = { onMore(song) }
                    )
                }
            }
        }
        }

        // 悬浮搜索栏：采样页面内容做模糊 + 凝光；搜索页带「取消」
        CouiWhiteSearchBar(
            backdrop = pageBackdrop,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(10f)
                .padding(top = 56.dp + topInset + 12.dp, start = 16.dp, end = 16.dp),
            query = query,
            onQueryChange = onQueryChange,
            onExpandedChange = { expanded -> if (!expanded) onCancel() },
            onSubmit = onSubmit,
            expanded = true
        )
    }
}
