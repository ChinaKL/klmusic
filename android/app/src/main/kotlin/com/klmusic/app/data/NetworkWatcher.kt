package com.klmusic.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * 网络连通性监听。
 *
 * 心跳是每 5 秒一次，单靠它判断“服务器不可达”最多要等一个心跳周期，
 * 断网瞬间也可能因为请求还没超时而漏判。这里直接订阅系统网络回调：
 * 一旦失去网络且 App 在前台，立刻进入离线拦截；网络回来立刻探活。
 */
object NetworkWatcher {

    @Volatile
    private var started = false

    fun start(
        context: Context,
        onLost: () -> Unit,
        onAvailable: () -> Unit
    ) {
        if (started) return
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (AppForeground.active.value) onLost()
            }

            override fun onUnavailable() {
                if (AppForeground.active.value) onLost()
            }

            override fun onAvailable(network: Network) {
                onAvailable()
            }
        }
        runCatching { manager.registerNetworkCallback(request, callback) }
            .onSuccess { started = true }
    }
}
