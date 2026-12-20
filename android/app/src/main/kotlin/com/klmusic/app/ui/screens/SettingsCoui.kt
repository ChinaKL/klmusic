package com.klmusic.app.ui.screens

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.AudioQuality
import com.klmusic.app.data.ClickGuard
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.CouiConfirmDialog
import com.klmusic.app.ui.components.UpdateCenter
import com.klmusic.app.ui.components.couiBleed

/**
 * 设置页的 COUI 版：外观 / 音质 / 存储 / 关于 全部是官方 Group + Item + Divider，
 * 清空确认走官方 [CouiConfirmDialog]，提示仍走 [AppEvents]。
 */
@Composable
internal fun CouiSettingsBody(
    playbackQuality: AudioQuality,
    downloadQuality: AudioQuality,
    versionName: String,
    historyCount: Int,
    downloadCount: Int,
    playHistoryCount: Int,
    uiTheme: com.klmusic.app.ui.theme.UiTheme,
    onPlaybackQuality: (AudioQuality) -> Unit,
    onDownloadQuality: (AudioQuality) -> Unit,
    onClearHistory: () -> Unit,
    onClearDownloads: () -> Unit,
    onClearPlayHistory: () -> Unit,
    onUiTheme: (com.klmusic.app.ui.theme.UiTheme) -> Unit
) {
    val colors = CouiTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val checkingUpdate by UpdateCenter.checking.collectAsState()
    var confirmClear by remember { mutableStateOf<String?>(null) }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 56.dp + topInset + 12.dp,
            bottom = 140.dp
        )
    ) {
        item {
            ProfileSection(Modifier.fillMaxWidth())
        }

        item {
            Group(title = "外观", footer = "切换整体 UI 风格", modifier = Modifier.couiBleed()) {
                com.klmusic.app.ui.theme.UiTheme.entries.forEachIndexed { index, option ->
                    if (index > 0) Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        trailing = {
                            CouiText(
                                text = if (uiTheme == option) "已选" else "",
                                kind = CouiTextKind.ItemValue,
                                color = colors.accent
                            )
                        },
                        onClick = {
                            if (ClickGuard.allow("theme")) onUiTheme(option)
                            AppEvents.toast("已切换到 ${option.label}")
                        }
                    ) {
                        CouiText(
                            text = option.label,
                            kind = CouiTextKind.ItemTitle,
                            color = if (uiTheme == option) colors.accent else colors.onSurface
                        )
                    }
                }
            }
        }

        item {
            Group(title = "播放音质", footer = "影响播放与在线解析", modifier = Modifier.couiBleed()) {
                AudioQuality.entries.forEachIndexed { index, quality ->
                    if (index > 0) Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        summary = {
                            CouiText(
                                text = qualityHintFor(quality),
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant
                            )
                        },
                        trailing = {
                            CouiText(
                                text = if (playbackQuality == quality) "已选" else "",
                                kind = CouiTextKind.ItemValue,
                                color = colors.accent
                            )
                        },
                        onClick = {
                            if (ClickGuard.allow("quality_play")) onPlaybackQuality(quality)
                            AppEvents.toast("播放音质已设为 ${quality.shortLabel}")
                        }
                    ) {
                        CouiText(
                            text = quality.label,
                            kind = CouiTextKind.ItemTitle,
                            color = if (playbackQuality == quality) colors.accent else colors.onSurface
                        )
                    }
                }
            }
        }

        item {
            Group(title = "下载音质", modifier = Modifier.couiBleed()) {
                AudioQuality.entries.forEachIndexed { index, quality ->
                    if (index > 0) Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        summary = {
                            CouiText(
                                text = qualityHintFor(quality),
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant
                            )
                        },
                        trailing = {
                            CouiText(
                                text = if (downloadQuality == quality) "已选" else "",
                                kind = CouiTextKind.ItemValue,
                                color = colors.accent
                            )
                        },
                        onClick = {
                            if (ClickGuard.allow("quality_download")) onDownloadQuality(quality)
                            AppEvents.toast("下载音质已设为 ${quality.shortLabel}")
                        }
                    ) {
                        CouiText(
                            text = quality.label,
                            kind = CouiTextKind.ItemTitle,
                            color = if (downloadQuality == quality) colors.accent else colors.onSurface
                        )
                    }
                }
            }
        }

        item {
            Group(title = "存储与数据", modifier = Modifier.couiBleed()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = {
                        CouiText(
                            text = "当前 $historyCount 条",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = { confirmClear = "history" }
                ) {
                    CouiText(text = "清除搜索历史", kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = {
                        CouiText(
                            text = "当前 $playHistoryCount 条（最多保存 200 条）",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = { confirmClear = "plays" }
                ) {
                    CouiText(text = "清除播放记录", kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = {
                        CouiText(
                            text = "同时删除已下载的 $downloadCount 个文件",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = { confirmClear = "downloads" }
                ) {
                    CouiText(
                        text = "清空下载记录",
                        kind = CouiTextKind.ItemTitle,
                        color = Color(0xFFE5484D)
                    )
                }
            }
        }

        item {
            Group(
                title = "关于",
                footer = "本应用为个人学习用途的第三方客户端，歌曲版权归各版权方所有。",
                modifier = Modifier.couiBleed()
            ) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = versionName,
                            kind = CouiTextKind.ItemValue,
                            color = colors.onSurfaceVariant
                        )
                    }
                ) {
                    CouiText(text = "版本", kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !checkingUpdate,
                    trailing = {
                        CouiText(
                            text = if (checkingUpdate) "检查中…" else "点击检查",
                            kind = CouiTextKind.ItemValue,
                            color = if (checkingUpdate) colors.onSurfaceVariant else colors.accent
                        )
                    },
                    onClick = { if (!checkingUpdate) UpdateCenter.check(context) }
                ) {
                    CouiText(text = "检查更新", kind = CouiTextKind.ItemTitle, color = colors.onSurface)
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // 免责声明：纯官方 Group + Item，逐条列在卡片里
        item {
            Group(title = "免责声明", modifier = Modifier.couiBleed()) {
                val lines = listOf(
                    "本软件由个人开发制作，仅用于学习交流与技术研究，不用于任何商业用途。",
                    "软件完全免费，无任何收费功能、无内购、无会员，也不通过本软件获取任何收益。",
                    "软件内歌曲、封面、歌词等内容的版权均归相应版权方（唱片公司、词曲作者、音乐平台）所有，与作者无关。",
                    "软件本身不存储、不提供任何音频文件，播放与下载均来自第三方公开接口，仅供个人试听。",
                    "因使用或无法使用本软件产生的任何纠纷、损失或法律责任，均由使用者自行承担，作者不承担任何责任。",
                    "请勿将本软件用于商业用途或二次分发；喜欢某首歌曲请支持正版。"
                )
                lines.forEachIndexed { index, line ->
                    if (index > 0) Divider()
                    Item(modifier = Modifier.fillMaxWidth()) {
                        CouiText(
                            text = line,
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    val pending = confirmClear
    if (pending != null) {
        CouiConfirmDialog(
            title = when (pending) {
                "history" -> "清除全部搜索历史？"
                "plays" -> "清除全部播放记录？"
                else -> "清空下载记录并删除文件？"
            },
            message = when (pending) {
                "history" -> "共 $historyCount 条搜索历史将被删除。"
                "plays" -> "共 $playHistoryCount 条播放记录将被删除。"
                else -> "共 $downloadCount 个已下载文件会被一起删除。"
            },
            confirmText = "清除",
            destructive = true,
            onConfirm = {
                confirmClear = null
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
            onDismiss = { confirmClear = null }
        )
    }
}

private fun qualityHintFor(quality: AudioQuality): String = when (quality) {
    AudioQuality.SMOOTH -> "占用小，适合流量播放"
    AudioQuality.STANDARD -> "均衡音质，推荐"
    AudioQuality.LOSSLESS -> "高解析，占用空间大"
}
