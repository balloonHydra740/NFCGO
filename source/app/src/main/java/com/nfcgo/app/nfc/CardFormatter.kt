package com.nfcgo.app.nfc

import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.nfc.tech.NfcA
import com.nfcgo.app.attack.M1KeyRing

/**
 * 把一张卡恢复到“初始状态”——贴卡后按类型自动分流：
 *  - MIFARE Classic：数据块清零、尾块恢复出厂密钥与合法访问位（FF078069）；块 0（UID）只读不动；
 *  - NDEF / NTAG：格式化成空白标签；
 *  - Ultralight：用户数据页清零，系统页（0-3）不动。
 *
 * 同时承担“救砖”：
 *  - 访问位被写坏的扇区，普通认证会失败。Gen1a 后门卡先发 40/43 解锁，
 *    再在同一个 NfcA 连接里用 raw `A0 <块号> <16字节>` 直接写尾块，绕过认证；
 *  - 门禁卡改过密钥时，认证覆盖完整密钥库（出厂 + 工程商 + UID 派生 + 用户导入），
 *    不再只试默认 12 把——否则认证失败跳过，卡还是写不进别的数据。
 *
 * 尾块一律写 [MifareSafety.factoryTrailer]（出厂值、合法访问位），格式化后目标卡
 * 恢复 FFFFFFFFFFFF 密钥 + FF078069 访问位，可以再次写入任意数据。
 */
object CardFormatter {

    enum class Kind(val label: String) {
        MifareClassic("MIFARE Classic"),
        Ndef("NDEF 标签"),
        Ultralight("MIFARE Ultralight"),
        Unsupported("不支持的卡"),
    }

    data class Report(
        val kind: Kind,
        val ok: Int,
        val failed: Int,
        val skipped: Int,
        val lines: List<String>,
        val fatal: String? = null,
        val backdoor: Boolean = false,
    )

    fun format(tag: Tag, onProgress: (Int, Int, String) -> Unit): Report = when {
        MifareClassic.get(tag) != null -> formatMifareClassic(tag, onProgress)
        Ndef.get(tag) != null || NdefFormatable.get(tag) != null -> formatNdef(tag, onProgress)
        MifareUltralight.get(tag) != null -> formatUltralight(tag, onProgress)
        else -> Report(
            Kind.Unsupported, 0, 0, 0, emptyList(),
            "这张卡不是 MIFARE Classic / NDEF / Ultralight，无法格式化",
        )
    }

    private fun blocksInSector(sector: Int): Int = if (sector < 32) 4 else 16
    private fun firstBlock(sector: Int): Int = if (sector < 32) sector * 4 else 128 + (sector - 32) * 16

    private fun formatMifareClassic(tag: Tag, onProgress: (Int, Int, String) -> Unit): Report {
        val mf = MifareClassic.get(tag)
            ?: return Report(Kind.MifareClassic, 0, 0, 0, emptyList(), "无法连接 MIFARE Classic")
        val sectorCount = runCatching { mf.sectorCount }.getOrDefault(16)
        val total = (0 until sectorCount).sumOf { blocksInSector(it) }.coerceAtLeast(1)

        // Gen1a 后门：解锁与写入必须在同一个 NfcA 连接内完成（卡离开场 / close 后状态就丢）。
        // 关键：绝不能用 MifareClassic.writeBlock——Android framework 强制要求先认证，
        // 后门卡免认证写块0/尾块必须走 raw `A0 <块号> <16字节>`，与 MagicCard 一致。
        val nfcA = NfcA.get(tag)
        var backdoor = false
        if (nfcA != null) {
            runCatching {
                nfcA.connect()
                nfcA.timeout = 1500
                val a = nfcA.transceive(byteArrayOf(0x40))
                if (a != null && a.size == 1 && (a[0].toInt() and 0xFF) == 0x0A) {
                    val b = nfcA.transceive(byteArrayOf(0x43))
                    backdoor = b != null && b.size == 1 && (b[0].toInt() and 0xFF) == 0x0A
                }
            }
        }
        if (backdoor && nfcA != null) return formatViaBackdoor(nfcA, sectorCount, total, onProgress)

        // 非后门卡：先释放 NfcA，再走 MifareClassic + 完整密钥库认证。
        if (nfcA != null) runCatching { nfcA.close() }
        return formatViaAuth(tag, mf, sectorCount, total, onProgress)
    }

    /** Gen1a 已解锁：用 raw 命令逐块写，绕过访问位/认证。 */
    private fun formatViaBackdoor(
        nfcA: NfcA,
        sectorCount: Int,
        total: Int,
        onProgress: (Int, Int, String) -> Unit,
    ): Report {
        var ok = 0
        var failed = 0
        var skipped = 0
        val lines = mutableListOf<String>()
        var done = 0
        try {
            for (sector in 0 until sectorCount) {
                val first = firstBlock(sector)
                val blocks = blocksInSector(sector)
                for (i in 0 until blocks) {
                    done++
                    when {
                        sector == 0 && i == 0 -> {
                            skipped++
                            onProgress(done, total, "块 0 保持原样")
                            continue
                        }
                        else -> {
                            val isTrailer = i == blocks - 1
                            val data = if (isTrailer) MifareSafety.factoryTrailer()
                            else MifareSafety.factoryDataBlock()
                            val cmd = ByteArray(18)
                            cmd[0] = 0xA0.toByte()
                            cmd[1] = (first + i).toByte()
                            data.copyInto(cmd, 2)
                            val resp = runCatching { nfcA.transceive(cmd) }.getOrNull()
                            if (resp != null && resp.size == 1 && (resp[0].toInt() and 0xFF) == 0x0A) {
                                ok++
                            } else {
                                failed++
                                lines.add("块 ${first + i} raw 写入失败")
                            }
                        }
                    }
                    onProgress(done, total, "扇区 $sector 块 $i")
                }
            }
        } catch (e: Exception) {
            return Report(Kind.MifareClassic, ok, failed, skipped, lines + "后门写入中断：${e.message}",
                e.message ?: "后门写入中断", true)
        } finally {
            runCatching { nfcA.close() }
        }
        lines.add(0, "Gen1a 后门已解锁，raw 直写 $ok 块 / 失败 $failed 块；块 0（UID）保持原样")
        if (failed > 0) lines.add(1, "后门写入不完整：确认是否为 Gen1a 卡；CUID / Gen2 请用普通格式化")
        return Report(Kind.MifareClassic, ok, failed, skipped, lines, null, true)
    }

    /** 普通路径：完整密钥库逐扇区认证 → 数据块清零、尾块恢复出厂。 */
    private fun formatViaAuth(
        tag: Tag,
        mf: MifareClassic,
        sectorCount: Int,
        total: Int,
        onProgress: (Int, Int, String) -> Unit,
    ): Report {
        var ok = 0
        var failed = 0
        var skipped = 0
        val lines = mutableListOf<String>()
        val trailer = MifareSafety.factoryTrailer()
        var done = 0
        try {
            mf.connect()
            mf.timeout = 1500
            val uidHex = tag.id.toHex()
            // 认证候选：完整密钥库（出厂 + 工程商 + UID 派生 + 自定义），门禁卡也能进。
            val keys = buildList {
                addAll(TagReader.DEFAULT_KEYS)
                addAll(M1KeyRing.all(uidHex))
                add("FFFFFFFFFFFF")
            }.map { it.uppercase().filter { c -> c.isLetterOrDigit() } }
                .distinct()
                .map { it.hexToBytes() }

            for (sector in 0 until sectorCount) {
                val blocks = mf.getBlockCountInSector(sector)
                val first = mf.sectorToBlock(sector)
                var authed = false
                for (asKeyA in listOf(true, false)) {
                    for (k in keys) {
                        val hit = runCatching {
                            if (asKeyA) mf.authenticateSectorWithKeyA(sector, k)
                            else mf.authenticateSectorWithKeyB(sector, k)
                        }.getOrDefault(false)
                        if (hit) { authed = true; break }
                    }
                    if (authed) break
                }
                if (!authed) {
                    skipped += blocks
                    done += blocks
                    lines.add("扇区 $sector：密钥库认证失败，已跳过（可能需补导入密钥或用后门卡）")
                    onProgress(done, total, "扇区 $sector 认证失败")
                    continue
                }

                // 数据块先写，尾块最后写——尾块改密钥后再写同扇区会认证失败。
                for (i in 0 until blocks) {
                    val global = first + i
                    val isTrailer = i == blocks - 1
                    done++
                    when {
                        sector == 0 && i == 0 -> {
                            skipped++
                            lines.add("块 0（UID / 厂商区）只读，保持原样")
                        }
                        isTrailer -> {
                            val r = runCatching { mf.writeBlock(global, trailer) }
                            if (r.isSuccess) ok++
                            else { failed++; lines.add("扇区 $sector 尾块写入被拒绝") }
                        }
                        else -> {
                            val r = runCatching { mf.writeBlock(global, MifareSafety.factoryDataBlock()) }
                            if (r.isSuccess) ok++ else { failed++; lines.add("扇区 $sector 块 $i 清零失败") }
                        }
                    }
                    onProgress(done, total, "扇区 $sector / 块 $i")
                }
            }
            if (done < total) onProgress(total, total, "完成")
        } catch (e: Exception) {
            return Report(Kind.MifareClassic, ok, failed, skipped, lines, e.message ?: "格式化中断")
        } finally {
            runCatching { mf.close() }
        }
        lines.add(0, "数据块 $ok 块已清零 / 尾块恢复出厂 FF078069；块 0 与失败扇区见下")
        return Report(Kind.MifareClassic, ok, failed, skipped, lines)
    }

    private fun formatNdef(tag: Tag, onProgress: (Int, Int, String) -> Unit): Report {
        // 空消息：NdefMessage 没有无参构造，空记录数组即“清空为空白标签”。
        val empty = NdefMessage(emptyArray())
        onProgress(0, 1, "格式化 NDEF…")
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    Report(Kind.Ndef, 0, 0, 0, listOf("标签为只读，无法格式化"), "标签只读")
                } else {
                    ndef.writeNdefMessage(empty)
                    onProgress(1, 1, "完成")
                    Report(Kind.Ndef, 1, 0, 0, listOf("已格式化为空白 NDEF 标签"), null)
                }
            } catch (e: Exception) {
                Report(Kind.Ndef, 0, 0, 0, listOf("写入失败：${e.message}"), e.message ?: "写入失败")
            } finally {
                runCatching { ndef.close() }
            }
        }
        val fmt = NdefFormatable.get(tag)
        if (fmt != null) {
            return try {
                fmt.connect()
                fmt.format(empty)
                onProgress(1, 1, "完成")
                Report(Kind.Ndef, 1, 0, 0, listOf("已格式化为空白 NDEF 标签"), null)
            } catch (e: Exception) {
                Report(Kind.Ndef, 0, 0, 0, listOf("格式化失败：${e.message}"), e.message ?: "格式化失败")
            } finally {
                runCatching { fmt.close() }
            }
        }
        return Report(Kind.Ndef, 0, 0, 0, emptyList(), "没有可用的 NDEF 通道")
    }

    private fun formatUltralight(tag: Tag, onProgress: (Int, Int, String) -> Unit): Report {
        val ul = MifareUltralight.get(tag)
            ?: return Report(Kind.Ultralight, 0, 0, 0, emptyList(), "无法连接 Ultralight")
        var ok = 0
        var failed = 0
        try {
            ul.connect()
            ul.timeout = 1500
            val last = TagReader.probeUltralight(ul).lastDataPage
            val pages = 4..last
            val total = pages.count().coerceAtLeast(1)
            var done = 0
            for (p in pages) {
                val r = runCatching { ul.writePage(p, ByteArray(4)) }
                if (r.isSuccess) ok++ else failed++
                done++
                onProgress(done, total, "页 $p")
            }
            return Report(
                Kind.Ultralight, ok, failed, 4,
                listOf("用户数据页 $ok 页已清零", "系统页 0-3（UID / 锁定位 / OTP）保持原样"),
            )
        } catch (e: Exception) {
            return Report(Kind.Ultralight, ok, failed, 0, emptyList(), e.message ?: "格式化中断")
        } finally {
            runCatching { ul.close() }
        }
    }
}
