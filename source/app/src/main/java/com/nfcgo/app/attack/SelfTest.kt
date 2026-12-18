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
import com.nfcgo.app.nfc.media.MediaLinks
import com.nfcgo.app.nfc.media.MediaEntryType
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

            // 写块 0 前必须按 UID 重算 BCC：源卡带了过期的 BCC 时，校准后才能过防冲突。
            val stale = b0.copyOf(); stale[4] = 0x00
            val recalibrated = com.nfcgo.app.nfc.MifareSafety.fixBlock0Bcc(stale, 4)
            lines += if (recalibrated[4] == expect && recalibrated.copyOfRange(0, 4).contentEquals(b0.copyOfRange(0, 4)))
                "块 0 BCC 校准：通过（过期 BCC 已按 UID 修正）"
            else "块 0 BCC 校准：失败"
        }

        lines += "== 访问位解码与写砖防护 =="
        run {
            val t = M1DumpEngine.accessBits("FF078069")
            // FF 07 80：C1=0000 C2=0000 C3=1000（只有尾块 0 号权限位为 1）
            lines += if (t != null && t.first == 0 && t.second == 0 && t.third == 8)
                "访问位 FF078069：通过（C1=0000 C2=0000 C3=1000）"
            else "访问位 FF078069：失败（$t）"

            // 合法组合必须通过，非法（全 00 / 全 FF / 取反关系错）必须拒绝——
            // 这条断言守住“写尾块前校验”，防止把访问位写坏导致扇区锁死。
            // validTrailerHex 要求完整 16 字节尾块（KeyA6 + 访问位4 + KeyB6），这里补齐两侧密钥。
            val key = "FFFFFFFFFFFF"
            fun trailer(access: String) = key + access + key
            val legal = listOf("FF078069", "7F078869", "08778F69", "FF00F069").map(::trailer)
            val illegal = listOf("00000000", "FFFFFFFF", "12345678", "FF070069").map(::trailer)
            val legalOk = legal.all { com.nfcgo.app.nfc.MifareSafety.validTrailerHex(it) }
            val illegalRejected = illegal.all { !com.nfcgo.app.nfc.MifareSafety.validTrailerHex(it) }
            lines += if (legalOk && illegalRejected)
                "访问位合法性校验：通过（合法 ${legal.size} 全收 / 非法 ${illegal.size} 全拒）"
            else "访问位合法性校验：失败（legal=$legalOk illegal=$illegalRejected）"

            // 出厂尾块本身必须合法，否则格式化会写入坏访问位。
            lines += if (com.nfcgo.app.nfc.MifareSafety.validTrailer(com.nfcgo.app.nfc.MifareSafety.factoryTrailer()))
                "出厂尾块合法：通过"
            else "出厂尾块合法：失败"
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

            // 主流媒体解析（离线，只测 URL 识别与 Draft 构建）
            val ytVideo = MediaLinks.detect(
                "分享 https://www.youtube.com/watch?v=APIXKzYgImM&list=RDh3EJICKwITw",
            )
            check("YouTube 视频双模式") {
                ytVideo?.type == MediaEntryType.VIDEO &&
                    ytVideo.id == "APIXKzYgImM" &&
                    ytVideo.uri == "https://www.youtube.com/watch?v=APIXKzYgImM" &&
                    ytVideo.deepLink == "vnd.youtube://APIXKzYgImM"
            }
            val ytShort = MediaLinks.detect("https://youtu.be/APIXKzYgImM")
            check("YouTube 短链") {
                ytShort?.type == MediaEntryType.VIDEO && ytShort.id == "APIXKzYgImM"
            }
            val ytChannel = MediaLinks.detect("https://www.youtube.com/@CG5")
            check("YouTube 频道主页") {
                ytChannel?.type == MediaEntryType.PROFILE && ytChannel.id == "CG5"
            }
            val ghRepo = MediaLinks.detect("https://github.com/balloonHydra740/NFCGO")
            check("GitHub 仓库") {
                ghRepo?.type == MediaEntryType.REPOSITORY &&
                    ghRepo.id == "balloonHydra740/NFCGO"
            }
            val ghUser = MediaLinks.detect("https://github.com/balloonHydra740")
            check("GitHub 个人主页") {
                ghUser?.type == MediaEntryType.PROFILE && ghUser.id == "balloonHydra740"
            }
            val xPost = MediaLinks.detect("https://x.com/YunJiu/status/2131930604841079081")
            check("X 推文双模式") {
                xPost?.type == MediaEntryType.POST &&
                    xPost.id == "2131930604841079081" &&
                    xPost.uri == "https://x.com/YunJiu/status/2131930604841079081" &&
                    xPost.deepLink == "twitter://status?id=2131930604841079081"
            }
            val xUser = MediaLinks.detect("https://x.com/YunJiu")
            check("X 个人主页") {
                xUser?.type == MediaEntryType.PROFILE && xUser.id == "YunJiu"
            }
            val biliVideo = MediaLinks.detect(
                "【标题】 https://www.bilibili.com/video/BV1vZycztE4F/?share_source=copy_web",
            )
            check("B站 视频双模式") {
                biliVideo?.type == MediaEntryType.VIDEO &&
                    biliVideo.id == "BV1vZycztE4F" &&
                    biliVideo.uri == "https://www.bilibili.com/video/BV1vZycztE4F" &&
                    biliVideo.deepLink == "bilibili://video/BV1vZycztE4F"
            }
            val biliSpace = MediaLinks.detect("https://space.bilibili.com/8047632")
            check("B站 个人空间") {
                biliSpace?.type == MediaEntryType.PROFILE && biliSpace.id == "8047632"
            }
            val xhsNote = MediaLinks.detect(
                "口令 😆 https://www.xiaohongshu.com/explore/6b1cbb5e0000000014022744?xsec_token=ABC",
            )
            check("小红书 笔记保留 token") {
                xhsNote?.type == MediaEntryType.POST &&
                    xhsNote.uri.contains("xsec_token=ABC")
            }
            val xhsUser = MediaLinks.detect(
                "https://www.xiaohongshu.com/user/profile/66d86d21000000001d03004c",
            )
            check("小红书 个人主页") {
                xhsUser?.type == MediaEntryType.PROFILE &&
                    xhsUser.id == "66d86d21000000001d03004c"
            }
            val dyUser = MediaLinks.detect(
                "https://www.douyin.com/user/MS4wLjABAAAA3y0gs9xhygmvZhVEHWt5Y4aLHi9KooKSNxVQ2pslu10",
            )
            check("抖音 个人主页") {
                dyUser?.type == MediaEntryType.PROFILE &&
                    dyUser.id?.startsWith("MS4w") == true
            }
            val dyVideo = MediaLinks.detect(
                "https://www.douyin.com/user/MS4wLjABAAAAxxx?modal_id=7716036139077376635",
            )
            check("抖音 视频弹窗") {
                dyVideo?.type == MediaEntryType.VIDEO &&
                    dyVideo.id == "7716036139077376635"
            }
            check("媒体平台不误判普通网址") {
                MediaLinks.detect("https://example.com/video/BV1vZycztE4F") == null
            }
            val mediaDraft = NdefStudio.build(
                NdefStudio.Draft.MediaLink("https://www.youtube.com/watch?v=APIXKzYgImM", "YouTube"),
            ).getOrNull()
            check("媒体 Draft 构建") {
                val r = mediaDraft?.message?.records?.firstOrNull()
                r != null && String(r.type) == "U" && r.payload.isNotEmpty()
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
        // onReceive 返回后 BroadcastReceiver 不再活跃，系统随时可能回收进程，
        // 直接起线程跑长自检可能在写完结果前被杀掉。goAsync() 持有 PendingResult
        // 直到自检线程结束，保证结果能落盘。
        val pending = goAsync()
        Thread {
            try {
                val lines = runCatching { SelfTest.runAll() }
                    .getOrElse { listOf("自检异常：${it.stackTraceToString()}") }
                lines.forEach { Log.i(SelfTest.TAG, it) }
                SelfTest.writeLog(app, lines)
                Log.i(SelfTest.TAG, "DONE ")
            } finally {
                pending.finish()
            }
        }.start()
    }
}
