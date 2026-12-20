package com.klmusic.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.klmusic.app.data.AuthApi
import com.klmusic.app.data.AuthException
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.DeviceLocation
import com.klmusic.app.ui.components.AppEvents
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val USERNAME_REGEX = Regex("^[A-Za-z0-9]{4,32}$")
private val PASSWORD_REGEX = Regex("^(?=.*[0-9])(?=.*[A-Za-z])[A-Za-z0-9]{8,}$")
private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

/** 验证码重发冷却秒数。 */
private const val CODE_COOLDOWN_SECONDS = 60

private const val MODE_LOGIN = 0
private const val MODE_REGISTER = 1

/**
 * 全屏登录 / 注册页。只用 COUI 官方组件（Group / Item / Switch / SegmentedControl / Divider），
 * 不依赖 backdrop，未登录时由外层闸门独占渲染。
 */
@Composable
fun LoginScreen(onLoggedIn: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(MODE_LOGIN) }
    var username by remember { mutableStateOf(store.rememberedUsername.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var rememberAccount by remember { mutableStateOf(store.rememberAccount) }
    var usernameError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    /** 「忘记密码」弹窗开关（仅登录模式可进）。 */
    var forgotOpen by remember { mutableStateOf(false) }

    // 注册专用字段：邮箱 + 邮箱验证码 + 可选昵称（空则用账号名）
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var emailError by remember { mutableStateOf<String?>(null) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var sendingCode by remember { mutableStateOf(false) }
    /** 验证码重发倒计时（秒），>0 时按钮显示「Ns 后重发」并禁用。 */
    var countdown by remember { mutableStateOf(0) }

    // 登录/注册时上报一次定位，后台可显示精确坐标；用户拒绝就只记 IP 大致位置
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }
    LaunchedEffect(Unit) {
        if (!DeviceLocation.hasPermission(context)) {
            runCatching {
                locationPermission.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1_000L)
            countdown -= 1
        }
    }

    fun validate(): Boolean {
        val account = username.trim()
        if (mode == MODE_REGISTER) {
            usernameError = if (USERNAME_REGEX.matches(account)) null else "账号至少 4 位字母或数字"
            passwordError = if (PASSWORD_REGEX.matches(password)) null else "密码至少 8 位且含数字与字母"
        } else {
            // 登录允许账号名或已绑定邮箱：服务端 /api/login 的 username 字段两者都认
            usernameError = when {
                account.contains('@') ->
                    if (EMAIL_REGEX.matches(account)) null else "请输入正确的邮箱地址"
                USERNAME_REGEX.matches(account) -> null
                else -> "账号至少 4 位字母或数字"
            }
            // 登录只要求非空（老账号密码规则可能更松），规则校验留给注册与改密
            passwordError = if (password.length >= 6) null else "请输入密码"
        }
        if (mode == MODE_REGISTER) {
            emailError = if (EMAIL_REGEX.matches(email.trim())) null else "请输入正确的邮箱地址"
            codeError = if (code.trim().length == 6) null else "请输入 6 位邮箱验证码"
        } else {
            emailError = null
            codeError = null
        }
        return usernameError == null && passwordError == null &&
            emailError == null && codeError == null
    }

    /** 发送注册验证码：先本地校验邮箱格式，再请求服务端；成功后进入 60 秒倒计时。 */
    fun sendCode() {
        if (sendingCode || countdown > 0) return
        message = null
        val target = email.trim()
        if (!EMAIL_REGEX.matches(target)) {
            emailError = "请输入正确的邮箱地址"
            return
        }
        emailError = null
        sendingCode = true
        scope.launch {
            try {
                val tip = AuthApi.requestEmailCode(target, "register")
                countdown = CODE_COOLDOWN_SECONDS
                AppEvents.toast(tip)
            } catch (e: AuthException) {
                AppEvents.toast(e.message ?: "验证码发送失败，请稍后再试")
            } catch (e: Exception) {
                AppEvents.toast("验证码发送失败：${e.message ?: "未知错误"}")
            } finally {
                sendingCode = false
            }
        }
    }

    fun submit() {
        if (loading) return
        message = null
        if (!validate()) return
        loading = true
        scope.launch {
            try {
                // 只读系统缓存的最后位置，拿不到就是 null（服务端只记 IP 大致位置）
                val fix = runCatching { DeviceLocation.lastKnown(context) }.getOrNull()
                val session = if (mode == MODE_REGISTER) {
                    AuthApi.register(
                        username = username,
                        password = password,
                        email = email.trim(),
                        code = code.trim(),
                        nickname = nickname.trim().ifBlank { null },
                        coords = fix
                    )
                } else {
                    AuthApi.login(username, password, fix)
                }
                AuthStore.get(context).login(session.token, session.user, rememberAccount)
                onLoggedIn()
            } catch (e: AuthException) {
                val text = e.message ?: "操作失败，请稍后再试"
                // 服务端 400 且提示与验证码有关：就地红字标在验证码输入框下，不整段报错
                if (mode == MODE_REGISTER && e.statusCode == 400 && text.contains("验证码")) {
                    codeError = text
                    message = null
                } else {
                    message = text
                }
            } catch (e: Exception) {
                message = "操作失败：${e.message ?: "未知错误"}"
            } finally {
                loading = false
            }
        }
    }

    CouiTheme(darkTheme = com.klmusic.app.ui.theme.Klm.isDark, colorScheme = if (com.klmusic.app.ui.theme.Klm.isDark) CouiPresets.Dark else CouiPresets.Light) {
        val colors = CouiTheme.colorScheme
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
                text = "KL音乐",
                kind = CouiTextKind.HomeTitle,
                color = colors.onSurface,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Start
            )
            Spacer(Modifier.height(8.dp))
            CouiText(
                text = "登录后同步你的歌单与偏好",
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(28.dp))

            if (Build.VERSION.SDK_INT >= 34) {
                SegmentedControl(
                    modifier = Modifier.fillMaxWidth(),
                    labels = listOf("登录", "注册"),
                    selectedIndex = mode,
                    onSelected = {
                        mode = it
                        message = null
                        emailError = null
                        codeError = null
                    }
                )
            } else {
                Group {
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { mode = MODE_LOGIN; message = null; emailError = null; codeError = null }
                    ) {
                        CouiText(
                            text = "登录",
                            kind = CouiTextKind.ItemTitle,
                            color = if (mode == MODE_LOGIN) colors.accent else colors.onSurface
                        )
                    }
                    Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { mode = MODE_REGISTER; message = null; emailError = null; codeError = null }
                    ) {
                        CouiText(
                            text = "注册",
                            kind = CouiTextKind.ItemTitle,
                            color = if (mode == MODE_REGISTER) colors.accent else colors.onSurface
                        )
                    }
                }
            }

            Group(title = "账号") {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    summary = {
                        FieldErrorText(usernameError)
                    }
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        CouiText(
                            text = "用户名",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        BasicTextField(
                            value = username,
                            onValueChange = {
                                username = it.trim()
                                usernameError = null
                                message = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = fieldStyle(colors.onSurface),
                            singleLine = true,
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(
                                // 登录可填邮箱，用 Email 键盘保证 @ 与 . 好输入
                                keyboardType = if (mode == MODE_LOGIN) KeyboardType.Email
                                else KeyboardType.Ascii,
                                imeAction = ImeAction.Next
                            ),
                            decorationBox = { inner ->
                                FieldPlaceholder(
                                    text = if (mode == MODE_LOGIN) "账号名或邮箱"
                                    else "至少 4 位字母或数字",
                                    show = username.isEmpty(),
                                    color = colors.onSurfaceVariant,
                                    inner = inner
                                )
                            }
                        )
                    }
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        CouiText(
                            text = if (passwordVisible) "隐藏" else "显示",
                            kind = CouiTextKind.ItemValue,
                            color = colors.accent,
                            modifier = Modifier
                                .clickable { passwordVisible = !passwordVisible }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    },
                    summary = {
                        FieldErrorText(passwordError)
                    }
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        CouiText(
                            text = "密码",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        BasicTextField(
                            value = password,
                            onValueChange = {
                                password = it.trim()
                                passwordError = null
                                message = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = fieldStyle(colors.onSurface),
                            singleLine = true,
                            cursorBrush = SolidColor(colors.accent),
                            visualTransformation = if (passwordVisible) VisualTransformation.None
                            else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            decorationBox = { inner ->
                                FieldPlaceholder(
                                    text = "至少 8 位且含数字与字母",
                                    show = password.isEmpty(),
                                    color = colors.onSurfaceVariant,
                                    inner = inner
                                )
                            }
                        )
                    }
                }
                // 注册专用：邮箱 / 邮箱验证码 / 昵称；登录 Tab 只保留账号 + 密码
                if (mode == MODE_REGISTER) {
                    Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        summary = { FieldErrorText(emailError) }
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            CouiText(
                                text = "邮箱",
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            BasicTextField(
                                value = email,
                                onValueChange = {
                                    email = it.trim()
                                    emailError = null
                                    message = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = fieldStyle(colors.onSurface),
                                singleLine = true,
                                cursorBrush = SolidColor(colors.accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                decorationBox = { inner ->
                                    FieldPlaceholder(
                                        text = "用于接收验证码",
                                        show = email.isEmpty(),
                                        color = colors.onSurfaceVariant,
                                        inner = inner
                                    )
                                }
                            )
                        }
                    }
                    Divider()
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        trailing = {
                            CouiText(
                                text = when {
                                    sendingCode -> "发送中…"
                                    countdown > 0 -> "${countdown}s 后重发"
                                    else -> "获取验证码"
                                },
                                kind = CouiTextKind.ItemValue,
                                color = if (sendingCode || countdown > 0) colors.onSurfaceVariant
                                else colors.accent,
                                modifier = Modifier
                                    .clickable(enabled = !sendingCode && countdown <= 0) { sendCode() }
                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                            )
                        },
                        summary = { FieldErrorText(codeError) }
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            CouiText(
                                text = "邮箱验证码",
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            BasicTextField(
                                value = code,
                                onValueChange = {
                                    code = it.trim()
                                    codeError = null
                                    message = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = fieldStyle(colors.onSurface),
                                singleLine = true,
                                cursorBrush = SolidColor(colors.accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Next
                                ),
                                decorationBox = { inner ->
                                    FieldPlaceholder(
                                        text = "6 位验证码",
                                        show = code.isEmpty(),
                                        color = colors.onSurfaceVariant,
                                        inner = inner
                                    )
                                }
                            )
                        }
                    }
                    Divider()
                    Item(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            CouiText(
                                text = "昵称（可选）",
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            BasicTextField(
                                value = nickname,
                                onValueChange = {
                                    nickname = it.take(16)
                                    message = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                textStyle = fieldStyle(colors.onSurface),
                                singleLine = true,
                                cursorBrush = SolidColor(colors.accent),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Text,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { submit() }),
                                decorationBox = { inner ->
                                    FieldPlaceholder(
                                        text = "留空则使用账号名",
                                        show = nickname.isEmpty(),
                                        color = colors.onSurfaceVariant,
                                        inner = inner
                                    )
                                }
                            )
                        }
                    }
                }
                Divider()
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    trailing = {
                        Switch(
                            checked = rememberAccount,
                            onCheckedChange = { rememberAccount = it }
                        )
                    }
                ) {
                    CouiText(
                        text = "记住账号",
                        kind = CouiTextKind.ItemTitle,
                        color = colors.onSurface
                    )
                }
            }

            if (message != null) {
                Spacer(Modifier.height(12.dp))
                CouiText(
                    text = message.orEmpty(),
                    kind = CouiTextKind.ItemSummary,
                    color = Color(0xFFE5484D),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Group(modifier = Modifier.padding(top = 20.dp)) {
                Item(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading,
                    onClick = { submit() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CouiText(
                            text = when {
                                loading -> "请稍候…"
                                mode == MODE_REGISTER -> "注册并登录"
                                else -> "登录"
                            },
                            kind = CouiTextKind.ItemTitle,
                            color = if (loading) colors.onSurfaceVariant else colors.accent
                        )
                    }
                }
            }

            // 登录模式：用绑定邮箱 + 验证码重设密码（服务端 /api/email/reset-password）
            if (mode == MODE_LOGIN) {
                Group(modifier = Modifier.padding(top = 12.dp)) {
                    Item(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { forgotOpen = true }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CouiText(
                                text = "忘记密码",
                                kind = CouiTextKind.ItemTitle,
                                color = colors.accent
                            )
                        }
                    }
                }
            }

            CouiText(
                text = "注册成功后将自动登录；账号仅用于歌单同步。",
                kind = CouiTextKind.GroupFooter,
                color = colors.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp, bottom = 32.dp)
            )
        }
        if (forgotOpen) {
            ForgotPasswordDialog(onDismiss = { forgotOpen = false })
        }
    }
}

@Composable
private fun FieldErrorText(error: String?) {
    if (error.isNullOrBlank()) return
    CouiText(
        text = error,
        kind = CouiTextKind.ItemSummary,
        color = Color(0xFFE5484D)
    )
}

@Composable
private fun FieldPlaceholder(
    text: String,
    show: Boolean,
    color: Color,
    inner: @Composable () -> Unit
) {
    Box {
        inner()
        if (show) {
            CouiText(
                text = text,
                kind = CouiTextKind.Search,
                color = color.copy(alpha = 0.6f)
            )
        }
    }
}

private fun fieldStyle(color: Color): TextStyle = TextStyle(
    color = color,
    fontSize = 16.sp,
    fontWeight = FontWeight.Normal
)
