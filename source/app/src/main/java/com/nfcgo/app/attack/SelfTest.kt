package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nfcgo.app.data.BlockData
import com.nfcgo.app.nfc.music.MusicLinks
import com.nfcgo.app.nfc.ndef.NdefStudio
import com.nfcgo.app.nfc.wifi.WifiHelper
import com.nfcgo.app.nfc.media.MediaCompressor
import com.nfcgo.app.data.MifareClassicDump
import com.nfcgo.app.data.SectorDump
import java.io.File

/**
 * 纯逻辑自检：Crypto1 位序、mfkey64 恢复、魔法卡块 0 / BCC、访问位解码、伪造字段定位。
 *
 * 有 NFC 的部分必须在真机上验证；这里的项目都可以在模拟器上跑，
 * 也可以用 `adb shell am broadcast -a com.nfcgo.app.SELFTEST` 触发后看 logcat。
 */
object SelfTest {

    const val TAG = "NFCGO_SELFTEST"

    fun runAll(): List<String> {
        val lines = mutableListOf<String>()
        lines += "== Crypto1 / mfkey64 =="
        lines += M1Crypto.selfTest()

        lines += "== 块 0 / BCC =="
        run {
            val b0 = "14579F69".hexToBytes() + byteArrayOf(0) +
                byteArrayOf(0x08, 0x04, 0x00) + ByteArray(8)
            val fixed = MagicCard.fixBlock0Bcc(b0)
            val expect = (0x14 xor 0x57 xor 0x9F xor 0x69).toByte()
            lines += if (fixed[4] == expect) "BCC 计算：通过（%02X）".format(expect)
            else "BCC 计算：失败（%02X != %02X）".format(fixed[4], expect)
        }

        lines += "== 访问位解码 =="
        run {
            val t = M1DumpEngine.accessBits("FF078069")
            // FF 07 80：C1=0000 C2=0000 C3=1000（只有尾块 0 号权限位为 1）
            lines += if (t != null && t.first == 0 && t.second == 0 && t.third == 8)
                "访问位 FF078069：通过（C1=0000 C2=0000 C3=1000）"
            else "访问位 FF078069：失败（$t）"
        }

        lines += "== 伪造字段定位 =="
        run {
            val dump = sampleDump()
            val fields = Forge.findFields(dump)
            lines += "样例卡识别到 ${fields.size} 个字段：${fields.joinToString { it.readable }}"
            val shifted = Forge.shiftDates(dump, 1)
            val after = Forge.findFields(shifted).map { it.readable }
            lines += if (after.contains("2027-11-22") && fields.any { it.readable == "2026-11-22" })
                "有效期 +1 年：通过（2026-11-22 → 2027-11-22）"
            else "有效期 +1 年：失败（${fields.map { it.readable }} → $after）"
        }

        lines += "== .mfd 导出/解析 =="
        run {
            val dump = sampleDump()
            val mfd = M1DumpEngine.toMfd(dump)
            val back = M1DumpEngine.fromMfd(mfd)
            lines += if (mfd.size == dump.sectors.sumOf { it.blocks.size } * 16 && back != null)
                ".mfd 往返：通过（${mfd.size} 字节，${back.sectorCount} 扇区）"
            else ".mfd 往返：失败"
        }

        lines += "== 终端策略 =="
        run {
            val plan = Bypass.plan(
                com.nfcgo.app.data.NfcCard(
                    id = "t", name = "自检", createdAt = 0, uidHex = "14579F69",
                    techList = listOf("android.nfc.tech.MifareClassic"),
                    tagType = "MIFARE Classic 1K", sizeBytes = 1024, mifareClassic = sampleDump(),
                ),
            )
            lines += "策略档位：${plan.steps.size} 步，画像=${plan.profile}"
            lines += if (plan.steps.size == 3) "终端策略：通过" else "终端策略：失败"
        }

        lines += "== NDEF 记录工厂 =="
        run {
            var pass = 0
            var fail = 0
            fun check(name: String, block: () -> Boolean) {
                if (block()) pass++ else {
                    fail++
                    lines += "  ✗ $name"
                }
            }

            val text = NdefStudio.build(NdefStudio.Draft.Text("hello", "zh")).getOrNull()
            check("文本记录") {
                val p = text?.message?.records?.firstOrNull()?.payload
                p != null && p.size > 3 && String(p, Charsets.UTF_8).endsWith("hello")
            }

            val url = NdefStudio.build(NdefStudio.Draft.Website("example.com")).getOrNull()
            check("网址记录") {
                val r = url?.message?.records?.firstOrNull()
                r != null && String(r.type) == "U" && r.payload.isNotEmpty()
            }

            val wifi = NdefStudio.build(
                NdefStudio.Draft.Wifi("Lab;5G", "p@ss;word", "WPA"),
            ).getOrNull()
            check("Wi-Fi 转义") {
                val payload = wifi?.message?.records?.firstOrNull()?.payload
                    ?.let { String(it, Charsets.UTF_8) } ?: ""
                payload.contains("S:Lab\\;5G") && payload.contains("P:p@ss\\;word") &&
                    payload.contains("T:WPA")
            }

            val bt = NdefStudio.build(
                NdefStudio.Draft.Bluetooth("AA:BB:CC:DD:EE:FF", "NFCGO"),
            ).getOrNull()
            check("蓝牙 OOB 小端 MAC") {
                val r = bt?.message?.records?.firstOrNull()
                val p = r?.payload
                p != null && p.size == 2 + 6 + 2 + 5 &&
                    String(r.type) == "application/vnd.bluetooth.ep.oob" &&
                    (p[2].toInt() and 0xFF) == 0xFF &&
                    (p[7].toInt() and 0xFF) == 0xAA
            }

            val aar = NdefStudio.build(NdefStudio.Draft.Text("x"), "com.nfcgo.app").getOrNull()
            check("AAR 附加") {
                val records = aar?.message?.records
                records != null && records.size == 2 &&
                    String(records[1].type) == "android.com:pkg" &&
                    String(records[1].payload) == "com.nfcgo.app"
            }

            val empty = NdefStudio.build(NdefStudio.Draft.Text(""))
            check("空内容被拒绝") { empty.isFailure }

            val netease = MusicLinks.detect("https://music.163.com/song?id=1901371647")
            check("网易云深链") {
                netease?.songId == "1901371647" && netease.uri == "orpheus://song/1901371647"
            }
            val spotify = MusicLinks.detect(
                "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=abc",
            )
            check("Spotify 深链") {
                spotify?.uri == "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
            }
            val youtu = MusicLinks.detect("https://youtu.be/dQw4w9WgXcQ")
            check("YouTube 短链") {
                youtu?.uri?.contains("v=dQw4w9WgXcQ") == true
            }
            check("未知链接不误判") {
                MusicLinks.detect("https://example.com/song?id=1") == null
            }
            val dedupe = NdefStudio.build(
                NdefStudio.Draft.AppLaunch("com.nfcgo.app"),
                "com.nfcgo.app",
            ).getOrNull()
            check("AAR 去重") { dedupe?.message?.records?.size == 1 }
            val wifi3 = NdefStudio.build(NdefStudio.Draft.Wifi("x", "p", "WPA3")).getOrNull()
            check("Wi-Fi 安全类型归一") {
                val payload = wifi3?.message?.records?.firstOrNull()?.payload
                    ?.let { String(it, Charsets.UTF_8) } ?: ""
                payload.contains("T:SAE")
            }
            val vcard = NdefStudio.build(
                NdefStudio.Draft.Contact(
                    name = "张三",
                    org = "ACME; Inc",
                    title = "工程师",
                    phone = "13800138000",
                    email = "a@b.com",
                    url = "example.com",
                    address = "北京, 朝阳",
                    note = "备注\n第二行",
                ),
            ).getOrNull()
            check("名片 vCard") {
                val r = vcard?.message?.records?.firstOrNull()
                val text = r?.payload?.let { String(it, Charsets.UTF_8) } ?: ""
                String(r?.type ?: ByteArray(0)) == "text/vcard" &&
                    text.startsWith("BEGIN:VCARD") &&
                    text.contains("FN:张三") &&
                    text.contains("ORG:ACME\\; Inc") &&
                    text.contains("NOTE:备注\\n第二行") &&
                    text.contains("\r\n")
            }
            check("名片必填校验") {
                NdefStudio.build(NdefStudio.Draft.Contact("")).isFailure
            }
            val wsc = WifiHelper.parseWsc("WIFI:T:WPA;S:My\\;Net;P:pa\\;ss;H:true;;")
            check("Wi-Fi 二维码解析") {
                wsc?.ssid == "My;Net" && wsc.password == "pa;ss" && wsc.hidden
            }
            check("Wi-Fi 非法内容拒绝") { WifiHelper.parseWsc("hello") == null }

            // 二维码：用 ZXing 生成，再走 App 自己的解码路径
            run {
                val payload = "WIFI:T:WPA;S:QrNet;P:pw12345;;"
                val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
                    payload,
                    com.google.zxing.BarcodeFormat.QR_CODE,
                    320,
                    320,
                )
                val qr = android.graphics.Bitmap.createBitmap(
                    320, 320, android.graphics.Bitmap.Config.ARGB_8888,
                )
                val black = android.graphics.Color.BLACK
                val white = android.graphics.Color.WHITE
                for (x in 0 until 320) {
                    for (y in 0 until 320) {
                        qr.setPixel(x, y, if (matrix.get(x, y)) black else white)
                    }
                }
                val decoded = com.nfcgo.app.ui.scan.QrDecoder.decodeBitmap(qr)
                check("二维码解码") {
                    decoded == payload && WifiHelper.parseWsc(decoded)?.ssid == "QrNet"
                }
                qr.recycle()
            }

            lines += "NDEF 记录工厂：$pass 通过 / $fail 失败"
        }

        lines += "== 媒体压缩 =="
        run {
            val bmp = android.graphics.Bitmap.createBitmap(1200, 900, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val paint = android.graphics.Paint()
            // 渐变 + 少量色块：比纯噪声更接近真实照片
            paint.shader = android.graphics.LinearGradient(
                0f, 0f, 1200f, 900f,
                intArrayOf(
                    android.graphics.Color.rgb(24, 40, 80),
                    android.graphics.Color.rgb(220, 120, 40),
                    android.graphics.Color.rgb(240, 240, 220),
                ),
                null, android.graphics.Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, 1200f, 900f, paint)
            paint.shader = null
            val rnd = java.util.Random(7)
            for (i in 0 until 300) {
                paint.color = android.graphics.Color.rgb(
                    rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256),
                )
                canvas.drawCircle(
                    rnd.nextFloat() * 1200f, rnd.nextFloat() * 900f,
                    6f + rnd.nextFloat() * 30f, paint,
                )
            }
            val raw = java.io.ByteArrayOutputStream().also {
                bmp.compress(if (android.os.Build.VERSION.SDK_INT >= 30) android.graphics.Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") android.graphics.Bitmap.CompressFormat.WEBP, 60, it)
            }.toByteArray()
            val attempts = listOf(4096, 2048, 888, 492).map { target ->
                target to MediaCompressor.compressBitmapToFit(bmp, target)?.size
            }
            lines += "原图 1200×900 WebP q60 = ${raw.size} 字节"
            lines += "压缩结果：" + attempts.joinToString("，") { (t, s) ->
                "$t→${s?.toString() ?: "未达成"}"
            }
            val bytes = MediaCompressor.compressBitmapToFit(bmp, 888)
            lines += if (bytes != null && bytes.size <= 888) {
                "图片压缩到 888B：通过（${bytes.size} 字节，建议 ${MediaCompressor.suggestCapacity(bytes.size)}）"
            } else {
                "图片压缩到 888B：失败（${bytes?.size ?: 0} 字节）"
            }
            val tight = MediaCompressor.compressBitmapToFit(bmp, 492)
            lines += if (tight != null) {
                "492B 极限：可达（${tight.size} 字节）"
            } else {
                "492B 极限：不可达（WebP 编码本身约 600B，图片请用 NTAG215 / 216）"
            }
            bmp.recycle()
        }

        return lines
    }

    /** 构造一张形状真实、含 BCD 日期与计数的样例卡（1K）。 */
    fun sampleDump(): MifareClassicDump {
        val sectors = (0 until 16).map { s ->
            val blocks = mutableListOf<BlockData>()
            for (i in 0 until 4) {
                val data = ByteArray(16)
                if (s == 1 && i == 0) {
                    // 2026-11-22 + 计数
                    data[0] = 0x20; data[1] = 0x26; data[2] = 0x11; data[3] = 0x22
                    data[8] = 0x2A; data[9] = 0x00
                }
                if (i == 3) {
                    data[0] = 0xFF.toByte(); data[1] = 0xFF.toByte(); data[2] = 0xFF.toByte()
                    data[3] = 0xFF.toByte(); data[4] = 0xFF.toByte(); data[5] = 0xFF.toByte()
                    data[6] = 0xFF.toByte(); data[7] = 0x07; data[8] = 0x80.toByte()
                    data[9] = 0x69; data[10] = 0xFF.toByte(); data[11] = 0xFF.toByte()
                    data[12] = 0xFF.toByte(); data[13] = 0xFF.toByte()
                    data[14] = 0xFF.toByte(); data[15] = 0xFF.toByte()
                }
                blocks += BlockData(i, data.toHex(), true)
            }
            SectorDump(
                index = s,
                blocks = blocks,
                keyAHex = "A0A1A2A3A4A5",
                keyBHex = "FFFFFFFFFFFF",
                accessBitsHex = "FF078069",
                authKeyType = "字典",
            )
        }
        return MifareClassicDump("MIFARE Classic 1K（自检样例）", 16, sectors)
    }

    fun writeLog(context: Context, lines: List<String>) {
        runCatching {
            File(context.filesDir, "selftest.txt").writeText(lines.joinToString("\n"))
        }
    }
}

/** `adb shell am broadcast -a com.nfcgo.app.SELFTEST`：跑自检并写 logcat / files/selftest.txt。 */
class SelfTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        Thread {
            val lines = runCatching { SelfTest.runAll() }
                .getOrElse { listOf("自检异常：${it.stackTraceToString()}") }
            lines.forEach { Log.i(SelfTest.TAG, it) }
            SelfTest.writeLog(app, lines)
            Log.i(SelfTest.TAG, "DONE ")
        }.start()
    }
}
