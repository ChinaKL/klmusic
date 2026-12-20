package com.klmusic.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.slider.Slider
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.DownloadRecord
import com.klmusic.app.data.DownloadStatus
import com.klmusic.app.ui.components.CouiConfirmDialog
import com.klmusic.app.ui.components.CouiGlyphButton
import com.klmusic.app.ui.components.CouiGroupHeading
import com.klmusic.app.ui.components.CouiNoticeGroup
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.couiBleed

/**
 * 下载管理的 COUI 版：一条下载记录 = 一张官方 Group 卡片里的一组 Item 行，
 * 进度用官方 [Slider]（禁用态）表示，操作按钮全部是官方 Item / 图标点击区。
 */
@Composable
internal fun CouiDownloadsBody(
    records: List<DownloadRecord>,
    onOpen: (DownloadRecord) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (DownloadRecord) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    var clearOpen by remember { mutableStateOf(false) }
    /** 待二次确认删除的那条记录（点删除先弹确认，不直接删）。 */
    var pendingDelete by remember { mutableStateOf<com.klmusic.app.data.DownloadRecord?>(null) }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 56.dp + topInset + 12.dp, start = 16.dp, end = 16.dp)
    ) {
        if (records.isEmpty()) {
            CouiNoticeGroup(
                text = "还没有下载记录",
                summary = "在歌曲菜单中选择下载即可",
                modifier = Modifier.couiBleed()
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 140.dp)) {
                item {
                    CouiGroupHeading("下载列表 · ${records.count { it.isDone }} 首已下载")
                }
                items(records, key = { it.rid }) { record ->
                    val statusText = when (record.status) {
                        DownloadStatus.DONE -> "已下载完成"
                        DownloadStatus.RUNNING -> "下载中 ${(record.progress * 100).toInt()}%"
                        DownloadStatus.QUEUED -> "等待中"
                        DownloadStatus.FAILED -> record.error ?: "下载失败"
                        DownloadStatus.CANCELED -> "已取消"
                    }
                    val statusColor = when (record.status) {
                        DownloadStatus.DONE -> colors.accent
                        DownloadStatus.FAILED -> Color(0xFFE5484D)
                        else -> colors.onSurfaceVariant
                    }
                    Group(modifier = Modifier.couiBleed()) {
                        Item(
                            modifier = Modifier.fillMaxWidth(),
                            iconSize = 44.dp,
                            icon = {
                                CoverImage(
                                    url = record.coverUrl,
                                    size = 44.dp,
                                    corner = 10.dp,
                                    fallbackText = record.title
                                )
                            },
                            summary = {
                                Column {
                                    CouiText(
                                        text = buildString {
                                            if (record.artist.isNotBlank()) append(record.artist).append(" · ")
                                            append(record.quality)
                                        },
                                        kind = CouiTextKind.ItemSummary,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                    CouiText(
                                        text = statusText,
                                        kind = CouiTextKind.ItemSummary,
                                        color = statusColor,
                                        maxLines = 1
                                    )
                                }
                            },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    when (record.status) {
                                        DownloadStatus.DONE -> CouiGlyphButton(
                                            icon = Icons.Filled.OpenInNew,
                                            tint = colors.accent,
                                            boxSize = 30.dp,
                                            iconSize = 18.dp,
                                            onClick = { onOpen(record) }
                                        )
                                        DownloadStatus.RUNNING, DownloadStatus.QUEUED -> CouiGlyphButton(
                                            icon = Icons.Filled.Close,
                                            tint = colors.onSurfaceVariant,
                                            boxSize = 30.dp,
                                            iconSize = 18.dp,
                                            onClick = { onCancel(record.rid) }
                                        )
                                        DownloadStatus.FAILED, DownloadStatus.CANCELED -> CouiGlyphButton(
                                            icon = Icons.Filled.Refresh,
                                            tint = colors.accent,
                                            boxSize = 30.dp,
                                            iconSize = 18.dp,
                                            onClick = { onRetry(record) }
                                        )
                                    }
                                    CouiGlyphButton(
                                        icon = Icons.Filled.Delete,
                                        tint = colors.onSurfaceVariant,
                                        boxSize = 30.dp,
                                        iconSize = 18.dp,
                                        onClick = { pendingDelete = record }
                                    )
                                }
                            },
                            onClick = { onOpen(record) }
                        ) {
                            CouiText(
                                text = record.title.ifBlank { "未知歌曲" },
                                kind = CouiTextKind.ItemTitle,
                                color = colors.onSurface,
                                maxLines = 1
                            )
                        }
                        if (record.status == DownloadStatus.RUNNING || record.status == DownloadStatus.QUEUED) {
                            Divider()
                            Item(modifier = Modifier.fillMaxWidth()) {
                                Slider(
                                    modifier = Modifier.fillMaxWidth(),
                                    value = record.progress.coerceIn(0f, 1f),
                                    onValueChange = {},
                                    enabled = false
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                item {
                    Group(modifier = Modifier.couiBleed()) {
                        Item(modifier = Modifier.fillMaxWidth(), onClick = { clearOpen = true }) {
                            CouiText(
                                text = "清空下载记录",
                                kind = CouiTextKind.ItemTitle,
                                color = Color(0xFFE5484D)
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    val deleting = pendingDelete
    if (deleting != null) {
        CouiConfirmDialog(
            title = "删除这条下载？",
            message = "「${deleting.title.ifBlank { "未知歌曲" }}」的下载记录和已下载的文件会一起删除，不能恢复。",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                pendingDelete = null
                onRemove(deleting.rid)
            },
            onDismiss = { pendingDelete = null }
        )
    }

    if (clearOpen) {
        CouiConfirmDialog(
            title = "清空下载记录",
            message = "将删除全部下载记录与已下载的文件，确定继续？",
            confirmText = "清空",
            destructive = true,
            onConfirm = {
                clearOpen = false
                onClearAll()
            },
            onDismiss = { clearOpen = false }
        )
    }
}
