package com.klmusic.app.data

import java.util.LinkedHashMap

/** 进程内缓存：搜索结果、歌单详情、推荐歌单、热搜，避免反复走网络。 */
object MemoryCache {

    private const val SEARCH_LIMIT = 30
    private const val PLAYLIST_LIMIT = 20

    private val search = object : LinkedHashMap<String, SongPage>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SongPage>?): Boolean =
            size > SEARCH_LIMIT
    }

    private val playlists = object : LinkedHashMap<String, Playlist>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Playlist>?): Boolean =
            size > PLAYLIST_LIMIT
    }

    private val recommends = object : LinkedHashMap<String, List<Playlist>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Playlist>>?): Boolean =
            size > 8
    }

    @Volatile
    private var hotKeywordsCache: List<String>? = null

    @Synchronized
    fun searchResult(key: String): SongPage? = search[key]

    @Synchronized
    fun putSearch(key: String, page: SongPage) {
        if (key.isBlank() || page.songs.isEmpty()) return
        search[key] = page
    }

    @Synchronized
    fun playlist(id: String): Playlist? = playlists[id]

    @Synchronized
    fun putPlaylist(playlist: Playlist) {
        if (playlist.id.isBlank()) return
        playlists[playlist.id] = playlist
    }

    @Synchronized
    fun recommend(order: String): List<Playlist>? = recommends[order]

    @Synchronized
    fun putRecommend(order: String, list: List<Playlist>) {
        if (list.isEmpty()) return
        recommends[order] = list
    }

    fun hotKeywords(): List<String>? = hotKeywordsCache

    fun putHotKeywords(list: List<String>) {
        if (list.isNotEmpty()) hotKeywordsCache = list
    }

    @Synchronized
    fun clearAll() {
        search.clear()
        playlists.clear()
        recommends.clear()
        hotKeywordsCache = null
    }
}
