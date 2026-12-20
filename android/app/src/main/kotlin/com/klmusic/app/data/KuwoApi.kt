package com.klmusic.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 酷我音乐公开接口封装：
 *  - 搜索：search.kuwo.cn/r.s
 *  - 播放 / 下载地址：antiserver.kuwo.cn/anti.s
 *  - 推荐歌单：wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList
 *  - 歌单详情：nplserver.kuwo.cn/pl.svc
 *  - 热歌榜（用于热搜词）：wapi.kuwo.cn/api/www/bang/bang/musicList
 */
object KuwoApi {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private suspend fun fetch(url: String, referer: String? = null): String? = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(url).header("User-Agent", UA)
            if (referer != null) builder.header("Referer", referer)
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        }.getOrNull()
    }

    private suspend fun fetchJson(url: String, referer: String? = null): JSONObject? {
        val text = fetch(url, referer)?.trim() ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    // ---------------------------------------------------------------- 搜索

    suspend fun search(keyword: String, rn: Int = 50, pn: Int = 0): SongPage? {
        val encoded = java.net.URLEncoder.encode(keyword, "UTF-8")
        val url = "https://search.kuwo.cn/r.s?client=kt&pn=$pn&rn=$rn&all=$encoded" +
            "&vipver=1&ft=music&encoding=utf8&rformat=json&mobi=1"
        val json = fetchJson(url) ?: return null
        val list = json.optJSONArray("abslist") ?: JSONArray()
        val songs = ArrayList<Song>(list.length())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            songs.add(songFromSearch(item))
        }
        return SongPage(songs, json.optString("TOTAL").toIntOrNull() ?: songs.size)
    }

    private fun songFromSearch(item: JSONObject): Song {
        var rid = item.optString("MUSICRID").trim()
        if (rid.startsWith("MUSIC_")) rid = rid.removePrefix("MUSIC_")
        if (rid.isBlank()) rid = item.optString("DC_TARGETID")
        val title = clean(item.optString("SONGNAME").ifBlank { item.optString("NAME") })
        val artist = clean(item.optString("ARTIST").ifBlank { item.optString("FARTIST") })
        val album = clean(item.optString("ALBUM"))
        val duration = item.optString("DURATION").toIntOrNull() ?: 0
        val pic = item.optString("web_albumpic_short").trim().takeIf { it.isNotEmpty() }
            ?.let { "https://img1.kuwo.cn/star/albumcover/$it" }
        return Song(
            rid = rid,
            title = title,
            artist = artist,
            album = album,
            durationSec = duration,
            coverUrl = pic,
            qualities = parseQualities(item.optString("MINFO")),
            incomplete = title.isBlank() || artist.isBlank()
        )
    }

    private fun clean(text: String): String {
        return text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("<[^>]*>"), "")
            .trim()
    }

    private fun parseQualities(minfo: String): List<String> {
        if (minfo.isBlank()) return emptyList()
        val result = ArrayList<String>(3)
        if (minfo.contains("format:flac")) result.add("flac")
        if (minfo.contains("format:mp3")) result.add("mp3")
        if (minfo.contains("format:aac")) result.add("aac")
        return result
    }

    // -------------------------------------------------------- 播放 / 下载地址

    suspend fun resolveUrl(song: Song, quality: AudioQuality): String? {
        val rid = song.rid.ifBlank { return null }
        val formats = when (quality) {
            AudioQuality.SMOOTH -> listOf("aac", "mp3")
            AudioQuality.STANDARD -> listOf("mp3")
            AudioQuality.LOSSLESS -> listOf("flac", "mp3")
        }
        val hosts = listOf("mobi.kuwo.cn", "nmobi.kuwo.cn")
        // 与「只音」同款接口：mobi.s?type=convert_url_with_sign（明文参数，无需登录、无需验证码）
        for (host in hosts) {
            for (format in formats) {
                val url = "http://$host/mobi.s?type=convert_url_with_sign" +
                    "&source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk&user=0" +
                    "&br=${quality.apiKey}&format=$format&rid=$rid"
                val text = fetch(url) ?: continue
                extractUrl(text)?.let { return it }
            }
        }
        return null
    }

    private fun extractUrl(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("http")) return trimmed
        val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        val direct = json.optString("url").trim()
        if (direct.startsWith("http")) return direct
        val data = json.optJSONObject("data")
        val nested = data?.optString("url")?.trim().orEmpty()
        return nested.takeIf { it.startsWith("http") }
    }

    // ---------------------------------------------------------------- 推荐歌单

    suspend fun recommendPlaylists(order: String = "hot", rn: Int = 30): List<Playlist> {
        val urls = listOf(
            "http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?pn=1&rn=$rn&order=$order",
            "https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?pn=1&rn=$rn&order=$order"
        )
        for (url in urls) {
            val json = fetchJson(url) ?: continue
            val inner = json.optJSONObject("data")?.optJSONArray("data")
                ?: json.optJSONArray("data")
                ?: continue
            val list = ArrayList<Playlist>(inner.length())
            for (i in 0 until inner.length()) {
                val item = inner.optJSONObject(i) ?: continue
                val id = item.optString("id").ifBlank { item.optString("pid") }
                if (id.isBlank()) continue
                list.add(
                    Playlist(
                        id = id,
                        name = clean(item.optString("name")).ifBlank { "推荐歌单" },
                        cover = item.optString("img").ifBlank { null },
                        desc = item.optString("info").ifBlank { null },
                        songCount = item.optString("total").toIntOrNull() ?: 0,
                        playCount = item.optString("listencnt").toLongOrNull() ?: 0L,
                        creator = item.optString("uname").ifBlank { null }
                    )
                )
            }
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    // ---------------------------------------------------------------- 歌单详情

    suspend fun playlistDetail(pid: String, rn: Int = 300): Playlist? {
        val url = "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=$pid&pn=0&rn=$rn" +
            "&encode=utf8&vipver=1&keyset=pl2012"
        val json = fetchJson(url) ?: return null
        val arr = json.optJSONArray("musiclist") ?: JSONArray()
        val songs = ArrayList<Song>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rid = item.optString("id").ifBlank { item.optString("rid") }
            if (rid.isBlank()) continue
            val pic = item.optString("albumpic").trim().takeIf { it.isNotEmpty() }
                ?.let { if (it.startsWith("http")) it else "https://img1.kuwo.cn/star/albumcover/$it" }
            songs.add(
                Song(
                    rid = rid,
                    title = clean(item.optString("name").ifBlank { item.optString("songName") }),
                    artist = clean(item.optString("artist")),
                    album = clean(item.optString("album")),
                    durationSec = item.optString("duration").toIntOrNull() ?: 0,
                    coverUrl = pic
                )
            )
        }
        return Playlist(
            id = json.optString("id").ifBlank { pid },
            name = clean(json.optString("title")).ifBlank { "歌单" },
            cover = json.optString("pic").ifBlank { songs.firstOrNull()?.coverUrl },
            desc = clean(json.optString("info")).replace(Regex("\\s+"), " ").ifBlank { null },
            songCount = json.optString("total").toIntOrNull() ?: songs.size,
            playCount = json.optString("playnum").toLongOrNull() ?: 0L,
            creator = json.optString("uname").trim()
                .takeIf { it.isNotBlank() && !it.matches(Regex("(?i)^kw\\d+$")) },
            songs = songs
        )
    }

    // ---------------------------------------------------------------- 热歌榜 / 热搜

    suspend fun hotSongs(rn: Int = 20): List<Song> {
        val urls = listOf(
            "http://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=16&pn=1&rn=$rn",
            "https://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=16&pn=1&rn=$rn"
        )
        for (url in urls) {
            val json = fetchJson(url) ?: continue
            val arr = json.optJSONObject("data")?.optJSONArray("musicList") ?: continue
            val list = ArrayList<Song>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                var rid = item.optString("musicrid")
                if (rid.startsWith("MUSIC_")) rid = rid.removePrefix("MUSIC_")
                if (rid.isBlank()) rid = item.optString("rid")
                if (rid.isBlank()) continue
                list.add(
                    Song(
                        rid = rid,
                        title = clean(item.optString("name")),
                        artist = clean(item.optString("artist")),
                        album = clean(item.optString("album")),
                        durationSec = item.optString("duration").toIntOrNull() ?: 0,
                        coverUrl = item.optString("pic").ifBlank { item.optString("albumpic") }.ifBlank { null }
                    )
                )
            }
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    /** 热搜词：优先取热歌榜歌名，取不到时用内置热门词。 */
    suspend fun hotKeywords(): List<String> {
        val songs = hotSongs(16)
        val cleaned = songs.map { cleanKeyword(it.title) }.filter { it.length in 2..18 }.distinct()
        if (cleaned.size >= 6) return cleaned.take(12)
        val fallback = listOf(
            "晴天", "孤勇者", "稻香", "起风了", "夜曲", "七里香", "演员", "光年之外",
            "说好的幸福呢", "后来", "平凡之路", "小幸运"
        )
        return (cleaned + fallback).distinct().take(12)
    }

    private fun cleanKeyword(title: String): String {
        var text = title
        text = text.replace(Regex("[（(][^）)]*[）)]"), "")
        text = text.substringBefore("-《").substringBefore(" - ")
        return text.trim()
    }
}
