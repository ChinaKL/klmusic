package com.klmusic.app.data

/** 播放 / 下载音质。apiKey 对应酷我 convert 接口的 br 参数。 */
enum class AudioQuality(val apiKey: String, val label: String, val shortLabel: String, val ext: String) {
    SMOOTH("100kaac", "流畅音质 (AAC)", "流畅", "aac"),
    STANDARD("320kmp3", "标准音质 (MP3)", "标准", "mp3"),
    LOSSLESS("2000kflac", "无损音质 (FLAC)", "无损", "flac");

    companion object {
        fun fromName(name: String?): AudioQuality = entries.firstOrNull { it.name == name } ?: STANDARD
        fun fromLabel(label: String?): AudioQuality = entries.firstOrNull { it.label == label } ?: STANDARD
    }
}

data class Song(
    val rid: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Int = 0,
    val coverUrl: String? = null,
    val qualities: List<String> = emptyList(),
    /** 搜索结果里信息不全（缺歌名 / 歌手）时为 true，用于触发重读。 */
    val incomplete: Boolean = false
) {
    val key: String get() = "kw_$rid"
    val subtitle: String
        get() = buildString {
            if (artist.isNotBlank()) append(artist)
            if (album.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(album)
            }
        }
}

data class SongPage(
    val songs: List<Song>,
    val total: Int = 0
)

data class Playlist(
    val id: String,
    val name: String,
    val cover: String? = null,
    val desc: String? = null,
    val songCount: Int = 0,
    val playCount: Long = 0,
    val creator: String? = null,
    val songs: List<Song> = emptyList(),
    val remote: Boolean = true
)

data class LocalPlaylist(
    val id: String,
    val name: String,
    val createdAt: Long,
    val songs: List<Song> = emptyList()
) {
    val cover: String? get() = songs.firstOrNull()?.coverUrl
}

enum class DownloadStatus { QUEUED, RUNNING, DONE, FAILED, CANCELED }

data class DownloadRecord(
    val rid: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val quality: String,
    val filePath: String = "",
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Float = 0f,
    val receivedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val isDone: Boolean get() = status == DownloadStatus.DONE && filePath.isNotBlank()
}
