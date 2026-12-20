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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.DownloadRecord
import com.klmusic.app.data.DownloadStatus
import com.klmusic.app.ui.components.CoverImage
import com.klmusic.app.ui.components.EmptyState
import com.klmusic.app.ui.components.IconButtonSoft
import com.klmusic.app.ui.components.KlmCard
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.SectionHeader
import com.klmusic.app.ui.components.SimpleTopBar
import com.klmusic.app.ui.components.SoftButton
import com.klmusic.app.ui.components.ThinProgress
import com.klmusic.app.ui.theme.Klm

@Composable
fun DownloadsScreen(
    records: List<DownloadRecord>,
    onBack: () -> Unit,
    onOpen: (DownloadRecord) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (DownloadRecord) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (true) {
        CouiDownloadsBody(
            records = records,
            onOpen = onOpen,
            onCancel = onCancel,
            onRetry = onRetry,
            onRemove = onRemove,
            onClearAll = onClearAll
        )
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        SimpleTopBar(
            title = "下载管理",
            subtitle = "${records.count { it.isDone }} 首已下载",
            onBack = onBack,
            actions = {
                if (records.isNotEmpty()) {
                    IconButtonSoft(
                        icon = Icons.Filled.Delete,
                        size = 40.dp,
                        tint = Klm.TextSub,
                        onClick = onClearAll
                    )
                }
            }
        )
        if (records.isEmpty()) {
            EmptyState(
                title = "还没有下载记录",
                subtitle = "在歌曲菜单中选择下载即可",
                icon = Icons.Filled.Download,
                modifier = Modifier.padding(top = 40.dp)
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 56.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = 0.dp
            )) {
                item {
                    SectionHeader(
                        title = "下载列表",
                        subtitle = "完成后可一键打开系统播放器",
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
                items(records, key = { it.rid }) { record ->
                    DownloadRow(
                        record = record,
                        onOpen = { onOpen(record) },
                        onCancel = { onCancel(record.rid) },
                        onRetry = { onRetry(record) },
                        onRemove = { onRemove(record.rid) }
                    )
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    record: DownloadRecord,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit
) {
    KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(url = record.coverUrl, size = 48.dp, corner = 14.dp, fallbackText = record.title)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Label(record.title.ifBlank { "未知歌曲" }, size = 14.5.sp, weight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Label(
                        buildString {
                            if (record.artist.isNotBlank()) append(record.artist).append(" · ")
                            append(record.quality)
                        },
                        size = 11.5.sp,
                        color = Klm.TextSub
                    )
                    Spacer(Modifier.height(3.dp))
                    Label(
                        when (record.status) {
                            DownloadStatus.DONE -> "已下载完成"
                            DownloadStatus.RUNNING -> "下载中 ${(record.progress * 100).toInt()}%"
                            DownloadStatus.QUEUED -> "等待中"
                            DownloadStatus.FAILED -> record.error ?: "下载失败"
                            DownloadStatus.CANCELED -> "已取消"
                        },
                        size = 11.5.sp,
                        color = when (record.status) {
                            DownloadStatus.DONE -> Klm.Success
                            DownloadStatus.FAILED -> Klm.Danger
                            else -> Klm.TextFaint
                        }
                    )
                }
                when (record.status) {
                    DownloadStatus.DONE -> SoftButton("打开", icon = Icons.Filled.OpenInNew, onClick = onOpen)
                    DownloadStatus.RUNNING -> SoftButton("取消", tint = Klm.Danger, onClick = onCancel)
                    DownloadStatus.FAILED, DownloadStatus.CANCELED ->
                        SoftButton("重试", icon = Icons.Filled.Refresh, onClick = onRetry)
                    DownloadStatus.QUEUED -> SoftButton("取消", tint = Klm.TextSub, onClick = onCancel)
                }
                Spacer(Modifier.width(4.dp))
                IconButtonSoft(
                    icon = Icons.Filled.Delete,
                    size = 36.dp,
                    tint = Klm.TextFaint,
                    onClick = onRemove
                )
            }
            if (record.status == DownloadStatus.RUNNING || record.status == DownloadStatus.QUEUED) {
                Spacer(Modifier.height(10.dp))
                ThinProgress(progress = record.progress, height = 4.dp)
            }
        }
    }
}
