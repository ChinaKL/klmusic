package com.klmusic.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiColorScheme
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.AuthApi
import com.klmusic.app.data.AuthException
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.ClickGuard
import com.klmusic.app.data.AuthUser
import com.klmusic.app.data.AvatarImage
import com.klmusic.app.data.CoverLoader
import com.klmusic.app.data.LibraryRepo
import com.klmusic.app.data.PlaylistSyncReport
import com.klmusic.app.data.PlaylistSyncer
import com.klmusic.app.player.PlaybackService
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.couiBleed
import com.klmusic.app.ui.components.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置页「个人中心」分组：头像上传、昵称 / 账号展示、修改密码、退出登录。
 * 全部使用 COUI 官方 Group / Item / Divider / Dialog。
 */
@Composable
fun ProfileSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val session by store.session.collectAsState()
    val user = session?.user ?: return
    val scope = rememberCoroutineScope()

    var uploading by remember { mutableStateOf(false) }
    var avatar by remember { mutableStateOf<Bitmap?>(null) }
    val avatarStamp by store.avatarStamp.collectAsState()
    var changePasswordOpen by rememberSaveable { mutableStateOf(false) }
    var logoutOpen by rememberSaveable { mutableStateOf(false) }
    var editNameOpen by rememberSaveable { mutableStateOf(false) }
    var bindEmailOpen by rememberSaveable { mutableStateOf(false) }
    // 云端备份 / 恢复：复用本地歌单仓库，手动触发一次完整同步
    val library = remember { LibraryRepo.get(context) }
    val playlists by library.playlists.collectAsState()
    var backingUp by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }

    // 服务端头像文件名可能不变（/avatars/xxx.jpg），单靠 URL 无法感知换图：
    // 用 Store 里的版本号拼出展示用缓存键，换图后 key 变化 → LaunchedEffect 重新拉取。
    val avatarKey = remember(user.avatarUrl, avatarStamp) {
        avatarCacheKey(user.avatarUrl.orEmpty(), avatarStamp)
    }

    LaunchedEffect(avatarKey) {
        if (avatarKey.isBlank()) {
            avatar = null
            return@LaunchedEffect
        }
        avatar = CoverLoader.cached(avatarKey)
            ?: withContext(Dispatchers.IO) { CoverLoader.load(avatarKey, 160) }
    }

    // 进入个人中心时对比一次服务端头像：地址不同 → 更新本地 + 清旧缓存（历史只留最近 3 次）
    LaunchedEffect(Unit) {
        val token = AuthStore.get(context).token ?: return@LaunchedEffect
        val server = runCatching { AuthApi.me(token) }.getOrNull() ?: return@LaunchedEffect
        store.syncServerProfile(server)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val token = AuthStore.get(context).token ?: return@rememberLauncherForActivityResult
        uploading = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { AvatarImage.compress(context, uri) }
                if (bytes == null) {
                    AppEvents.toast("图片读取失败，请换一张试试")
                    return@launch
                }
                if (bytes.size > 1024 * 1024) {
                    AppEvents.toast("图片压缩后仍超过 1MB，请换一张")
                    return@launch
                }
                val updated = AuthApi.uploadAvatar(token, bytes)
                if (updated != null) {
                    if (updated.username.isNotBlank()) {
                        store.saveProfile(updated)
                    } else {
                        updated.avatarUrl?.let { store.saveAvatarUrl(it) }
                    }
                }
                // 地址可能一模一样，靠版本号 + 清缓存让下一次加载真正重新拉图
                store.bumpAvatarStamp()
                store.currentUser?.avatarUrl?.let { CoverLoader.invalidate(it) }
                AppEvents.toast("头像已更新")
            } catch (e: AuthException) {
                AppEvents.toast(e.message ?: "头像上传失败")
            } catch (e: Exception) {
                AppEvents.toast("头像上传失败：${e.message ?: "未知错误"}")
            } finally {
                uploading = false
            }
        }
    }

    CouiTheme(darkTheme = com.klmusic.app.ui.theme.Klm.isDark, colorScheme = if (com.klmusic.app.ui.theme.Klm.isDark) CouiPresets.Dark else CouiPresets.Light) {
        val colors = CouiTheme.colorScheme
        Column(modifier.fillMaxWidth()) {
            // 标题改用设置页统一的 SectionHeader：COUI 下渲染官方 GroupTitle 字阶 + 分隔线，
            // 左边距 = LazyColumn contentPadding(16dp) + 4dp，与「外观」「音质设置」等分组标题完全一致。
            // 原来直接用 Group(title = ...) 时，Group 内部给标题留了 32dp 水平内边距，标题会右移到 48dp。
            SectionHeader("个人中心")
            // COUI 的 Group 卡片本身还带 16dp 水平外边距，叠加列表的 16dp 后就比其它分组左右各窄 16dp、
            // 卡片内文字再多缩 16dp。这里把这一层外边距「顶」到可视区外，使卡片边界落回与 KlmCard 相同的 16dp。
            Group(
                modifier = Modifier.bleedHorizontal(CouiGroupHorizontalMargin),
                footer = "登录后可把本地歌单同步到账号。"
            ) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    iconSize = 40.dp,
                    icon = {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(colors.container),
                        ) {
                            avatar?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = "头像",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                )
                            }
                        }
                    },
                    trailing = {
                        CouiText(
                            text = if (uploading) "上传中…" else "更换",
                            kind = CouiTextKind.ItemValue,
                            color = colors.accent
                        )
                    },
                    onClick = {
                        if (!uploading && ClickGuard.allow("avatar")) {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    }
                ) {
                    CouiText(
                        text = "头像",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = user.displayName.ifBlank { user.username },
                            kind = CouiTextKind.ItemValue,
                            color = colors.onSurfaceVariant
                        )
                    },
                    // 昵称可改：官方 Dialog + 输入框，提交 PUT /api/profile
                    onClick = { if (ClickGuard.allow("nickname")) editNameOpen = true }
                ) {
                    CouiText(
                        text = "昵称",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                // 账号只读展示，不挂 onClick：账号名是登录凭据与本地资料库键，不允许改
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = user.username,
                            kind = CouiTextKind.ItemValue,
                            color = colors.onSurfaceVariant
                        )
                    }
                ) {
                    CouiText(
                        text = "账号",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                // 邮箱：未绑定属于「未通过认证」，AuthGate 会拦住主界面；这里同时是换绑入口
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = user.email.ifBlank { "未绑定" },
                            kind = CouiTextKind.ItemValue,
                            color = if (user.email.isBlank()) colors.accent else colors.onSurfaceVariant
                        )
                    },
                    summary = {
                        CouiText(
                            text = if (user.email.isBlank()) "未认证，点此绑定后可找回密码"
                            else "已验证，点此可换绑",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = { if (ClickGuard.allow("email")) bindEmailOpen = true }
                ) {
                    CouiText(
                        text = "邮箱",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            // 收藏也作为一个独立歌单备份，这里一并算进去
                            text = if (backingUp) "备份中…" else "${playlists.size + 1} 个歌单",
                            kind = CouiTextKind.ItemValue,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = {
                        if (!backingUp && !restoring && ClickGuard.allow("backup")) {
                            backingUp = true
                            scope.launch {
                                // 手动备份等请求全部结束再提示：成功报数量，失败带 HTTP 码 + 服务端文案
                                val report = withContext(Dispatchers.IO) {
                                    PlaylistSyncer.backupNow(context, library.playlists.value)
                                }
                                backingUp = false
                                AppEvents.toast(backupSummary(report))
                            }
                        }
                    }
                ) {
                    CouiText(
                        text = "备份歌单到云端",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = if (restoring) "恢复中…" else "云端下载",
                            kind = CouiTextKind.ItemValue,
                            color = colors.onSurfaceVariant
                        )
                    },
                    onClick = {
                        if (!backingUp && !restoring && ClickGuard.allow("restore")) {
                            restoring = true
                            scope.launch {
                                val report = withContext(Dispatchers.IO) { PlaylistSyncer.restore(context) }
                                restoring = false
                                AppEvents.toast(restoreSummary(report))
                            }
                        }
                    }
                ) {
                    CouiText(
                        text = "从云端恢复",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { if (ClickGuard.allow("password")) changePasswordOpen = true }
                ) {
                    CouiText(
                        text = "修改密码",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { if (ClickGuard.allow("logout")) logoutOpen = true }
                ) {
                    CouiText(
                        text = "退出登录",
                        kind = CouiTextKind.ItemTitle,
                        color = Color(0xFFE5484D)
                    )
                }
            }
        }

        if (changePasswordOpen) {
            ChangePasswordDialog(onDismiss = { changePasswordOpen = false })
        }
        if (editNameOpen) {
            EditNicknameDialog(
                current = user.displayName.ifBlank { user.username },
                onDismiss = { editNameOpen = false }
            )
        }
        if (bindEmailOpen) {
            EmailBindDialog(
                onDismiss = { bindEmailOpen = false },
                onBound = { bindEmailOpen = false }
            )
        }
        if (logoutOpen) {
            Dialog(
                onDismissRequest = { logoutOpen = false },
                title = "退出登录",
                message = "退出后需要重新登录才能继续使用，确定退出？",
                confirmAction = CouiDialogAction(
                    text = "退出",
                    style = CouiDialogActionStyle.Primary,
                    // COUI 要求 Primary 操作必须由宿主显式提供配色，缺省会直接抛 IllegalArgumentException
                    colors = CouiDialogDefaults.primaryActionColors(colors.accent),
                    onClick = {
                        logoutOpen = false
                        // 先停播放与前台服务，再清空会话，避免退出后仍有后台播放持有旧上下文
                        runCatching { PlayerEngine.stop() }
                        runCatching { PlaybackService.stopService(context) }
                        AuthStore.get(context).logout()
                    }
                ),
                dismissAction = CouiDialogAction(text = "取消", onClick = { logoutOpen = false })
            )
        }
    }
}

@Composable
private fun ChangePasswordDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Dialog 可能因系统回收 Activity 重建，输入状态用 rememberSaveable 保存
    var oldPassword by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 与外层 ProfileSection 的 CouiTheme(darkTheme = false, CouiPresets.Light) 保持一致：
    // 这里不要再套一层无参 CouiTheme，否则深色系统下会取到白字，配白色弹窗直接看不见。
    val colors = CouiTheme.colorScheme

    fun save() {
        if (saving) return
        if (oldPassword.isBlank()) {
            error = "请输入原密码"
            return
        }
        if (password.isBlank()) {
            error = "请输入新密码"
            return
        }
        if (password.length < 6) {
            error = "新密码至少 6 位"
            return
        }
        if (password == oldPassword) {
            error = "新密码不能与原密码相同"
            return
        }
        val token = AuthStore.get(context).token
        if (token.isNullOrBlank()) {
            error = "登录状态已失效，请重新登录"
            return
        }
        saving = true
        error = null
        scope.launch {
            try {
                AuthApi.changePassword(token, oldPassword, password)
                saving = false
                onDismiss()
                AppEvents.toast("密码已修改，下次登录请用新密码")
            } catch (e: AuthException) {
                if (e.statusCode == 401) {
                    // 服务端改密后让旧 token 失效：提示后回登录页，不再自动登录
                    onDismiss()
                    AppEvents.toast("登录已失效，请用新密码重新登录")
                    runCatching { PlayerEngine.stop() }
                    runCatching { PlaybackService.stopService(context) }
                    AuthStore.get(context).logout()
                } else {
                    error = e.message ?: "修改失败，请稍后再试"
                }
            } catch (e: Exception) {
                error = "修改失败：${e.message ?: "未知错误"}"
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        title = "修改密码",
        message = error,
        confirmAction = CouiDialogAction(
            text = if (saving) "保存中…" else "保存",
            enabled = !saving,
            style = CouiDialogActionStyle.Primary,
            // 同上：Primary 必须带宿主配色，否则构造时抛 IllegalArgumentException
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = { save() }
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Spacer(Modifier.height(8.dp))
            Group(modifier = Modifier.couiBleed()) {
                Item(modifier = Modifier.fillMaxWidth()) {
                    PasswordField(
                        title = "原密码",
                        value = oldPassword,
                        placeholder = "请输入当前密码",
                        imeAction = ImeAction.Next,
                        colors = colors,
                        onValueChange = {
                            oldPassword = it.trim()
                            error = null
                        }
                    )
                }
                Divider()
                Item(modifier = Modifier.fillMaxWidth()) {
                    PasswordField(
                        title = "新密码",
                        value = password,
                        placeholder = "至少 6 位，建议含数字与字母",
                        imeAction = ImeAction.Done,
                        colors = colors,
                        onValueChange = {
                            password = it.trim()
                            error = null
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 密码输入：官方 Item 行内的标题 + 标准 [BasicTextField]，不再自绘圆角描边框，
 * 空值时用 decorationBox 显示占位提示。
 */
@Composable
private fun PasswordField(
    title: String,
    value: String,
    placeholder: String,
    imeAction: ImeAction,
    colors: CouiColorScheme,
    onValueChange: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        CouiText(
            text = title,
            kind = CouiTextKind.ItemSummary,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = imeAction
            ),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    CouiText(
                        text = placeholder,
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
                inner()
            }
        )
    }
}

/** 头像展示用缓存键：地址不变时追加 v=版本号，绕开内存缓存与服务端的同名文件缓存。 */
private fun avatarCacheKey(url: String, stamp: Long): String {
    if (url.isBlank()) return ""
    if (stamp <= 0L) return url
    val separator = if (url.contains('?')) '&' else '?'
    return "$url${separator}v=$stamp"
}

/** COUI 官方 Group 给卡片硬编码的水平外边距（CouiPageDefaults.horizontalMargin = 16dp）。 */
private val CouiGroupHorizontalMargin = 16.dp

/**
 * 把 [amount] 宽度的水平外边距「外溢」到父容器的可视区外：
 * 子节点按「左右各多 [amount]」的宽度测量再整体左移 [amount]，自身尺寸仍等于父容器给的宽度。
 * 用于让 COUI 的 Group（自带 16dp 外边距）与设置页里 KlmCard 分组的左右边界对齐，
 * 避免再套一层 padding 导致内容比其它分组窄一圈。
 */
private fun Modifier.bleedHorizontal(amount: Dp): Modifier = this.layout { measurable, constraints ->
    val extra = amount.roundToPx().coerceAtLeast(0)
    val child = measurable.measure(
        constraints.copy(
            minWidth = 0,
            maxWidth = (constraints.maxWidth + extra * 2).coerceAtLeast(0)
        )
    )
    layout((child.width - extra * 2).coerceAtLeast(0), child.height) {
        child.place(-extra, 0)
    }
}

/** 备份结果文案：成功报数量；失败带 HTTP 码与服务端 error 文案。 */
private fun backupSummary(report: PlaylistSyncReport): String = when {
    report.failed == 0 && report.uploaded == 0 -> "没有可备份的歌单"
    report.failed == 0 -> "已备份 ${report.uploaded} 个歌单"
    report.uploaded == 0 -> "备份失败：${report.firstError ?: "未知错误"}"
    else -> "已备份 ${report.uploaded} 个歌单，${report.failed} 个失败：${report.firstError.orEmpty()}"
}

/** 恢复结果文案。 */
private fun restoreSummary(report: PlaylistSyncer.RestoreReport): String = when {
    !report.ok -> "恢复失败：${report.firstError ?: "未知错误"}"
    report.empty -> "云端还没有歌单"
    report.addedPlaylists == 0 && report.filledSongs == 0 -> "云端 ${report.remoteCount} 个歌单都已存在，无需恢复"
    else -> buildString {
        append("已恢复 ")
        if (report.addedPlaylists > 0) append("${report.addedPlaylists} 个歌单")
        if (report.addedPlaylists > 0 && report.filledSongs > 0) append("、")
        if (report.filledSongs > 0) append("补充 ${report.filledSongs} 首歌")
    }
}
