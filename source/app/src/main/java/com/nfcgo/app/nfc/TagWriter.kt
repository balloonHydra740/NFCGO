package com.nfcgo.app.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import com.nfcgo.app.data.NfcCard

/** 写卡结果汇总。 */
data class WriteSummary(
    val ok: Int,
    val failed: Int,
    val skipped: Int,
    val lines: List<String>,
    val fatal: String? = null,
)

/**
 * 把卡包中的转储写入目标标签（复制）。
 * 注意：块 0 / 页 0-3（厂商区、锁定位）默认不会写入。
 */
object TagWriter {

    fun write(
        card: NfcCard,
        tag: Tag,
        writeTrailer: Boolean,
        onProgress: (done: Int, total: Int, label: String) -> Unit,
    ): WriteSummary = when {
        card.mifareClassic != null -> writeMifareClassic(card, tag, writeTrailer, onProgress)
        card.ultralight != null -> writeUltralight(card, tag, onProgress)
        card.ndefRecords.isNotEmpty() -> writeNdef(card, tag, onProgress)
        else -> WriteSummary(0, 0, 0, emptyList(), "源卡片没有可复制的数据")
    }

    private fun writeMifareClassic(
        card: NfcCard,
        tag: Tag,
        writeTrailer: Boolean,
        onProgress: (Int, Int, String) -> Unit,
    ): WriteSummary {
        val dump = card.mifareClassic!!
        val mf = MifareClassic.get(tag)
            ?: return WriteSummary(0, 0, 0, emptyList(), "目标卡不是 MIFARE Classic，无法复制")
        if (mf.sectorCount < dump.sectorCount) {
            return WriteSummary(
                0, 0, 0, emptyList(),
                "目标卡容量（${mf.sectorCount} 扇区）小于源卡（${dump.sectorCount} 扇区）",
            )
        }

        var ok = 0
        var failed = 0
        var skipped = 0
        val lines = mutableListOf<String>()
        try {
            // connect 也放进 try：连不上时同样要走到 finally 释放，别把句柄留在卡上。
            mf.connect()
            // 分母必须覆盖所有会推进的单元（含认证失败跳过的整扇区），
            // 否则 done 会超过 total，进度条反复回跳、看起来「卡住」。
            val total = dump.sectors
                .filter { it.index < mf.sectorCount }
                .sumOf { mf.getBlockCountInSector(it.index) }
                .coerceAtLeast(1)
            var done = 0

            for (sector in dump.sectors) {
                if (sector.index >= mf.sectorCount) break
                val blocksInSector = mf.getBlockCountInSector(sector.index)
                val first = mf.sectorToBlock(sector.index)

                // 目标卡认证：源卡 dump 里记着当时认证成功的方式，先用它能少走一大圈。
                // 每次失败的认证在卡上都有代价，等式穷举之前先去重，别把同一个 key 试两遍。
                val preferredHex = buildList {
                    val first = if (sector.authKeyType == "B") sector.keyBHex else sector.keyAHex
                    val second = if (sector.authKeyType == "B") sector.keyAHex else sector.keyBHex
                    first?.let(::add)
                    second?.let(::add)
                    addAll(TagReader.DEFAULT_KEYS)
                }.distinct()
                val preferred = preferredHex.map { it.hexToBytes() }
                var authed = false
                fun tryKey(key: ByteArray, asKeyA: Boolean): Boolean =
                    runCatching {
                        if (asKeyA) mf.authenticateSectorWithKeyA(sector.index, key)
                        else mf.authenticateSectorWithKeyB(sector.index, key)
                    }.getOrDefault(false)

                val preferredFirst = sector.authKeyType == "B"
                for (asKeyA in listOf(!preferredFirst, preferredFirst)) {
                    for (k in preferred) {
                        if (tryKey(k, asKeyA)) {
                            authed = true
                            break
                        }
                    }
                    if (authed) break
                }
                if (!authed) {
                    skipped += blocksInSector
                    done += blocksInSector
                    lines.add("扇区 ${sector.index}：目标卡认证失败（密钥未知），已跳过")
                    onProgress(done, total, "扇区 ${sector.index}")
                    continue
                }

                var written = 0
                for (b in sector.blocks) {
                    val globalIndex = first + b.index
                    val isTrailer = b.index == blocksInSector - 1
                    done++

                    if (!b.readable || b.hex.isBlank()) {
                        skipped++
                        onProgress(done, total, "扇区 ${sector.index} / 块 ${b.index}（跳过）")
                        continue
                    }
                    if (sector.index == 0 && b.index == 0) {
                        skipped++
                        onProgress(done, total, "扇区 0（厂商块不可写）")
                        continue
                    }

                    if (isTrailer) {
                        if (writeTrailer && b.hex.length == 32) {
                            // 尾块访问位非法会让扇区永久锁死（写砖）。写前必须校验取反关系，
                            // 宁可跳过这一块，也不能把坏访问位写进目标卡。
                            if (!MifareSafety.validTrailerHex(b.hex)) {
                                skipped++
                                lines.add("扇区 ${sector.index} 尾块访问位非法（${b.hex}），已跳过以防锁死")
                            } else {
                                val r = runCatching { mf.writeBlock(globalIndex, b.hex.hexToBytes()) }
                                if (r.isSuccess) { ok++; written++ } else {
                                    failed++
                                    lines.add("扇区 ${sector.index} 尾块：写入被拒绝")
                                }
                            }
                        } else {
                            skipped++
                        }
                    } else {
                        val r = runCatching { mf.writeBlock(globalIndex, b.hex.hexToBytes()) }
                        if (r.isSuccess) { ok++; written++ } else {
                            failed++
                            lines.add("扇区 ${sector.index} 块 ${b.index}：写入失败")
                        }
                    }
                    onProgress(done, total, "扇区 ${sector.index} / 块 ${b.index}")
                }
                if (written > 0) lines.add("扇区 ${sector.index}：写入 $written 块")
            }
            // dump 的块数可能少于目标扇区实际块数，done 会差一点；收尾补满，别停在 97%。
            if (done < total) onProgress(total, total, "完成")
        } finally {
            runCatching { mf.close() }
        }
        return WriteSummary(ok, failed, skipped, lines)
    }

    private fun writeUltralight(
        card: NfcCard,
        tag: Tag,
        onProgress: (Int, Int, String) -> Unit,
    ): WriteSummary {
        val dump = card.ultralight!!
        val ul = MifareUltralight.get(tag)
            ?: return WriteSummary(0, 0, 0, emptyList(), "目标卡不是 MIFARE Ultralight / NTAG，无法复制")

        var ok = 0
        var failed = 0
        val lines = mutableListOf<String>()
        try {
            ul.connect()
            // 目标卡用户数据区最后一页（跳过系统配置页）
            val targetLast = TagReader.probeUltralight(ul).lastDataPage
            val dataPages = dump.pages
                .filter { it.index in 4..targetLast && it.readable && it.hex.isNotBlank() }
            val total = dataPages.size.coerceAtLeast(1)
            var done = 0

            for (p in dataPages) {
                val r = runCatching { ul.writePage(p.index, p.hex.hexToBytes()) }
                if (r.isSuccess) ok++ else {
                    failed++
                    lines.add("页 ${p.index}：写入失败")
                }
                done++
                onProgress(done, total, "页 ${p.index}")
            }
            val skipped = dump.pages.count { it.index < 4 || it.index > targetLast }
            lines.add(0, "已跳过系统页（0-3：UID / 锁定位 / OTP）")
            // 目标容量小于源卡时只写了一部分，明确说出来，别让人以为整卡复制成功。
            if (dump.pages.any { it.index > targetLast }) {
                lines.add(1, "目标卡容量小于源卡：超出范围的页未写入（共 $skipped 页跳过）")
            }
            return WriteSummary(ok, failed, skipped, lines)
        } finally {
            runCatching { ul.close() }
        }
    }

    private fun writeNdef(
        card: NfcCard,
        tag: Tag,
        onProgress: (Int, Int, String) -> Unit,
    ): WriteSummary {
        onProgress(0, 1, "准备 NDEF 数据")
        val records = card.ndefRecords.map { r ->
            NdefRecord(r.tnf.toShort(), r.typeHex.hexToBytes(), null, r.payloadHex.hexToBytes())
        }
        val message = NdefMessage(records.toTypedArray())

        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.connect()
                if (!ndef.isWritable) return WriteSummary(0, 1, 0, emptyList(), "目标标签不可写")
                val size = message.toByteArray().size
                val capacity = ndef.maxSize
                // 先比容量再写：直接写超限会在卡上留下半截 TLV，标签可能变成只读残片。
                if (size > capacity) {
                    return WriteSummary(
                        0, 1, 0, emptyList(),
                        "内容 $size 字节超过目标容量 $capacity 字节，已中止",
                    )
                }
                ndef.writeNdefMessage(message)
                onProgress(1, 1, "完成")
                return WriteSummary(1, 0, 0, listOf("NDEF 数据写入成功（$size / $capacity 字节）"))
            } finally {
                runCatching { ndef.close() }
            }
        }

        val fmt = NdefFormatable.get(tag)
        if (fmt != null) {
            try {
                fmt.connect()
                fmt.format(message)
                onProgress(1, 1, "完成")
                return WriteSummary(1, 0, 0, listOf("已格式化并写入 NDEF 数据"))
            } finally {
                runCatching { fmt.close() }
            }
        }
        return WriteSummary(0, 0, 0, emptyList(), "目标标签不支持 NDEF 写入")
    }
}
