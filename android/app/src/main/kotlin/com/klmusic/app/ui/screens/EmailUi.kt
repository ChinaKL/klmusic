package com.klmusic.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.AuthApi
import com.klmusic.app.data.AuthException
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.AuthUser
import com.klmusic.app.player.PlaybackService
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.AppEvents
import com.klmusic.app.ui.components.couiBleed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 与本机其他输入框一致的邮箱格式校验（服务端另有更严的知名邮箱白名单）。 */
private val EMAIL_INPUT_REGEX =
    Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

/** 与服务端 register / reset-password 一致的新密码规则：≥8 位且同时含数字与字母。 */
private val PASSWORD_INPUT_REGEX = Regex("^(?=.*[0-9])(?=.*[A-Za-z])[A-Za-z0-9]{8,}$")

/** 验证码重发冷却秒数，与服务端 60 秒限流对齐。 */
private const val CODE_COOLDOWN_SECONDS = 60

// ---------------------------------------------------------------- 昵称

/**
 * 修改昵称：官方 [Dialog] + COUI [Group]/[Item] 内嵌输入框。
 *
 * 只允许改昵称，账号名（登录凭据、本地资料库键）在个人中心里始终只读。
 * 提交 `PUT /api/profile {nickname}`，成功后写回本地会话。
 */
@Composable
internal fun EditNicknameDialog(current: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val colors = CouiTheme.colorScheme
    var nickname by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save() {
        if (saving) return
        val text = nickname.trim()
        if (text.isEmpty()) {
            error = "昵称不能为空"
            return
        }
        if (text.length > 16) {
            error = "昵称最多 16 个字"
            return
        }
        if (text == current.trim()) {
            onDismiss()
            return
        }
        val token = store.token
        if (token.isNullOrBlank()) {
            error = "登录状态已失效，请重新登录"
            return
        }
        saving = true
        error = null
        scope.launch {
            try {
                // 服务端没回 user 时（只回 ok）本地也乐观更新，昵称是纯展示字段
                val user = AuthApi.updateProfile(token, text)
                store.saveProfile(
                    user ?: (store.currentUser?.copy(displayName = text) ?: AuthUser(displayName = text))
                )
                if (user == null) {
                    store.currentUser?.let { store.saveProfile(it.copy(displayName = text)) }
                }
                onDismiss()
                AppEvents.toast("昵称已更新")
            } catch (e: AuthException) {
                if (e.statusCode == 401) {
                    onDismiss()
                    AppEvents.toast("登录已失效，请重新登录")
                    runCatching { PlayerEngine.stop() }
                    runCatching { PlaybackService.stopService(context) }
                    store.logout()
                } else if (e.statusCode == 404) {
                    error = "服务端还没开放改昵称接口，请先部署新版 后端"
                } else {
                    error = e.message ?: "昵称修改失败，请稍后再试"
                }
            } catch (e: Exception) {
                error = "昵称修改失败：${e.message ?: "未知错误"}"
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        title = "修改昵称",
        message = error,
        confirmAction = CouiDialogAction(
            text = if (saving) "保存中…" else "保存",
            enabled = !saving,
            style = CouiDialogActionStyle.Primary,
            // COUI 要求主操作必须由宿主提供配色，缺省会抛 IllegalArgumentException
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = { save() }
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Spacer(Modifier.height(8.dp))
            Group(modifier = Modifier.couiBleed()) {
                Item(modifier = Modifier.fillMaxWidth(), summary = {
                    CouiText(
                        text = "账号名不可修改：${store.currentUser?.username.orEmpty()}",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant
                    )
                }) {
                    EmailTextField(
                        title = "昵称",
                        value = nickname,
                        placeholder = "最多 16 个字",
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Done,
                        colors = colors,
                        onValueChange = {
                            nickname = it.take(16)
                            error = null
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------------------------------------------------------- 绑定邮箱

/**
 * 绑定 / 换绑邮箱：邮箱 + 6 位验证码。
 *
 * 先 `POST /api/email/code {email, purpose=bind}` 发码（60 秒冷却），
 * 再 `POST /api/email/bind {email, code}` 提交；成功后服务端回填 email，本地同步。
 */
@Composable
internal fun EmailBindDialog(
    onDismiss: () -> Unit,
    onBound: (String) -> Unit
) {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val colors = CouiTheme.colorScheme
    val currentEmail = store.currentUser?.email.orEmpty()

    var email by rememberSaveable { mutableStateOf(currentEmail) }
    var code by rememberSaveable { mutableStateOf("") }
    var emailError by remember { mutableStateOf<String?>(null) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1_000L)
            countdown -= 1
        }
    }

    fun sendCode() {
        if (sending || countdown > 0) return
        val target = email.trim()
        if (!EMAIL_INPUT_REGEX.matches(target)) {
            emailError = "请输入正确的邮箱地址"
            return
        }
        // 绑定发码服务端要求已登录：没 token 直接提示，别等一个必然 401 的往返
        val token = store.token
        if (token.isNullOrBlank()) {
            error = "登录状态已失效，请重新登录"
            return
        }
        emailError = null
        error = null
        sending = true
        scope.launch {
            try {
                val tip = AuthApi.requestEmailCode(target, "bind", token)
                AppEvents.toast(tip)
                countdown = CODE_COOLDOWN_SECONDS
            } catch (e: AuthException) {
                if (e.statusCode == 401) {
                    onDismiss()
                    AppEvents.toast("登录已失效，请重新登录")
                    runCatching { PlayerEngine.stop() }
                    runCatching { PlaybackService.stopService(context) }
                    store.logout()
                } else {
                    error = e.message ?: "验证码发送失败，请稍后再试"
                }
            } catch (e: Exception) {
                error = "验证码发送失败：${e.message ?: "未知错误"}"
            } finally {
                sending = false
            }
        }
    }

    fun submit() {
        if (saving) return
        val target = email.trim()
        val codeText = code.trim()
        emailError = if (EMAIL_INPUT_REGEX.matches(target)) null else "请输入正确的邮箱地址"
        codeError = if (codeText.length == 6) null else "请输入 6 位邮箱验证码"
        if (emailError != null || codeError != null) return
        val token = store.token
        if (token.isNullOrBlank()) {
            error = "登录状态已失效，请重新登录"
            return
        }
        saving = true
        error = null
        scope.launch {
            try {
                val user = AuthApi.bindEmail(token, target, codeText)
                val merged = user
                    ?: store.currentUser?.copy(email = target)
                    ?: AuthUser(email = target)
                store.saveProfile(if (merged.email.isBlank()) merged.copy(email = target) else merged)
                onBound(target)
                onDismiss()
                AppEvents.toast("邮箱绑定成功")
            } catch (e: AuthException) {
                val text = e.message ?: "绑定失败，请稍后再试"
                if (e.statusCode == 400 && text.contains("验证码")) {
                    codeError = text
                } else if (e.statusCode == 401) {
                    onDismiss()
                    AppEvents.toast("登录已失效，请重新登录")
                    runCatching { PlayerEngine.stop() }
                    runCatching { PlaybackService.stopService(context) }
                    store.logout()
                } else {
                    error = text
                }
            } catch (e: Exception) {
                error = "绑定失败：${e.message ?: "未知错误"}"
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        title = if (currentEmail.isBlank()) "绑定邮箱" else "换绑邮箱",
        message = error,
        confirmAction = CouiDialogAction(
            text = if (saving) "绑定中…" else "绑定",
            enabled = !saving,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = { submit() }
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Spacer(Modifier.height(8.dp))
            Group(modifier = Modifier.couiBleed()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = { EmailFieldError(emailError) }
                ) {
                    EmailTextField(
                        title = "邮箱",
                        value = email,
                        placeholder = "仅支持常用邮箱",
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                        colors = colors,
                        onValueChange = {
                            email = it.trim()
                            emailError = null
                            error = null
                        }
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = when {
                                sending -> "发送中…"
                                countdown > 0 -> "${countdown}s 后重发"
                                else -> "获取验证码"
                            },
                            kind = CouiTextKind.ItemValue,
                            color = if (sending || countdown > 0) colors.onSurfaceVariant
                            else colors.accent,
                            modifier = Modifier
                                .clickable(enabled = !sending && countdown <= 0) { sendCode() }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    },
                    summary = { EmailFieldError(codeError) }
                ) {
                    EmailTextField(
                        title = "邮箱验证码",
                        value = code,
                        placeholder = "6 位数字",
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                        colors = colors,
                        onValueChange = {
                            code = it.trim().take(6)
                            codeError = null
                            error = null
                        }
                    )
                }
            }
            CouiText(
                text = if (currentEmail.isBlank()) "验证码 10 分钟内有效，只能使用一次。"
                else "当前邮箱：$currentEmail",
                kind = CouiTextKind.GroupFooter,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp)
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------------------------------------------------------- 强制认证

/**
 * 未通过邮箱认证时的强制页：登录后 [AuthStore.emailVerified] 为 false 时顶替主界面。
 *
 * 只提供两条路——绑定邮箱，或退出登录换账号；不提供「稍后再说」，避免账号绕过认证继续用。
 */
@Composable
internal fun EmailRequiredScreen(onLogout: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val colors = CouiTheme.colorScheme
    var bindOpen by rememberSaveable { mutableStateOf(false) }
    val user = store.currentUser

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(56.dp))
        CouiText(
            text = "需要验证邮箱",
            kind = CouiTextKind.HomeTitle,
            color = colors.onSurface,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Start
        )
        Spacer(Modifier.height(8.dp))
        CouiText(
            text = "这个账号还没有绑定邮箱。绑定后才能继续同步歌单、播放音乐。",
            kind = CouiTextKind.ItemSummary,
            color = colors.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(24.dp))

        Group(title = "账号") {
            Item(
                modifier = Modifier.fillMaxWidth(),
                trailing = {
                    CouiText(
                        text = user?.username.orEmpty(),
                        kind = CouiTextKind.ItemValue,
                        color = colors.onSurfaceVariant
                    )
                }
            ) {
                CouiText(
                    text = "账号名",
                    kind = CouiTextKind.ItemTitle,
                    color = colors.onSurface
                )
            }
            Divider()
            Item(
                modifier = Modifier.fillMaxWidth(),
                trailing = {
                    CouiText(
                        text = "未认证",
                        kind = CouiTextKind.ItemValue,
                        color = colors.accent
                    )
                }
            ) {
                CouiText(
                    text = "邮箱",
                    kind = CouiTextKind.ItemTitle,
                    color = colors.onSurface
                )
            }
        }

        Group(modifier = Modifier.padding(top = 20.dp)) {
            Item(
                modifier = Modifier.fillMaxWidth(),
                onClick = { bindOpen = true }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CouiText(
                        text = "绑定邮箱",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.accent
                    )
                }
            }
        }

        Group(modifier = Modifier.padding(top = 12.dp)) {
            Item(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    runCatching { PlayerEngine.stop() }
                    runCatching { PlaybackService.stopService(context) }
                    onLogout()
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CouiText(
                        text = "退出登录",
                        kind = CouiTextKind.ItemTitle,
                        color = Color(0xFFE5484D)
                    )
                }
            }
        }

        CouiText(
            text = "验证码会发到你的邮箱，10 分钟内有效；绑定后可以用邮箱找回密码。",
            kind = CouiTextKind.GroupFooter,
            color = colors.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
        )
    }

    if (bindOpen) {
        EmailBindDialog(onDismiss = { bindOpen = false }, onBound = { })
    }
}

// ---------------------------------------------------------------- 忘记密码

/**
 * 用邮箱验证码重设密码：邮箱 + 验证码 + 新密码。
 *
 * 走 `POST /api/email/code {purpose=reset}` 发码、`POST /api/email/reset-password` 提交；
 * 重设成功后旧密码与旧 token 全部失效，需要回登录页用新密码登录。
 */
@Composable
internal fun ForgotPasswordDialog(onDismiss: () -> Unit) {
    val colors = CouiTheme.colorScheme
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var emailError by remember { mutableStateOf<String?>(null) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1_000L)
            countdown -= 1
        }
    }

    fun sendCode() {
        if (sending || countdown > 0) return
        val target = email.trim()
        if (!EMAIL_INPUT_REGEX.matches(target)) {
            emailError = "请输入正确的邮箱地址"
            return
        }
        emailError = null
        error = null
        sending = true
        scope.launch {
            try {
                val tip = AuthApi.requestEmailCode(target, "reset")
                AppEvents.toast(tip)
                countdown = CODE_COOLDOWN_SECONDS
            } catch (e: AuthException) {
                error = e.message ?: "验证码发送失败，请稍后再试"
            } catch (e: Exception) {
                error = "验证码发送失败：${e.message ?: "未知错误"}"
            } finally {
                sending = false
            }
        }
    }

    fun submit() {
        if (saving) return
        val target = email.trim()
        emailError = if (EMAIL_INPUT_REGEX.matches(target)) null else "请输入正确的邮箱地址"
        codeError = if (code.trim().length == 6) null else "请输入 6 位邮箱验证码"
        passwordError = if (PASSWORD_INPUT_REGEX.matches(password)) null
        else "新密码至少 8 位且含数字与字母"
        if (emailError != null || codeError != null || passwordError != null) return
        saving = true
        error = null
        scope.launch {
            try {
                val account = AuthApi.resetPasswordByEmail(target, code.trim(), password)
                onDismiss()
                AppEvents.toast(
                    if (account.isBlank()) "密码已重设，请用新密码登录"
                    else "密码已重设，账号：$account，请重新登录"
                )
            } catch (e: AuthException) {
                val text = e.message ?: "重设失败，请稍后再试"
                if (e.statusCode == 400 && text.contains("验证码")) codeError = text else error = text
            } catch (e: Exception) {
                error = "重设失败：${e.message ?: "未知错误"}"
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        title = "用邮箱重设密码",
        message = error,
        confirmAction = CouiDialogAction(
            text = if (saving) "提交中…" else "重设密码",
            enabled = !saving,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = { submit() }
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Spacer(Modifier.height(8.dp))
            Group(modifier = Modifier.couiBleed()) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = { EmailFieldError(emailError) }
                ) {
                    EmailTextField(
                        title = "绑定邮箱",
                        value = email,
                        placeholder = "注册 / 绑定时用的邮箱",
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                        colors = colors,
                        onValueChange = {
                            email = it.trim()
                            emailError = null
                            error = null
                        }
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = when {
                                sending -> "发送中…"
                                countdown > 0 -> "${countdown}s 后重发"
                                else -> "获取验证码"
                            },
                            kind = CouiTextKind.ItemValue,
                            color = if (sending || countdown > 0) colors.onSurfaceVariant
                            else colors.accent,
                            modifier = Modifier
                                .clickable(enabled = !sending && countdown <= 0) { sendCode() }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    },
                    summary = { EmailFieldError(codeError) }
                ) {
                    EmailTextField(
                        title = "邮箱验证码",
                        value = code,
                        placeholder = "6 位数字",
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                        colors = colors,
                        onValueChange = {
                            code = it.trim().take(6)
                            codeError = null
                            error = null
                        }
                    )
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = { EmailFieldError(passwordError) }
                ) {
                    EmailTextField(
                        title = "新密码",
                        value = password,
                        placeholder = "至少 8 位且含数字与字母",
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        colors = colors,
                        onValueChange = {
                            password = it.trim()
                            passwordError = null
                            error = null
                        }
                    )
                }
            }
            CouiText(
                text = "重设成功后旧密码立即失效，账号名不变。",
                kind = CouiTextKind.GroupFooter,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp)
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------------------------------------------------------- 小组件

/** 官方 Item 行内的标题 + 标准输入框（不自绘边框）。 */
@Composable
private fun EmailTextField(
    title: String,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    colors: com.itos.coui.theme.CouiColorScheme,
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
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(),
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

/** Item 下方红字错误提示。 */
@Composable
private fun EmailFieldError(error: String?) {
    if (error.isNullOrBlank()) return
    CouiText(
        text = error,
        kind = CouiTextKind.ItemSummary,
        color = Color(0xFFE5484D)
    )
}
