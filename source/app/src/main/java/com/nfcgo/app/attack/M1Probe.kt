package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import java.util.Locale

/**
 * MIFARE Classic 协议探测：为“该用哪条攻击路线”提供依据。
 *
 * 旧版的 Darkside / Nested 模块只是采集数据后回落到字典，这里把探测做真：
 *  1. 卡片代次（1K / 2K / 4K / Mini / Plus）由 SAK + ATQA 判定；
 *  2. 连续 AUTH 采集明文 Nt，判定 PRNG 是否为静态/弱随机（Crypto1 的 suc 关系）；
 *  3. nonce 距离分布，判断嵌套认证是否需要 hardnested；
 *  4. 默认密钥是否可用（决定是否需要走密钥恢复）。
 *
 * 结论直接对应攻击路径：
 *  - 弱 PRNG + 已知任一密钥 → 嵌套认证可秒解其余密钥（外部设备或本机复用扫描）；
 *  - 随机 PRNG → 需要 hardnested 或抓包 mfkey64；
 *  - 字典命中 → 无需密码学攻击。
 */
object M1Probe {

    data class Result(
        val lines: List<String>,
        val weakPrng: Boolean,
        val staticNonce: Boolean,
        val defaultKeyHit: String?,
        val cardType: String,
        val path: String,
    )

    fun probe(tag: Tag, log: (String) -> Unit = {}): Result {
        val lines = mutableListOf<String>()
        val nfcA = NfcA.get(tag)
        if (nfcA == null) {
            return Result(
                listOf("目标不是 NfcA 标签，无法做 M1 协议探测"),
                false, false, null, "未知", "换一张 MIFARE Classic 卡",
            )
        }
        val mf = MifareClassic.get(tag)
        val cardType = mf?.let { M1DumpEngine.typeName(it) } ?: "MIFARE 兼容卡"
        val uid = tag.id.toHex()
        nfcA.connect()
        nfcA.timeout = 3000

        val nonces = mutableListOf<Int>()
        var naks = 0
        var parityNaks = 0
        try {
            lines += "UID $uid · $cardType"
            lines += "ATQA ${nfcA.atqa.toHex()} · SAK %02X".format(nfcA.sak)
            log("采集明文 Nt（AUTH 0x60）")
            repeat(6) {
                val resp = runCatching { nfcA.transceive(byteArrayOf(0x60, 0x00)) }.getOrNull()
                when {
                    resp == null -> Unit
                    resp.size == 4 -> nonces += Crypto1.bytesToInt(resp)
                    resp.size == 1 -> {
                        naks++
                        if ((resp[0].toInt() and 0xFF) == 0x04) parityNaks++
                    }
                }
            }
        } finally {
            runCatching { nfcA.close() }
        }

        val staticNonce = nonces.size >= 2 && nonces.distinct().size == 1
        val weakPrng = nonces.any { validateWeakPrng(it) }
        if (nonces.isNotEmpty()) {
            lines += "Nt 样本：${nonces.joinToString(" ") { "%08X".format(it) }}"
        }
        lines += "NAK $naks 次（奇偶错误 $parityNaks）"
        lines += if (staticNonce) "PRNG：静态 nonce（同一值重复）——最易攻击的一类卡"
        else if (weakPrng) "PRNG：弱随机（Crypto1 suc 关系可预测）"
        else "PRNG：随机（硬化卡，nested 需 hardnested）"

        if (nonces.size >= 2 && !staticNonce) {
            val d = nonces.zipWithNext { a, b -> nonceDistance(a, b) }
            lines += "相邻 nonce 距离：${d.joinToString(" ")}"
            lines += if (d.any { it in 1..512 }) "存在小距离，嵌套采集的成功率较高"
            else "距离普遍较大：优先考虑抓包 + mfkey64"
        }

        // 默认密钥可用性
        var hit: String? = null
        val mfc = MifareClassic.get(tag)
        if (mfc != null) {
            runCatching {
                mfc.connect()
                mfc.timeout = 3000
                for (k in M1KeyRing.all(uid).take(60)) {
                    if (runCatching { mfc.authenticateSectorWithKeyA(0, k.hexToBytes()) }.getOrDefault(false) ||
                        runCatching { mfc.authenticateSectorWithKeyB(0, k.hexToBytes()) }.getOrDefault(false)
                    ) {
                        hit = k
                        break
                    }
                }
            }
            runCatching { mfc.close() }
        }
        lines += hit?.let { "扇区 0 已用候选密钥打开：$it" } ?: "扇区 0 未命中候选密钥"

        val path = when {
            hit != null -> "直接走全卡转储 → 写魔法卡（无需密码学攻击）"
            staticNonce -> "静态 nonce：用嵌套攻击（同卡任一密钥即可）恢复其余扇区"
            weakPrng -> "弱 PRNG：外部设备嵌套认证（mfoc / PM3）可解"
            else -> "随机 PRNG：hardnested，或用 PM3 抓包后在本机 mfkey64 离线恢复"
        }
        lines += "建议路线：$path"

        return Result(lines, weakPrng, staticNonce, hit, cardType, path)
    }

    /** crapto1 validate_prng_nonce：判断 nonce 是否落在弱 PRNG 轨道上。 */
    fun validateWeakPrng(nonce: Int): Boolean {
        var x = (nonce ushr 16) and 0xFFFF
        x = ((x and 0xFF) shl 8) or (x ushr 8)
        repeat(16) {
            x = (x ushr 1) or (((x xor (x ushr 2) xor (x ushr 3) xor (x ushr 5)) and 0xFFFF) shl 15)
            x = x and 0xFFFF
        }
        x = ((x and 0xFF) shl 8) or (x ushr 8)
        return x == (nonce and 0xFFFF)
    }

    /** nonce 之间的 PRNG 距离（0..65534），用 crapto1 的距离表。 */
    fun nonceDistance(from: Int, to: Int): Int {
        if (from == to) return 0
        var x = from
        for (d in 1..65535) {
            x = Crypto1.prngSuccessor(x, 1)
            if (x == to) return d
        }
        return -1
    }

    fun describeRssi(dbm: Int?): String =
        dbm?.let { String.format(Locale.US, "信号 %d dBm", it) } ?: "无信号强度"
}
