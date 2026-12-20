package com.klmusic.app.data

import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 网易云音乐公开接口（无需登录、无需验证码）：
 *  - 搜索：music.163.com/api/search/get/web
 *  - 播放：music.163.com/song/media/outer/url（302 到 CDN）
 */
object NeteaseApi {

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val headers = mapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36",
        "Referer" to "https://music.163.com/",
        "Cookie" to "appver=2.0.2"
    )

    private fun request(url: String): okhttp3.Request.Builder {
        val builder = okhttp3.Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder
    }

    private fun get(url: String): String? = runCatching {
        client.newCall(request(url).build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    data class Match(val id: String, val title: String, val artist: String, val durationMs: Long)

    fun search(keyword: String, limit: Int = 8): List<Match> {
        val encoded = java.net.URLEncoder.encode(keyword, "UTF-8")
        val url = "http://music.163.com/api/search/get/web?s=$encoded&type=1&offset=0&limit=$limit"
        val text = get(url) ?: return emptyList()
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val songs = json.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val list = ArrayList<Match>(songs.length())
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val artists = item.optJSONArray("artists")
            val names = ArrayList<String>()
            if (artists != null) {
                for (j in 0 until artists.length()) {
                    artists.optJSONObject(j)?.optString("name")?.let { if (it.isNotBlank()) names.add(it) }
                }
            }
            list.add(
                Match(
                    id = item.optLong("id").toString(),
                    title = item.optString("name"),
                    artist = names.joinToString(" / "),
                    durationMs = item.optLong("duration")
                )
            )
        }
        return list
    }

    /** 歌词（LRC 文本）。 */
    fun lyric(songId: String): String? {
        val text = get("http://music.163.com/api/song/lyric?id=$songId&lv=-1&kv=-1&tv=-1") ?: return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return json.optJSONObject("lrc")?.optString("lyric")?.takeIf { it.isNotBlank() }
    }

    /** 返回可播放的直链（可能只是试听片段，由调用方校验长度）。 */
    fun playUrl(songId: String): String? {
        val url = "http://music.163.com/song/media/outer/url?id=$songId.mp3"
        return runCatching {
            client.newCall(request(url).build()).execute().use { response ->
                if (!response.isSuccessful) null else response.request.url.toString()
            }
        }.getOrNull()
    }
}
