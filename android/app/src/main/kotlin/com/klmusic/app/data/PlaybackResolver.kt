package com.klmusic.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class PlaybackSource(
    val url: String,
    val source: String,
    val totalBytes: Long,
    val mime: String = "",
    val isPreview: Boolean = false,
    val ext: String = "mp3"
)

/**
 * 多音源播放地址解析：酷我 → 网易云 → 酷狗，全部走公开接口，无需登录、无需验证码。
 * 每个候选地址都会用 Range 请求校验：必须是音频且体积合理，避免拿到 HTML 报错页（例如「请下载酷我 APP」）。
 * 优先返回完整音频；全都只有试听片段时返回体积最大的那个，并标记 isPreview。
 */
object PlaybackResolver {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private data class CacheEntry(val source: PlaybackSource, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    suspend fun resolve(
        song: Song,
        quality: AudioQuality,
        forceRefresh: Boolean = false
    ): PlaybackSource? = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            val hit = cache[song.key]
            if (hit != null && hit.expiresAt > System.currentTimeMillis() && !hit.source.isPreview) {
                return@withContext hit.source
            }
        }

        // 1. 酷我（原始音源，通常最快）
        val kuwoUrl = runCatching { KuwoApi.resolveUrl(song, quality) }.getOrNull()
        var bestPreview: PlaybackSource? = null
        if (kuwoUrl != null) {
            val probed = probe(kuwoUrl, song.durationSec, "酷我")
            if (probed != null) {
                if (!probed.isPreview) return@withContext remember(song, probed)
                bestPreview = probed
            }
        }

        // 2. 网易云：按得分取前几个候选，逐个校验，命中完整音频就返回
        val neteaseMatches = rankedMatches(song, NeteaseApi.search("${song.title} ${song.artist}".trim())) {
            Triple(it.title, it.artist, it.durationMs / 1000)
        }
        for (match in neteaseMatches.take(3)) {
            val url = runCatching { NeteaseApi.playUrl(match.id) }.getOrNull() ?: continue
            val probed = probe(url, song.durationSec, "网易云") ?: continue
            if (!probed.isPreview) return@withContext remember(song, probed)
            if (bestPreview == null || probed.totalBytes > bestPreview.totalBytes) bestPreview = probed
        }

        // 3. 酷狗：补充音源
        val kugouMatches = rankedMatches(song, KugouApi.search("${song.title} ${song.artist}".trim())) {
            Triple(it.title, it.artist, it.durationSec.toLong())
        }
        for (match in kugouMatches.take(2)) {
            val url = runCatching { KugouApi.playUrl(match.hash) }.getOrNull() ?: continue
            val probed = probe(url, song.durationSec, "酷狗") ?: continue
            if (!probed.isPreview) return@withContext remember(song, probed)
            if (bestPreview == null || probed.totalBytes > bestPreview.totalBytes) bestPreview = probed
        }

        bestPreview?.let {
            cache[song.key] = CacheEntry(it, System.currentTimeMillis() + 60_000)
        }
        bestPreview
    }

    fun cachedSource(song: Song): PlaybackSource? {
        val hit = cache[song.key] ?: return null
        return hit.source.takeIf { hit.expiresAt > System.currentTimeMillis() }
    }

    private fun remember(song: Song, source: PlaybackSource): PlaybackSource {
        cache[song.key] = CacheEntry(source, System.currentTimeMillis() + 5 * 60_000)
        return source
    }

    private data class ScoredMatch<T>(val match: T, val score: Double)

    private fun <T> rankedMatches(
        song: Song,
        list: List<T>,
        fields: (T) -> Triple<String, String, Long>
    ): List<T> {
        if (list.isEmpty()) return emptyList()
        val targetTitle = normalize(song.title)
        val targetArtist = normalize(song.artist)
        return list.map { item ->
            val (title, artist, duration) = fields(item)
            var score = 0.0
            val candidateTitle = normalize(title)
            score += when {
                candidateTitle == targetTitle -> 3.0
                candidateTitle.isNotEmpty() && targetTitle.isNotEmpty() &&
                    (candidateTitle.contains(targetTitle) || targetTitle.contains(candidateTitle)) -> 2.0
                else -> 0.0
            }
            val candidateArtist = normalize(artist)
            if (targetArtist.isNotEmpty() && candidateArtist.isNotEmpty()) {
                score += when {
                    candidateArtist == targetArtist -> 1.0
                    candidateArtist.contains(targetArtist) || targetArtist.contains(candidateArtist) -> 0.6
                    else -> 0.0
                }
            }
            if (song.durationSec > 0 && duration > 0 &&
                kotlin.math.abs(duration - song.durationSec) <= 6
            ) {
                score += 0.6
            }
            ScoredMatch(item, score)
        }.filter { it.score >= 2.0 }
            .sortedByDescending { it.score }
            .map { it.match }
    }

    private fun normalize(text: String): String {
        var value = text.lowercase()
        value = value.replace(Regex("[（(\\[【<][^）)\\]】>]*[）)\\]】>]"), "")
        value = value.replace(Regex("(feat|ft)\\..*"), "")
        value = value.replace(Regex("[\\s\\-_/、,，.。!！?？'\"·]+"), "")
        return value.trim()
    }

    /** 用 Range 请求校验：真正的音频才返回。 */
    private fun probe(url: String, durationSec: Int, source: String): PlaybackSource? {
        if (!url.startsWith("http")) return null
        // 服务器装了 cache_ext 就走中转缓存（支持 Range），否则保持直连
        val proxied = CdnProxy.audio(url) ?: url
        return runCatching {
            val request = Request.Builder()
                .url(proxied)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36")
                .header("Range", "bytes=0-1023")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val mime = response.header("Content-Type").orEmpty().lowercase()
                if (mime.startsWith("text/") || mime.contains("json") || mime.contains("html")) {
                    return@use null
                }
                val audioLike = mime.contains("audio") || mime.contains("video") ||
                    mime.contains("octet-stream") || mime.isEmpty()
                if (!audioLike) return@use null

                val body = response.body ?: return@use null
                val head = ByteArray(1024)
                val read = body.byteStream().read(head)
                if (read <= 0) return@use null

                val total = parseTotal(response.header("Content-Range"), response.header("Content-Length"))
                if (total in 1..20_000L) return@use null

                val expected = if (durationSec > 0) durationSec.toLong() * 16_000L else 0L
                val preview = expected > 0 && total > 0 && total < expected * 25 / 100
                val ext = when {
                    mime.contains("flac") -> "flac"
                    mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
                    mime.contains("mpeg") -> "mp3"
                    else -> "mp3"
                }

                val finalUrl = response.request.url.toString()
                PlaybackSource(
                    url = if (finalUrl.startsWith("http")) finalUrl else proxied,
                    source = source,
                    totalBytes = total,
                    mime = mime,
                    isPreview = preview,
                    ext = ext
                )
            }
        }.getOrNull()
    }

    private fun parseTotal(contentRange: String?, contentLength: String?): Long {
        if (contentRange != null && contentRange.contains("/")) {
            val part = contentRange.substringAfterLast("/").trim()
            return part.toLongOrNull() ?: 0L
        }
        return contentLength?.trim()?.toLongOrNull() ?: 0L
    }
}
