package com.klmusic.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.klmusic.app.player.PlayerEngine
import com.klmusic.app.ui.KlmApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        PlayerEngine.attach(this)
        com.klmusic.app.data.CdnProxy.warmUp()
        // 每次启动清一次内存图缓存：图片只在启动时重新取，进程内不再自动刷新
        com.klmusic.app.data.CoverLoader.clearAll()
        com.klmusic.app.data.NetworkWatcher.start(
            this,
            onLost = { com.klmusic.app.ui.SessionWatcher.markOfflineNow() },
            onAvailable = { com.klmusic.app.ui.SessionWatcher.retryNow() }
        )
        // 安装完成后清理旧的安装包缓存
        com.klmusic.app.data.UpdateChecker.cleanupOldApks(
            this, com.klmusic.app.BuildConfig.VERSION_CODE
        )
        setContent { com.klmusic.app.ui.skins.SkinRoot { com.klmusic.app.ui.AuthGate() } }
    }

    override fun onStart() {
        super.onStart()
        com.klmusic.app.data.AppForeground.set(true)
        // 回到前台立刻探活一次：后台被断网时不会拦界面，回来要马上给出准确状态
        com.klmusic.app.ui.SessionWatcher.retryNow()
    }

    override fun onStop() {
        com.klmusic.app.data.AppForeground.set(false)
        super.onStop()
    }
}
