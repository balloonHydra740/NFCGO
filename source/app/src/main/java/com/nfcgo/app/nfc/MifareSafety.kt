package com.nfcgo.app.nfc

/**
 * MIFARE Classic 写卡安全校验 —— 防止把卡写成“砖”。
 *
 * 两张卡变砖的高发路径：
 *  1. 尾块（sector trailer）访问位被写坏。访问位占 byte 6/7/8，三者有严格的取反关系，
 *     写进非法组合会让扇区永久锁死（连密钥都读不出来）。绝大多数“写完后读不出”都是这个。
 *  2. 块 0（UID + BCC + SAK + ATQA）写错。BCC 必须是前 4 字节 UID 的异或，
 *     否则读卡器在防冲突阶段 CRC 校验失败，整张卡认不出来。
 *
 * 这里把所有校验集中成纯函数：写入前先验，非法就拒绝，宁可少写一块也不冒险。
 */
object MifareSafety {

    /** 尾块访问位 byte6/7/8 的合法取反关系。FF078069 / 7F078869 通过，全 00 / 全 FF 拒绝。 */
    fun validAccessBits(b6: Int, b7: Int, b8: Int): Boolean {
        fun hi(b: Int) = (b ushr 4) and 0x0F
        fun lo(b: Int) = b and 0x0F
        return lo(b6) == (hi(b7).inv() and 0x0F) &&
            lo(b7) == (hi(b8).inv() and 0x0F) &&
            lo(b8) == (hi(b6).inv() and 0x0F)
    }

    /** 校验一个 16 字节尾块的访问位是否合法。长度不符视为非法。 */
    fun validTrailer(block: ByteArray): Boolean =
        block.size == 16 && validAccessBits(
            block[6].toInt() and 0xFF,
            block[7].toInt() and 0xFF,
            block[8].toInt() and 0xFF,
        )

    /** 校验 32 位 hex 尾块的访问位是否合法。 */
    fun validTrailerHex(hex: String): Boolean = runCatching {
        if (hex.length != 32) return false
        validTrailer(hex.hexToBytes())
    }.getOrDefault(false)

    /** 4 字节 UID 的 BCC = 四字节异或。 */
    fun bcc(uid4: ByteArray): Byte {
        var x = 0
        for (i in 0 until 4) x = x xor (uid4[i].toInt() and 0xFF)
        return x.toByte()
    }

    /**
     * 修复块 0 的 BCC（byte 4），保持 UID / SAK / ATQA / 厂商字节不变。
     * 只对 4 字节 UID 布局成立；7 字节 UID 原样返回，避免改坏别的字段。
     */
    fun fixBlock0Bcc(block0: ByteArray, uidByteLength: Int): ByteArray {
        if (block0.size != 16 || uidByteLength != 4) return block0
        val out = block0.copyOf()
        out[4] = bcc(out.copyOfRange(0, 4))
        return out
    }

    /** 标准出厂尾块：KeyA / KeyB 全 F，访问位 FF078069（合法且数据区可读写）。 */
    fun factoryTrailer(): ByteArray = ByteArray(16).also {
        for (i in 0 until 6) { it[i] = 0xFF.toByte(); it[i + 10] = 0xFF.toByte() }
        it[6] = 0xFF.toByte(); it[7] = 0x07; it[8] = 0x80.toByte(); it[9] = 0x69
    }

    /** 出厂数据块：整块 0x00。 */
    fun factoryDataBlock(): ByteArray = ByteArray(16)
}
