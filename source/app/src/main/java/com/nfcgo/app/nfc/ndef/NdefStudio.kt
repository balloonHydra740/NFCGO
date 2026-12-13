package com.nfcgo.app.nfc.ndef

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * NDEF 记录工厂：把用户填的内容变成一张卡片的 NDEF 消息。
 *
 * 支持的类型（都是 Android 原生可写的标准记录）：
 *  - 文本（text/plain，带语言码）
 *  - 网站 / 任意 URI
 *  - 电话（tel:）、短信（smsto:）、邮件（mailto:，带主题与正文）
 *  - Wi-Fi（WSC 文本格式 `WIFI:T:WPA;S:ssid;P:pass;H:false;;`）
 *  - 蓝牙（Bluetooth OOB，`application/vnd.bluetooth.ep.oob`，MAC 小端）
 *  - 启动应用（Android Application Record）
 *  - 应用捷径 / 深度链接（`android-app://pkg/path`）
 *  - 图片 / 音频 / 任意文件（MIME 记录，可先压缩到标签容量）
 *
 * 所有类型都可以附加一条 AAR，让手机在未安装对应 App 时跳转应用商店。
 */
object NdefStudio {

    sealed interface Draft {
        data class Text(val text: String, val lang: String = "zh") : Draft
        data class Website(val url: String) : Draft
        data class Phone(val number: String) : Draft
        data class Email(
            val address: String,
            val subject: String = "",
            val body: String = "",
        ) : Draft
        data class Sms(val number: String, val body: String = "") : Draft
        data class Wifi(
            val ssid: String,
            val password: String = "",
            val security: String = "WPA",
            val hidden: Boolean = false,
        ) : Draft
        data class Bluetooth(val mac: String, val name: String = "") : Draft
        data class AppLaunch(val pkg: String) : Draft
        data class AppShortcut(val pkg: String, val path: String = "") : Draft
        data class Media(val mime: String, val bytes: ByteArray, val label: String = "") : Draft

        /** 音乐：URI 深链 + 可选 AAR，点卡后由音乐 App 打开对应曲目。 */
        data class Music(val uri: String, val appLabel: String = "") : Draft

        /** 主流媒体：规范链接或 App 深链 + 可选 AAR，点卡后打开视频 / 主页 / 仓库。 */
        data class MediaLink(val uri: String, val appLabel: String = "") : Draft

        /** 名片：vCard 3.0，联系人 App 可直接识别。 */
        data class Contact(
            val name: String,
            val org: String = "",
            val title: String = "",
            val phone: String = "",
            val email: String = "",
            val url: String = "",
            val address: String = "",
            val note: String = "",
        ) : Draft
    }

    data class Built(val message: NdefMessage, val summary: String, val size: Int)

    /** 构建 NDEF 消息；失败时返回可读原因。 */
    fun build(draft: Draft, aarPackage: String? = null): Result<Built> {
        val main = runCatching { mainRecord(draft) }.getOrElse {
            return Result.failure(IllegalArgumentException(it.message ?: "记录构建失败"))
        }
        val records = mutableListOf(main)
        // 启动应用本身就是一条 AAR，避免写出两条相同记录
        val alreadyAar = draft is Draft.AppLaunch && draft.pkg.trim() == aarPackage?.trim()
        aarPackage?.trim()?.takeIf { it.isNotEmpty() && !alreadyAar }?.let {
            records += NdefRecord.createApplicationRecord(it)
        }
        val message = NdefMessage(records.toTypedArray())
        return Result.success(Built(message, describe(draft), message.toByteArray().size))
    }

    private fun mainRecord(draft: Draft): NdefRecord = when (draft) {
        is Draft.Text -> {
            require(draft.text.isNotBlank()) { "文本内容为空" }
            NdefRecord.createTextRecord(draft.lang.ifBlank { "zh" }, draft.text)
        }

        is Draft.Website -> {
            val url = normalizeUrl(draft.url)
            require(url.isNotBlank()) { "网址为空" }
            NdefRecord.createUri(url)
        }

        is Draft.Phone -> {
            val n = draft.number.filter { it.isDigit() || it == '+' }
            require(n.isNotEmpty()) { "电话号码为空" }
            NdefRecord.createUri("tel:$n")
        }

        is Draft.Sms -> {
            val n = draft.number.filter { it.isDigit() || it == '+' }
            require(n.isNotEmpty()) { "电话号码为空" }
            val body = draft.body
            NdefRecord.createUri(
                if (body.isBlank()) "smsto:$n" else "smsto:$n?body=${urlEncode(body)}",
            )
        }

        is Draft.Email -> {
            val addr = draft.address.trim()
            require(addr.contains("@")) { "邮件地址无效" }
            val query = buildList {
                if (draft.subject.isNotBlank()) add("subject=${urlEncode(draft.subject)}")
                if (draft.body.isNotBlank()) add("body=${urlEncode(draft.body)}")
            }
            val uri = if (query.isEmpty()) "mailto:$addr" else "mailto:$addr?${query.joinToString("&")}"
            NdefRecord.createUri(uri)
        }

        is Draft.Wifi -> {
            require(draft.ssid.isNotBlank()) { "Wi-Fi 名称为空" }
            val rawSec = draft.security.uppercase(Locale.US).ifBlank { "WPA" }
            // WSC 只认 WPA / WEP / NOPASS / SAE，别把 WPA2、WPA3 原样写进去
            val sec = when {
                rawSec.startsWith("SAE") || rawSec.startsWith("WPA3") -> "SAE"
                rawSec.startsWith("WPA") -> "WPA"
                rawSec.startsWith("WEP") -> "WEP"
                rawSec.startsWith("NOPASS") || rawSec == "OPEN" || rawSec == "开放" -> "NOPASS"
                else -> "WPA"
            }
            val payload = buildString {
                append("WIFI:")
                append("T:").append(sec).append(';')
                append("S:").append(escapeWifi(draft.ssid)).append(';')
                if (sec != "NOPASS" && draft.password.isNotEmpty()) {
                    append("P:").append(escapeWifi(draft.password)).append(';')
                }
                if (draft.hidden) append("H:true;")
                append(';')
            }
            NdefRecord.createTextRecord("zh", payload)
        }

        is Draft.Bluetooth -> {
            val mac = macToBytes(draft.mac) ?: throw IllegalArgumentException("MAC 格式应为 AA:BB:CC:DD:EE:FF")
            NdefRecord.createMime("application/vnd.bluetooth.ep.oob", bluetoothOob(mac, draft.name))
        }

        is Draft.AppLaunch -> {
            val pkg = draft.pkg.trim()
            require(pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))) { "包名无效" }
            NdefRecord.createApplicationRecord(pkg)
        }

        is Draft.AppShortcut -> {
            val pkg = draft.pkg.trim()
            require(pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))) { "包名无效" }
            val path = draft.path.trim().trimStart('/')
            val uri = if (path.isEmpty()) "android-app://$pkg" else "android-app://$pkg/$path"
            NdefRecord.createUri(uri)
        }

        is Draft.Media -> {
            require(draft.bytes.isNotEmpty()) { "内容为空" }
            require(draft.mime.contains("/")) { "MIME 类型无效" }
            NdefRecord.createMime(draft.mime, draft.bytes)
        }

        is Draft.Music -> {
            require(draft.uri.isNotBlank()) { "歌曲链接为空" }
            NdefRecord.createUri(draft.uri.trim())
        }

        is Draft.MediaLink -> {
            require(draft.uri.isNotBlank()) { "媒体链接为空" }
            NdefRecord.createUri(draft.uri.trim())
        }

        is Draft.Contact -> {
            require(draft.name.isNotBlank() || draft.phone.isNotBlank()) {
                "姓名和电话至少填一个"
            }
            NdefRecord.createMime("text/vcard", vCard(draft).toByteArray(Charsets.UTF_8))
        }
    }

    fun describe(draft: Draft): String = when (draft) {
        is Draft.Text -> "文本：${draft.text.take(40)}"
        is Draft.Website -> "网址：${normalizeUrl(draft.url)}"
        is Draft.Phone -> "电话：${draft.number}"
        is Draft.Sms -> "短信：${draft.number}"
        is Draft.Email -> "邮件：${draft.address}"
        is Draft.Wifi -> "Wi-Fi：${draft.ssid}（${draft.security}）"
        is Draft.Bluetooth -> "蓝牙：${draft.mac}"
        is Draft.AppLaunch -> "启动应用：${draft.pkg}"
        is Draft.AppShortcut -> "应用捷径：${draft.pkg}/${draft.path}"
        is Draft.Media -> "文件：${draft.mime} · ${draft.bytes.size} 字节"
        is Draft.Music -> "音乐：${draft.appLabel.ifBlank { "链接" }} · ${draft.uri.take(48)}"
        is Draft.MediaLink -> "媒体：${draft.appLabel.ifBlank { "链接" }} · ${draft.uri.take(48)}"
        is Draft.Contact -> "名片：${draft.name}${if (draft.org.isNotBlank()) " · ${draft.org}" else ""}"
    }

    /** vCard 3.0（3.0 兼容性最好，Android 联系人 App 直接识别）。行分隔符按规范用 CRLF。 */
    fun vCard(c: Draft.Contact): String = buildString {
        fun line(value: String) {
            append(value).append("\r\n")
        }
        line("BEGIN:VCARD")
        line("VERSION:3.0")
        line("FN:${vcardEscape(c.name)}")
        line("N:${vcardEscape(c.name)};;;;")
        if (c.org.isNotBlank()) line("ORG:${vcardEscape(c.org)}")
        if (c.title.isNotBlank()) line("TITLE:${vcardEscape(c.title)}")
        if (c.phone.isNotBlank()) line("TEL;TYPE=CELL:${vcardEscape(c.phone)}")
        if (c.email.isNotBlank()) line("EMAIL;TYPE=INTERNET:${vcardEscape(c.email)}")
        if (c.url.isNotBlank()) line("URL:${vcardEscape(normalizeUrl(c.url))}")
        if (c.address.isNotBlank()) line("ADR;TYPE=WORK:;;${vcardEscape(c.address)};;;;")
        if (c.note.isNotBlank()) line("NOTE:${vcardEscape(c.note)}")
        append("END:VCARD")
    }

    /** vCard 转义：反斜杠、分号、逗号、换行。 */
    fun vcardEscape(raw: String): String = buildString {
        raw.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\n' -> append("\\n")
                '\r' -> Unit
                else -> append(ch)
            }
        }
    }

    // ------------------------------------------------------------ 工具函数

    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return t
        // 已经带协议（https://、spotify:、orpheus: …）就不再补 https
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)
        return if (hasScheme) t else "https://$t"
    }

    /** Wi-Fi WSC 转义：反斜杠、分号、逗号、冒号、双引号。 */
    fun escapeWifi(value: String): String = buildString {
        value.forEach { c ->
            when (c) {
                '\\', ';', ',', ':', '"' -> append('\\').append(c)
                else -> append(c)
            }
        }
    }

    fun macToBytes(mac: String): ByteArray? {
        val parts = mac.trim().split(":", "-", ".")
            .filter { it.isNotEmpty() }
        if (parts.size != 6) return null
        val out = ByteArray(6)
        parts.forEachIndexed { i, p ->
            val v = p.toIntOrNull(16) ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /** Bluetooth OOB：2 字节小端总长度 + 6 字节小端 MAC + 可选名称属性（0x09）。 */
    fun bluetoothOob(mac: ByteArray, name: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val attr = if (nameBytes.isEmpty()) 0 else 2 + nameBytes.size
        val total = 2 + 6 + attr
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(total.toShort())
        for (i in 5 downTo 0) buf.put(mac[i])
        if (nameBytes.isNotEmpty()) {
            buf.put((nameBytes.size + 1).toByte())
            buf.put(0x09)
            buf.put(nameBytes)
        }
        return buf.array()
    }

    private fun urlEncode(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** 常见标签容量，供 UI 选择。 */
    val CAPACITIES = listOf(
        "NTAG213" to 492,
        "NTAG215" to 888,
        "NTAG216" to 2048,
        "M1 1K（NDEF）" to 700,
        "M1 4K（NDEF）" to 3000,
        "自定义" to -1,
    )
}
