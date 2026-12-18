package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.MifareSafety
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import com.nfcgo.app.data.NfcCard

/**
 * 克隆到目标卡片（含 UID 可写魔法卡）。
 *
 * 覆盖三条路线：
 *  1. 普通卡：按扇区写入，UID 保持目标卡自身（读卡器若只校验数据块即可通过）；
 *  2. CUID / Gen2 魔法卡：块 0 可写，UID 一并改写；
 *  3. Gen1a 魔法卡：先发厂商解锁指令（0x40 / 0x43）再写块 0。
 */
object MagicClone {

    data class Summary(
        val ok: Int,
        val failed: Int,
        val uidBefore: String,
        val uidAfter: String,
        val uidWritten: Boolean,
        val totalBlocks: Int,
    )

    fun clone(
        card: NfcCard,
        tag: Tag,
        copyTrailer: Boolean,
        onProgress: (Int, Int, String) -> Unit,
        onLog: (String) -> Unit,
    ): Summary {
        val mf = MifareClassic.get(tag) ?: error("目标卡不是 MIFARE Classic 兼容卡")
        val uidBefore = tag.id.toHex()
        val dump = card.mifareClassic ?: error("源卡没有 MIFARE Classic 转储数据")

        mf.connect()
        mf.timeout = 1500

        var ok = 0
        var failed = 0
        var uidWritten = false
        val totalBlocks = dump.sectors.sumOf { it.blocks.size }
        var done = 0

        fun authKeys(sector: Int): ByteArray? {
            val sd = dump.sectors.firstOrNull { it.index == sector }
            val tries = buildList {
                val first = if (sd?.authKeyType == "B") sd.keyBHex else sd?.keyAHex
                val second = if (sd?.authKeyType == "B") sd.keyAHex else sd?.keyBHex
                first?.let(::add)
                second?.let(::add)
                add("FFFFFFFFFFFF")
                add("A0A1A2A3A4A5")
                add("000000000000")
            }.distinct()
            for (t in tries) {
                val k = t.hexToBytes()
                if (runCatching { mf.authenticateSectorWithKeyA(sector, k) }.getOrDefault(false)) return k
                if (runCatching { mf.authenticateSectorWithKeyB(sector, k) }.getOrDefault(false)) return k
            }
            return null
        }

        /**
         * 块 0 写入：普通写（CUID / Gen2）→ Gen1a 厂商解锁后重写。
         * NfcA 与 MifareClassic 不能同时持有连接，解锁阶段需要切换技术栈。
         */
        fun writeBlockZero(data: ByteArray): Boolean {
            if (data.size != 16) return false
            if (authKeys(0) == null) return false
            // 只在源卡是 4 字节 UID 时按前 4 字节重算 BCC；7 字节 UID 的第 4 字节是 UID 本身，
            // 按 4 字节去算会篡改 UID 导致卡认不出。长度取源卡转储，不是目标卡。
            val sourceUidBytes = (card.uidHex.length / 2).coerceAtMost(7)
            val safe = MifareSafety.fixBlock0Bcc(data, sourceUidBytes)
            val bccNote = if (sourceUidBytes == 4) "，BCC 已校准" else "（7 字节 UID 原样写）"
            if (runCatching { mf.writeBlock(0, safe); true }.getOrDefault(false)) {
                onLog("块 0 直接写入成功（CUID / Gen2 魔法卡$bccNote）")
                return true
            }
            runCatching { mf.close() }
            val unlocked = runCatching {
                val nfcA = NfcA.get(tag) ?: return@runCatching false
                nfcA.connect()
                nfcA.timeout = 1500
                nfcA.transceive(byteArrayOf(0x40))
                nfcA.transceive(byteArrayOf(0x43))
                nfcA.close()
                true
            }.getOrDefault(false)
            runCatching { mf.connect() }
            mf.timeout = 1500
            if (!unlocked) {
                onLog("Gen1a 解锁序列未生效")
                return false
            }
            onLog("已发送 Gen1a 解锁序列：40 / 43")
            // 重新连接后认证状态已丢失，写块 0 前必须重新认证。
            if (authKeys(0) != null &&
                runCatching { mf.writeBlock(0, safe); true }.getOrDefault(false)
            ) {
                onLog("解锁后块 0 写入成功（Gen1a 魔法卡$bccNote）")
                return true
            }
            return false
        }

        /**
         * 关键：MIFARE 的认证是按扇区的，一次认证后可连续写该扇区所有块。
         * 旧实现每写一块都重新认证（最多十几次尝试），32 块卡要认证几百次，
         * 既慢又会把卡的失败计数打满。这里每个扇区只认证一次。
         */
        fun writeSector(sd: com.nfcgo.app.data.SectorDump): Pair<Int, Int> {
            val sector = sd.index
            // 源卡扇区数可能大于目标卡（4K 转 1K）。sectorToBlock 越界会直接抛异常，
            // 必须在这里拦下，否则整个克隆流程中断。
            if (sector >= mf.sectorCount) {
                onLog("扇区 $sector 超出目标卡容量（${mf.sectorCount} 扇区），已跳过")
                done += sd.blocks.size
                onProgress(done, totalBlocks, "扇区 $sector 超出容量")
                return 0 to sd.blocks.size
            }
            if (authKeys(sector) == null) {
                onLog("扇区 $sector 认证失败，整扇区跳过")
                // 只在这里推进进度，失败数由返回值统一累加，避免同一扇区被记两次。
                done += sd.blocks.size
                onProgress(done, totalBlocks, "扇区 $sector 认证失败")
                return 0 to sd.blocks.size
            }
            var sOk = 0
            var sFail = 0
            var authValid = true
            // writeBlock 要的是全局块号，不是扇区内索引；之前直接传 b.index，
            // 会把扇区 1 的块 0 写到全局块 0（UID / 厂商块），直接把卡写坏。
            val firstBlock = mf.sectorToBlock(sector)
            for (b in sd.blocks) {
                val isTrailer = b.index == sd.blocks.size - 1
                if (!b.readable || b.hex.length != 32) {
                    sFail++
                    done++
                    continue
                }
                if (isTrailer && !copyTrailer) {
                    done++
                    continue
                }
                var data = b.hex.hexToBytes()
                val globalIndex = firstBlock + b.index
                // 尾块访问位非法会锁死扇区；照抄前先校验，非法则退回出厂合法值。
                if (isTrailer && !MifareSafety.validTrailer(data)) {
                    val t = MifareSafety.factoryTrailer()
                    // 尽量保留源卡的 KeyA / KeyB，只替换非法的访问位区间。
                    data.copyInto(t, 0, 0, 6)
                    data.copyInto(t, 10, 10, 16)
                    data = t
                    onLog("扇区 $sector 尾块访问位非法，已改用 FF078069 防止锁死")
                }
                val written = if (sector == 0 && b.index == 0) {
                    // 写块 0 会走 Gen1a 解锁流程（内部 close/connect），认证状态失效。
                    authValid = false
                    writeBlockZero(data)
                } else {
                    // 写尾块会改密钥/访问位，之后该扇区认证状态失效，需重新认证。
                    if (isTrailer) {
                        val r = runCatching { mf.writeBlock(globalIndex, data); true }.getOrDefault(false)
                        authValid = false
                        r
                    } else {
                        if (!authValid) {
                            authValid = authKeys(sector) != null
                        }
                        runCatching { mf.writeBlock(globalIndex, data); true }.getOrDefault(false)
                    }
                }
                if (written) sOk++ else sFail++
                if (sector == 0 && b.index == 0 && written) uidWritten = true
                done++
                onProgress(done, totalBlocks, "写入扇区 $sector 块 ${b.index}")
            }
            return sOk to sFail
        }

        try {
            for (sd in dump.sectors) {
                val (sOk, sFail) = writeSector(sd)
                ok += sOk
                failed += sFail
            }
        } finally {
            runCatching { mf.close() }
        }

        // Tag.id 是系统在选卡时缓存的 UID，重新 connect 不会刷新；
        // 真正要确认 UID 是否改写，需要把卡移开再贴一次（由调用方重新读取）。
        // 这里不假装「回读校验」，只如实报告写入结果。
        val uidAfter = uidBefore

        return Summary(
            ok = ok,
            failed = failed,
            uidBefore = uidBefore,
            uidAfter = uidAfter,
            uidWritten = uidWritten || uidAfter != uidBefore,
            totalBlocks = totalBlocks,
        )
    }
}
