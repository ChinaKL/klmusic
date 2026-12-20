package com.klmusic.app.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.mutableStateOf
import com.klmusic.app.data.AudioQuality
import com.klmusic.app.data.AuthStore
import com.klmusic.app.data.PlaybackResolver
import com.klmusic.app.data.Song
import com.klmusic.app.ui.components.AppEvents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

enum class RepeatMode { OFF, ONE, ALL }

data class PlayerState(
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    val current: Song? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val error: String? = null,
    val retryAttempt: Int = 0,
    val sourceName: String? = null,
    val previewOnly: Boolean = false
) {
    val progress: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

/**
 * 播放引擎：MediaPlayer + 2 秒看门狗重试。
 * 点击歌曲后若 2 秒内没有真正开始播放，就重新拉取播放地址，最多 3 次，3 次后提示用户。
 */
object PlayerEngine {

    private const val START_TIMEOUT_MS = 2000L
    private const val MAX_ATTEMPTS = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var context: Context? = null
    private var ticker: Job? = null
    private var playJob: Job? = null
    private var lastError: String? = null
    private var sessionWatch: Job? = null

    var qualityProvider: () -> AudioQuality = { AudioQuality.STANDARD }

    fun attach(context: Context) {
        this.context = context.applicationContext
        // 提前初始化本地会话，播放前要用它判断是否已登录
        AuthStore.get(this.context!!)
        if (sessionWatch == null) {
            sessionWatch = scope.launch {
                AuthStore.session.collect { session ->
                    // 登出 / 被踢：立刻停播并撤掉通知栏控件，防止未登录状态仍有后台播放
                    if (session?.token.isNullOrBlank()) {
                        if (player != null || _state.value.isPlaying || _state.value.current != null) {
                            stop()
                        } else {
                            context.applicationContext.let { ctx ->
                                runCatching { PlaybackService.stopService(ctx) }
                            }
                        }
                    }
                }
            }
        }
    }

    /** 当前是否已登录；未初始化 Context 时按未登录处理（宁可拒绝播放）。 */
    private fun loggedIn(): Boolean = context?.let { AuthStore.get(it).isLoggedIn } ?: false

    /**
     * 播放入口统一守卫：未登录直接拒绝并提示，同时把播放器音量压到 0 兜底，
     * 登录后（下一次合法播放）恢复音量。
     */
    private fun requireLogin(): Boolean {
        if (loggedIn()) {
            runCatching { player?.setVolume(1f, 1f) }
            return true
        }
        runCatching { player?.setVolume(0f, 0f) }
        AppEvents.toast("请先登录后再播放")
        return false
    }

    // ------------------------------------------------------------ 队列

    fun playList(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        if (!requireLogin()) return
        _state.update { it.copy(queue = songs, index = startIndex.coerceIn(0, songs.lastIndex), current = songs[startIndex.coerceIn(0, songs.lastIndex)]) }
        scope.launch { startCurrent() }
    }

    fun playSong(song: Song, contextQueue: List<Song>? = null) {
        val queue = contextQueue?.takeIf { it.any { s -> s.rid == song.rid } } ?: listOf(song)
        val index = queue.indexOfFirst { it.rid == song.rid }.coerceAtLeast(0)
        playList(queue, index)
    }

    fun toggle() {
        if (!requireLogin()) return
        val mp = player
        val current = _state.value
        if (mp == null) {
            if (current.queue.isNotEmpty()) scope.launch { startCurrent() }
            return
        }
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                _state.update { it.copy(isPlaying = false) }
                stopTicker()
            } else {
                mp.start()
                _state.update { it.copy(isPlaying = true) }
                startTicker()
            }
        }
    }

    fun next(auto: Boolean = false) {
        if (!requireLogin()) return
        val current = _state.value
        if (current.queue.isEmpty()) return
        val nextIndex = when {
            auto && current.repeatMode == RepeatMode.ONE -> current.index
            current.shuffle -> randomIndex(current.queue.size, current.index)
            current.index + 1 <= current.queue.lastIndex -> current.index + 1
            current.repeatMode == RepeatMode.ALL -> 0
            else -> -1
        }
        if (nextIndex < 0) {
            stop()
            return
        }
        _state.update { it.copy(index = nextIndex, current = current.queue[nextIndex]) }
        scope.launch { startCurrent() }
    }

    fun previous() {
        if (!requireLogin()) return
        val current = _state.value
        if (current.queue.isEmpty()) return
        val prevIndex = when {
            current.index - 1 >= 0 -> current.index - 1
            current.repeatMode == RepeatMode.ALL -> current.queue.lastIndex
            else -> 0
        }
        _state.update { it.copy(index = prevIndex, current = current.queue[prevIndex]) }
        scope.launch { startCurrent() }
    }

    fun seekTo(positionMs: Long) {
        val mp = player ?: return
        runCatching { mp.seekTo(positionMs.toInt()) }
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun setRepeatMode(mode: RepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        setRepeatMode(next)
    }

    fun toggleShuffle() {
        _state.update { it.copy(shuffle = !it.shuffle) }
    }

    fun stop() {
        playJob?.cancel()
        stopTicker()
        runCatching { player?.reset(); player?.release() }
        player = null
        _state.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L, durationMs = 0L) }
        context?.let { PlaybackService.stopService(it) }
    }

    fun lastErrorText(): String? = lastError

    // ------------------------------------------------------------ 内部

    private suspend fun startCurrent() {
        if (!loggedIn()) {
            stop()
            return
        }
        val current = _state.value
        val song = current.current ?: return
        playJob?.cancel()
        stopTicker()
        runCatching { player?.reset(); player?.release() }
        player = null
        _state.update { it.copy(isPlaying = false, isBuffering = true, positionMs = 0L, durationMs = 0L, error = null, retryAttempt = 0) }

        context?.let { PlaybackService.start(it) }

        val quality = qualityProvider()
        var attempt = 0
        var previewNotified = false
        while (attempt < MAX_ATTEMPTS) {
            attempt += 1
            _state.update { it.copy(retryAttempt = attempt) }
            val source = runCatching {
                PlaybackResolver.resolve(song, quality, forceRefresh = attempt > 1)
            }.getOrNull()
            if (source != null) {
                if (source.isPreview && !previewNotified) {
                    previewNotified = true
                    AppEvents.toast("《${song.title}》受版权限制，仅能试听片段")
                }
                _state.update { it.copy(sourceName = source.source, previewOnly = source.isPreview) }
                val started = runCatching { prepareAndStart(source.url) }.getOrDefault(false)
                if (started) {
                    _state.update { it.copy(isBuffering = false, isPlaying = true, retryAttempt = attempt) }
                    context?.let { ctx -> runCatching { com.klmusic.app.data.PlayHistory.get(ctx).record(song) } }
                    startTicker()
                    return
                }
                if (attempt < MAX_ATTEMPTS) delay(250)
            } else {
                if (attempt < MAX_ATTEMPTS) delay(300)
            }
        }
        lastError = "歌曲无法播放"
        _state.update { it.copy(isBuffering = false, isPlaying = false, error = "歌曲无法播放") }
        AppEvents.toast("《${song.title}》无法播放，已重试 3 次")
    }

    /** 准备好并确认真的出声，超时返回 false。 */
    private suspend fun prepareAndStart(url: String): Boolean {
        val mp = MediaPlayer()
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        // 未登录时强制静音（兜底：正常入口已被 requireLogin 拦住）
        val audible = loggedIn()
        mp.setVolume(if (audible) 1f else 0f, if (audible) 1f else 0f)
        val prepared = CompletableDeferred<Boolean>()
        mp.setOnPreparedListener { p ->
            runCatching { p.start() }
            prepared.complete(true)
        }
        mp.setOnErrorListener { _, _, _ ->
            prepared.complete(false)
            true
        }
        mp.setOnCompletionListener { completion ->
            scope.launch {
                if (_state.value.repeatMode == RepeatMode.ONE) {
                    runCatching { completion.seekTo(0); completion.start() }
                    _state.update { it.copy(isPlaying = true) }
                } else {
                    next(auto = true)
                }
            }
        }

        player = mp
        return try {
            mp.setDataSource(url)
            mp.prepareAsync()
            val ok = withTimeoutOrNull(START_TIMEOUT_MS) { prepared.await() } ?: false
            if (!ok) {
                releaseCurrent(mp)
                return false
            }
            // 确认音频真的开始推进（部分链接会一直缓冲）
            val playing = withTimeoutOrNull(START_TIMEOUT_MS) {
                while (player === mp) {
                    val state = runCatching {
                        mp.isPlaying || mp.currentPosition > 0
                    }.getOrDefault(false)
                    if (state) return@withTimeoutOrNull true
                    delay(50)
                }
                false
            } ?: false
            if (!playing) {
                releaseCurrent(mp)
                return false
            }
            _state.update {
                it.copy(
                    durationMs = runCatching { mp.duration.toLong() }.getOrDefault(0L),
                    isBuffering = false,
                    isPlaying = true
                )
            }
            true
        } catch (t: Throwable) {
            releaseCurrent(mp)
            false
        }
    }

    private fun releaseCurrent(target: MediaPlayer) {
        runCatching { target.reset(); target.release() }
        if (player === target) player = null
    }

    private fun startTicker() {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                val mp = player ?: break
                val position = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                val duration = runCatching { mp.duration.toLong() }.getOrDefault(0L)
                _state.update {
                    it.copy(
                        positionMs = position,
                        durationMs = if (duration > 0) duration else it.durationMs,
                        isPlaying = runCatching { mp.isPlaying }.getOrDefault(it.isPlaying)
                    )
                }
                delay(500L)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun randomIndex(size: Int, current: Int): Int {
        if (size <= 1) return current
        var next = current
        repeat(6) {
            val candidate = Random.nextInt(size)
            if (candidate != current) return candidate
        }
        next = (current + 1) % size
        return next
    }
}
