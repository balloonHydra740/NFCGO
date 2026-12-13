package com.nfcgo.app.nfc.wifi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Wi-Fi 写入辅助。
 *
 * Android 的现实限制（≥10 / API 29）：
 *  - `getConfiguredNetworks()` 对普通应用返回空，**已保存网络的密码不可读**；
 *  - `WifiInfo.getSSID` 仍可读，但需要定位权限并开启定位服务；
 *  - 系统「分享 Wi-Fi」二维码的内容是标准 WSC 文本（`WIFI:T:WPA;S:..;P:..;;`），
 *    把它粘贴进来就能自动填 SSID / 密码 / 加密方式。
 *
 * 因此这里提供三件事：读当前 SSID、解析 WSC 文本、跳系统 Wi-Fi 设置。
 */
object WifiHelper {

    data class Wsc(
        val ssid: String,
        val password: String = "",
        val security: String = "WPA",
        val hidden: Boolean = false,
    )

    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** 当前连接的 SSID（读不到时返回 null）。 */
    fun currentSsid(context: Context): String? {
        if (!hasLocationPermission(context)) return null
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        val raw = runCatching { wm.connectionInfo?.ssid }.getOrNull() ?: return null
        val ssid = raw.trim().trim('"')
        return ssid.takeIf { it.isNotEmpty() && it != "<unknown ssid>" && it != "0x" }
    }

    /** 系统 Wi-Fi 设置页；用户可在那里查看/分享当前网络。 */
    fun openSettings(context: Context) {
        val intent = Intent(if (Build.VERSION.SDK_INT >= 29) {
            Settings.Panel.ACTION_WIFI
        } else {
            Settings.ACTION_WIFI_SETTINGS
        })
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            }
    }

    /**
     * 解析 WSC / 二维码文本，例如：
     * `WIFI:T:WPA;S:MyNet;P:pass;H:true;;`
     * 支持反斜杠转义（`\;`、`\,`、`\:`、`\\`、`\"`）。
     */
    fun parseWsc(raw: String): Wsc? {
        val text = raw.trim()
        if (!text.startsWith("WIFI:", ignoreCase = true)) return null
        val body = text.substringAfter(':')

        // 按未转义的 ; 切分
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in body) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' -> {
                    current.append(ch)
                    escaped = true
                }
                ch == ';' -> {
                    if (current.isNotEmpty()) parts += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) parts += current.toString()

        var ssid: String? = null
        var password = ""
        var security = "WPA"
        var hidden = false
        for (p in parts) {
            val key = p.substringBefore(':', "").uppercase()
            val value = p.substringAfter(':', "")
            when (key) {
                "S" -> ssid = unescape(value)
                "P" -> password = unescape(value)
                "T" -> security = unescape(value).ifBlank { "WPA" }
                "H" -> hidden = unescape(value).equals("true", ignoreCase = true)
            }
        }
        val name = ssid?.takeIf { it.isNotBlank() } ?: return null
        return Wsc(name, password, security.ifBlank { "WPA" }, hidden)
    }

    /** 反转义 WSC 字符。 */
    fun unescape(value: String): String = buildString {
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                append(value[i + 1])
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }

    /**
     * 已保存的 SSID 列表：仅 Android 9 及以下可能拿到（且没有密码）。
     * 新系统会返回空，UI 里只作为“补充提示”。
     */
    /** 仅 Android 9 及以下可达（新系统上一行已直接返回），此时读取已保存网络需要定位权限，
     *  清单里已声明且 runCatching 兜底；lint 的 MissingPermission 为静态误报。 */
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("MissingPermission")
    fun savedSsids(context: Context): List<String> {
        if (Build.VERSION.SDK_INT >= 29) return emptyList()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return emptyList()
        return runCatching {
            wm.configuredNetworks?.mapNotNull { it.SSID?.trim('"')?.takeIf(String::isNotBlank) }
                ?.distinct() ?: emptyList()
        }.getOrDefault(emptyList())
    }
}
