package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import com.nfcgo.app.data.BlockData
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.MifareClassicDump
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.data.SectorDump
import java.util.Locale

/**
 * MIFARE Classic 全卡转储引擎。
 *
 * 与旧版 12 条默认密钥的扫描不同，候选顺序是：
 * 已命中密钥（同卡复用）→ 出厂默认 → 工程商字典 → UID 派生 → 用户导入。
 * 工程实践里“同系统同密钥”极其普遍，先复用再扫全量能把 16 个扇区的尝试次数压到十分之一。
 *
 * 同时补齐真实项目必须处理的细节：
 *  1. 用 KeyA 读尾块即可拿到 KeyB（访问位允许时），再单独验证 KeyB；
 *  2. 记录每个扇区密钥来源（复用 / 字典 / 派生 / 导入）；
 *  3. 4K 卡后 8 个扇区是 16 块结构，块地址必须用 sectorToBlock 计算；
 *  4. 输出 .mfd / keys.txt，便于与 PM3、mfoc、MIFARE Classic Tool 互换。
 */
object M1DumpEngine {

    data class Result(
        val card: NfcCard,
        val lines: List<String>,
        val sectors: Int,
        val sectorsRead: Int,
        val elapsedMs: Long,
    ) {
        val ok: Boolean get() = sectorsRead > 0
        val full: Boolean get() = sectorsRead == sectors
    }

    fun dump(
        tag: Tag,
        log: (String) -> Unit = {},
        progress: ((Int, Int) -> Unit)? = null,
    ): Result {
        val started = System.currentTimeMillis()
        val mf = MifareClassic.get(tag) ?: error("目标不是 MIFARE Classic 标签")
        val uid = tag.id.toHex()
        val lines = mutableListOf<String>()
        val sectors = mf.sectorCount
        val known = LinkedHashSet<String>()
        val candidates = M1KeyRing.all(uid)

        lines += "UID $uid · ${typeName(mf)} · $sectors 扇区 · 候选密钥 ${candidates.size} 条"

        val sectorDumps = mutableListOf<SectorDump>()
        mf.connect()
        mf.timeout = 5000
        try {
            for (s in 0 until sectors) {
                val blocksInSector = mf.getBlockCountInSector(s)
                val first = mf.sectorToBlock(s)
                val trailerAbs = first + blocksInSector - 1

                var keyA: String? = null
                var keyB: String? = null
                var source = ""

                // 1) 已命中密钥优先
                for (k in known) {
                    val kb = k.hexToBytes()
                    if (runCatching { mf.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) {
                        keyA = k; source = "复用"; break
                    }
                    if (runCatching { mf.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) {
                        keyB = k; source = "复用"; break
                    }
                }

                // 2) 全量字典
                if (keyA == null && keyB == null) {
                    var fails = 0
                    for (k in candidates) {
                        val kb = k.hexToBytes()
                        var hit = false
                        if (runCatching { mf.authenticateSectorWithKeyA(s, kb) }.getOrDefault(false)) {
                            keyA = k; source = sourceOf(k, uid); hit = true
                        } else if (runCatching { mf.authenticateSectorWithKeyB(s, kb) }.getOrDefault(false)) {
                            keyB = k; source = sourceOf(k, uid); hit = true
                        }
                        if (hit) break
                        // 部分 NFC 控制器在连续认证失败后会停在不可用状态，定期重新选卡
                        if (++fails >= 16) {
                            fails = 0
                            runCatching { mf.close() }
                            runCatching { mf.connect(); mf.timeout = 5000 }
                        }
                    }
                }

                val blocks = mutableListOf<BlockData>()
                var access: String? = null

                if (keyA != null || keyB != null) {
                    // 3) 用 KeyA 读尾块，取出 KeyB 并验证
                    if (keyA != null && keyB == null) {
                        val trailer = runCatching { mf.readBlock(trailerAbs) }.getOrNull()
                        if (trailer != null && trailer.size == 16) {
                            val kb = trailer.copyOfRange(10, 16).toHex()
                            if (kb != "000000000000" && runCatching {
                                    mf.authenticateSectorWithKeyB(s, kb.hexToBytes())
                                }.getOrDefault(false)
                            ) {
                                keyB = kb
                                source = if (source == "复用") "复用+尾块" else "$source+尾块"
                            }
                        }
                    }
                    // 4) 逐块读取
                    for (i in 0 until blocksInSector) {
                        val d = runCatching { mf.readBlock(first + i) }.getOrNull()
                        if (d != null && d.size == 16) {
                            blocks += BlockData(i, d.toHex(), true)
                            if (i == blocksInSector - 1) {
                                access = d.copyOfRange(6, 10).toHex()
                                if (keyA == null) keyA = d.copyOfRange(0, 6).toHex()
                                if (keyB == null) {
                                    val kb = d.copyOfRange(10, 16).toHex()
                                    if (kb != "000000000000") keyB = kb
                                }
                            }
                        } else {
                            blocks += BlockData(i, "", false)
                        }
                    }
                } else {
                    for (i in 0 until blocksInSector) blocks += BlockData(i, "", false)
                }

                sectorDumps += SectorDump(s, blocks, keyA, keyB, access, source)
                keyA?.let { known += it }
                keyB?.let { known += it }
                if (keyA != null || keyB != null) {
                    val tagText = buildString {
                        if (keyA != null) append("A $keyA")
                        if (keyA != null && keyB != null) append(" / ")
                        if (keyB != null) append("B $keyB")
                    }
                    log("扇区 $s：$tagText · $source")
                }
                progress?.invoke(s + 1, sectors)
            }
        } finally {
            runCatching { mf.close() }
        }

        val readCount = sectorDumps.count { d -> d.blocks.any { it.readable } }
        val allDataRead = sectorDumps.all { d -> d.blocks.dropLast(1).all { it.readable } }
        val typeAndSize = runCatching { MifareClassic.get(tag)?.let { typeName(it) } }
            .getOrNull() ?: "MIFARE Classic"

        val card = NfcCard(
            id = CardRepository.newId(),
            name = "M1 转储 ${uid.takeLast(4)}",
            createdAt = System.currentTimeMillis(),
            uidHex = uid,
            techList = tag.techList.toList(),
            tagType = typeAndSize,
            sizeBytes = sectorDumps.sumOf { it.blocks.size } * 16,
            atqaHex = runCatching { NfcA.get(tag)?.atqa?.toHex() }.getOrNull(),
            sakHex = runCatching { NfcA.get(tag)?.let { "%02X".format(it.sak) } }.getOrNull(),
            mifareClassic = MifareClassicDump(typeAndSize, sectors, sectorDumps),
        )

        val elapsed = System.currentTimeMillis() - started
        lines += "读取 $readCount/$sectors 扇区 · 耗时 ${elapsed / 1000}s"
        lines += if (allDataRead && readCount == sectors) {
            "全卡数据完整，可直接克隆到 UID 可写卡"
        } else {
            "存在未读取扇区：补充字典，或先用外部设备（PM3 / 变色龙）补齐密钥"
        }
        return Result(card, lines, sectors, readCount, elapsed)
    }

    fun typeName(mf: MifareClassic): String {
        val type = when (mf.type) {
            MifareClassic.TYPE_CLASSIC -> "MIFARE Classic"
            MifareClassic.TYPE_PLUS -> "MIFARE Plus"
            MifareClassic.TYPE_PRO -> "MIFARE Pro"
            else -> "MIFARE 兼容卡"
        }
        val size = when (mf.size) {
            MifareClassic.SIZE_1K -> "1K"
            MifareClassic.SIZE_2K -> "2K"
            MifareClassic.SIZE_4K -> "4K"
            MifareClassic.SIZE_MINI -> "Mini"
            else -> "${mf.size}B"
        }
        return "$type $size"
    }

    private fun sourceOf(key: String, uid: String): String = when {
        KeyVault.derived(uid).contains(key) -> "UID 派生"
        key in M1KeyRing.customKeys() -> "导入"
        key in KeyVault.FACTORY -> "出厂默认"
        else -> "字典"
    }

    // ------------------------------------------------------------- 文件格式

    /** 导出 .mfd（每块 16 字节；尾块写入密钥与访问位），mfoc / PM3 通用。 */
    fun toMfd(dump: MifareClassicDump): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (s in dump.sectors) {
            for (b in s.blocks) {
                val isTrailer = b.index == s.blocks.size - 1
                val bytes = ByteArray(16)
                if (isTrailer) {
                    (s.keyAHex ?: "FFFFFFFFFFFF").hexToBytes().copyInto(bytes, 0, 0, 6)
                    (s.accessBitsHex ?: "FF078069").hexToBytes().take(4).forEachIndexed { i, v ->
                        bytes[6 + i] = v
                    }
                    (s.keyBHex ?: "FFFFFFFFFFFF").hexToBytes().copyInto(bytes, 10, 0, 6)
                } else if (b.hex.length == 32) {
                    b.hex.hexToBytes().copyInto(bytes)
                }
                out.write(bytes)
            }
        }
        return out.toByteArray()
    }

    /** 解析 .mfd（1K = 1024B / 4K = 4096B）。 */
    fun fromMfd(bytes: ByteArray, name: String = "导入转储"): MifareClassicDump? {
        if (bytes.size < 1024 || bytes.size % 16 != 0) return null
        val blockCount = bytes.size / 16
        val sectors = when {
            blockCount >= 256 -> 40
            blockCount >= 64 -> 16
            else -> 5
        }
        val out = mutableListOf<SectorDump>()
        var offset = 0
        for (s in 0 until sectors) {
            val blocksInSector = if (s < 32) 4 else 16
            if (s >= 16 && sectors <= 16) break
            if (offset + blocksInSector * 16 > bytes.size) break
            val blocks = mutableListOf<BlockData>()
            var keyA: String? = null
            var keyB: String? = null
            var access: String? = null
            for (i in 0 until blocksInSector) {
                val chunk = bytes.copyOfRange(offset + i * 16, offset + (i + 1) * 16)
                blocks += BlockData(i, chunk.toHex(), true)
                if (i == blocksInSector - 1) {
                    keyA = chunk.copyOfRange(0, 6).toHex()
                    access = chunk.copyOfRange(6, 10).toHex()
                    keyB = chunk.copyOfRange(10, 16).toHex()
                }
            }
            out += SectorDump(s, blocks, keyA, keyB, access, "文件导入")
            offset += blocksInSector * 16
        }
        return MifareClassicDump(name, out.size, out)
    }

    fun keysText(dump: MifareClassicDump): String = buildString {
        dump.sectors.forEach { s ->
            s.keyAHex?.let { appendLine("${s.index};A;$it") }
            s.keyBHex?.let { appendLine("${s.index};B;$it") }
        }
    }

    /** 解析访问位为 C1/C2/C3 三组 4 bit。 */
    fun accessBits(hex: String?): Triple<Int, Int, Int>? {
        val b = runCatching { hex?.hexToBytes() }.getOrNull() ?: return null
        if (b.size < 4) return null
        val b6 = b[0].toInt() and 0xFF
        val b7 = b[1].toInt() and 0xFF
        val b8 = b[2].toInt() and 0xFF
        val c1 = (b7 ushr 4) and 0xF
        val c2 = b8 and 0xF
        val c3 = (b8 ushr 4) and 0xF
        return Triple(c1, c2, c3)
    }

    fun accessText(hex: String?): String {
        val t = accessBits(hex) ?: return "访问位未知"
        return "C1=${bits(t.first)} C2=${bits(t.second)} C3=${bits(t.third)}"
    }

    private fun bits(v: Int): String = Integer.toBinaryString(v and 0xF).padStart(4, '0')

    fun summaryLine(dump: MifareClassicDump): String {
        val readable = dump.sectors.count { s -> s.blocks.any { it.readable } }
        val keyed = dump.sectors.count { it.keyAHex != null || it.keyBHex != null }
        return String.format(
            Locale.US, "%d/%d 扇区可读 · %d 个扇区有密钥", readable, dump.sectorCount, keyed,
        )
    }
}
