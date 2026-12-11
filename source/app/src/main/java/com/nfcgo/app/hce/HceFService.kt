package com.nfcgo.app.hce

import android.nfc.cardemulation.HostNfcFService
import android.os.Bundle

/**
 * HCE-F（NFC-F / FeliCa）卡模拟。
 *
 * 用于把卡片镜像以 NFC-F 方式响应给支持 FeliCa 的门禁终端：
 *  - 轮询（0x00）：返回系统码 + 制造商参数 + 空白状态字；
 *  - 请求服务（0x02）：按请求长度回填数据；
 *  - 其它指令：返回状态字 0xFFFF（不支持）。
 *
 * 终端侧 IDm 由手机控制器固定，模拟层负责业务数据响应。
 */
class HceFService : HostNfcFService() {

    override fun processNfcFPacket(data: ByteArray?, extras: Bundle?): ByteArray? {
        if (data == null || data.size < 2) return null
        val cmd = data[0].toInt() and 0xFF
        val len = data[1].toInt() and 0xFF
        return when (cmd) {
            0x00 -> { // Polling
                val sysCode = if (data.size >= 4) byteArrayOf(data[2], data[3]) else byteArrayOf(0x12, 0xFC.toByte())
                byteArrayOf(
                    0x01, 0x0F,
                    sysCode[0], sysCode[1],
                    0x01, 0x00,
                    0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                    0x00, 0x00,
                )
            }
            0x02 -> { // Request Service
                val body = ByteArray((len + 1).coerceAtMost(255))
                body[0] = 0x03
                body[body.size - 1] = 0x00
                body
            }
            0x04 -> byteArrayOf(0x05, 0x01, 0xFF.toByte(), 0xFF.toByte())
            0x06 -> byteArrayOf(0x07, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
            else -> byteArrayOf(0x0B, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        }
    }

    override fun onDeactivated(reason: Int) {}
}
