package com.nfcgo.app.hce

import android.content.Context
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.nfc.hexToBytes

/** 记录当前启用 HCE 模拟的卡片与模拟参数。 */
object HcePrefs {
    private const val FILE = "hce"

    fun enabledCardId(context: Context): String? = context
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getString("card", null)
        ?.takeIf { it.isNotBlank() }

    fun setEnabled(context: Context, cardId: String?) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString("card", cardId).apply()
    }

    fun aid(context: Context): String = context
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getString("aid", DEFAULT_AID) ?: DEFAULT_AID

    fun setAid(context: Context, aid: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString("aid", aid.uppercase().filter { it.isLetterOrDigit() }).apply()
    }

    fun protocol(context: Context): String = context
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getString("proto", "ISO-DEP") ?: "ISO-DEP"

    fun setProtocol(context: Context, proto: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString("proto", proto).apply()
    }

    const val DEFAULT_AID = "F04E46434701"
}

/**
 * HCE 卡模拟（ISO-DEP / ISO 14443-4）—— 隔空模拟门禁卡的核心实现。
 *
 * 支持两类读卡器协议栈：
 *  1. 标准 APDU（SELECT / GET DATA / READ BINARY / GET CHALLENGE）；
 *  2. PC/SC 伪 APDU（FF CA 00 00 00 取 UID、FF B0 读块），ACR122 等读写器常用。
 *
 * 模拟数据来自卡包中该卡片的完整转储，按 16 字节块（Classic）或 4 字节页
 * （Ultralight）组织成线性镜像；对于只做数据校验、不校验 UID 的门禁读卡器，
 * 手机可以直接当作该卡使用。
 */
class HceService : HostApduService() {

    override fun onCreate() {
        super.onCreate()
        CardRepository.init(this)
    }

    override fun processCommandApdu(apdu: ByteArray?, extras: Bundle?): ByteArray {
        if (apdu == null || apdu.size < 4) return SW_INS_NOT_SUPPORTED
        val cla = apdu[0].toInt() and 0xFF
        val ins = apdu[1].toInt() and 0xFF
        val p1 = apdu[2].toInt() and 0xFF
        val p2 = apdu[3].toInt() and 0xFF

        val card = HcePrefs.enabledCardId(this)?.let { CardRepository.get(it) }
            ?: return SW_FILE_NOT_FOUND

        // PC/SC 通道：FF CA 00 00 00 取 UID
        if (cla == 0xFF && ins == 0xCA) {
            return uid(card) + SW_OK
        }
        // PC/SC 通道：FF B0 00 <block> <len> 读块
        if (cla == 0xFF && ins == 0xB0) {
            val len = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else 16
            return readLinear(card, p2 * 16, if (len == 0) 16 else len) ?: SW_WRONG_OFFSET
        }
        // PC/SC 通道：FF 00 00 00 <len> 取 ATR / 固件
        if (cla == 0xFF && ins == 0x00) {
            return byteArrayOf(0x3B.toByte(), 0x8F.toByte(), 0x80.toByte(), 0x01, 0x80.toByte(), 0x4F, 0x0C, 0xA0.toByte()) + SW_OK
        }

        return when (ins) {
            0xA4 -> select(card, apdu)
            0xCA -> if (p1 == 0x00 && p2 == 0x00) uid(card) + SW_OK else SW_WRONG_P1P2
            0xB0 -> {
                val off = (p1 shl 8) or p2
                val len = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else 0
                readLinear(card, off, if (len == 0) 16 else len) ?: SW_WRONG_OFFSET
            }
            0x84 -> { // GET CHALLENGE
                val n = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else 8
                val rnd = ByteArray(n.coerceIn(1, 32)) { (Math.random() * 256).toInt().toByte() }
                rnd + SW_OK
            }
            0x20 -> { // VERIFY：门禁读卡器常在认证前试探
                SW_OK
            }
            else -> {
                // 部分读卡器直接用 MIFARE 风格指令：INS=0x30 读块
                if (ins == 0x30) {
                    readLinear(card, p1 * 16, 16) ?: SW_WRONG_OFFSET
                } else {
                    SW_INS_NOT_SUPPORTED
                }
            }
        }
    }

    private fun select(card: NfcCard, apdu: ByteArray): ByteArray {
        val lc = if (apdu.size >= 5) apdu[4].toInt() and 0xFF else 0
        val aid = if (apdu.size >= 5 + lc) apdu.copyOfRange(5, 5 + lc) else ByteArray(0)
        val fci = buildFci(aid, card)
        return fci + SW_OK
    }

    /** 构造 FCI 模板：6F <len> 84 <aidLen> <aid> A5 <len> 9F 0C <name> */
    private fun buildFci(aid: ByteArray, card: NfcCard): ByteArray {
        val name = card.name.take(16).toByteArray(Charsets.UTF_8)
        val a5Body = byteArrayOf(0x9F.toByte(), 0x0C, name.size.toByte()) + name
        val a5 = byteArrayOf(0xA5.toByte(), a5Body.size.toByte()) + a5Body
        val body = byteArrayOf(0x84.toByte(), aid.size.toByte()) + aid + a5
        return byteArrayOf(0x6F, body.size.toByte()) + body
    }

    private fun uid(card: NfcCard): ByteArray = card.uidHex.hexToBytes()

    /** 线性镜像读取。Classic 按 16 字节块，Ultralight 按 4 字节页，混合拼接。 */
    private fun readLinear(card: NfcCard, offset: Int, len: Int): ByteArray? {
        val image = imageOf(card) ?: return null
        if (offset < 0 || offset >= image.size) return null
        val end = (offset + len).coerceAtMost(image.size)
        return image.copyOfRange(offset, end)
    }

    private fun imageOf(card: NfcCard): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        card.mifareClassic?.sectors?.forEach { s ->
            s.blocks.forEach { b ->
                if (b.readable && b.hex.length == 32) out.write(b.hex.hexToBytes())
            }
        }
        if (out.size() == 0) {
            card.ultralight?.pages?.forEach { p ->
                if (p.readable && p.hex.length == 8) out.write(p.hex.hexToBytes())
            }
        }
        val bytes = out.toByteArray()
        return if (bytes.isEmpty()) null else bytes
    }

    override fun onDeactivated(reason: Int) {}

    private val SW_OK = byteArrayOf(0x90.toByte(), 0x00.toByte())
    private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
    private val SW_WRONG_OFFSET = byteArrayOf(0x6B.toByte(), 0x00.toByte())
    private val SW_WRONG_P1P2 = byteArrayOf(0x6A.toByte(), 0x86.toByte())
    private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00.toByte())
}
