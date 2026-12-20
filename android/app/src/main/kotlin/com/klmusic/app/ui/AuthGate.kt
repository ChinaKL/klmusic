package com.klmusic.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.klmusic.app.data.AppForeground
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.CoverLoader
import com.klmusic.app.data.LibraryRepo
import com.klmusic.app.data.PlaylistSyncer
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.ToastHost
import com.klmusic.app.ui.components.NoticeHost
import com.klmusic.app.ui.components.UpdateHost
import com.klmusic.app.ui.screens.EmailRequiredScreen
import com.klmusic.app.ui.screens.ServerOfflineScreen
import com.klmusic.app.ui.screens.LoginScreen

/**
 * 登录闸门：没有有效 token 时只渲染全屏登录页，登录成功后才组合主界面。
 *
 * 已登录但邮箱没通过认证时（[AuthStore.emailVerified] 为 false）改渲染强制绑定页，
 * 不放行主界面；心跳每 5 秒同步一次 /api/me，绑定成功后这条状态会实时翻转、自动放行。
 *
 * 同时负责登录态心跳的启停：token 出现 → 启动 [SessionWatcher]；token 变空 → 停止。
 * Toast 宿主放在这一层，这样「账号在其他设备下线」这类提示在切回登录页后仍能看到。
 */
@Composable
fun AuthGate() {
    val context = LocalContext.current
    val store = remember { AuthStore.get(context) }
    val session by store.session.collectAsState()
    val emailVerified by store.emailVerified.collectAsState()
    val serverOffline by SessionWatcher.offline.collectAsState()
    val foreground by AppForeground.active.collectAsState()
    val token = session?.token
    val avatarStamp by store.avatarStamp.collectAsState()

    // 启动即预热头像：和设置页用同一个缓存键，进去时直接命中内存，不用再等网络
    LaunchedEffect(session?.user?.avatarUrl, avatarStamp) {
        val raw = session?.user?.avatarUrl.orEmpty()
        if (raw.isBlank()) return@LaunchedEffect
        val key = if (avatarStamp > 0) {
            val sep = if (raw.contains('?')) '&' else '?'
            "$raw${sep}v=$avatarStamp"
        } else raw
        withContext(Dispatchers.IO) { runCatching { CoverLoader.load(key, 160) } }
    }

    LaunchedEffect(token) {
        if (token.isNullOrBlank()) {
            SessionWatcher.stop()
        } else {
            SessionWatcher.ensureStarted(context)
            // 登录/启动后补一次同步：收藏（我喜欢的音乐）不依赖"改歌单"才会被上传
            val library = LibraryRepo.get(context)
            PlaylistSyncer.push(context, library.playlists.value)
        }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            token.isNullOrBlank() -> LoginScreen()
            // 服务器不可达且用户正在看界面：立刻整屏拦截；后台时保持原界面，避免中断播放
            serverOffline && foreground -> ServerOfflineScreen(
                onLogout = {
                    runCatching { PlayerEngine.stop() }
                    store.logout()
                }
            )
            !emailVerified -> EmailRequiredScreen(onLogout = { store.logout() })
            else -> KlmApp()
        }
        ToastHost(modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
        // 云端更新：启动自动查一次，设置里也能手动触发
        UpdateHost()
        // 服务端公告：后台配置标题/内容/按钮，同一条只弹一次
        NoticeHost()
    }
}
