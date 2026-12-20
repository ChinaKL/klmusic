package com.klmusic.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 服务端发布的一个版本。 */
data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val size: Long,
    val md5: String,
    val notes: String,
    val url: String
)

/**
 * 云端更新：从自己的服务器取版本信息并下载 APK。
 *
 * 服务器接口（由 后端 提供）：
 *   GET /api/update/latest -> {ok, latest:{versionName, versionCode, size, md5, notes, url}}
 *   GET /apk/<文件名>      -> APK 本体
 */
object UpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 有没有比当前安装版本更新的包；没有或网络失败返回 null。 */
    suspend fun check(currentVersionCode: Int): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("$AUTH_BASE_URL/api/update/latest")
                .header("X-App-Key", APP_KEY)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val text = response.body?.string().orEmpty()
                val json = JSONObject(text)
                if (!json.optBoolean("ok")) return@use null
                val latest = json.optJSONObject("latest") ?: return@use null
                val info = UpdateInfo(
                    versionName = latest.optString("versionName"),
                    versionCode = latest.optInt("versionCode"),
                    size = latest.optLong("size"),
                    md5 = latest.optString("md5"),
                    notes = latest.optString("notes"),
                    url = resolveMediaUrl(latest.optString("url")).orEmpty()
                )
                if (info.versionCode <= currentVersionCode || info.url.isBlank()) null else info
            }
        }.getOrNull()
    }

    /** 下载到私有缓存目录，校验 md5，返回文件。 */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "KLMusic-${info.versionName}.apk")
        if (target.exists() && target.length() == info.size && info.md5.isNotBlank() &&
            md5(target) == info.md5
        ) {
            return@withContext target
        }
        val request = Request.Builder().url(info.url).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("下载失败（HTTP ${response.code}）")
            val body = response.body ?: throw IllegalStateException("下载失败：响应为空")
            val total = if (body.contentLength() > 0) body.contentLength() else info.size
            target.delete()
            var done = 0L
            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (info.md5.isNotBlank() && md5(target) != info.md5) {
            target.delete()
            throw IllegalStateException("安装包校验失败，请重试")
        }
        target
    }

    /** 是否已允许“安装未知应用”。未授权就不要盲目拉起安装器，否则只会静默失败。 */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 跳系统设置让用户给本应用开“安装未知应用”。 */
    fun openInstallPermission(context: Context) {
        val intent = Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** 清掉除当前版本外的所有已下载安装包（安装完成后下次启动执行）。 */
    fun cleanupOldApks(context: Context, currentVersionCode: Int) {
        runCatching {
            val dir = File(context.cacheDir, "updates")
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { f ->
                if (!f.name.startsWith("KLMusic-")) return@forEach
                val ver = f.name.removePrefix("KLMusic-").removeSuffix(".apk")
                val code = versionCodeOf(ver)
                if (code == 0 || code <= currentVersionCode) f.delete()
            }
        }
    }

    private fun versionCodeOf(name: String): Int = runCatching {
        val parts = name.split(".").map { it.toIntOrNull() ?: 0 }
        (parts.getOrElse(0) { 0 }) * 10000 + (parts.getOrElse(1) { 0 }) * 100 + (parts.getOrElse(2) { 0 })
    }.getOrDefault(0)

    /** 调起系统安装器（需要清单里的 REQUEST_INSTALL_PACKAGES 与 FileProvider）。 */
    fun install(context: Context, apk: File) {
        if (!apk.exists() || apk.length() == 0L) {
            throw IllegalStateException("安装包不存在或为空，请重新下载")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // 出错要让调用方看到，而不是静默吞掉
        runCatching { context.startActivity(intent) }
            .onFailure { e ->
                android.util.Log.e("UpdateChecker", "调起安装器失败", e)
                throw IllegalStateException("无法调起安装器：${e.message ?: e.javaClass.simpleName}")
            }
    }

    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
