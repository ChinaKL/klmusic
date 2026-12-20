package com.klmusic.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App 是否在前台（有界面可见）。
 *
 * 用途：服务器可达性只在前台判定。后台播放时系统可能掐断网络，
 * 那时不能把主界面换成“服务器无法连接”，否则用户听歌会被莫名中断。
 */
object AppForeground {

    private val _active = MutableStateFlow(true)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    fun set(value: Boolean) {
        _active.value = value
    }
}
