package com.klmusic.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** 头像选图后的本地处理：最长边 512px、JPEG 质量 80，确保结果 < 1MB。 */
object AvatarImage {

    private const val MAX_EDGE = 512
    private const val MAX_BYTES = 1024 * 1024

    /** 读取相册 Uri，返回 ≤ 1MB 的 JPEG 字节；失败返回 null。 */
    fun compress(context: Context, uri: Uri): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE * 2) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: return null
        val scaled = scaleToMaxEdge(decoded)
        if (scaled !== decoded) decoded.recycle()
        var quality = 80
        var bytes = encode(scaled, quality)
        while (bytes.size > MAX_BYTES && quality > 40) {
            quality -= 10
            bytes = encode(scaled, quality)
        }
        var current = scaled
        while (bytes.size > MAX_BYTES) {
            val width = (current.width * 0.8f).toInt().coerceAtLeast(64)
            val height = (current.height * 0.8f).toInt().coerceAtLeast(64)
            val smaller = Bitmap.createScaledBitmap(current, width, height, true)
            if (smaller !== current) current.recycle()
            current = smaller
            bytes = encode(current, quality)
        }
        if (current !== scaled) current.recycle()
        scaled.recycle()
        return bytes
    }

    private fun scaleToMaxEdge(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE) return bitmap
        val ratio = MAX_EDGE.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun encode(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }
}
