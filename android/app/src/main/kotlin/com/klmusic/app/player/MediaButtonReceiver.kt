package com.klmusic.app.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.KeyEvent

/** 耳机 / 蓝牙按键：暂停与播放。 */
class MediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
        if (event.action != KeyEvent.ACTION_DOWN) return
        if (event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE &&
            event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY &&
            event.keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE
        ) return
        PlaybackService.send(context, PlaybackService.ACTION_TOGGLE)
    }
}
