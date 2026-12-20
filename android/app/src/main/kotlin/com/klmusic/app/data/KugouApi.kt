package com.klmusic.app.data

import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 酷狗音乐公开接口（无需登录、无需验证码）：
 *  - 搜索：mobilecdn.kugou.com/api/v3/search/song
 *  - 播放：trackercdn.kugou.com/i/v2（hash + md5(hash+"kgcloudv2")）
 */
object KugouApi {

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private fun get(url: String): String? = runCatching {
        val request = okhttp3.Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    data class Match(val hash: String, val title: String, val artist: String, val durationSec: Int, val albumId: String)

    fun search(keyword: String, limit: Int = 8): List<Match> {
        val encoded = java.net.URLEncoder.encode(keyword, "UTF-8")
        val url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=$encoded&page=1&pagesize=$limit"
        val text = get(url) ?: return emptyList()
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val info = json.optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val list = ArrayList<Match>(info.length())
        for (i in 0 until info.length()) {
            val item = info.optJSONObject(i) ?: continue
            val hash = item.optString("hash")
            if (hash.isBlank()) continue
            list.add(
                Match(
                    hash = hash,
                    title = item.optString("songname"),
                    artist = item.optString("singername"),
                    durationSec = item.optString("duration").toIntOrNull() ?: 0,
                    albumId = item.optString("album_id")
                )
            )
        }
        return list
    }

    fun playUrl(hash: String, preferHigh: Boolean = true): String? {
        val key = md5(hash + "kgcloudv2")
        val br = if (preferHigh) "hq" else "128"
        val url = "http://trackercdn.kugou.com/i/v2/?key=$key&hash=$hash&br=$br&appid=1005&pid=2&cmd=25&behavior=play"
        val text = get(url) ?: return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (json.optInt("status") != 1) return null
        val arr = json.optJSONArray("url") ?: return null
        if (arr.length() == 0) return null
        return arr.optString(0).takeIf { it.startsWith("http") }
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
