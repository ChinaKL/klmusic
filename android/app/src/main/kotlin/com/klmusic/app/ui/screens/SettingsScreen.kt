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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.AudioQuality
import com.klmusic.app.ui.components.ActionSheet
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.Glyph
import com.klmusic.app.ui.components.KlmCard
import com.klmusic.app.ui.components.Label
import com.klmusic.app.ui.components.SectionHeader
import com.klmusic.app.ui.components.SimpleTopBar
import com.klmusic.app.ui.components.scaledClickable
import com.klmusic.app.ui.theme.Klm

@Composable
fun SettingsScreen(
    playbackQuality: AudioQuality,
    downloadQuality: AudioQuality,
    versionName: String,
    historyCount: Int,
    downloadCount: Int,
    playHistoryCount: Int,
    uiTheme: com.klmusic.app.ui.theme.UiTheme,
    onBack: () -> Unit,
    onPlaybackQuality: (AudioQuality) -> Unit,
    onDownloadQuality: (AudioQuality) -> Unit,
    onClearHistory: () -> Unit,
    onClearDownloads: () -> Unit,
    onClearPlayHistory: () -> Unit,
    onUiTheme: (com.klmusic.app.ui.theme.UiTheme) -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmClear by remember { mutableStateOf<String?>(null) }

    if (true) {
        CouiSettingsBody(
            playbackQuality = playbackQuality,
            downloadQuality = downloadQuality,
            versionName = versionName,
            historyCount = historyCount,
            downloadCount = downloadCount,
            playHistoryCount = playHistoryCount,
            uiTheme = uiTheme,
            onPlaybackQuality = onPlaybackQuality,
            onDownloadQuality = onDownloadQuality,
            onClearHistory = onClearHistory,
            onClearDownloads = onClearDownloads,
            onClearPlayHistory = onClearPlayHistory,
            onUiTheme = onUiTheme
        )
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        SimpleTopBar(title = "设置", onBack = onBack)
        LazyColumn(contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 56.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = 0.dp
            )) {
            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 22.dp) {
                    Column {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(Brush.horizontalGradient(listOf(Klm.SkyLight, Color.White)))
                                .padding(16.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Klm.Primary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Glyph(Icons.Filled.GraphicEq, size = 22.dp, tint = Color.White)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Label("KL音乐", size = 17.sp, weight = FontWeight.Bold)
                                    Label("简约 · 轻量 · 好听", size = 11.5.sp, color = Klm.TextSub)
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(22.dp)) }

            item {
                ProfileSection(Modifier.fillMaxWidth())
            }

            item { Spacer(Modifier.height(22.dp)) }

            item { SectionHeader("外观", subtitle = "切换整体 UI 风格") }
            item { Spacer(Modifier.height(10.dp)) }
            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Label(
                            "UI 风格",
                            size = 12.5.sp,
                            color = Klm.TextSub,
                            weight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
                        )
                        com.klmusic.app.ui.theme.UiTheme.entries.forEach { themeOption ->
                            UiThemeRow(
                                theme = themeOption,
                                selected = uiTheme == themeOption,
                                onClick = {
                                    onUiTheme(themeOption)
                                    AppEvents.toast("已切换到 ${themeOption.label}")
                                }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(22.dp)) }

            item { SectionHeader("音质设置", subtitle = "影响播放与下载") }
            item { Spacer(Modifier.height(10.dp)) }
            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Label(
                            "播放音质",
                            size = 12.5.sp,
                            color = Klm.TextSub,
                            weight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
                        )
                        AudioQuality.entries.forEach { quality ->
                            ChoiceRow(
                                title = quality.label,
                                subtitle = qualityHint(quality),
                                selected = playbackQuality == quality,
                                onClick = {
                                    onPlaybackQuality(quality)
                                    AppEvents.toast("播放音质已设为 ${quality.shortLabel}")
                                }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(14.dp)) }

            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Label(
                            "下载音质",
                            size = 12.5.sp,
                            color = Klm.TextSub,
                            weight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
                        )
                        AudioQuality.entries.forEach { quality ->
                            ChoiceRow(
                                title = quality.label,
                                subtitle = qualityHint(quality),
                                selected = downloadQuality == quality,
                                onClick = {
                                    onDownloadQuality(quality)
                                    AppEvents.toast("下载音质已设为 ${quality.shortLabel}")
                                }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(22.dp)) }

            item { SectionHeader("存储与数据") }
            item { Spacer(Modifier.height(10.dp)) }
            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column {
                        ActionRow(
                            title = "清除搜索历史",
                            subtitle = "当前 $historyCount 条",
                            icon = Icons.Filled.Refresh,
                            onClick = { confirmClear = "history" }
                        )
                        Box(Modifier.padding(horizontal = 16.dp).height(1.dp).fillMaxWidth().background(Klm.Line))
                        ActionRow(
                            title = "清除播放记录",
                            subtitle = "当前 $playHistoryCount 条（最多保存 200 条）",
                            icon = Icons.Filled.History,
                            onClick = { confirmClear = "plays" }
                        )
                        Box(Modifier.padding(horizontal = 16.dp).height(1.dp).fillMaxWidth().background(Klm.Line))
                        ActionRow(
                            title = "清空下载记录",
                            subtitle = "同时删除已下载的 $downloadCount 个文件",
                            icon = Icons.Filled.Delete,
                            danger = true,
                            onClick = { confirmClear = "downloads" }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(22.dp)) }

            item { SectionHeader("关于") }
            item { Spacer(Modifier.height(10.dp)) }
            item {
                KlmCard(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                    Column {
                        ActionRow(
                            title = "版本",
                            subtitle = versionName,
                            icon = Icons.Filled.Info,
                            showArrow = false
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Label(
                    "本应用为个人学习用途的第三方客户端，歌曲版权归各版权方所有。",
                    size = 11.sp,
                    color = Klm.TextFaint,
                    maxLines = 3,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }

    val pending = confirmClear
    if (pending != null) {
        ActionSheet(
            title = when (pending) {
                "history" -> "清除全部搜索历史？"
                "plays" -> "清除全部播放记录？"
                else -> "清空下载记录并删除文件？"
            },
            actions = listOf(
                "确认清除" to {
                    when (pending) {
                        "history" -> {
                            onClearHistory()
                            AppEvents.toast("搜索历史已清除")
                        }
                        "plays" -> {
                            onClearPlayHistory()
                            AppEvents.toast("播放记录已清除")
                        }
                        else -> {
                            onClearDownloads()
                            AppEvents.toast("下载记录已清空")
                        }
                    }
                },
                "取消" to {}
            ),
            onDismiss = { confirmClear = null }
        )
    }
}

@Composable
private fun UiThemeRow(
    theme: com.klmusic.app.ui.theme.UiTheme,
    selected: Boolean,
    onClick: () -> Unit
) {
    val preview = when (theme) {
        com.klmusic.app.ui.theme.UiTheme.SYSTEM -> Color(0xFF0057D9)
        com.klmusic.app.ui.theme.UiTheme.DARK -> Color(0xFF0A84FF)
        com.klmusic.app.ui.theme.UiTheme.LIGHT -> Color(0xFF00A86B)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .scaledClickable(scaleTo = 0.99f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(preview),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(
                theme.label,
                size = 14.5.sp,
                weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) Klm.PrimaryDeep else Klm.TextMain
            )
            Label(theme.description, size = 11.5.sp, color = Klm.TextFaint, maxLines = 1)
        }
        if (selected) {
            Glyph(Icons.Filled.Check, size = 18.dp, tint = Klm.Primary)
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .scaledClickable(scaleTo = 0.99f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Label(title, size = 14.5.sp, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) Klm.PrimaryDeep else Klm.TextMain)
            Label(subtitle, size = 11.5.sp, color = Klm.TextFaint)
        }
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) Klm.Primary else Color.Transparent)
                .then(
                    if (!selected) Modifier.background(Color.Transparent) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Glyph(Icons.Filled.Check, size = 14.dp, tint = Color.White)
            } else {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFF1F5FB))
                )
            }
        }
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    danger: Boolean = false,
    showArrow: Boolean = true,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .scaledClickable(enabled = showArrow, scaleTo = 0.99f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (danger) Color(0xFFFFF0F0) else Klm.SkyLight),
            contentAlignment = Alignment.Center
        ) {
            Glyph(icon, size = 17.dp, tint = if (danger) Klm.Danger else Klm.Primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(title, size = 14.5.sp, color = if (danger) Klm.Danger else Klm.TextMain)
            if (subtitle != null) {
                Label(subtitle, size = 11.5.sp, color = Klm.TextFaint, maxLines = 2)
            }
        }
        if (showArrow) {
            Label("›", size = 18.sp, color = Klm.TextFaint)
        }
    }
}

private fun qualityHint(quality: AudioQuality): String = when (quality) {
    AudioQuality.SMOOTH -> "占用小，适合流量播放"
    AudioQuality.STANDARD -> "均衡音质，推荐"
    AudioQuality.LOSSLESS -> "高解析，占用空间大"
}
