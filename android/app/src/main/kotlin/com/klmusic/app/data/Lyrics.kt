package com.klmusic.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LyricLine(val timeMs: Long, val text: String)

/**
* 歌词：优先网易云，失败再用酷狗歌词库。
* 匹配必须歌名+歌手同时过关，否则宁可无歌词也不串歌。
*/
object LyricsApi {

private val client = OkHttpClient.Builder()
.connectTimeout(8, TimeUnit.SECONDS)
.readTimeout(12, TimeUnit.SECONDS)
.retryOnConnectionFailure(true)
.build()

private const val UA =
"Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

private fun get(url: String): String? = runCatching {
val request = Request.Builder().url(url).header("User-Agent", UA).build()
client.newCall(request).execute().use { response ->
if (!response.isSuccessful) null else response.body?.string()
}
}.getOrNull()

suspend fun load(song: Song): List<LyricLine> = withContext(Dispatchers.IO) {
neteaseLyrics(song).takeIf { it.isNotEmpty()}
?: kugouLyrics(song).takeIf { it.isNotEmpty()}
?: emptyList()
}

/** 归一化：去括号后缀（Live/伴奏/feat 等）、标点、空格，转小写。 */
private fun norm(s: String): String = s.lowercase()
.replace(Regex("[\\(（\\[]"), "")
.replace(Regex("[\\s\\p{Punct}·・\\-—_']"), "")

/** 歌手拆分：合唱分隔符拆开逐个比。 */
private fun artists(s: String): List<String> =
s.split(Regex("[/、,&+]| feat\\.? | ft\\.? ", RegexOption.IGNORE_CASE))
.map { norm(it)}.filter { it.isNotEmpty()}

/**
* 打分：歌名完全一致 60，互相包含 35；歌手任一完全一致 40，互相包含 20。
* 总分 >= 80 才接受（歌名一致+歌手包含，或歌名包含+歌手一致以上）。
*/
private fun score(song: Song, candTitle: String, candArtist: String): Int {
val t = norm(song.title); val ct = norm(candTitle)
if (t.isEmpty() || ct.isEmpty()) return 0
var s = when {
t == ct -> 60
t.contains(ct) || ct.contains(t) -> 35
else -> return 0
}
val mine = artists(song.artist); val theirs = artists(candArtist)
if (mine.isEmpty() || theirs.isEmpty()) return s
s += when {
mine.any { m -> theirs.any { it == m}} -> 40
mine.any { m -> theirs.any { it.contains(m) || m.contains(it)}} -> 20
else -> 0
}
return s
}

private fun neteaseLyrics(song: Song): List<LyricLine> {
val keyword = "${song.title} ${song.artist}".trim()
val matches = runCatching { NeteaseApi.search(keyword, 10)}.getOrDefault(emptyList())
val best = matches
.map { it to score(song, it.title, it.artist)}
.filter { it.second >= 80}
.maxByOrNull { it.second}?.first?: return emptyList()
val lrc = runCatching { NeteaseApi.lyric(best.id)}.getOrNull()?: return emptyList()
return parseLrc(lrc)
}

private fun kugouLyrics(song: Song): List<LyricLine> {
val keyword = java.net.URLEncoder.encode("${song.title} ${song.artist}".trim(), "UTF-8")
val searchText = get("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$keyword")?: return emptyList()
val searchJson = runCatching { JSONObject(searchText)}.getOrNull()?: return emptyList()
val candidates = searchJson.optJSONArray("candidates")?: return emptyList()
var best: JSONObject? = null
var bestScore = 79
for (i in 0 until candidates.length()) {
val c = candidates.optJSONObject(i)?: continue
val sc = score(song, c.optString("song"), c.optString("singer"))
if (sc > bestScore) { bestScore = sc; best = c}
}
val chosen = best?: return emptyList()
val id = chosen.optString("id")
val accessKey = chosen.optString("accesskey")
if (id.isBlank() || accessKey.isBlank()) return emptyList()
val downloadText = get(
"https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=lrc&charset=utf8"
)?: return emptyList()
val downloadJson = runCatching { JSONObject(downloadText)}.getOrNull()?: return emptyList()
val encoded = downloadJson.optString("content")
if (encoded.isBlank()) return emptyList()
val raw = runCatching {
String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8)
}.getOrNull()?: return emptyList()
return parseLrc(raw)
}

private fun parseLrc(raw: String): List<LyricLine> {
val regex = Regex("\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
val result = ArrayList<LyricLine>()
raw.lineSequence().forEach { line ->
val matches = regex.findAll(line).toList()
if (matches.isEmpty()) return@forEach
val content = line.substring(matches.last().range.last + 1).trim()
if (content.isEmpty()) return@forEach
matches.forEach { match ->
val minute = match.groupValues[1].toLongOrNull()?: return@forEach
val second = match.groupValues[2].toLongOrNull()?: return@forEach
val fraction = match.groupValues[3]
val millis = when (fraction.length) {
0 -> 0L
1 -> fraction.toLong() * 100
2 -> fraction.toLong() * 10
else -> fraction.take(3).toLong()
}
result.add(LyricLine(minute * 60_000 + second * 1000 + millis, content))
}
}
return result.sortedBy { it.timeMs}
}
}
