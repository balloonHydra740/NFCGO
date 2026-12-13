package com.nfcgo.app.nfc.bt

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 蓝牙已配对设备读取。
 *
 * Android 12（API 31）起需要 `BLUETOOTH_CONNECT` 运行时权限；旧版本只需要 `BLUETOOTH`。
 * 拿到的是系统里已经配对/连接过的设备（名称 + MAC），正好可以填进蓝牙 OOB 记录。
 */
object BluetoothHelper {

    data class Paired(val name: String, val mac: String)

    fun permission(): String? =
        if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else null

    fun hasPermission(context: Context): Boolean {
        val p = permission() ?: return true
        return ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    }

    fun isBluetoothOn(context: Context): Boolean = runCatching {
        // Android 12+ 读 adapter 状态也要求 BLUETOOTH_CONNECT，没权限直接当未开启
        if (!hasPermission(context)) return false
        val manager = context.applicationContext
            .getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter?.isEnabled == true
    }.getOrDefault(false)

    /** 跳系统蓝牙设置，让用户打开蓝牙或管理配对。 */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    /**
     * 已配对设备；无权限或蓝牙关闭时返回空列表（不抛异常）。
     * 下面访问 bondedDevices / device.name 均已先做 [hasPermission] 检查并用 runCatching 兜底，
     * lint 的 MissingPermission 是静态检查看不穿 runCatching，这里显式说明。
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun pairedDevices(context: Context): List<Paired> {
        if (!hasPermission(context)) return emptyList()
        if (!isBluetoothOn(context)) return emptyList()
        return runCatching {
            val manager = context.applicationContext
                .getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            manager?.adapter?.bondedDevices
                ?.mapNotNull { device ->
                    val mac = runCatching { device.address }.getOrNull()
                        ?.takeIf { it.matches(Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")) }
                        ?: return@mapNotNull null
                    val name = runCatching { device.name }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: "未命名设备"
                    Paired(name, mac.uppercase())
                }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()
        }.getOrDefault(emptyList())
    }
}
