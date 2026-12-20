package com.klmusic.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.klmusic.app.ui.components.AppEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 账号后端站点根地址；接口都在 /api 下，换服务端只改这里。 */
const val AUTH_BASE_URL: String = "https://klmusic.example.com"

/** 站点根地址 + /api，所有 REST 接口的公共前缀。 */
private const val AUTH_API_URL: String = "$AUTH_BASE_URL/api"

/** 客户端身份密钥，服务端用环境变量 MUSIC_APP_KEY 校验，缺失或不匹配会被拒（403）。 */
const val APP_KEY: String = "YOUR_APP_KEY"

/** 头像等相对路径资源（形如 /avatars/xxx.jpg）拼成完整 URL；已是绝对地址则原样返回。 */
fun resolveMediaUrl(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text == "null") return null
    return when {
        text.startsWith("http://", ignoreCase = true) ||
            text.startsWith("https://", ignoreCase = true) -> text
        text.startsWith("//") -> "https:$text"
        text.startsWith("/") -> AUTH_BASE_URL + text
        else -> "$AUTH_BASE_URL/$text"
    }
}

/**
 * 账号信息：服务端 id / 账号名 / 昵称 / 头像完整地址 / 已绑定邮箱。
 *
 * [email] 为空即「邮箱未通过验证」：绑定成功后服务端才会回填该字段，
 * 客户端据此决定是否强制弹出绑定对话框。
 */
data class AuthUser(
    val id: String = "",
    val username: String = "",
    val displayName: String = "",
    val avatarUrl: String? = null,
    val email: String = ""
)

data class AuthSession(
    val token: String,
    val user: AuthUser
)

/**
 * 带可读文案的账号接口异常。
 * [statusCode] 是服务端返回的 HTTP 状态码（网络层失败时为 null），调用方据此区分鉴权失效与普通错误。
 */
class AuthException(message: String, val statusCode: Int? = null) : Exception(message)

/** 云端歌单条目（`GET /api/playlists` 返回的一条）：服务端 id + 名字 + 歌曲。 */
data class RemotePlaylist(
    val serverId: String,
    val name: String,
    val songs: List<Song> = emptyList()
)

/** 会话探活结果：正常 / 服务端明确判定失效 / 网络不可用（不能据此踢人，需连续多次）。 */
sealed interface SessionProbe {
    /** 服务端确认 token 有效，并带回最新账号资料（头像 / 昵称据此同步到本地）。 */
    data class Valid(val user: AuthUser) : SessionProbe
    data class Rejected(val message: String) : SessionProbe
    data object Unreachable : SessionProbe
}

/**
 * 账号 REST 接口封装，对齐服务端契约：
 *
 * ```
 * POST /api/register {username, password, nickname?} -> {token, user}
 * POST /api/login    {username, password}            -> {token, user}
 * GET  /api/me                     Authorization: Bearer <token>
 * GET  /api/playlists              Authorization: Bearer <token>
 * POST /api/playlists {name, songs} -> 新建，返回服务端 id
 * PUT  /api/playlists/{id} {name, songs}
 * DELETE /api/playlists/{id}
 * POST /api/avatar  (multipart file, ≤1MB) -> {ok, user}
 * PUT  /api/password {oldPassword, newPassword} -> {ok}
 * ```
 *
 * 超时 10s；网络类失败最多重试 2 次（间隔 1s / 3s）；登录失败后 3s 内不再发起登录请求。
 */
object AuthApi {

    private const val TIMEOUT_SECONDS = 10L
    private const val MAX_RETRIES = 2
    private val RETRY_BACKOFF_MS = longArrayOf(1_000L, 3_000L)
    private const val LOGIN_COOLDOWN_MS = 3_000L
    const val MAX_AVATAR_BYTES = 1024 * 1024

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS + 5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    @Volatile
    private var lastLoginFailureAt: Long = 0L

    // ------------------------------------------------------------ 账号

    suspend fun register(
        username: String,
        password: String,
        email: String = "",
        code: String = "",
        nickname: String? = null,
        coords: DeviceLocation.Fix? = null
    ): AuthSession = authRequest(
        path = "/register",
        username = username,
        password = password,
        nickname = nickname,
        checkCooldown = false,
        email = email,
        code = code,
        coords = coords
    )

    suspend fun login(
        username: String,
        password: String,
        coords: DeviceLocation.Fix? = null
    ): AuthSession =
        authRequest(
            path = "/login",
            username = username,
            password = password,
            nickname = null,
            checkCooldown = true,
            coords = coords
        )

    suspend fun me(token: String): AuthUser {
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/me")
                .withAuth(token)
                .get()
                .build()
        )
        return parseUser(text) ?: throw AuthException("账号信息解析失败")
    }

    /** 上传头像：multipart 字段 file，image/jpeg，调用方需保证 ≤ 1MB。 */
    suspend fun uploadAvatar(
        token: String,
        bytes: ByteArray,
        fileName: String = "avatar.jpg"
    ): AuthUser? {
        if (bytes.isEmpty()) throw AuthException("图片内容为空，请换一张")
        if (bytes.size > MAX_AVATAR_BYTES) throw AuthException("图片超过 1MB，请换一张")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody("image/jpeg".toMediaType()))
            .build()
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/avatar")
                .withAuth(token)
                .post(body)
                .build()
        )
        // 常见形态：{ok:true, user:{...,avatar}}；也兼容只返回地址的情况
        parseUser(text)?.let { return it }
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val url = sequenceOf(
            json.optString("avatar"),
            json.optString("avatarUrl"),
            json.optJSONObject("user")?.optString("avatar").orEmpty(),
            json.optJSONObject("user")?.optString("avatarUrl").orEmpty(),
            json.optString("url")
        ).firstOrNull { it.isNotBlank() } ?: return null
        return AuthUser(avatarUrl = resolveMediaUrl(url))
    }

    /** 修改密码：PUT /api/password，body {oldPassword, newPassword}。 */
    suspend fun changePassword(token: String, oldPassword: String, newPassword: String) {
        val payload = JSONObject()
            .put("oldPassword", oldPassword)
            .put("newPassword", newPassword)
            .toString()
            .toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/password")
                .withAuth(token)
                .put(payload)
                .build()
        )
        // 兼容「200 + ok:false」的服务端形态：按失败抛出服务端给出的文案
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (json != null && json.has("ok") && !json.optBoolean("ok", true)) {
            val reason = sequenceOf(json.optString("error"), json.optString("message"), json.optString("msg"))
                .firstOrNull { it.isNotBlank() && it != "null" }
                ?: "密码修改失败，请稍后再试"
            throw AuthException(reason)
        }
    }

    /**
     * 发送邮箱验证码：`POST /api/email/code {email, purpose}`，purpose 为 register / bind / reset。
     *
     * 服务端成功回 `{ok:true, message}`，[String] 即拿来 toast 的文案；失败抛带服务端文案的 [AuthException]。
     */
    /**
     * 发送邮箱验证码：`POST /api/email/code {email, purpose}`，purpose 为 register / reset / bind。
     *
     * [token] 只在 purpose=bind 时必须：服务端要求已登录才能给「绑定」发码（否则 401 未登录），
     * register / reset 传 null 即可。
     *
     * 服务端成功回 `{ok:true, message}`，[String] 即拿来 toast 的文案；失败抛带服务端文案的 [AuthException]。
     */
    suspend fun requestEmailCode(email: String, purpose: String, token: String? = null): String {
        val payload = JSONObject()
            .put("email", email.trim())
            .put("purpose", purpose)
            .toString()
            .toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/email/code")
                .withAuth(token)
                .post(payload)
                .build()
        )
        val json = runCatching { JSONObject(text) }.getOrNull()
        ensureOk(json, "验证码发送失败，请稍后再试")
        return serverText(json)?.takeIf { it.isNotBlank() } ?: "验证码已发送，请查看邮箱"
    }

    /** 绑定邮箱：`POST /api/email/bind {email, code} -> {ok, user}`；服务端没回 user 时返回 null。 */
    suspend fun bindEmail(token: String, email: String, code: String): AuthUser? {
        val payload = JSONObject()
            .put("email", email.trim())
            .put("code", code.trim())
            .toString()
            .toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/email/bind")
                .withAuth(token)
                .post(payload)
                .build()
        )
        ensureOk(runCatching { JSONObject(text) }.getOrNull(), "邮箱绑定失败，请稍后再试")
        return parseUser(text)
    }

    /**
     * 服务端缓存的推荐歌单：`GET /api/recommend?order=hot|new`。
     * 服务器没装 cache_ext 扩展时返回 null，调用方回落到直连酷我。
     */
    suspend fun recommendPlaylists(order: String): List<Playlist>? {
        val text = runCatching {
            execute(
                Request.Builder()
                    .url("$AUTH_API_URL/recommend?order=$order")
                    .withAuth(null)
                    .get()
                    .build()
            )
        }.getOrNull() ?: return null
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val array = json.optJSONArray("playlists") ?: return null
        val out = ArrayList<Playlist>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            if (id.isEmpty()) continue
            out += Playlist(
                id = id,
                name = item.optString("name").ifBlank { "推荐歌单" },
                cover = item.optString("cover").takeIf { it.isNotBlank() },
                desc = item.optString("desc").takeIf { it.isNotBlank() },
                songCount = item.optInt("songCount", 0)
            )
        }
        return out.ifEmpty { null }
    }

    /**
     * 用邮箱验证码重设密码：`POST /api/email/reset-password {email, code, newPassword}`。
     *
     * 服务端成功回 `{ok:true, username}`，返回账号名以便提示用户用哪个账号登录；
     * 同时服务端会让旧 token 全部失效（token_version+1）。
     */
    suspend fun resetPasswordByEmail(email: String, code: String, newPassword: String): String {
        val payload = JSONObject()
            .put("email", email.trim())
            .put("code", code.trim())
            .put("newPassword", newPassword)
            .toString()
            .toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/email/reset-password")
                .withAuth(null)
                .post(payload)
                .build()
        )
        val json = runCatching { JSONObject(text) }.getOrNull()
        ensureOk(json, "密码重设失败，请稍后再试")
        return json?.optString("username").orEmpty()
    }

    /** 修改昵称：`PUT /api/profile {nickname} -> {ok, user}`；服务端没回 user 时返回 null。 */
    suspend fun updateProfile(token: String, nickname: String): AuthUser? {
        val payload = JSONObject()
            .put("nickname", nickname.trim())
            .toString()
            .toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/profile")
                .withAuth(token)
                .put(payload)
                .build()
        )
        ensureOk(runCatching { JSONObject(text) }.getOrNull(), "昵称修改失败，请稍后再试")
        return parseUser(text)
    }

    /**
     * 心跳探活：GET /api/me，用于判断当前 token 是否仍有效。
     *
     * 不重试、不抛异常，只回三种结果：正常、服务端明确判定失效（401/403/404 或 user 为空 / ok:false）、
     * 网络不可用。超时或断网算 Unreachable，调用方需要连续多次才可判失效，避免网络抖动误踢。
     */
    suspend fun probeSession(token: String): SessionProbe = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$AUTH_API_URL/me")
            .withAuth(token)
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val text = runCatching { response.body.string() }.getOrDefault("")
                when {
                    response.code == 401 -> SessionProbe.Rejected("账号已在其他设备下线，请重新登录")
                    response.isSuccessful -> {
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        if (json == null) {
                            SessionProbe.Unreachable
                        } else if (json.has("ok") && !json.optBoolean("ok", true)) {
                            SessionProbe.Rejected(
                                sequenceOf(json.optString("error"), json.optString("message"))
                                    .firstOrNull { it.isNotBlank() && it != "null" }
                                    ?: "登录已失效，请重新登录"
                            )
                        } else {
                            val user = parseUser(text)
                            if (user == null) SessionProbe.Rejected("登录已失效，请重新登录")
                            else SessionProbe.Valid(user)
                        }
                    }
                    else -> SessionProbe.Unreachable
                }
            }
        } catch (e: Exception) {
            SessionProbe.Unreachable
        }
    }

    // ------------------------------------------------------------ 歌单

    /** 新建服务端歌单，返回服务端 id（解析不到时抛异常）。 */
    suspend fun createPlaylist(token: String, playlist: LocalPlaylist): String {
        val payload = playlistBody(playlist).toString().toRequestBody(jsonType)
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/playlists")
                .withAuth(token)
                .post(payload)
                .build()
        )
        return parsePlaylistId(text) ?: throw AuthException("服务端未返回歌单 id")
    }

    /** 覆盖已有的服务端歌单。 */
    suspend fun updatePlaylist(token: String, serverId: String, playlist: LocalPlaylist) {
        val payload = playlistBody(playlist).toString().toRequestBody(jsonType)
        execute(
            Request.Builder()
                .url("$AUTH_API_URL/playlists/$serverId")
                .withAuth(token)
                .put(payload)
                .build()
        )
    }

    /** 删除服务端歌单；已不存在（404）视为成功。 */
    suspend fun deletePlaylist(token: String, serverId: String) {
        try {
            execute(
                Request.Builder()
                    .url("$AUTH_API_URL/playlists/$serverId")
                    .withAuth(token)
                    .delete()
                    .build()
            )
        } catch (e: AuthException) {
            if (!(e.message ?: "").contains("404") && e.message != "接口不存在") throw e
        }
    }

    /** 拉取云端全部歌单：`{"playlists":[{id,name,songs:[{title,artist,cover,...}]}]}`。 */
    suspend fun listPlaylists(token: String): List<RemotePlaylist> {
        val text = execute(
            Request.Builder()
                .url("$AUTH_API_URL/playlists")
                .withAuth(token)
                .get()
                .build()
        )
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: throw AuthException("云端歌单解析失败")
        val array = json.optJSONArray("playlists")
            ?: json.optJSONObject("data")?.optJSONArray("playlists")
            ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val serverId = sequenceOf(item.optString("id"), item.optString("serverId"))
                .firstOrNull { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val name = item.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: "云端歌单"
            val songs = item.optJSONArray("songs")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> remoteSong(arr.optJSONObject(i)) }
            } ?: emptyList()
            RemotePlaylist(serverId = serverId, name = name, songs = songs)
        }
    }

    /** 云端歌曲 → 本地 [Song]；服务端可能只存 title/artist/cover，缺 rid 时用标题造一个稳定 id。 */
    private fun remoteSong(obj: JSONObject?): Song? {
        obj ?: return null
        val title = obj.optString("title").ifBlank { obj.optString("name") }
            .takeIf { it.isNotBlank() && it != "null" } ?: return null
        val artist = obj.optString("artist").takeIf { it != "null" }.orEmpty()
        val rid = obj.optString("rid").takeIf { it.isNotBlank() && it != "null" }
            ?: "cloud_${(title + "|" + artist).hashCode()}"
        return Song(
            rid = rid,
            title = title,
            artist = artist,
            album = obj.optString("album").takeIf { it != "null" }.orEmpty(),
            durationSec = obj.optInt("duration"),
            coverUrl = obj.optString("cover").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun playlistBody(playlist: LocalPlaylist): JSONObject {
        val songs = JSONArray()
        playlist.songs.forEach { song ->
            songs.put(
                JSONObject()
                    .put("title", song.title)
                    .put("artist", song.artist)
                    .put("url", songPlayUrl(song))
                    .put("cover", song.coverUrl.orEmpty())
            )
        }
        return JSONObject()
            .put("name", playlist.name)
            .put("songs", songs)
    }

    /**
     * 本地只存曲库 id、没有播放直链：数字 id（酷我 / 网易云）补一个曲库详情页地址，
     * 避免 `url` 为空被服务端校验拒掉；哈希型 id（酷狗）留空。
     */
    private fun songPlayUrl(song: Song): String =
        if (song.rid.isNotEmpty() && song.rid.all { it.isDigit() }) {
            "https://www.kuwo.cn/play_detail/${song.rid}"
        } else {
            ""
        }

    private fun parsePlaylistId(text: String): String? {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val candidates = sequenceOf(
            json.optString("id"),
            json.optString("playlistId"),
            json.optString("playlist_id"),
            json.optJSONObject("playlist")?.optString("id").orEmpty(),
            json.optJSONObject("data")?.optString("id").orEmpty(),
            json.optJSONObject("data")?.optJSONObject("playlist")?.optString("id").orEmpty()
        )
        return candidates.firstOrNull { it.isNotBlank() && it != "null" }
    }

    // ------------------------------------------------------------ 内部实现

    private suspend fun authRequest(
        path: String,
        username: String,
        password: String,
        nickname: String?,
        checkCooldown: Boolean,
        email: String = "",
        code: String = "",
        coords: DeviceLocation.Fix? = null
    ): AuthSession {
        if (checkCooldown) {
            val elapsed = System.currentTimeMillis() - lastLoginFailureAt
            if (elapsed in 0 until LOGIN_COOLDOWN_MS) {
                val wait = (LOGIN_COOLDOWN_MS - elapsed) / 1000 + 1
                throw AuthException("请求过于频繁，请 ${wait} 秒后再试")
            }
        }
        val payload = JSONObject()
            .put("username", username)
            .put("password", password)
            .apply { if (!nickname.isNullOrBlank()) put("nickname", nickname) }
            // 注册必须带邮箱与邮箱验证码；登录不带（保持原契约）
            .apply {
                if (email.isNotBlank()) put("email", email.trim())
                if (code.isNotBlank()) put("code", code.trim())
                // 定位（可选）：后台据此显示精确坐标，没有权限就不带这两个字段
                if (coords != null) {
                    put("lat", coords.lat)
                    put("lon", coords.lon)
                    if (coords.acc > 0f) put("acc", coords.acc.toDouble())
                }
            }
            .toString()
            .toRequestBody(jsonType)
        return try {
            val text = execute(
                Request.Builder()
                    .url("$AUTH_API_URL$path")
                    .withAuth(null)
                    .post(payload)
                    .build()
            )
            val json = runCatching { JSONObject(text) }
                .getOrElse { throw AuthException("服务器返回了无法解析的内容") }
            val envelope = json.optJSONObject("data") ?: json
            val token = sequenceOf(
                envelope.optString("token"),
                json.optString("token"),
                envelope.optString("accessToken")
            ).firstOrNull { it.isNotBlank() && it != "null" }
                ?: throw AuthException("服务器未返回登录凭证")
            // 服务端登录响应可能只回 id / token：username 兜底用本次提交的账号名，
            // 否则 AuthStore 的 KEY_ACCOUNT 会写成空串，重启后自动登录与账号资料库都会失效。
            val user = parseUser(text)?.let { parsed ->
                if (parsed.username.isBlank()) {
                    parsed.copy(
                        username = username,
                        displayName = parsed.displayName.ifBlank { username }
                    )
                } else parsed
            } ?: AuthUser(username = username, displayName = username)
            // 注册响应常只回 id/token：本次提交的邮箱即已通过验证的邮箱，补进本地会话
            AuthSession(token, if (email.isNotBlank() && user.email.isBlank()) user.copy(email = email.trim()) else user)
        } catch (e: AuthException) {
            if (path == "/login") lastLoginFailureAt = System.currentTimeMillis()
            throw e
        }
    }

    /**
     * 统一给发往 backend 接口（/api 前缀）的请求加头：始终带 `X-App-Key`，有 token 时再带 Bearer。
     * 所有请求都应经此构造，避免漏加密钥。
     */
    private fun Request.Builder.withAuth(token: String?): Request.Builder = apply {
        header("X-App-Key", APP_KEY)
        if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            try {
                client.newCall(request).execute().use { response ->
                    val text = runCatching { response.body.string() }.getOrDefault("")
                    logPlaylistCall(request, response.code, if (response.isSuccessful) null else text)
                    if (response.isSuccessful) return@withContext text
                    if (response.code >= 500 && attempt < MAX_RETRIES) {
                        delay(RETRY_BACKOFF_MS[attempt])
                        attempt++
                    } else {
                        throw AuthException(readableError(response.code, text), response.code)
                    }
                }
            } catch (e: AuthException) {
                throw e
            } catch (e: IOException) {
                if (attempt < MAX_RETRIES) {
                    delay(RETRY_BACKOFF_MS[attempt])
                    attempt++
                } else {
                    logPlaylistCall(request, null, "网络失败：${e.javaClass.simpleName}: ${e.message}")
                    throw AuthException("网络连接失败，请检查网络后重试")
                }
            } catch (e: Exception) {
                logPlaylistCall(request, null, "异常：${e.javaClass.simpleName}: ${e.message}")
                throw AuthException("请求失败：${e.message ?: "未知错误"}")
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw AuthException("请求失败")
    }

    /** 歌单相关请求统一打点（tag PlaylistSync）：方法、路径、HTTP 码、失败原因。 */
    private fun logPlaylistCall(request: Request, code: Int?, failure: String?) {
        if (!request.url.encodedPath.contains("/playlists")) return
        val line = buildString {
            append(request.method)
            append(' ')
            append(request.url.encodedPath)
            append(" -> ")
            append(code?.let { "HTTP $it" } ?: "无响应")
            if (!failure.isNullOrBlank()) {
                append(" (")
                append(failure.take(240))
                append(')')
            }
        }
        Log.d("PlaylistSync", line)
    }

    /** 服务端「200 + ok:false」形态按失败处理，文案优先用服务端 error/message。 */
    private fun ensureOk(json: JSONObject?, fallback: String) {
        if (json == null) return
        if (json.has("ok") && !json.optBoolean("ok", true)) {
            throw AuthException(serverText(json) ?: fallback)
        }
    }

    /** 取服务端可读文案：error / message / msg / detail，过滤 null 与布尔值。 */
    private fun serverText(json: JSONObject?): String? {
        json ?: return null
        return listOf("error", "message", "msg", "detail")
            .map { json.optString(it) }
            .firstOrNull { it.isNotBlank() && it != "null" && it != "false" && it != "true" }
    }

    private fun readableError(code: Int, body: String): String {
        // 403 一律按密钥问题提示，避免把服务端英文原文抛给用户
        if (code == 403) return "客户端密钥不匹配"
        runCatching { JSONObject(body) }.getOrNull()?.let { json ->
            listOf("error", "message", "msg", "detail", "ok")
                .map { json.optString(it) }
                .firstOrNull { it.isNotBlank() && it != "false" && it != "true" }
                ?.let { return it }
        }
        return when (code) {
            400 -> "请求参数有误"
            401 -> "账号或密码不正确"
            403 -> "客户端密钥不匹配"
            404 -> "接口不存在（404）"
            409 -> "用户名已被占用"
            413 -> "文件过大，请换一张图片"
            422 -> "提交的内容不符合要求"
            429 -> "请求过于频繁，请稍后再试"
            in 500..599 -> "服务器暂时不可用，请稍后再试"
            else -> "请求失败（HTTP $code）"
        }
    }

    /**
     * 解析 user 对象；兼容 `{ok, user:{...}}`、`{user:{...}}` 与顶层直接是用户字段三种形态。
     * 头像字段 `avatar` 可能是 `/avatars/xxx.jpg` 相对路径，这里统一转成完整 URL。
     */
    private fun parseUser(text: String): AuthUser? {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val userJson = json.optJSONObject("user")
            ?: json.optJSONObject("data")?.optJSONObject("user")
            ?: json.optJSONObject("data")
            ?: json
        val username = userJson.optString("username").takeIf { it != "null" }.orEmpty()
        val id = userJson.optString("id").takeIf { it != "null" }.orEmpty()
        if (username.isBlank() && id.isBlank()) return null
        val nickname = sequenceOf(
            userJson.optString("nickname"),
            userJson.optString("displayName"),
            userJson.optString("name")
        ).firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
        val avatar = sequenceOf(
            userJson.optString("avatar"),
            userJson.optString("avatarUrl")
        ).firstOrNull { it.isNotBlank() && it != "null" }
        // 邮箱：服务端未绑定时可能回 null / 空串，统一收敛成空字符串
        val email = sequenceOf(
            userJson.optString("email"),
            userJson.optJSONObject("email")?.optString("address").orEmpty()
        ).firstOrNull { it.isNotBlank() && it != "null" }.orEmpty().trim()
        return AuthUser(
            id = id,
            username = username,
            displayName = nickname.ifBlank { username },
            avatarUrl = resolveMediaUrl(avatar),
            email = email
        )
    }
}

/**
 * 本地会话存储：token / 账号 / 昵称 / 头像地址。
 * token 为空即未登录，App 外层据此决定是否进入登录页。
 */
object AuthStore {

    private const val PREFS_NAME = "klmusic_auth"
    private const val KEY_TOKEN = "token"
    private const val KEY_USERNAME = "username"

    /** 当前登录账号（不论是否勾选「记住账号」都写）：重启后据此还原账号资料与本地歌单文件。 */
    private const val KEY_ACCOUNT = "account"
    private const val KEY_DISPLAY_NAME = "displayName"
    private const val KEY_AVATAR = "avatarUrl"

    /** 已绑定邮箱（按账号存）：空串 / 缺失表示邮箱未验证，AuthGate 据此强制弹绑定框。 */
    private const val KEY_EMAIL = "email"

    /** 头像版本号（按账号存）：换图时间戳，进程重启后仍能拼出 `?v=` 绕开缓存。 */
    private const val KEY_AVATAR_REV = "avatarRev"

    /** 最近几次头像地址（按账号存，JSON 数组）：用于换图后清理旧缓存。 */
    private const val KEY_AVATAR_HISTORY = "avatarHistory"

    /** 只保留最近 3 次头像地址。 */
    private const val AVATAR_HISTORY_LIMIT = 3
    private const val KEY_REMEMBER = "remember"
    private const val GUEST_KEY = LibraryRepo.GUEST_KEY

    /** 按账号存的键：头像 / 昵称都带账号后缀，避免切号时读到别人的值。 */
    private fun keyOf(base: String, username: String): String = "${base}_${username.trim()}"

    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    private val _session = MutableStateFlow<AuthSession?>(null)
    val session: StateFlow<AuthSession?> = _session.asStateFlow()

    /**
     * 邮箱是否已通过验证（即 [AuthUser.email] 非空）。
     *
     * 登录 \/ 心跳 \/ 本地还原时同步刷新；AuthGate 监听它决定要不要强制弹「请先绑定邮箱」。
     */
    private val _emailVerified = MutableStateFlow(false)
    val emailVerified: StateFlow<Boolean> = _emailVerified.asStateFlow()

    /** 用当前会话刷新邮箱验证状态。 */
    private fun refreshEmailVerified() {
        _emailVerified.value = _session.value?.user?.email?.isNotBlank() == true
    }

    /**
     * 头像版本号：每次换图 +1。
     * 服务端换头像后地址常常不变，UI 需要拿它给展示地址做缓存键，否则永远命中旧缓存。
     */
    private val _avatarStamp = MutableStateFlow(0L)
    val avatarStamp: StateFlow<Long> = _avatarStamp.asStateFlow()

    /**
     * 换图后调用，返回新的版本号。
     *
     * 版本号取当前时间戳并落盘（按账号存）：进程重启后 [get] 会还原它，
     * 这样「服务端地址不变、图片内容变了」时仍然能拼出新的 `?v=` 绕开缓存。
     */
    fun bumpAvatarStamp(): Long {
        val stamp = System.currentTimeMillis().coerceAtLeast(_avatarStamp.value + 1L)
        _avatarStamp.value = stamp
        val p = prefs
        val username = _session.value?.user?.username.orEmpty()
        if (p != null && username.isNotBlank()) {
            p.edit().putLong(keyOf(KEY_AVATAR_REV, username), stamp).apply()
        }
        return stamp
    }

    fun get(context: Context): AuthStore {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val p = context.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    prefs = p
                    appContext = context.applicationContext
                    val token = p.getString(KEY_TOKEN, null).orEmpty()
                    // 「记住账号」只影响登录页回填：会话账号始终按 KEY_ACCOUNT 还原，
                    // 否则关掉开关后重启会退化成游客资料库（看起来像被登出）。
                    val username = p.getString(KEY_ACCOUNT, null)?.takeIf { it.isNotBlank() }
                        ?: p.getString(KEY_USERNAME, null).orEmpty()
                    if (token.isNotBlank() && username.isNotBlank()) {
                        // 头像 / 昵称按账号读；旧版本只存了全局键，账号对得上时迁移过来
                        migrateLegacyProfile(p, username)
                    }
                    // 【自动登录】只要有 token 就还原会话，不再要求 username 非空：
                    // 登录响应偶发缺 username（只回 id）时，KEY_ACCOUNT 会写成空串，
                    // 旧逻辑会因此判成「未登录」，表现为进程重启后再也进不去主界面。
                    _session.value = if (token.isBlank()) null else AuthSession(
                        token = token,
                        user = AuthUser(
                            id = if (username.isBlank()) "" else p.getString(keyOf("userId", username), null).orEmpty(),
                            username = username,
                            displayName = if (username.isBlank()) "" else
                                p.getString(keyOf(KEY_DISPLAY_NAME, username), null).orEmpty(),
                            avatarUrl = if (username.isBlank()) null else
                                resolveMediaUrl(p.getString(keyOf(KEY_AVATAR, username), null)),
                            email = if (username.isBlank()) "" else
                                p.getString(keyOf(KEY_EMAIL, username), null).orEmpty()
                        )
                    )
                    refreshEmailVerified()
                    // 头像版本号跟着账号一起还原，重启后 `?v=` 仍然生效
                    _avatarStamp.value = if (token.isBlank() || username.isBlank()) 0L else
                        p.getLong(keyOf(KEY_AVATAR_REV, username), 0L)
                }
            }
        }
        return this
    }

    /** 把旧版本存在全局 `displayName` / `avatarUrl` 键上的资料搬到该账号自己的键上。 */
    private fun migrateLegacyProfile(p: SharedPreferences, username: String) {
        val editor = p.edit()
        var dirty = false
        if (!p.contains(keyOf(KEY_DISPLAY_NAME, username))) {
            p.getString(KEY_DISPLAY_NAME, null)?.takeIf { it.isNotBlank() }?.let {
                editor.putString(keyOf(KEY_DISPLAY_NAME, username), it)
                dirty = true
            }
        }
        if (!p.contains(keyOf(KEY_AVATAR, username))) {
            p.getString(KEY_AVATAR, null)?.takeIf { it.isNotBlank() }?.let {
                editor.putString(keyOf(KEY_AVATAR, username), it)
                dirty = true
            }
        }
        if (dirty) {
            editor.remove(KEY_DISPLAY_NAME).remove(KEY_AVATAR).apply()
        }
    }

    val isLoggedIn: Boolean get() = _session.value?.token?.isNotBlank() == true

    val token: String? get() = _session.value?.token?.takeIf { it.isNotBlank() }

    val currentUser: AuthUser? get() = _session.value?.user

    /** 登录页回填用的账号；「记住账号」关闭时为空。 */
    val rememberedUsername: String?
        get() = prefs?.takeIf { it.getBoolean(KEY_REMEMBER, true) }
            ?.getString(KEY_USERNAME, null)
            ?.takeIf { it.isNotBlank() }

    val rememberAccount: Boolean get() = prefs?.getBoolean(KEY_REMEMBER, true) ?: true

    fun setRememberAccount(remember: Boolean) {
        val p = prefs ?: return
        if (remember) {
            p.edit().putBoolean(KEY_REMEMBER, true).commit()
        } else {
            // 只清「登录页回填的用户名」：token / 账号 / 头像都保留，自动登录不受影响
            p.edit().putBoolean(KEY_REMEMBER, false).remove(KEY_USERNAME).commit()
        }
    }

    fun login(token: String, user: AuthUser, remember: Boolean = true) {
        val p = prefs ?: return
        val username = user.username.trim()
        // 登录响应常常不带 avatar（后端 /api/login、/api/me 都不返回该字段），
        // 若本次没拿到就沿用「这个账号自己」存过的头像，否则每次登录都会把头像清空。
        val storedAvatar = resolveMediaUrl(p.getString(keyOf(KEY_AVATAR, username), null))
        val prevUser = _session.value?.user
        val reuseAvatar = if (prevUser != null && prevUser.username == username) prevUser.avatarUrl else null
        // 邮箱同理：登录响应不带 email 时沿用本地已绑定过的邮箱，避免每次登录都变成「未绑定」
        val storedEmail = p.getString(keyOf(KEY_EMAIL, username), null).orEmpty()
        val reuseEmail = if (prevUser != null && prevUser.username == username) prevUser.email else ""
        val merged = user.copy(
            username = username,
            displayName = user.displayName.ifBlank { username },
            avatarUrl = user.avatarUrl ?: storedAvatar ?: reuseAvatar,
            email = user.email.trim().ifBlank { storedEmail.ifBlank { reuseEmail } }
        )
        // 用 commit() 同步落盘：提交后立刻杀进程重开也必须还是登录态（apply 只保证内存生效）
        val editor = p.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_ACCOUNT, username)
            .putString(keyOf("userId", username), merged.id)
            .putString(keyOf(KEY_DISPLAY_NAME, username), merged.displayName)
            .putString(keyOf(KEY_AVATAR, username), merged.avatarUrl.orEmpty())
            .putBoolean(KEY_REMEMBER, remember)
        if (merged.email.isNotBlank()) editor.putString(keyOf(KEY_EMAIL, username), merged.email)
        if (remember) editor.putString(KEY_USERNAME, username) else editor.remove(KEY_USERNAME)
        editor.commit()
        _avatarStamp.value = p.getLong(keyOf(KEY_AVATAR_REV, username), 0L)
        _session.value = AuthSession(token, merged)
        refreshEmailVerified()
        // 切到该账号的本地资料库（首次登录会顺带从云端拉一次歌单）
        appContext?.let { LibraryRepo.get(it).switchAccount(merged.username, token) }
    }

    fun logout() {
        val p = prefs ?: return
        val remember = p.getBoolean(KEY_REMEMBER, true)
        val username = p.getString(KEY_USERNAME, null)
        // 退出登录只清 token / 当前账号：该账号的歌单文件、昵称、头像键都保留，下次登录还在。
        val editor = p.edit().remove(KEY_TOKEN).remove(KEY_ACCOUNT)
        if (!remember || username.isNullOrBlank()) editor.remove(KEY_USERNAME)
        editor.commit()
        _session.value = null
        _avatarStamp.value = 0L
        refreshEmailVerified()
        // 内存里换回游客资料库，避免退出后还能看到上一个账号的歌单
        appContext?.let { LibraryRepo.get(it).switchAccount(null) }
    }

    /**
     * 写回账号资料。
     *
     * 头像接口只会回头像地址，[user] 里其它字段可能为空：空字段一律沿用本地已有值，
     * 否则会把账号 / 昵称覆盖成空字符串。
     */
    fun saveProfile(user: AuthUser) {
        val p = prefs ?: return
        val current = _session.value
        val username = user.username.ifBlank { current?.user?.username.orEmpty() }
        val displayName = user.displayName
            .ifBlank { user.username }
            .ifBlank { current?.user?.displayName.orEmpty() }
            .ifBlank { username }
        val merged = AuthUser(
            id = user.id.ifBlank { current?.user?.id.orEmpty() },
            username = username,
            displayName = displayName,
            avatarUrl = resolveMediaUrl(user.avatarUrl) ?: current?.user?.avatarUrl,
            // 空邮箱不覆盖本地：头像 / 昵称接口不一定回 email，清掉会让用户每次都被要求绑定
            email = user.email.trim().ifBlank { current?.user?.email.orEmpty() }
        )
        val editor = p.edit()
            .putString(keyOf("userId", username), merged.id)
            .putString(keyOf(KEY_DISPLAY_NAME, username), merged.displayName)
            .putString(keyOf(KEY_AVATAR, username), merged.avatarUrl.orEmpty())
        if (merged.email.isNotBlank()) editor.putString(keyOf(KEY_EMAIL, username), merged.email)
        if (merged.username.isNotBlank()) {
            // 当前账号始终记住（用于重启还原资料库），登录页回填的用户名仍受「记住账号」开关控制
            editor.putString(KEY_ACCOUNT, merged.username)
            if (p.getBoolean(KEY_REMEMBER, true)) editor.putString(KEY_USERNAME, merged.username)
        }
        editor.apply()
        val session = current ?: return
        _session.value = session.copy(user = merged)
        refreshEmailVerified()
    }

    fun saveAvatarUrl(url: String) {
        val current = _session.value ?: return
        saveProfile(current.user.copy(avatarUrl = url))
    }

    /**
     * 最近 3 次头像地址（最新在前）。换图后旧地址会被记进来，超出 3 条的连同缓存一起删掉。
     */
    val avatarHistory: List<String>
        get() {
            val p = prefs ?: return emptyList()
            val username = _session.value?.user?.username.orEmpty()
            if (username.isBlank()) return emptyList()
            return readAvatarHistory(p, username)
        }

    private fun historyKey(username: String): String = keyOf(KEY_AVATAR_HISTORY, username)

    private fun readAvatarHistory(p: SharedPreferences, username: String): List<String> =
        runCatching {
            val raw = p.getString(historyKey(username), null).orEmpty()
            if (raw.isBlank()) emptyList()
            else {
                val array = org.json.JSONArray(raw)
                (0 until array.length()).mapNotNull { array.optString(it).takeIf { url -> url.isNotBlank() } }
            }
        }.getOrDefault(emptyList())

    /**
     * 记录一次新头像地址：新地址放最前、去重，只留最近 [AVATAR_HISTORY_LIMIT] 条；
     * 被挤出去的地址连同内存缓存一起删除（[CoverLoader.invalidate]）。
     */
    private fun rememberAvatarHistory(p: SharedPreferences, username: String, url: String) {
        if (username.isBlank() || url.isBlank()) return
        val history = (listOf(url) + readAvatarHistory(p, username).filterNot { it == url })
        val kept = history.take(AVATAR_HISTORY_LIMIT)
        val dropped = history.drop(AVATAR_HISTORY_LIMIT)
        val array = org.json.JSONArray()
        kept.forEach { array.put(it) }
        p.edit().putString(historyKey(username), array.toString()).apply()
        // 超出 3 次的旧头像：连缓存一起删
        dropped.forEach { CoverLoader.invalidate(it) }
    }

    /**
     * 把服务端账号资料（来自 `GET /api/me` 或心跳探活）同步到本地。
     *
     * - 头像地址变化 → 记入「最近 3 次头像」历史 + 删掉旧地址的缓存 + [bumpAvatarStamp]；
     * - 昵称变化 → 写回本地；
     * - 地址没变（服务端换图但文件名不变）也不动 stamp，避免每次心跳都重新下载图片。
     *
     * @return 是否真的更新了本地资料（调用方可据此提示 / 刷新）。
     */
    fun syncServerProfile(server: AuthUser): Boolean {
        val session = _session.value ?: return false
        val sameUser = server.username.isBlank() || session.user.username.isBlank() ||
            server.username == session.user.username
        if (!sameUser) return false
        val remoteAvatar = resolveMediaUrl(server.avatarUrl)
        val remoteName = server.displayName.trim()
        val remoteEmail = server.email.trim()
        // 头像只在 App 启动（登录/还原会话）和用户主动换图时刷新；
        // 心跳带回的新头像不在这里应用，避免用着用着头像自己跳变
        val avatarChanged = false && remoteAvatar != null && remoteAvatar != session.user.avatarUrl
        val nameChanged = remoteName.isNotBlank() && remoteName != session.user.displayName
        // 心跳带回邮箱（绑定后即出现）：只要服务端给了非空值就同步，空值不覆盖本地
        val emailChanged = remoteEmail.isNotBlank() && remoteEmail != session.user.email
        if (!avatarChanged && !nameChanged && !emailChanged) return false
        val oldAvatar = session.user.avatarUrl
        saveProfile(
            session.user.copy(
                id = server.id.ifBlank { session.user.id },
                displayName = if (nameChanged) remoteName else session.user.displayName,
                avatarUrl = if (avatarChanged) remoteAvatar else session.user.avatarUrl,
                email = if (emailChanged) remoteEmail else session.user.email
            )
        )
        if (avatarChanged) {
            val p = prefs
            val username = session.user.username
            if (p != null) {
                if (!oldAvatar.isNullOrBlank()) {
                    // 旧头像进历史；旧地址的缓存立刻失效
                    rememberAvatarHistory(p, username, oldAvatar)
                    CoverLoader.invalidate(oldAvatar)
                }
                remoteAvatar?.let { rememberAvatarHistory(p, username, it) }
            }
            bumpAvatarStamp()
        }
        Log.d("AuthStore", "服务端资料已更新：头像变更=$avatarChanged 昵称变更=$nameChanged")
        return true
    }
}


/** 一次歌单同步的结果：成功上传 / 删除数量、失败数量与首个失败原因（带 HTTP 码）。 */
data class PlaylistSyncReport(
    val uploaded: Int = 0,
    val deleted: Int = 0,
    val failed: Int = 0,
    val firstError: String? = null
) {
    val ok: Boolean get() = failed == 0
}

/**
 * 歌单同步：把本地歌单推给服务端，并支持手动备份 / 恢复。
 *
 * 策略：
 * 1. 本地 id → 服务端 id 的映射存在本地 prefs（`klmusic_playlist_sync`），每拿到一个 id 立刻落盘；
 * 2. 没有服务端 id 的歌单 → `POST /api/playlists`，记住返回的 id；
 * 3. 已有服务端 id 的歌单 → `PUT /api/playlists/{id}` 覆盖；
 * 4. 映射里存在但本地已删除的歌单 → `DELETE /api/playlists/{id}`，并从映射移除。
 *
 * 自动同步在 IO 协程里跑：失败不影响本地歌单，但会打日志（tag PlaylistSync）、更新 [lastError]，
 * 并做节流 toast，不再静默吞掉错误。
 */
object PlaylistSyncer {

    /** 「我喜欢的音乐」在本地是收藏集合，备份时当作一个独立歌单上传，本地 id 固定。 */
    private const val FAVORITES_TITLE = "我喜欢的音乐"
    private const val FAVORITES_LOCAL_ID = "__favorites__"

    private fun isFavoritesPlaylist(name: String): Boolean = name.trim() == FAVORITES_TITLE

    /** 把收藏包成一个独立歌单，和用户自建歌单一起备份。 */
    private fun favoritesAsPlaylist(songs: List<Song>): LocalPlaylist = LocalPlaylist(
        id = FAVORITES_LOCAL_ID,
        name = FAVORITES_TITLE,
        createdAt = 0L,
        songs = songs
    )

    private const val TAG = "PlaylistSync"
    private const val SYNC_PREFS = "klmusic_playlist_sync"
    private const val KEY_SERVER_IDS = "server_ids"

    /** 本地歌单 id → 服务端 id 的映射按账号分开存，切号后不会拿别人的映射去删/改云端歌单。 */
    private fun mappingKey(context: Context): String =
        "${KEY_SERVER_IDS}_" + LibraryRepo.accountKeyOf(AuthStore.get(context).currentUser?.username)
    private const val FAILURE_TOAST_INTERVAL_MS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** 最近一次同步失败的原因（成功时清空）。 */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** 最近一次成功同步的时间戳，0 表示本次启动还没成功过。 */
    private val _lastSuccessAt = MutableStateFlow(0L)
    val lastSuccessAt: StateFlow<Long> = _lastSuccessAt.asStateFlow()

    @Volatile
    private var lastFailureToastAt = 0L

    /**
     * 自动同步：本地歌单新建 / 加歌 / 删歌 / 改名 / 删除后调用。
     * 未登录时跳过；失败只在日志与状态里体现，并按 15s 节流给一次 toast。
     */
    fun push(context: Context, playlists: List<LocalPlaylist>) {
        val appContext = context.applicationContext
        val token = AuthStore.get(appContext).token
        if (token.isNullOrBlank()) {
            Log.d(TAG, "push 跳过：未登录")
            return
        }
        val snapshot = playlists.toList()
        scope.launch {
            val report = runCatching { syncLocked(appContext, token, snapshot) }.getOrElse { e ->
                Log.d(TAG, "push 异常：${describe(e)}")
                PlaylistSyncReport(failed = snapshot.size, firstError = describe(e))
            }
            if (report.ok) {
                _lastError.value = null
                _lastSuccessAt.value = System.currentTimeMillis()
                Log.d(TAG, "push 完成：上传 ${report.uploaded} 个、删除 ${report.deleted} 个")
            } else {
                val reason = report.firstError ?: "未知错误"
                _lastError.value = reason
                val now = System.currentTimeMillis()
                if (now - lastFailureToastAt > FAILURE_TOAST_INTERVAL_MS) {
                    lastFailureToastAt = now
                    AppEvents.toast("歌单同步失败：$reason")
                }
            }
        }
    }

    /**
     * 本地删除歌单 / 从歌单删歌后立刻同步一次，并把结果（成功或失败原因）用 toast 暴露。
     *
     * 与 [push] 的区别：这里等请求真的结束、失败也一定提示（不受 15s 节流影响），
     * 因为删除是用户主动操作，必须让用户知道云端到底删没删掉。
     *
     * @param deletedPlaylists 本次本地删掉的歌单数（>0 时成功文案按「删除」措辞）。
     */
    fun pushNow(
        context: Context,
        playlists: List<LocalPlaylist>,
        deletedPlaylists: Int = 0
    ) {
        val appContext = context.applicationContext
        if (AuthStore.get(appContext).token.isNullOrBlank()) {
            Log.d(TAG, "pushNow 跳过：未登录")
            return
        }
        val snapshot = playlists.toList()
        scope.launch {
            val report = backupNow(appContext, snapshot)
            if (report.ok) {
                AppEvents.toast(
                    if (deletedPlaylists > 0) "云端歌单已删除"
                    else "云端歌单已更新"
                )
            } else {
                AppEvents.toast("云端同步失败：${report.firstError ?: "未知错误"}")
            }
        }
    }

    /** 手动「备份歌单到云端」：等全部请求结束再返回，结果交给调用方 toast。 */
    suspend fun backupNow(context: Context, playlists: List<LocalPlaylist>): PlaylistSyncReport {
        val appContext = context.applicationContext
        val token = AuthStore.get(appContext).token
            ?: return PlaylistSyncReport(failed = 1, firstError = "登录已失效，请重新登录")
        return try {
            val report = syncLocked(appContext, token, playlists.toList())
            if (report.ok) {
                _lastError.value = null
                _lastSuccessAt.value = System.currentTimeMillis()
            } else {
                _lastError.value = report.firstError
            }
            report
        } catch (e: Exception) {
            val msg = describe(e)
            Log.d(TAG, "备份异常：$msg")
            _lastError.value = msg
            PlaylistSyncReport(failed = playlists.size, firstError = msg)
        }
    }

    /** 「从云端恢复」结果：新增歌单数、补充歌曲数、失败数与首个失败原因。 */
    data class RestoreReport(
        val addedPlaylists: Int = 0,
        val filledSongs: Int = 0,
        val failed: Int = 0,
        val firstError: String? = null,
        /** 云端返回的歌单条数：用来区分「云端真的空」和「云端有，但本地都齐了」。 */
        val remoteCount: Int = 0
    ) {
        val ok: Boolean get() = failed == 0
        val empty: Boolean get() = ok && remoteCount == 0
    }

    /**
     * 「从云端恢复」：拉取云端歌单合并到本地。
     * 按歌单名去重——本地已有同名歌单只补缺失歌曲，不覆盖、不删除本地内容。
     */
    suspend fun restore(context: Context): RestoreReport {
        val appContext = context.applicationContext
        val token = AuthStore.get(appContext).token
            ?: return RestoreReport(failed = 1, firstError = "登录已失效，请重新登录")
        Log.d(TAG, "GET /api/playlists 拉取云端歌单")
        val remote = try {
            AuthApi.listPlaylists(token)
        } catch (e: Exception) {
            val msg = describe(e)
            Log.d(TAG, "拉取云端歌单失败：$msg")
            return RestoreReport(failed = 1, firstError = msg)
        }
        if (remote.isEmpty()) return RestoreReport(remoteCount = 0)
        val library = LibraryRepo.get(appContext)
        var addedPlaylists = 0
        var filledSongs = 0
        remote.forEach { item ->
            // 「我喜欢的音乐」恢复成收藏本身，不再新建同名歌单
            if (isFavoritesPlaylist(item.name)) {
                filledSongs += library.mergeFavorites(item.songs)
                return@forEach
            }
            val local = library.playlists.value.firstOrNull { it.name.trim() == item.name.trim() }
            val localId = if (local != null) {
                filledSongs += library.mergeSongsFromCloud(local.id, item.songs)
                local.id
            } else {
                addedPlaylists++
                library.createPlaylistFromCloud(item.name, item.songs).id
            }
            // 立刻写映射：之后的自动同步走 PUT，不会再重复 POST 出一堆同名歌单
            rememberMapping(appContext, localId, item.serverId)
        }
        Log.d(TAG, "恢复完成：新增 $addedPlaylists 个歌单、补充 $filledSongs 首歌")
        return RestoreReport(addedPlaylists, filledSongs, 0, null, remoteCount = remote.size)
    }

    // ------------------------------------------------------------ 内部实现

    private suspend fun syncLocked(
        context: Context,
        token: String,
        playlists: List<LocalPlaylist>
    ): PlaylistSyncReport = mutex.withLock {
        val prefs = context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        val mapKey = mappingKey(context)
        val mapping = readMapping(prefs, mapKey)
        // 收藏作为独立歌单一起备份；用户若自建了同名歌单，避免重复只留收藏这一份
        val favorites = LibraryRepo.get(context).favorites.value
        val uploadable = playlists.filterNot { isFavoritesPlaylist(it.name) } + favoritesAsPlaylist(favorites)
        val localIds = uploadable.map { it.id }.toSet()
        var uploaded = 0
        var deleted = 0
        var failed = 0
        var firstError: String? = null

        fun noteFailure(e: Throwable) {
            failed++
            if (firstError == null) firstError = describe(e)
        }

        // 1. 本地已不存在的歌单 → 服务端一并删除
        mapping.keys().asSequence().filterNot { it in localIds }.toList().forEach { localId ->
            val serverId = mapping.optString(localId)
            if (serverId.isBlank() || serverId == "null") {
                mapping.remove(localId)
                return@forEach
            }
            try {
                Log.d(TAG, "DELETE /api/playlists/$serverId (local=$localId)")
                AuthApi.deletePlaylist(token, serverId)
                deleted++
            } catch (e: Exception) {
                Log.d(TAG, "DELETE /api/playlists/$serverId 失败：${describe(e)}")
                noteFailure(e)
            } finally {
                mapping.remove(localId)
                writeMapping(prefs, mapKey, mapping)
            }
        }

        // 2. 逐条上传 / 覆盖（uploadable = 自建歌单 + 独立的收藏歌单）
        uploadable.forEach { playlist ->
            val existing = mapping.optString(playlist.id).takeIf { it.isNotBlank() && it != "null" }
            try {
                if (existing != null) {
                    Log.d(TAG, "PUT /api/playlists/$existing name=${playlist.name} songs=${playlist.songs.size}")
                    AuthApi.updatePlaylist(token, existing, playlist)
                } else {
                    Log.d(TAG, "POST /api/playlists name=${playlist.name} songs=${playlist.songs.size}")
                    val serverId = AuthApi.createPlaylist(token, playlist)
                    mapping.put(playlist.id, serverId)
                    writeMapping(prefs, mapKey, mapping)
                    Log.d(TAG, "POST /api/playlists 成功 -> serverId=$serverId")
                }
                uploaded++
            } catch (e: Exception) {
                val code = (e as? AuthException)?.statusCode
                Log.d(TAG, "歌单「${playlist.name}」同步失败：${describe(e)}")
                // 服务端歌单被外部删掉（404）→ 清映射，下次按新建处理
                if (code == 404 || (e.message ?: "").contains("404")) {
                    mapping.remove(playlist.id)
                    writeMapping(prefs, mapKey, mapping)
                }
                noteFailure(e)
            }
        }
        PlaylistSyncReport(uploaded = uploaded, deleted = deleted, failed = failed, firstError = firstError)
    }

    private fun readMapping(prefs: SharedPreferences, key: String): JSONObject =
        runCatching { JSONObject(prefs.getString(key, null) ?: "{}") }
            .getOrElse { JSONObject() }

    private fun writeMapping(prefs: SharedPreferences, key: String, mapping: JSONObject) {
        prefs.edit().putString(key, mapping.toString()).apply()
    }

    private fun rememberMapping(context: Context, localId: String, serverId: String) {
        if (localId.isBlank() || serverId.isBlank()) return
        val prefs = context.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
        synchronized(this) {
            val mapKey = mappingKey(context)
            val mapping = readMapping(prefs, mapKey)
            mapping.put(localId, serverId)
            writeMapping(prefs, mapKey, mapping)
        }
    }

    /** 失败原因：AuthException 带上 HTTP 码，其它异常带上类名。 */
    private fun describe(e: Throwable): String = when (e) {
        is AuthException -> "HTTP ${e.statusCode ?: "?"}：${e.message ?: "未知错误"}"
        else -> "${e.javaClass.simpleName}：${e.message ?: "未知错误"}"
    }
}
