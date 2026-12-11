package com.nfcgo.app.nfc

/**
 * Crypto1 流密码（MIFARE Classic 认证加密算法）。
 *
 * 移植自 crapto1（GPL v2+，Proxmark3 项目）。用于：
 *  - 离线校验捕获的认证报文是否由某个候选密钥产生；
 *  - 构造原始认证帧（RAW 会话 / Darkside、Nested 采集阶段）；
 *  - 计算标签 PRNG 后继值（nonce 距离分析）。
 */
class Crypto1 private constructor(var odd: Int, var even: Int) {

    fun copy(): Crypto1 = Crypto1(odd, even)

    /** 处理一个比特，返回该位置产生的 keystream 比特。 */
    fun bit(input: Int, encrypted: Boolean): Int {
        val ret = filter(odd)
        var feedin = if (encrypted) ret else 0
        feedin = feedin xor (input and 1)
        feedin = feedin xor (LF_POLY_ODD and odd)
        feedin = feedin xor (LF_POLY_EVEN and even)
        even = (even shl 1) or parity32(feedin)
        val t = odd
        odd = even
        even = t
        return ret
    }

    fun byte(input: Int, encrypted: Boolean): Int {
        var ret = 0
        for (i in 0 until 8) ret = ret or (bit(bit(input, i), encrypted) shl i)
        return ret
    }

    fun word(input: Int, encrypted: Boolean): Int {
        var ret = 0
        for (i in 0 until 32) ret = ret or (bit(bebit(input, i), encrypted) shl (i xor 24))
        return ret
    }

    /** 导出当前 48 位密钥（按 Crypto1 寄存器顺序）。 */
    fun lfsrKey(): Long {
        var out = 0L
        for (i in 23 downTo 0) {
            out = (out shl 1) or bit(odd, i xor 3).toLong()
            out = (out shl 1) or bit(even, i xor 3).toLong()
        }
        return out
    }

    companion object {
        const val LF_POLY_ODD = 0x29CE5C
        const val LF_POLY_EVEN = 0x870804

        fun bit(x: Int, n: Int): Int = (x ushr n) and 1
        fun bebit(x: Int, n: Int): Int = bit(x, n xor 24)

        /** 偶校验位（与 crapto1 的 evenparity32 一致）。 */
        fun parity32(x0: Int): Int {
            var x = x0
            x = x xor (x ushr 16)
            x = x xor (x ushr 8)
            x = x xor (x ushr 4)
            x = x and 0xF
            return (0x6996 ushr x) and 1
        }

        fun filter(x: Int): Int {
            var f = (0xf22c0 ushr (x and 0xF)) and 16
            f = f or ((0x6c9c0 ushr ((x ushr 4) and 0xF)) and 8)
            f = f or ((0x3c8b0 ushr ((x ushr 8) and 0xF)) and 4)
            f = f or ((0x1e458 ushr ((x ushr 12) and 0xF)) and 2)
            f = f or ((0x0d938 ushr ((x ushr 16) and 0xF)) and 1)
            return bit(0xEC57E80A.toInt(), f)
        }

        /** 由已有的 half-state（odd / even）构造，用于回滚与逆向分析。 */
        fun fromState(odd: Int, even: Int): Crypto1 = Crypto1(odd and 0xFFFFFF, even and 0xFFFFFF)

        /** 由 6 字节密钥初始化 LFSR。 */
        fun fromKey(key: ByteArray): Crypto1 {
            var k = 0L
            for (i in 0 until 6) k = (k shl 8) or (key.getOrElse(i) { 0 }.toLong() and 0xFF)
            var odd = 0
            var even = 0
            var i = 47
            while (i > 0) {
                odd = (odd shl 1) or bit((k ushr ((i - 1) xor 7)).toInt(), 0)
                even = (even shl 1) or bit((k ushr (i xor 7)).toInt(), 0)
                i -= 2
            }
            return Crypto1(odd, even)
        }

        /** 标签 PRNG 后继（与 mfoc / crapto1 的 prng_successor 一致）。 */
        fun prngSuccessor(x0: Int, n0: Int): Int {
            var x = swapEndian(x0)
            var n = n0
            while (n-- > 0) {
                x = (x ushr 1) or (((x ushr 16) xor (x ushr 18) xor (x ushr 19) xor (x ushr 21)) shl 31)
            }
            return swapEndian(x)
        }

        fun swapEndian(x: Int): Int =
            ((x ushr 24) and 0xFF) or ((x ushr 8) and 0xFF00) or
                ((x shl 8) and 0xFF0000) or ((x shl 24) and -0x1000000.toInt())

        /**
         * 用候选密钥复现一次认证中读卡器发出的 {Nr} 密文，用于离线校验。
         *
         * 流程与 mfoc 的 mf_auth 一致：
         *   state =: key
         *   state.word(uid ^ nt)        // 装载 48 位密钥 + UID^Nt
         *   {Nr}[i] = state.byte(Nr[i]) ^ Nr[i]
         *
         * @param uid 卡片 UID（取前 4 字节参与运算）
         * @param expectedNrEnc 实际捕获到的加密 nonce（4 字节）
         */
        fun verifyTrace(uid: ByteArray, key: ByteArray, nt: Int, nr: Int, expectedNrEnc: ByteArray): Boolean {
            if (uid.size < 4 || expectedNrEnc.size < 4) return false
            val c = fromKey(key)
            val uidInt = bytesToInt(uid)
            c.word(uidInt xor nt, false)
            val nrB = intToBytes(nr)
            val calc = ByteArray(4) { i ->
                val plain = nrB[i].toInt() and 0xFF
                ((c.byte(plain, false) xor plain) and 0xFF).toByte()
            }
            return calc.contentEquals(expectedNrEnc.copyOf(4))
        }

        /** 计算 48 位密钥下读卡器应发送的完整 {Nr} 密文（离线校验 / 自检用）。 */
        fun nrEncrypt(uid: ByteArray, key: ByteArray, nt: Int, nr: Int): ByteArray {
            val c = fromKey(key)
            c.word(bytesToInt(uid) xor nt, false)
            val nrB = intToBytes(nr)
            return ByteArray(4) { i ->
                val plain = nrB[i].toInt() and 0xFF
                ((c.byte(plain, false) xor plain) and 0xFF).toByte()
            }
        }

        fun intToBytes(v: Int): ByteArray = byteArrayOf(
            (v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte(),
        )

        fun bytesToInt(b: ByteArray, offset: Int = 0): Int =
            ((b[offset].toInt() and 0xFF) shl 24) or
                ((b[offset + 1].toInt() and 0xFF) shl 16) or
                ((b[offset + 2].toInt() and 0xFF) shl 8) or
                (b[offset + 3].toInt() and 0xFF)
    }
}
