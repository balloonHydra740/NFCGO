package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import java.security.MessageDigest

/**
 * MIFARE Classic 候选密钥库。
 *
 * 三部分：
 *  1. 出厂默认密钥（NXP 文档、常见读写器出厂配置）；
 *  2. 门禁 / 梯控 / 水控工程商常用密钥（国内物业、酒店、校园卡常见值）；
 *  3. 由 UID 派生的密钥（不少门禁系统用 UID 生成密钥，纯字典打不开的卡常在这里命中）。
 */
object KeyVault {

    /** 出厂与通用默认密钥。 */
    val FACTORY = listOf(
        "FFFFFFFFFFFF", "000000000000", "A0A1A2A3A4A5", "B0B1B2B3B4B5",
        "D3F7D3F7D3F7", "AABBCCDDEEFF", "123456789ABC", "010203040506",
        "FEDCBA987654", "4D3A99C351AD", "31574A504E53", "112233445566",
        "1A2B3C4D5E6F", "A1B2C3D4E5F6", "5A5A5A5A5A5A", "DEADBEEFCAFE",
        "BEEFDEADCAFE", "CAFEBABEDEAD", "87654321FE", "A0A1A2A3A4A5",
        "A0B0C0D0E0F0", "A1B1C1D1E1F1", "A2B2C2D2E2F2", "D3F7D3F7D3F7",
        "FFFFFF000000", "000000FFFFFF", "FFFFFFFF0000", "0000FFFFFFFF",
        "800000000000", "000000000001", "111111111111", "222222222222",
        "333333333333", "444444444444", "555555555555", "666666666666",
        "777777777777", "888888888888", "999999999999", "AAAAAAAAAAAA",
        "BBBBBBBBBBBB", "CCCCCCCCCCCC", "DDDDDDDDDDDD", "EEEEEEEEEEEE",
    )

    /** 门禁 / 一卡通工程商常见密钥（真实项目里高频出现）。 */
    val ACCESS_CONTROL = listOf(
        "12345678ABCD", "ABCDEF123456", "A0A1A2A3A4A5", "1234ABCD5678",
        "000102030405", "050403020100", "0F0E0D0C0B0A", "1A2B3C4D5E6F",
        "A1A2A3A4A5A6", "B1B2B3B4B5B6", "C1C2C3C4C5C6", "D1D2D3D4D5D6",
        "E1E2E3E4E5E6", "F1F2F3F4F5F6", "A5A5A5A5A5A5", "5A5A5A5A5A5A",
        "55AA55AA55AA", "AA55AA55AA55", "0A0B0C0D0E0F", "F0E0D0C0B0A0",
        "102030405060", "60708090A0B0", "1F2E3D4C5B6A", "A6B5C4D3E2F1",
        "47A5B3C1D2E4", "B046B13AA9F5", "D0E1F2A3B4C5", "9A8B7C6D5E4F",
        "0123456789AB", "AB8967452301", "13579BDF2468", "2468ACE01357",
        "C0C1C2C3C4C5", "C6C7C8C9CACB", "A0A1A2A3A4A6", "A0A1A2A3A4A4",
        "A0A1A2A3A4A7", "A0A1A2A3A4A8", "A0A1A2A3A4AB", "A0A1A2A3A4AC",
    )

    /** 按 UID 派生（门禁系统常见派生方式）。 */
    fun derived(uidHex: String): List<String> {
        val uid = uidHex.uppercase().filter { it.isLetterOrDigit() }
        if (uid.length < 8) return emptyList()
        val out = LinkedHashSet<String>()
        val uidBytes = uid.hexToBytes()
        val u4 = uid.take(8)
        val u4rev = uid.take(8).chunked(2).reversed().joinToString("")
        val u3 = uid.take(6)

        // UID 拼接 / 截断
        out += u4 + "0000"
        out += u4 + "FFFF"
        out += "0000" + u4
        out += "FFFF" + u4
        out += u4rev + "0000"
        out += u4 + u4.take(4)
        out += u3 + "000000"
        out += uid.take(12).padEnd(12, '0').take(12)
        out += uid.takeLast(12)
        out += u4 + "A0A1"
        out += u4 + "3A5C"

        // UID 取反
        val inv = uidBytes.joinToString("") { "%02X".format(it.toInt().inv() and 0xFF) }
        out += inv.take(12).padEnd(12, 'F').take(12)

        // 常见哈希派生（部分一卡通平台用 UID 哈希截断）
        val md5 = MessageDigest.getInstance("MD5").digest(uidBytes).joinToString("") { "%02X".format(it) }
        out += md5.take(12)
        out += md5.takeLast(12)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(uidBytes).joinToString("") { "%02X".format(it) }
        out += sha1.take(12)
        out += sha1.takeLast(12)

        return out.filter { it.length == 12 }.toList()
    }

    /** 完整候选序列：默认 → 工程商 → UID 派生。 */
    fun candidates(uidHex: String): List<String> =
        LinkedHashSet<String>().apply {
            addAll(FACTORY)
            addAll(ACCESS_CONTROL)
            addAll(derived(uidHex))
        }.toList()
}
