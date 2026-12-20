package com.klmusic.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 播放记录：只存 rid/歌名/歌手/时间（单条约 60 字节），最多 200 条，
 * 整个文件通常 < 30KB，不会越用越占空间。
 */
class PlayHistory private constructor(private val context: Context) {

    data class Entry(
        val rid: String,
        val title: String,
        val artist: String,
        val cover: String?,
        val playedAt: Long
    )

    private val file = File(context.filesDir, "play_history.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    init {
        load()
    }

    fun record(song: Song) {
        if (song.rid.isBlank()) return
        val entry = Entry(song.rid, song.title, song.artist, song.coverUrl, System.currentTimeMillis())
        val next = (listOf(entry) + _entries.value.filterNot { it.rid == song.rid }).take(MAX)
        _entries.value = next
        save(next)
    }

    fun clear() {
        _entries.value = emptyList()
        save(emptyList())
    }

    private fun save(list: List<Entry>) {
        val snapshot = list.toList()
        scope.launch {
            writeToDisk(snapshot)
        }
    }

    private fun writeToDisk(list: List<Entry>) {
        runCatching {
            val array = JSONArray()
            list.forEach { e ->
                array.put(
                    JSONArray().apply {
                        put(e.rid)
                        put(e.title)
                        put(e.artist)
                        put(e.cover.orEmpty())
                        put(e.playedAt)
                    }
                )
            }
            file.writeText(array.toString())
        }
    }

    private fun load() {
        runCatching {
            if (!file.exists()) return
            val array = JSONArray(file.readText())
            val list = ArrayList<Entry>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONArray(i) ?: continue
                val rid = item.optString(0)
                if (rid.isBlank()) continue
                list.add(
                    Entry(
                        rid = rid,
                        title = item.optString(1),
                        artist = item.optString(2),
                        cover = item.optString(3).ifBlank { null },
                        playedAt = item.optLong(4)
                    )
                )
            }
            _entries.value = list
        }
    }

    fun asSongs(): List<Song> = _entries.value.map {
        Song(rid = it.rid, title = it.title, artist = it.artist, coverUrl = it.cover)
    }

    companion object {
        private const val MAX = 200

        @Volatile
        private var instance: PlayHistory? = null

        fun get(context: Context): PlayHistory = instance ?: synchronized(this) {
            instance ?: PlayHistory(context.applicationContext).also { instance = it }
        }
    }
}
