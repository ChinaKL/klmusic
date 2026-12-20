package com.klmusic.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** 轻量封面加载器：内存 LRU + 磁盘无关，失败由 UI 侧重试 3 次。 */
object CoverLoader {

    private const val MAX_BYTES = 3 * 1024 * 1024

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** 内存缓存上限 64 MB（sizeOf 返回 KB，所以参数是 64 * 1024）。 */
    private const val MEMORY_LIMIT_KB = 64 * 1024

    private val memory = object : LruCache<String, Bitmap>(MEMORY_LIMIT_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun cached(url: String): Bitmap? = memory.get(url)

    /** 清空整份内存缓存：只在 App 进程启动时调用一次，之后加载过的图一直留到进程结束。 */
    fun clearAll() {
        runCatching { memory.evictAll() }
    }

    /** 丢弃某个地址（含带版本参数的变体）的内存缓存；同一地址换图后调用。 */
    fun invalidate(url: String) {
        if (url.isBlank()) return
        runCatching {
            memory.snapshot().keys
                .filter { it == url || it.startsWith("$url?") || it.startsWith("$url&") }
                .forEach { memory.remove(it) }
        }
    }

    /** 单次下载；走服务器中转（若已启用）失败时自动回落到原始地址。 */
    private fun fetch(requestUrl: String): ByteArray? = runCatching {
        val request = Request.Builder()
            .url(requestUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > MAX_BYTES) return null
            body.bytes()
        }
    }.getOrNull()

    fun load(url: String, targetPx: Int = 320): Bitmap? {
        memory.get(url)?.let { return it }
        val proxied = CdnProxy.img(url)
        var bytes = fetch(proxied ?: url)
        if (bytes == null && proxied != null) bytes = fetch(url)
        if (bytes == null) return null

        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val width = options.outWidth.takeIf { it > 0 } ?: return null
        var sample = 1
        while (width / sample > targetPx * 2) sample *= 2
        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            })
        }.getOrNull() ?: return null
        memory.put(url, bitmap)
        return bitmap
    }
}
