package com.klmusic.app.data

import org.json.JSONObject
import okhttp3.Request
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 服务器下发的一条公告。 */
data class Notice(
    val id: Int,
    val title: String,
    val content: String,
    /** strict=强制显示（外部/返回键关不掉）；smart=智能显示（可点外部关闭） */
    val mode: String,
    /** 关闭按钮文案，后台可自由改名（如“知道了”） */
    val closeLabel: String,
    /** 关闭按钮颜色，同按钮颜色 */
    val closeColor: String,
    /** 是否显示关闭按钮（后台可关掉，只留自定义按钮） */
    val showClose: Boolean,
    val buttons: List<Button>
) {
    data class Button(
        val label: String,
        /** none=仅关闭；browser=用浏览器打开；uri=交给系统打开 */
        val action: String,
        val value: String,
        /** red / green / blue / yellow / white，后台可选 */
        val color: String
    )
}

/** 拉取公告：`GET /api/notice`。没有公告或拉取失败返回 null，不打扰用户。 */
suspend fun fetchNotice(): Notice? = withContext(Dispatchers.IO) {
    runCatching {
        val request = Request.Builder()
            .url("$AUTH_BASE_URL/api/notice")
            .header("X-App-Key", APP_KEY)
            .get()
            .build()
        okhttp3.OkHttpClient.Builder().build().newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val json = JSONObject(response.body?.string().orEmpty())
            if (!json.optBoolean("ok")) return@use null
            val n = json.optJSONObject("notice") ?: return@use null
            val arr = n.optJSONArray("buttons")
            val buttons = ArrayList<Notice.Button>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val b = arr.optJSONObject(i) ?: continue
                    val label = b.optString("label").trim()
                    if (label.isEmpty()) continue
                    buttons += Notice.Button(
                        label = label,
                        action = b.optString("action", "none"),
                        value = b.optString("value"),
                        color = b.optString("color", "blue")
                    )
                }
            }
            Notice(
                id = n.optInt("id"),
                title = n.optString("title").ifBlank { "公告" },
                content = n.optString("content"),
                mode = n.optString("mode", "smart").let { if (it == "strict") "strict" else "smart" },
                closeLabel = n.optString("closeLabel").ifBlank { "关闭" },
                closeColor = n.optString("closeColor", "blue"),
                showClose = n.optBoolean("showClose", true),
                buttons = buttons
            )
        }
    }.getOrNull()
}
