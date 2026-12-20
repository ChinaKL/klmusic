package com.klmusic.app.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.floatingactionbutton.Fab
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.SessionWatcher
import com.klmusic.app.ui.components.AppEvents

/**
 * 服务器不可达时的拦截页。
 *
 * 刷新改成独立的大圆形按钮（与播放页播放键同一款 COUI 官方 Fab），
 * 点击后弹官方圆形加载框，成功后自动进入主界面，失败则 toast 提示。
 */
@Composable
fun ServerOfflineScreen(onLogout: () -> Unit) {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    var checking by remember { mutableStateOf(false) }

    // 给官方 Fab 用的采样源：只画纯底色，与按钮是兄弟节点，不会自采样
    val backdrop = rememberCouiBackdrop(diagnosticName = "offlineFab")

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        Box(
            Modifier
                .fillMaxSize()
                .couiBackdrop(backdrop)
                .background(colors.background)
        ) {}
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(40.dp))
            CouiText(
                text = "服务器无法连接",
                kind = CouiTextKind.HomeTitle,
                color = colors.onSurface,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )
            Spacer(Modifier.height(8.dp))
            CouiText(
                text = "服务器无法连接，请等待管理员操作。",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            CouiText(
                text = "可能是服务器正在升级，请稍等。",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            CouiText(
                text = "恢复连接后会自动回到主界面，也可以点下面的按钮手动重试。",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(24.dp))

            Group(modifier = Modifier.padding(top = 12.dp)) {
                Item(modifier = Modifier.fillMaxWidth(), onClick = {
                    runCatching { PlayerEngine.stop() }
                    onLogout()
                }) {
                    CouiText(text = "退出登录", kind = CouiTextKind.ItemTitle, color = Color(0xFFE5484D))
                }
            }
            Spacer(Modifier.weight(1f))
            CouiText(
                text = "提示：服务器离线期间账号、歌单同步与播放都会停止。",
                kind = CouiTextKind.GroupFooter,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 刷新按钮放到屏幕下方：距底部约 1/5 屏高
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = maxHeight * 0.2f),
            contentAlignment = Alignment.Center
        ) {
                // 大圆形刷新按钮：与播放页播放键同一款官方 Fab（72dp）
                if (Build.VERSION.SDK_INT >= 34) {
                    Fab(
                        modifier = Modifier.size(72.dp),
                        backdrop = backdrop,
                        onClick = {
                            if (checking) return@Fab
                            checking = true
                            SessionWatcher.retryNow { ok ->
                                checking = false
                                if (!ok) AppEvents.toast("仍然无法连接服务器，请稍后再试")
                            }
                        },
                        dark = false,
                        contentColor = Color.White
                    ) {
                        com.klmusic.app.ui.components.Glyph(
                            Icons.Filled.Refresh,
                            size = 32.dp,
                            tint = Color.White
                        )
                    }
                } else {
                    // 低版本没有凝光 Fab，用官方 Item 行兜底
                    Group(modifier = Modifier.padding(top = 8.dp)) {
                        Item(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (checking) return@Item
                                checking = true
                                SessionWatcher.retryNow { ok ->
                                    checking = false
                                    if (!ok) AppEvents.toast("仍然无法连接服务器，请稍后再试")
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CouiText(text = "刷新", kind = CouiTextKind.ItemTitle, color = colors.accent)
                            }
                        }
                    }
                }
        }
    }



    if (checking) {
        LoadingDialog(
            visible = true,
            message = "正在连接服务器…",
            onDismissRequest = {}
        )
    }
}
