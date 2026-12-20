package com.klmusic.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionColors
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.Notice
import com.klmusic.app.data.fetchNotice

/**
 * 公告弹窗：服务端在后台配置标题/内容/最多 3 个按钮，按钮动作支持
 * 「仅关闭公告」「用浏览器打开链接」「交给系统打开（跳转应用/页面）」。
 *
 * 同一条公告（按 id）只展示一次，展示过就记住，避免每次启动都弹。
 */
@Composable
fun NoticeHost() {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    val prefs = remember { context.getSharedPreferences("klmusic_notice", android.content.Context.MODE_PRIVATE) }
    var notice by remember { mutableStateOf<Notice?>(null) }

    LaunchedEffect(Unit) {
        val fetched = fetchNotice() ?: return@LaunchedEffect
        if (prefs.getInt("shown_id", 0) == fetched.id) return@LaunchedEffect
        notice = fetched
    }

    val current = notice ?: return
    fun close() {
        prefs.edit().putInt("shown_id", current.id).apply()
        notice = null
    }

    val forced = current.mode == "strict"
    // 统一动作：点完先执行动作（打开链接等），再关闭公告
    // QQ 号：直接写数字（如 2687238742）会自动展开成 mqqwpa://im/chat 链接
    fun qqUri(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length in 5..12) "mqqwpa://im/chat?chat_type=wpa&uin=$digits&version=1&src_type=web" else null
    }

    fun run(button: Notice.Button) {
        when (button.action) {
            // 浏览器打开
            "browser" -> {
                val url = button.value.trim()
                if (url.isNotEmpty()) {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
            // 交给系统：先试 intent:// 或自定义 URI，失败再当普通链接打开
            "uri" -> {
                val raw = button.value.trim()
                if (raw.isNotEmpty()) {
                    val uri = qqUri(raw) ?: raw
                    val ok = runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.isSuccess
                    if (!ok && raw.startsWith("http", true)) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(raw))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    } else if (!ok) {
                        AppEvents.toast("没有找到能打开该链接的应用")
                    }
                }
            }
            else -> Unit
        }
        close()
    }

    val accent = colors.accent

    // ColorOS 系统调色板（库只提供 accent，其余色值集中在这里，便于统一调整）
    fun palette(name: String): androidx.compose.ui.graphics.Color = when (name) {
        "red" -> androidx.compose.ui.graphics.Color(0xFFE84026)
        "green" -> androidx.compose.ui.graphics.Color(0xFF1EA362)
        "yellow" -> androidx.compose.ui.graphics.Color(0xFFE8A33D)
        // 白色按钮：用 COUI 卡片/行那一档的灰白（浅色 #FFFFFF 卡片置于 F5F5F5 底上的观感）
        "white" -> if (com.klmusic.app.ui.theme.Klm.isDark) androidx.compose.ui.graphics.Color(0xFF1C1C1E)
        else androidx.compose.ui.graphics.Color(0xFFF2F2F7)
        else -> accent
    }
    // 只有“确认”位用主色填充，其余用官方 Secondary（白底深色字），
    // 与 ColorOS 弹窗的观感一致，避免三个按钮全是实心蓝。
    fun actionOf(button: Notice.Button, primary: Boolean = true) = CouiDialogAction(
        text = button.label,
        style = CouiDialogActionStyle.Primary,
        colors = if (button.color == "white" && !com.klmusic.app.ui.theme.Klm.isDark) {
            // 浅色模式下的「白色」按钮：灰白底 + 深色文字（否则白底白字看不清）
            CouiDialogActionColors(
                surface = palette("white"),
                content = androidx.compose.ui.graphics.Color(0xFF17171A),
                disabledSurface = palette("white"),
                disabledContent = androidx.compose.ui.graphics.Color(0xFF8A8A8E)
            )
        } else {
            CouiDialogDefaults.primaryActionColors(palette(button.color))
        },
        onClick = { run(button) }
    )

    val closeAction = CouiDialogAction(
        text = current.closeLabel.ifBlank { "关闭" },
        style = CouiDialogActionStyle.Primary,
        colors = if (current.closeColor == "white" && !com.klmusic.app.ui.theme.Klm.isDark) {
            CouiDialogActionColors(
                surface = palette("white"),
                content = androidx.compose.ui.graphics.Color(0xFF17171A),
                disabledSurface = palette("white"),
                disabledContent = androidx.compose.ui.graphics.Color(0xFF8A8A8E)
            )
        } else {
            CouiDialogDefaults.primaryActionColors(palette(current.closeColor))
        },
        onClick = { close() }
    )

    // 组装按钮列表：自定义按钮在前，关闭按钮按后台开关决定是否追加（最多 3 个槽位）
    val actions = ArrayList<CouiDialogAction>()
    current.buttons.take(3).forEach { actions += actionOf(it) }
    if (current.showClose && actions.size < 3) actions += closeAction
    // 一个按钮都没有时，兜底给个关闭，避免弹窗关不掉
    if (actions.isEmpty()) actions += closeAction

    // COUI 规则：出现 neutralAction 就竖向堆叠；只有 confirm+dismiss 才横排
    val neutral: CouiDialogAction?
    val confirm: CouiDialogAction
    val dismiss: CouiDialogAction?
    when (actions.size) {
        1 -> {
            neutral = null
            confirm = actions[0]
            dismiss = null
        }
        2 -> {
            neutral = actions[0]
            confirm = actions[1]
            dismiss = null
        }
        else -> {
            neutral = actions[0]
            confirm = actions[1]
            dismiss = actions[2]
        }
    }

    Dialog(
        onDismissRequest = { if (!forced) close() },
        title = current.title,
        message = current.content.ifBlank { null },
        confirmAction = confirm,
        dismissAction = dismiss,
        neutralAction = neutral
    ) {}
}
