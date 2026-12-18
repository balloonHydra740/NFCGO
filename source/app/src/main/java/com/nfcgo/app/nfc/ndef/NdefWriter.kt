package com.nfcgo.app.nfc.ndef

import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import com.nfcgo.app.nfc.CardFormatter
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex

/**
 * NDEF 写入器：把 [NdefMessage] 写进目标标签。
 *
 * 三条路径依次尝试：
 *  1. 已格式化的 NDEF 标签（Ndef）——直接写，写前检查容量与只读位；
 *  2. 空白标签（NdefFormatable）——先格式化再写（M1 用出厂密钥、Ultralight 自动建 TLV）；
 *  3. 都不支持时给出可执行的提示（例如 M1 需要先用攻击工作台写入数据区）。
 *
 * 【M1 门禁卡恢复】写入失败且目标是 MIFARE Classic 时，先用 [CardFormatter] 以完整密钥库
 * 认证、把数据块清零并尾块恢复出厂（FF078069 / FFFFFFFFFFFF），再重试一次。
 * 门禁卡改过密钥 / 访问位后，Android 的 NdefFormatable.format() 用默认密钥必失败（报错 message 为 null），
 * 恢复出厂态后卡片重新变成可格式化的空白 M1，就能继续写 NDEF。
 *
 * 写完会重新选卡回读，逐条比对记录负载，避免“写成功但读卡器读不到”的假成功。
 */
object NdefWriter {

    data class Report(
        val ok: Boolean,
        val size: Int,
        val capacity: Int,
        val formatted: Boolean,
        val verified: Boolean,
        val lines: List<String>,
    )

    fun write(tag: Tag, message: NdefMessage): Report {
        val size = message.toByteArray().size
        val first = attempt(tag, message)
        // 非 M1 或已成功：直接返回。M1 失败才走恢复流程。
        if (first.ok || MifareClassic.get(tag) == null) return first

        val reset = CardFormatter.format(tag) { _, _, _ -> }
        val prefix = mutableListOf<String>(
            "M1 卡用默认密钥写入失败，已用完整密钥库恢复出厂：成功 ${reset.ok} 块 / 失败 ${reset.failed} 块",
        )
        if (reset.fatal != null) prefix += "恢复中断：${reset.fatal}"
        if (reset.backdoor) prefix += "Gen1a 后门已解锁，绕过写坏的访问位"
        if (reset.ok == 0) {
            return Report(false, size, 0, false, false,
                prefix + "恢复出厂未写入任何块，无法继续；请确认卡型或补导入密钥")
        }
        prefix += "—— 恢复后重新写入 ——"
        val retry = attempt(tag, message)
        return retry.copy(lines = prefix + retry.lines)
    }

    /** 单次写入尝试（不含 M1 恢复）。 */
    private fun attempt(tag: Tag, message: NdefMessage): Report {
        val bytes = message.toByteArray()
        val size = bytes.size
        val lines = mutableListOf<String>()
        lines += "NDEF 大小 $size 字节 · ${message.records.size} 条记录"

        // 1) 已格式化的标签
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            var capacity = 0
            try {
                ndef.connect()
                capacity = ndef.maxSize
                lines += "标签容量 $capacity 字节，当前${if (ndef.isWritable) "可写" else "只读"}"
                if (!ndef.isWritable) {
                    return Report(false, size, capacity, false, false, lines + "标签为只读，无法写入")
                }
                if (size > capacity) {
                    return Report(
                        false, size, capacity, false, false,
                        lines + "内容超出容量 $size > $capacity：压缩媒体或换更大容量的标签",
                    )
                }
                ndef.writeNdefMessage(message)
                lines += "写入完成"
            } catch (e: Exception) {
                return Report(false, size, capacity, false, false, lines + "写入失败：${e.message}")
            } finally {
                runCatching { ndef.close() }
            }
            val verified = verify(tag, message)
            lines += if (verified) "回读校验通过" else "回读校验不一致（可能被截断或标签不稳定）"
            return Report(true, size, capacity, false, verified, lines)
        }

        // 2) 空白可格式化标签
        val fmt = NdefFormatable.get(tag)
        if (fmt != null) {
            try {
                fmt.connect()
                fmt.format(message)
                lines += "标签已格式化并写入"
            } catch (e: Exception) {
                return Report(false, size, 0, true, false, lines + "格式化写入失败：${e.message}")
            } finally {
                runCatching { fmt.close() }
            }
            val verified = verify(tag, message)
            lines += if (verified) "回读校验通过" else "回读校验不一致"
            return Report(true, size, 0, true, verified, lines)
        }

        // 3) 给不出路径时，说明原因
        when {
            MifareClassic.get(tag) != null ->
                lines += "这是 MIFARE Classic 卡，且当前未被识别为 NDEF/可格式化：" +
                    "先用「M1 伪造工作台」写入数据区（含 MAD/NDEF TLV），或换 NTAG 系列标签"
            MifareUltralight.get(tag) != null ->
                lines += "Ultralight 标签不可格式化：可能已被锁定，换一张空白标签"
            else ->
                lines += "该标签不支持 NDEF 写入（无 Ndef / NdefFormatable 技术）"
        }
        return Report(false, size, 0, false, false, lines)
    }

    /** 回读当前 NDEF 并逐条比较负载。 */
    fun verify(tag: Tag, message: NdefMessage): Boolean = runCatching {
        val ndef = Ndef.get(tag) ?: return@runCatching false
        ndef.connect()
        val read = try {
            ndef.ndefMessage
        } finally {
            runCatching { ndef.close() }
        }
        val a = message.records
        val b = read.records
        if (a.size != b.size) return@runCatching false
        a.indices.all { i ->
            a[i].tnf == b[i].tnf &&
                a[i].type.contentEquals(b[i].type) &&
                a[i].payload.contentEquals(b[i].payload)
        }
    }.getOrDefault(false)

    /** 读卡器侧看到的 NDEF 摘要（用于写入后展示）。 */
    fun summarize(tag: Tag): List<String> = runCatching {
        val ndef = Ndef.get(tag) ?: return@runCatching emptyList()
        ndef.connect()
        val msg = try {
            ndef.ndefMessage
        } finally {
            runCatching { ndef.close() }
        }
        msg.records.map { r ->
            "${r.tnf}/${r.type.decodeToString()} ${r.payload.size}B ${r.payload.take(16).toByteArray().toHex()}"
        }
    }.getOrDefault(emptyList())
}
