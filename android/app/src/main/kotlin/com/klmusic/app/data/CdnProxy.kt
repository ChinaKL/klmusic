package com.klmusic.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 后台中转开关。
 *
 * 服务器装了 cache_ext 扩展后，封面和音频可以走 `/api/cache/{img,audio}`：
 * 服务端只回源一次、存盘缓存 30 天，手机端重复加载会快很多，也省移动流量。
 *
 * 启动时探测一次 `/api/recommend`：200 才认为扩展在线，否则保持直连，
 * 这样服务器没部署扩展时行为和不改之前完全一致（不会 404 白屏）。
 */
object CdnProxy {

    @Volatile
    private var ready = false

    val enabled: Boolean get() = ready

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** App 启动调用一次；失败就算了，下次启动再探。 */
    fun warmUp() {
        if (ready) return
        scope.launch {
            runCatching {
                val request = Request.Builder()
                    .url("$AUTH_BASE_URL/api/recommend?order=hot")
                    .header("X-App-Key", APP_KEY)
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    // 要求真的拿到非空推荐列表才启用：服务器抓不到源站（比如境外 IP 被酷我拦）时保持直连，
                    // 否则封面/试听会先去撞超时，体验更差
                    val count = runCatching {
                        org.json.JSONObject(text).optJSONArray("playlists")?.length() ?: 0
                    }.getOrDefault(0)
                    ready = response.isSuccessful && count > 0
                }
            }.onFailure { ready = false }
        }
    }

    /** 封面地址：走服务器中转缓存。 */
    fun img(url: String?): String? = wrap(url, "img")

    /** 音频地址：走服务器中转缓存（服务端支持 Range，播放器可拖动进度）。 */
    fun audio(url: String?): String? = wrap(url, "audio")

    private fun wrap(url: String?, kind: String): String? {
        val raw = url?.trim().orEmpty()
        if (!ready || raw.isEmpty()) return url
        if (!raw.startsWith("http", ignoreCase = true)) return url
        if (raw.startsWith(AUTH_BASE_URL, ignoreCase = true)) return url
        return "$AUTH_BASE_URL/api/cache/$kind?u=" + URLEncoder.encode(raw, "UTF-8")
    }
}
