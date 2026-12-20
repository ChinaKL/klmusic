package com.klmusic.app.ui

import android.content.Context
import android.util.Log
import com.klmusic.app.data.AuthApi
import com.klmusic.app.data.AppForeground
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.SessionProbe
import com.klmusic.app.player.PlaybackService
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.components.AppEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 登录态心跳：进程级单例协程，每 [INTERVAL_MS] 秒 `GET /api/me` 一次。
 *
 * - 只在本地有 token 时真正发请求；token 变空（登出）后循环挂起等待，不发网络请求。
 * - 服务端明确判定失效（401/403/404、user 为空、ok:false）→ 立即踢出登录态并停播放。
 * - 网络类失败（超时/断网/5xx）不立即踢，连续 [MAX_CONSECUTIVE_FAILURES] 次才按失效处理，
 *   避免一次网络抖动把用户踢回登录页。
 *
 * 由 [AuthGate] 随登录态启动/停止，不放在 UI 组合函数里反复重建。
 */
object SessionWatcher {

    private const val INTERVAL_MS = 5_000L

    /** 离线状态下的重试间隔：快一点，服务器恢复后能立刻回到主界面。 */
    private const val OFFLINE_RETRY_MS = 3_000L

    /**
     * 宽限期：探测到不可达后不立刻弹窗，先等 30 秒。
     * 这期间只要成功连上过一次，计时就作废，等下一次离线重新开始计时。
     */
    private const val OFFLINE_GRACE_MS = 30_000L
    private const val MAX_CONSECUTIVE_FAILURES = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * 服务器是否不可达。
     *
     * 用户要求「实时检查，不可用就立刻踢出」：只要一次心跳拿不到任何响应（断网、超时、5xx、
     * 502 网关错误都算），就置 true，AuthGate 据此把主界面换成“服务器无法连接”的拦截页；
     * 一旦恢复正常再自动放行。这里不再做“连续 3 次才处理”的容忍。
     */
    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    /** 记录“从什么时候开始连不上”，0 表示当前没有待确认的离线。 */
    @Volatile
    private var offlinePendingSince: Long = 0L

    @Volatile
    private var job: Job? = null

    @Volatile
    private var appContext: Context? = null

    /** 幂等启动：已在跑就直接返回，避免重复起协程。 */
    fun ensureStarted(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (job?.isActive == true) return
        val store = AuthStore.get(app)
        job = scope.launch {
            var failures = 0
            var watchedToken: String? = null
            while (isActive) {
                val token = store.token
                if (token.isNullOrBlank()) {
                    failures = 0
                    watchedToken = null
                    _offline.value = false
                    delay(INTERVAL_MS)
                    continue
                }
                if (token != watchedToken) {
                    watchedToken = token
                    failures = 0
                }
                when (val probe = AuthApi.probeSession(token)) {
                    is SessionProbe.Valid -> {
                        failures = 0
                        // 宽限期内连上过一次就作废计时，等下一次离线重新开始
                        offlinePendingSince = 0L
                        _offline.value = false
                        // 每次心跳对比服务端头像 / 昵称：换图就立刻更新本地并清掉旧缓存
                        runCatching { store.syncServerProfile(probe.user) }
                    }
                    is SessionProbe.Rejected -> {
                        offlinePendingSince = 0L
                        _offline.value = false
                        kickOut(probe.message)
                        return@launch
                    }
                    is SessionProbe.Unreachable -> {
                        // 只在前台判定离线：后台播放时系统常会掐断网络，
                        // 这时若把界面换成拦截页，音乐就会被莫名中断。
                        if (AppForeground.active.value) {
                            if (offlinePendingSince == 0L) {
                                offlinePendingSince = System.currentTimeMillis()
                                Log.d("SessionWatcher", "服务器不可达，开始 30 秒宽限计时")
                            }
                        } else {
                            Log.d("SessionWatcher", "后台网络不可用，仅跳过本次心跳，不影响播放")
                        }
                    }
                }
                // 宽限到期才真正弹拦截页
                if (offlinePendingSince > 0L &&
                    System.currentTimeMillis() - offlinePendingSince >= OFFLINE_GRACE_MS &&
                    AppForeground.active.value
                ) {
                    if (!_offline.value) Log.d("SessionWatcher", "宽限期已满，进入离线拦截")
                    _offline.value = true
                }
                delay(if (_offline.value) OFFLINE_RETRY_MS else INTERVAL_MS)
            }
        }
    }

    /** 系统报告网络已断开（前台）：不等心跳，立刻进入拦截。 */
    fun markOfflineNow() {
        if (AppForeground.active.value && offlinePendingSince == 0L) {
            offlinePendingSince = System.currentTimeMillis()
            Log.d("SessionWatcher", "系统报告断网，开始 30 秒宽限计时")
        }
    }

    /** 用户在拦截页点“重试”：立刻做一次探活，不用等下一轮心跳。 */
    fun retryNow(onResult: ((Boolean) -> Unit)? = null) {
        offlinePendingSince = 0L
        val context = appContext ?: return
        val token = AuthStore.get(context).token ?: return
        scope.launch {
            val ok = when (AuthApi.probeSession(token)) {
                is SessionProbe.Valid -> {
                    _offline.value = false
                    true
                }
                is SessionProbe.Rejected -> {
                    _offline.value = false
                    kickOut("账号登录已失效，请重新登录")
                    true
                }
                is SessionProbe.Unreachable -> {
                    _offline.value = true
                    false
                }
            }
            onResult?.invoke(ok)
        }
    }

    /** 登出或离开登录态时调用，取消心跳协程，不留后台请求。 */
    fun stop() {
        job?.cancel()
        job = null
    }

    /** 被踢：停播放与前台服务 → 清会话（AuthGate 自动切回登录页）→ 提示。 */
    private fun kickOut(message: String) {
        val context = appContext
        runCatching { PlayerEngine.stop() }
        if (context != null) {
            runCatching { PlaybackService.stopService(context) }
            AuthStore.get(context).logout()
        }
        AppEvents.toast(message)
        job = null
    }
}
