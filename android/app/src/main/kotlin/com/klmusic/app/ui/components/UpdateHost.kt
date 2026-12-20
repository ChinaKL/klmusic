package com.klmusic.app.ui.components

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.BuildConfig
import com.klmusic.app.data.UpdateChecker
import com.klmusic.app.data.UpdateInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 云端更新的全局状态。
 *
 * - [checking] 为真时：整屏弹官方 [LoadingDialog]（挡住所有点击），设置页右侧显示“检查中…”；
 * - 连点限流：正在检查时忽略新的请求，刚结束 2 秒内也忽略，避免刷接口；
 * - 查到新版本放进 [latest]，由 [UpdateHost] 弹不可关闭的确认框。
 */
object UpdateCenter {

    private const val COOLDOWN_MS = 2_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _latest = MutableStateFlow<UpdateInfo?>(null)
    val latest: StateFlow<UpdateInfo?> = _latest.asStateFlow()

    @Volatile
    private var inFlight = false

    @Volatile
    private var lastFinishedAt = 0L

    fun check(context: Context, auto: Boolean = false) {
        if (inFlight) return
        val now = System.currentTimeMillis()
        if (!auto && now - lastFinishedAt < COOLDOWN_MS) return
        inFlight = true
        // 自动检查不弹任何进度/提示，只有真的发现新版本才出弹窗
        if (!auto) _checking.value = true
        scope.launch {
            val found = runCatching { UpdateChecker.check(BuildConfig.VERSION_CODE) }.getOrNull()
            inFlight = false
            lastFinishedAt = System.currentTimeMillis()
            if (!auto) _checking.value = false
            if (found != null) {
                _latest.value = found
            } else if (!auto) {
                AppEvents.toast("已经是最新版本 ${BuildConfig.VERSION_NAME}")
            }
        }
    }

    fun dismiss() {
        _latest.value = null
    }
}

/** 更新弹窗宿主：挂在 AuthGate 里，登录前后都能用。 */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()
    val checking by UpdateCenter.checking.collectAsState()
    val found by UpdateCenter.latest.collectAsState()

    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var needPermission by remember { mutableStateOf(false) }

    // 启动自动查一次（自动检查失败不打扰用户）
    LaunchedEffect(Unit) { UpdateCenter.check(context, auto = true) }

    // 检查中：官方加载对话框，挡住底层所有点击
    if (checking) {
        LoadingDialog(
            visible = true,
            message = "正在检查更新…",
            onDismissRequest = { }
        )
    }

    val current = found ?: return
    Dialog(
        // 用户未做决定前不允许退出：点外部、返回键都不关闭
        onDismissRequest = { },
        title = "发现新版本 ${current.versionName}",
        message = message ?: "当前版本 ${BuildConfig.VERSION_NAME}，安装包 ${formatSize(current.size)}。",
        confirmAction = CouiDialogAction(
            text = if (busy) "下载中…" else "更新",
            enabled = !busy,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = {
                if (busy) return@CouiDialogAction
                // 没给“安装未知应用”权限就别下载，先引导去开权限
                if (!UpdateChecker.canInstall(context)) {
                    needPermission = true
                    message = "需要先允许本应用安装未知应用，去设置里打开后回来点“更新”。"
                    UpdateChecker.openInstallPermission(context)
                    return@CouiDialogAction
                }
                busy = true
                progress = 0f
                message = "正在下载安装包…"
                scope.launch {
                    try {
                        val apk = UpdateChecker.download(context, current) { p ->
                            // 回调来自后台线程，直接写 Compose 状态即可触发进度条刷新
                            progress = p
                        }
                        // 先拉起安装器，成功后才关闭弹窗；失败要留在弹窗里给用户看原因
                        UpdateChecker.install(context, apk)
                        busy = false
                        message = null
                        progress = 0f
                        UpdateCenter.dismiss()
                    } catch (e: Exception) {
                        busy = false
                        android.util.Log.e("UpdateHost", "更新失败", e)
                        message = e.message ?: "更新失败，请稍后再试"
                    }
                }
            }
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            enabled = !busy,
            onClick = { if (!busy) UpdateCenter.dismiss() }
        )
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            if (busy) {
                CouiText(
                    text = "已下载 ${(progress * 100).toInt()}%",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                CouiProgress(progress)
                Spacer(Modifier.height(12.dp))
            }
            // 更新内容可能很长：限高 + 可上下滑动，避免超出弹窗被裁掉
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                CouiText(
                    text = "更新说明",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                CouiText(
                    text = current.notes.ifBlank { "修复问题与体验优化。" },
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurface
                )
                // 2.2.4 起已修好应用内安装器（FileProvider 权限），新版本不再需要这条兜底；
                // 只有更老的包才显示“改用浏览器下载”，避免新用户被这条提示干扰。
                if (BuildConfig.VERSION_CODE < 20204) {
                Spacer(Modifier.height(10.dp))
                CouiText(
                    text = "装不上？改用浏览器下载",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.accent,
                    modifier = Modifier
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(current.url)
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            UpdateCenter.dismiss()
                        }
                        .padding(vertical = 6.dp)
                )
                Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
