package com.klmusic.app.data

import java.util.concurrent.ConcurrentHashMap

/**
 * 连点保护：同一个 key 在 [WINDOW_MS] 内只放行一次。
 *
 * 用于设置页那些“点一下就会发请求/改状态”的行（备份、恢复、换头像、切主题、切音质等），
 * 避免用户手抖连点造成重复上传、重复请求或状态来回跳。
 */
object ClickGuard {

    private const val WINDOW_MS = 700L
    private val lastAt = ConcurrentHashMap<String, Long>()

    fun allow(key: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastAt[key] ?: 0L
        if (now - prev < WINDOW_MS) return false
        lastAt[key] = now
        return true
    }
}
