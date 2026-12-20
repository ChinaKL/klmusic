package com.klmusic.app.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import com.klmusic.app.data.AudioQuality
import com.klmusic.app.data.DownloadRecord
import com.klmusic.app.data.DownloadStatus
import com.klmusic.app.data.PlaybackResolver
import com.klmusic.app.data.LibraryRepo
import com.klmusic.app.data.Song
import com.klmusic.app.ui.components.AppEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 下载管理：解析地址 → 流式写盘 → 完成可打开系统音乐播放器。 */
class DownloadManager private constructor(
    private val context: Context,
    private val library: LibraryRepo
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val canceled = mutableSetOf<String>()
    private val running = mutableSetOf<String>()

    private fun musicDir(): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        val target = File(dir, "KLMusic")
        if (!target.exists()) target.mkdirs()
        return target
    }

    fun start(song: Song, quality: AudioQuality) {
        if (running.contains(song.rid)) {
            AppEvents.toast("该歌曲正在下载")
            return
        }
        running.add(song.rid)
        canceled.remove(song.rid)
        library.upsertDownload(
            DownloadRecord(
                rid = song.rid,
                title = song.title,
                artist = song.artist,
                coverUrl = song.coverUrl,
                quality = quality.label,
                status = DownloadStatus.RUNNING,
                progress = 0f
            )
        )
        scope.launch { downloadInternal(song, quality) }
    }

    fun cancel(rid: String) {
        canceled.add(rid)
        running.remove(rid)
        library.updateDownload(rid) { it.copy(status = DownloadStatus.CANCELED, progress = 0f) }
    }

    fun remove(rid: String) {
        canceled.add(rid)
        running.remove(rid)
        library.removeDownload(rid)
    }

    fun retry(record: DownloadRecord) {
        val song = Song(
            rid = record.rid,
            title = record.title,
            artist = record.artist,
            coverUrl = record.coverUrl,
            album = "",
            durationSec = 0
        )
        start(song, AudioQuality.fromLabel(record.quality))
    }

    fun open(record: DownloadRecord): Boolean {
        val path = record.filePath
        if (path.isBlank() || !File(path).exists()) {
            AppEvents.toast("文件不存在，可能已被删除")
            return false
        }
        val uri: Uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(path))
        }.getOrNull() ?: return false

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "audio/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(Intent.createChooser(intent, "选择音乐播放器").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrElse {
                AppEvents.toast("没有找到可用的音乐播放器")
                false
            }
        }
    }

    private suspend fun downloadInternal(song: Song, quality: AudioQuality) {
        val rid = song.rid
        try {
            val source = PlaybackResolver.resolve(song, quality, forceRefresh = true)
            val url = source?.url
            if (url.isNullOrBlank()) {
                fail(rid, "获取下载地址失败")
                return
            }
            val ext = when {
                url.contains(".flac") -> "flac"
                url.contains(".aac") -> "aac"
                url.contains(".mp3") -> "mp3"
                source.mime.contains("flac") -> "flac"
                source.mime.contains("mp4") || source.mime.contains("m4a") || source.mime.contains("aac") -> "m4a"
                else -> quality.ext
            }
            val fileName = sanitize("${song.artist} - ${song.title}.$ext")
            val target = File(musicDir(), fileName)
            val temp = File(musicDir(), "$fileName.part")

            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    fail(rid, "下载失败（HTTP ${response.code}）")
                    return
                }
                val body = response.body ?: run {
                    fail(rid, "下载失败（空响应）")
                    return
                }
                val total = body.contentLength()
                var received = 0L
                var lastEmit = 0L
                temp.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (canceled.contains(rid)) {
                                runCatching { temp.delete() }
                                return
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            received += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 250) {
                                lastEmit = now
                                library.updateDownload(rid) {
                                    it.copy(
                                        receivedBytes = received,
                                        totalBytes = if (total > 0) total else received,
                                        progress = if (total > 0) received.toFloat() / total else 0.5f
                                    )
                                }
                            }
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    fail(rid, "保存文件失败")
                    return
                }
                library.updateDownload(rid) {
                    it.copy(
                        status = DownloadStatus.DONE,
                        progress = 1f,
                        filePath = target.absolutePath,
                        totalBytes = if (total > 0) total else received
                    )
                }
                val preview = source?.isPreview == true
                if (preview || (song.durationSec > 60 && received < 400_000L)) {
                    AppEvents.toast("《${song.title}》仅能下载试听片段（版权限制）")
                } else {
                    AppEvents.toast("《${song.title}》下载完成")
                }
            }
        } catch (t: Throwable) {
            if (canceled.contains(rid)) {
                library.updateDownload(rid) { it.copy(status = DownloadStatus.CANCELED) }
            } else {
                fail(rid, t.message ?: "下载出错")
            }
        } finally {
            running.remove(rid)
            canceled.remove(rid)
        }
    }

    private fun fail(rid: String, message: String) {
        library.updateDownload(rid) { it.copy(status = DownloadStatus.FAILED, error = message) }
        AppEvents.toast(message)
    }

    private fun sanitize(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").take(120)
    }

    companion object {
        @Volatile
        private var instance: DownloadManager? = null

        fun get(context: Context): DownloadManager = instance ?: synchronized(this) {
            instance ?: DownloadManager(context.applicationContext, LibraryRepo.get(context)).also { instance = it }
        }
    }
}
