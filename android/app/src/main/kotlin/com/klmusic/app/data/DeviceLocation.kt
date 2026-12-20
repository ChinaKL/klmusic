package com.klmusic.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat

/**
 * 登录/注册时上报的定位。
 *
 * 只读「最后一次已知位置」（GPS / 网络两种 provider 取较新的那个），不主动开 GPS、不常驻监听，
 * 因此拿到的是系统缓存的位置，秒回、不耗电。没有定位权限或没有缓存值时返回 null，
 * 服务端就只记录 IP 大致位置。
 */
object DeviceLocation {

    data class Fix(val lat: Double, val lon: Double, val acc: Float)

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context): Fix? {
        if (!hasPermission(context)) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val candidates = listOfNotNull(
            runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull(),
            runCatching { manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
            runCatching { manager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull()
        )
        val best = candidates.maxByOrNull { it.time } ?: return null
        if (best.latitude == 0.0 && best.longitude == 0.0) return null
        return Fix(best.latitude, best.longitude, if (best.hasAccuracy()) best.accuracy else 0f)
    }
}
