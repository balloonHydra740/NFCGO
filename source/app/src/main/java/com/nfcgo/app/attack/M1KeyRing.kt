package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.content.Context
import java.io.File

/**
 * 候选密钥库（可扩充、可持久化、支持 PM3 / mfoc / Flipper 输出导入）。
 *
 * 顺序即优先级：已命中密钥（同卡复用）→ 出厂默认 → 门禁工程商常用 → UID 派生 →
 * 用户导入的自定义密钥。工程实践里“同系统同密钥”极其普遍，先复用再扫全量能把
 * 16 个扇区的扫描次数压到十分之一。
 */
object M1KeyRing {

    private const val FILE = "m1_keys.txt"
    private var file: File? = null

    /** 用户导入 / 手工添加的密钥（持久化）。 */
    private val custom = LinkedHashSet<String>()

    fun init(context: Context) {
        if (file != null) return
        val f = File(context.filesDir, FILE)
        file = f
        if (f.exists()) {
            runCatching {
                f.readLines().forEach { line ->
                    parseKeys(line).forEach { custom.add(it) }
                }
            }
        }
    }

    fun customKeys(): List<String> = custom.toList()

    fun addKeys(keys: Collection<String>): Int {
        var added = 0
        keys.forEach { k ->
            val norm = k.uppercase().filter { it.isLetterOrDigit() }
            if (norm.length == 12 && norm.all { it in "0123456789ABCDEF" } && custom.add(norm)) added++
        }
        persist()
        return added
    }

    fun removeKey(key: String) {
        if (custom.remove(key.uppercase())) persist()
    }

    fun clearCustom() {
        custom.clear()
        persist()
    }

    private fun persist() {
        runCatching { file?.writeText(custom.joinToString("\n")) }
    }

    /** 从任意文本里提取 12 位 hex 密钥。 */
    fun parseKeys(text: String): List<String> =
        Regex("[0-9A-Fa-f]{12}").findAll(text)
            .map { it.value.uppercase() }
            .distinct()
            .toList()

    /**
     * 解析 Proxmark3 / mfoc / MIFARE Classic Tool 的密钥输出。
     * 支持：`Found Key: A [091e639cb715]`、`Sector 03 - Found   Key A: 0x1234567890ab`、
     * `key: ffffffffffff`、纯字典文件。
     */
    fun parseToolOutput(text: String): List<String> {
        val out = LinkedHashSet<String>()
        val patterns = listOf(
            Regex("(?i)found\\s+key[^0-9a-f]{0,8}([0-9a-f]{12})"),
            Regex("(?i)key\\s*[AB]?\\s*[:\\[]\\s*(?:0x)?([0-9a-f]{12})"),
            Regex("(?i)0x([0-9a-f]{12})"),
            Regex("[0-9A-Fa-f]{12}"),
        )
        patterns.forEach { p ->
            p.findAll(text).forEach { m ->
                val v = m.groupValues.last().uppercase()
                if (v.length == 12) out.add(v)
            }
        }
        return out.toList()
    }

    /** 完整候选序列。 */
    fun all(uidHex: String): List<String> = LinkedHashSet<String>().apply {
        addAll(KeyVault.FACTORY)
        addAll(VENDOR)
        addAll(KeyVault.ACCESS_CONTROL)
        addAll(KeyVault.derived(uidHex))
        addAll(custom)
    }.toList()

    /** 已命中密钥优先的候选序列。 */
    fun withKnown(uidHex: String, known: Collection<String>): List<String> =
        LinkedHashSet<String>().apply {
            known.forEach { add(it.uppercase()) }
            addAll(all(uidHex))
        }.toList()

    /** 公开工具默认字典 + 国内门禁/梯控/水控常见密钥。 */
    val VENDOR = listOf(
        // Proxmark3 / mfoc 默认字典
        "FFFFFFFFFFFF", "A0A1A2A3A4A5", "D3F7D3F7D3F7", "000000000000",
        "B0B1B2B3B4B5", "4D3A99C351DD", "1A982C7E459A", "AABBCCDDEEFF",
        "714C5C886E97", "587EE5F9350F", "A0478CC39091", "533CB6C723F6",
        "8FD0A4F256E9", "0000014B5C31", "B5FF67CBA951", "9E4C6D8B3A21",
        // 门禁 / 一卡通 / 梯控工程商
        "1234567890AB", "1234ABCD5678", "0F1E2D3C4B5A", "A5A5A5A5A5A5",
        "55AA55AA55AA", "AA55AA55AA55", "A0B0C0D0E0F0", "1A2B3C4D5E6F",
        "0123456789AB", "102030405060", "60708090A0B0", "F0E0D0C0B0A0",
        "A1B2C3D4E5F6", "C3D4E5F60718", "D4E5F6071829", "E5F60718293A",
        "13579BDF0246", "2468ACE01357", "9A8B7C6D5E4F", "0A0B0C0D0E0F",
        "112233445566", "665544332211", "AAAAAAAAAAAA", "555555555555",
        "A0A1A2A3A4A6", "A0A1A2A3A4A4", "A0A1A2A3A4A7", "A0A1A2A3A4A8",
        "C0C1C2C3C4C5", "C6C7C8C9CACB", "A6B5C4D3E2F1", "47A5B3C1D2E4",
        "B046B13AA9F5", "D0E1F2A3B4C5", "1029384756AB", "A1A2A3A4A5A6",
        "B1B2B3B4B5B6", "C1C2C3C4C5C6", "D1D2D3D4D5D6", "E1E2E3E4E5E6",
        "F1F2F3F4F5F6", "1F2E3D4C5B6A", "A0A0A0A0A0A0", "5A5A5A5A5A5A",
        // 酒店门锁 / 电梯卡常见
        "23456789ABCD", "3456789ABCDE", "456789ABCDEF", "56789ABCDEF0",
        "111111111111", "222222222222", "333333333333", "444444444444",
        "666666666666", "777777777777", "888888888888", "999999999999",
        "BBBBBBBBBBBB", "CCCCCCCCCCCC", "DDDDDDDDDDDD", "EEEEEEEEEEEE",
        "0123456789AC", "ABCDEF123456", "12345678ABCD", "010203040506",
        "050403020100", "0F0E0D0C0B0A", "A0A1A2A3A4A5", "B0B1B2B3B4B5",
    ).distinct()
}
