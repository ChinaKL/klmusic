package com.klmusic.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 本地资料库：收藏、自建歌单、搜索历史、下载记录与音质偏好。
 *
 * 按账号隔离：每个账号一份 `files/library_<username>.json`，未登录用 `library_guest.json`。
 * 账号切换时调用 [switchAccount] 重新从对应文件加载，写入前仍做 200ms 防抖。
 */
class LibraryRepo private constructor(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 当前账号键（文件名的一部分）；[GUEST_KEY] 表示未登录。 */
    private var accountKey: String = accountKeyOf(AuthStore.get(context).currentUser?.username)

    private var storeFile: File = fileFor(accountKey)

    private val _favorites = MutableStateFlow<List<Song>>(emptyList())
    val favorites: StateFlow<List<Song>> = _favorites.asStateFlow()

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists: StateFlow<List<LocalPlaylist>> = _playlists.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val downloads: StateFlow<List<DownloadRecord>> = _downloads.asStateFlow()

    private val _playbackQuality = MutableStateFlow(AudioQuality.STANDARD)
    val playbackQuality: StateFlow<AudioQuality> = _playbackQuality.asStateFlow()

    private val _downloadQuality = MutableStateFlow(AudioQuality.STANDARD)
    val downloadQuality: StateFlow<AudioQuality> = _downloadQuality.asStateFlow()

    // 默认皮肤：COUI（ColorOS 17 风格），用户仍可在设置里切回 KLUI
    private val _uiTheme = MutableStateFlow(com.klmusic.app.ui.theme.UiTheme.LIGHT)
    val uiTheme: StateFlow<com.klmusic.app.ui.theme.UiTheme> = _uiTheme.asStateFlow()

    private var saveJob: kotlinx.coroutines.Job? = null

    init {
        migrateLegacyFile()
        load()
    }

    // ------------------------------------------------------------ 账号隔离

    /**
     * 切到 [username] 对应的账号资料（传 null / 空 → guest）。
     *
     * 切换时先把当前账号落盘，再清空内存态并从目标文件重新加载，UI 侧的 StateFlow 会自然刷新。
     * 目标账号文件不存在（首次登录）且有 [token] 时，异步拉一次云端歌单生成该账号的本地文件。
     */
    fun switchAccount(username: String?, token: String? = null) {
        val key = accountKeyOf(username)
        if (key != accountKey) {
            saveJob?.cancel()
            saveNow()
            accountKey = key
            storeFile = fileFor(key)
            val hadFile = storeFile.exists()
            clearInMemory()
            load()
            if (!hadFile) seedFromCloud(token)
        } else if (!storeFile.exists()) {
            seedFromCloud(token)
        }
    }

    /** 首次登录：云端 `GET /api/playlists` 拉一次，写成这个账号的本地文件。 */
    private fun seedFromCloud(token: String?) {
        if (token.isNullOrBlank()) return
        val target = accountKey
        scope.launch {
            if (accountKey != target) return@launch
            runCatching { PlaylistSyncer.restore(context) }
                .onSuccess { report ->
                    android.util.Log.d(
                        "LibraryRepo",
                        "账号 $target 首次登录拉取云端：新增 ${report.addedPlaylists} 个歌单、补充 ${report.filledSongs} 首"
                    )
                }
                .onFailure { android.util.Log.d("LibraryRepo", "账号 $target 首次拉取失败：${it.message}") }
        }
    }

    /** 清空内存态，避免切账号后仍看到上一个账号的数据。 */
    private fun clearInMemory() {
        _favorites.value = emptyList()
        _playlists.value = emptyList()
        _history.value = emptyList()
        _downloads.value = emptyList()
        _playbackQuality.value = AudioQuality.STANDARD
        _downloadQuality.value = AudioQuality.STANDARD
        // uiTheme 是全局外观偏好，不随账号切换而重置
    }

    /** 旧版本只有一份 library.json：升级后首次启动把它认成游客账号的数据。 */
    private fun migrateLegacyFile() {
        runCatching {
            val legacy = File(context.filesDir, "library.json")
            if (accountKey == GUEST_KEY && !storeFile.exists() && legacy.exists()) {
                legacy.renameTo(storeFile)
            }
        }
    }

    private fun fileFor(key: String): File = File(context.filesDir, "library_$key.json")

    // ------------------------------------------------------------ 收藏

    /**
     * 歌曲判重键：`歌名 + 歌手首段`。
     * 同一首歌来自不同音源时 rid 不同，歌手字段还可能是「郭静 · 下一个天亮」这种带专辑的写法，
     * 所以只取「·」前的主歌手，忽略大小写。
     */
    private fun songKey(song: Song): String {
        val title = song.title.trim().lowercase()
        val artist = song.artist.split("·", "•").firstOrNull().orEmpty().trim().lowercase()
        return "$title|$artist"
    }

    fun isFavorite(rid: String): Boolean = _favorites.value.any { it.rid == rid }

    fun toggleFavorite(song: Song): Boolean {
        val current = _favorites.value
        val key = songKey(song)
        val exists = current.any { it.rid == song.rid || songKey(it) == key }
        _favorites.value = if (exists) {
            current.filterNot { it.rid == song.rid || songKey(it) == key }
        } else {
            listOf(song) + current
        }
        scheduleSave()
        // 收藏按独立歌单备份：收藏一变就推一次（内部有 mutex 与失败退避）
        PlaylistSyncer.push(context, _playlists.value)
        return !exists
    }

    fun removeFavorite(rid: String) {
        _favorites.value = _favorites.value.filterNot { it.rid == rid }
        scheduleSave()
        PlaylistSyncer.push(context, _playlists.value)
    }

    /**
     * 合并云端收藏：按 rid 去重追加，返回新增数量。
     * 用于「从云端恢复」把云端独立的「我喜欢的音乐」歌单灌回本地收藏。
     */
    fun mergeFavorites(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val current = _favorites.value
        val seenRid = current.map { it.rid }.toMutableSet()
        val seenKey = current.map { songKey(it) }.toMutableSet()
        val added = songs.filter { song ->
            song.rid.isNotBlank() && seenRid.add(song.rid) && seenKey.add(songKey(song))
        }
        if (added.isEmpty()) return 0
        _favorites.value = current + added
        scheduleSave()
        return added.size
    }

    // ------------------------------------------------------------ 自建歌单

    fun createPlaylist(name: String): LocalPlaylist {
        val playlist = LocalPlaylist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建歌单" },
            createdAt = System.currentTimeMillis()
        )
        _playlists.value = _playlists.value + playlist
        scheduleSave()
        // 新建也要推一次：之前这里漏了 push，导致「只建歌单、没加歌」时云端一直没有记录
        PlaylistSyncer.push(context, _playlists.value)
        return playlist
    }

    /** 「从云端恢复」用：按名字新建歌单（不在这里推送，调用方负责记录 id 映射）。 */
    fun createPlaylistFromCloud(name: String, songs: List<Song>): LocalPlaylist {
        val playlist = LocalPlaylist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "云端歌单" },
            createdAt = System.currentTimeMillis(),
            songs = songs.distinctBy { songKey(it) }
        )
        _playlists.value = _playlists.value + playlist
        scheduleSave()
        return playlist
    }

    /**
     * 「从云端恢复」用：只补本地缺失的歌曲，不移除、不覆盖本地已有内容。返回补进来的歌曲数。
     */
    fun mergeSongsFromCloud(id: String, songs: List<Song>): Int {
        var added = 0
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id != id) return@map playlist
            val knownRid = playlist.songs.map { it.rid }.toMutableSet()
            val knownKey = playlist.songs.map { songKey(it) }.toMutableSet()
            // 云端可能存了同一首歌的不同来源副本：rid 或 歌名+歌手 命中都算已存在
            val fresh = songs.filter { it.rid.isNotBlank() && knownRid.add(it.rid) && knownKey.add(songKey(it)) }
            added = fresh.size
            if (fresh.isEmpty()) playlist else playlist.copy(songs = playlist.songs + fresh)
        }
        if (added > 0) scheduleSave()
        return added
    }

    fun renamePlaylist(id: String, name: String) {
        _playlists.value = _playlists.value.map {
            if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it
        }
        scheduleSave()
        PlaylistSyncer.push(context, _playlists.value)
    }

    /**
     * 删除自建歌单：本地先同步落盘（避免进程被杀后「重启又出现」），
     * 成功后立刻触发一次云端同步（服务端有映射时走 `DELETE /api/playlists/{id}`），
     * 结果由 [PlaylistSyncer.pushNow] 用 toast 暴露。
     *
     * @return 是否真的删掉了（id 不存在返回 false）。
     */
    fun deletePlaylist(id: String): Boolean {
        val before = _playlists.value
        val after = before.filterNot { it.id == id }
        if (after.size == before.size) return false
        saveJob?.cancel()
        _playlists.value = after
        saveNow()
        PlaylistSyncer.pushNow(context, after, deletedPlaylists = 1)
        return true
    }

    fun addSongToPlaylist(id: String, song: Song): Boolean {
        var added = false
        _playlists.value = _playlists.value.map { playlist ->
            if (playlist.id != id) return@map playlist
            val key = songKey(song)
            if (playlist.songs.any { it.rid == song.rid || songKey(it) == key }) return@map playlist
            added = true
            playlist.copy(songs = playlist.songs + song)
        }
        if (added) {
            scheduleSave()
            // 成功往歌单里加入原本没有的歌 → 触发一次账号歌单同步（未登录时跳过）
            PlaylistSyncer.push(context, _playlists.value)
        }
        return added
    }

    /**
     * 从歌单移除一首歌：本地先同步落盘，再立刻同步一次
     * （带最新 songs 的 `PUT /api/playlists/{id}`），结果 toast 暴露。
     *
     * @return 是否真的移除了（歌不在该歌单里返回 false）。
     */
    fun removeSongFromPlaylist(id: String, rid: String): Boolean {
        var changed = false
        val after = _playlists.value.map { playlist ->
            if (playlist.id != id) return@map playlist
            val songs = playlist.songs.filterNot { it.rid == rid }
            if (songs.size == playlist.songs.size) return@map playlist
            changed = true
            playlist.copy(songs = songs)
        }
        if (!changed) return false
        saveJob?.cancel()
        _playlists.value = after
        saveNow()
        PlaylistSyncer.pushNow(context, after)
        return true
    }

    /** 按歌曲对象从歌单移除（供列表页直接调用）。 */
    fun removeSongFromPlaylist(id: String, song: Song): Boolean =
        removeSongFromPlaylist(id, song.rid)

    // ------------------------------------------------------------ 搜索历史

    fun recordSearch(keyword: String) {
        val text = keyword.trim()
        if (text.isEmpty()) return
        _history.value = (listOf(text) + _history.value.filterNot { it == text }).take(12)
        scheduleSave()
    }

    fun removeSearch(keyword: String) {
        _history.value = _history.value.filterNot { it == keyword }
        scheduleSave()
    }

    fun clearHistory() {
        _history.value = emptyList()
        scheduleSave()
    }

    // ------------------------------------------------------------ 音量质偏好

    fun setPlaybackQuality(quality: AudioQuality) {
        _playbackQuality.value = quality
        scheduleSave()
    }

    fun setDownloadQuality(quality: AudioQuality) {
        _downloadQuality.value = quality
        scheduleSave()
    }

    fun setUiTheme(theme: com.klmusic.app.ui.theme.UiTheme) {
        _uiTheme.value = theme
        scheduleSave()
    }

    // ------------------------------------------------------------ 下载记录

    fun upsertDownload(record: DownloadRecord) {
        val list = _downloads.value.toMutableList()
        val index = list.indexOfFirst { it.rid == record.rid }
        if (index >= 0) list[index] = record else list.add(0, record)
        _downloads.value = list
        scheduleSave()
    }

    fun updateDownload(rid: String, transform: (DownloadRecord) -> DownloadRecord) {
        _downloads.value = _downloads.value.map { if (it.rid == rid) transform(it) else it }
        scheduleSave()
    }

    fun removeDownload(rid: String, deleteFile: Boolean = true) {
        val record = _downloads.value.firstOrNull { it.rid == rid }
        if (deleteFile && record != null && record.filePath.isNotBlank()) {
            runCatching { File(record.filePath).delete() }
        }
        _downloads.value = _downloads.value.filterNot { it.rid == rid }
        scheduleSave()
    }

    fun clearDownloads(deleteFiles: Boolean) {
        if (deleteFiles) {
            _downloads.value.forEach { record ->
                if (record.filePath.isNotBlank()) runCatching { File(record.filePath).delete() }
            }
        }
        _downloads.value = emptyList()
        scheduleSave()
    }

    // ------------------------------------------------------------ 持久化

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            kotlinx.coroutines.delay(200)
            saveNow()
        }
    }

    @Synchronized
    fun saveNow() {
        runCatching {
            val root = JSONObject()
            root.put("favorites", JSONArray().also { arr -> _favorites.value.forEach { arr.put(songToJson(it)) } })
            root.put("playlists", JSONArray().also { arr ->
                _playlists.value.forEach { playlist ->
                    arr.put(JSONObject().apply {
                        put("id", playlist.id)
                        put("name", playlist.name)
                        put("createdAt", playlist.createdAt)
                        put("songs", JSONArray().also { s -> playlist.songs.forEach { s.put(songToJson(it)) } })
                    })
                }
            })
            root.put("history", JSONArray().also { arr -> _history.value.forEach { arr.put(it) } })
            root.put("playbackQuality", _playbackQuality.value.name)
            root.put("downloadQuality", _downloadQuality.value.name)
            root.put("uiTheme", _uiTheme.value.name)
            root.put("downloads", JSONArray().also { arr -> _downloads.value.forEach { arr.put(downloadToJson(it)) } })
            storeFile.parentFile?.mkdirs()
            storeFile.writeText(root.toString())
        }
    }

    private fun load() {
        runCatching {
            if (!storeFile.exists()) return
            val root = JSONObject(storeFile.readText())
            root.optJSONArray("favorites")?.let { arr ->
                // 老数据里可能有同一首歌的不同来源副本，读入时按 rid / 歌名+歌手去重
                _favorites.value = (0 until arr.length())
                    .mapNotNull { songFromJson(arr.optJSONObject(it)) }
                    .distinctBy { songKey(it) }
            }
            root.optJSONArray("playlists")?.let { arr ->
                _playlists.value = (0 until arr.length()).mapNotNull { i ->
                    val item = arr.optJSONObject(i) ?: return@mapNotNull null
                    val songs = item.optJSONArray("songs")?.let { s ->
                        (0 until s.length()).mapNotNull { songFromJson(s.optJSONObject(it)) }
                    } ?: emptyList()
                    LocalPlaylist(
                        id = item.optString("id"),
                        name = item.optString("name"),
                        createdAt = item.optLong("createdAt"),
                        songs = songs
                    )
                }
            }
            root.optJSONArray("history")?.let { arr ->
                _history.value = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }
            _playbackQuality.value = AudioQuality.fromName(root.optString("playbackQuality"))
            _downloadQuality.value = AudioQuality.fromName(root.optString("downloadQuality"))
            _uiTheme.value = runCatching {
                // 旧版存的是 KLUI / COUI，统一迁到新外观：默认黑色
                when (root.optString("uiTheme")) {
                    "DARK" -> com.klmusic.app.ui.theme.UiTheme.DARK
                    "SYSTEM" -> com.klmusic.app.ui.theme.UiTheme.SYSTEM
                    else -> com.klmusic.app.ui.theme.UiTheme.LIGHT
                }
            }.getOrDefault(com.klmusic.app.ui.theme.UiTheme.LIGHT)
            root.optJSONArray("downloads")?.let { arr ->
                _downloads.value = (0 until arr.length()).mapNotNull { i ->
                    downloadFromJson(arr.optJSONObject(i))
                }
            }
        }
    }

    private fun songToJson(song: Song): JSONObject = JSONObject().apply {
        put("rid", song.rid)
        put("title", song.title)
        put("artist", song.artist)
        put("album", song.album)
        put("duration", song.durationSec)
        put("cover", song.coverUrl ?: "")
        put("qualities", song.qualities.joinToString(","))
    }

    private fun songFromJson(obj: JSONObject?): Song? {
        obj ?: return null
        val rid = obj.optString("rid")
        if (rid.isBlank()) return null
        return Song(
            rid = rid,
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            album = obj.optString("album"),
            durationSec = obj.optInt("duration"),
            coverUrl = obj.optString("cover").ifBlank { null },
            qualities = obj.optString("qualities").split(",").filter { it.isNotBlank() }
        )
    }

    private fun downloadToJson(record: DownloadRecord): JSONObject = JSONObject().apply {
        put("rid", record.rid)
        put("title", record.title)
        put("artist", record.artist)
        put("cover", record.coverUrl ?: "")
        put("quality", record.quality)
        put("filePath", record.filePath)
        put("status", record.status.name)
        put("progress", record.progress.toDouble())
        put("received", record.receivedBytes)
        put("total", record.totalBytes)
        put("error", record.error ?: "")
        put("createdAt", record.createdAt)
    }

    private fun downloadFromJson(obj: JSONObject?): DownloadRecord? {
        obj ?: return null
        val rid = obj.optString("rid")
        if (rid.isBlank()) return null
        val status = runCatching { DownloadStatus.valueOf(obj.optString("status")) }
            .getOrDefault(DownloadStatus.FAILED)
        return DownloadRecord(
            rid = rid,
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            coverUrl = obj.optString("cover").ifBlank { null },
            quality = obj.optString("quality"),
            filePath = obj.optString("filePath"),
            status = status,
            progress = obj.optDouble("progress", 0.0).toFloat(),
            receivedBytes = obj.optLong("received"),
            totalBytes = obj.optLong("total"),
            error = obj.optString("error").ifBlank { null },
            createdAt = obj.optLong("createdAt")
        )
    }

    companion object {
        /** 未登录时的账号键。 */
        const val GUEST_KEY = "guest"

        /** 账号名 → 文件名片段：只保留字母数字与 `_` `-`，空则归为 guest。 */
        fun accountKeyOf(username: String?): String {
            val text = username?.trim().orEmpty()
            if (text.isEmpty()) return GUEST_KEY
            val safe = text.map { ch ->
                if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
            }.joinToString("")
            return safe.take(64).ifBlank { GUEST_KEY }
        }

        @Volatile
        private var instance: LibraryRepo? = null

        fun get(context: Context): LibraryRepo = instance ?: synchronized(this) {
            instance ?: LibraryRepo(context.applicationContext).also { instance = it }
        }
    }
}
