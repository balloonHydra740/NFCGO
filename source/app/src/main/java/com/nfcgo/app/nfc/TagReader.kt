package com.nfcgo.app.nfc

import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NfcA
import com.nfcgo.app.data.BlockData
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.MifareClassicDump
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.data.NdefRecordData
import com.nfcgo.app.data.PageData
import com.nfcgo.app.data.SectorDump
import com.nfcgo.app.data.UltralightDump

/** Ultralight / NTAG 型号规格：型号名、总页数、用户数据区最后一页。 */
data class UlSpec(val name: String, val totalPages: Int, val lastDataPage: Int)

/**
 * 标签读取器：解析 Tag，尽量完整转储。
 * - MIFARE Classic：逐扇区用常见默认密钥认证后整卡转储
 * - MIFARE Ultralight / NTAG：逐页读取
 * - NDEF：解析文本 / URI / 其他记录
 */
object TagReader {

    /** 常见默认密钥（用于尝试认证 MIFARE Classic 扇区）。 */
    val DEFAULT_KEYS = listOf(
        "FFFFFFFFFFFF", "A0A1A2A3A4A5", "B0B1B2B3B4B5", "D3F7D3F7D3F7",
        "000000000000", "AABBCCDDEEFF", "1A2B3C3D4E5F", "123456789ABC",
        "010203040506", "FEDCBA987654", "4D3A99C351AD", "31574A504E53",
    )

    fun read(tag: Tag): NfcCard {
        val uid = tag.id.toHex()
        val techs = tag.techList.toList()

        var atqa: String? = null
        var sak: String? = null
        var hist: String? = null

        // 这几项必须先 connect 再读，否则 reader-mode 下拿到的是未连接对象，
        // 直接访问会抛异常；旧代码把 ATQA/SAK 和历史字节静默吞掉了。
        if (techs.contains("android.nfc.tech.NfcA")) {
            runCatching {
                NfcA.get(tag)?.let { nfcA ->
                    nfcA.connect()
                    try {
                        atqa = nfcA.atqa.toHex()
                        sak = "%02X".format(nfcA.sak)
                    } finally {
                        runCatching { nfcA.close() }
                    }
                }
            }
        }
        if (techs.contains("android.nfc.tech.IsoDep")) {
            runCatching {
                IsoDep.get(tag)?.let { iso ->
                    iso.connect()
                    try {
                        iso.historicalBytes?.takeIf { it.isNotEmpty() }?.let { hist = it.toHex() }
                    } finally {
                        runCatching { iso.close() }
                    }
                }
            }
        }

        val mc = runCatching { dumpMifareClassic(tag) }.getOrNull()
        val ul = runCatching { dumpUltralight(tag) }.getOrNull()
        val ndef = runCatching { readNdef(tag) }.getOrDefault(emptyList())

        val tagType: String
        val sizeBytes: Int
        when {
            mc != null -> {
                tagType = mc.type
                sizeBytes = mc.sectors.sumOf { it.blocks.size } * 16
            }
            ul != null -> {
                tagType = ul.type
                sizeBytes = ul.pages.size * 4
            }
            ndef.isNotEmpty() -> {
                tagType = "NDEF 标签"
                sizeBytes = 0
            }
            techs.contains("android.nfc.tech.IsoDep") -> {
                tagType = "ISO-DEP (CPU 卡)"
                sizeBytes = 0
            }
            else -> {
                tagType = "其他 NFC 卡"
                sizeBytes = 0
            }
        }

        return NfcCard(
            id = CardRepository.newId(),
            name = tagType,
            createdAt = System.currentTimeMillis(),
            uidHex = uid,
            techList = techs,
            tagType = tagType,
            sizeBytes = sizeBytes,
            atqaHex = atqa,
            sakHex = sak,
            historicalBytesHex = hist,
            ndefRecords = ndef,
            mifareClassic = mc,
            ultralight = ul,
        )
    }

    private fun dumpMifareClassic(tag: Tag): MifareClassicDump? {
        val mf = MifareClassic.get(tag) ?: return null
        mf.connect()
        try {
            val keys = DEFAULT_KEYS.map { it.hexToBytes() }
            val sectors = mutableListOf<SectorDump>()

            for (s in 0 until mf.sectorCount) {
                val blocksInSector = mf.getBlockCountInSector(s)
                val first = mf.sectorToBlock(s)

                var authKey: ByteArray? = null
                var authType: String? = null
                for (k in keys) {
                    if (runCatching { mf.authenticateSectorWithKeyA(s, k) }.getOrDefault(false)) {
                        authKey = k; authType = "A"; break
                    }
                }
                if (authKey == null) {
                    for (k in keys) {
                        if (runCatching { mf.authenticateSectorWithKeyB(s, k) }.getOrDefault(false)) {
                            authKey = k; authType = "B"; break
                        }
                    }
                }

                val blocks = mutableListOf<BlockData>()
                var keyAHex: String? = null
                var keyBHex: String? = null
                var accessHex: String? = null

                if (authKey != null) {
                    for (i in 0 until blocksInSector) {
                        val data = runCatching { mf.readBlock(first + i) }.getOrNull()
                        if (data != null) {
                            blocks.add(BlockData(i, data.toHex(), true))
                            if (i == blocksInSector - 1 && data.size == 16) {
                                accessHex = data.copyOfRange(6, 10).toHex()
                                keyAHex = if (authType == "A") authKey.toHex() else data.copyOfRange(0, 6).toHex()
                                keyBHex = if (authType == "B") authKey.toHex() else data.copyOfRange(10, 16).toHex()
                            }
                        } else {
                            blocks.add(BlockData(i, "", false))
                        }
                    }
                } else {
                    for (i in 0 until blocksInSector) blocks.add(BlockData(i, "", false))
                }

                sectors.add(SectorDump(s, blocks, keyAHex, keyBHex, accessHex, authType))
            }

            val typeName = when (mf.type) {
                MifareClassic.TYPE_CLASSIC -> "MIFARE Classic"
                MifareClassic.TYPE_PLUS -> "MIFARE Plus"
                MifareClassic.TYPE_PRO -> "MIFARE Pro"
                else -> "MIFARE 兼容卡"
            }
            val sizeName = when (mf.size) {
                MifareClassic.SIZE_1K -> "1K"
                MifareClassic.SIZE_2K -> "2K"
                MifareClassic.SIZE_4K -> "4K"
                MifareClassic.SIZE_MINI -> "Mini"
                else -> "${mf.size}B"
            }
            return MifareClassicDump("$typeName $sizeName", mf.sectorCount, sectors)
        } finally {
            runCatching { mf.close() }
        }
    }

    private fun dumpUltralight(tag: Tag): UltralightDump? {
        val ul = MifareUltralight.get(tag) ?: return null
        ul.connect()
        try {
            val spec = probeUltralight(ul)

            // readPages 一次读取 4 页（16 字节）；组读失败时逐页推进并标记不可读
            val pages = mutableListOf<PageData>()
            var p = 0
            while (p < spec.totalPages) {
                val d = runCatching { ul.readPages(p) }.getOrNull()
                if (d != null) {
                    for (i in 0 until 4) {
                        val page = p + i
                        if (page < spec.totalPages && (i + 1) * 4 <= d.size) {
                            pages.add(PageData(page, d.copyOfRange(i * 4, i * 4 + 4).toHex(), true))
                        }
                    }
                    p += 4
                } else {
                    pages.add(PageData(p, "", false))
                    p++
                }
            }
            return UltralightDump(spec.name, pages)
        } finally {
            runCatching { ul.close() }
        }
    }

    /** 通过页组探测识别 Ultralight / NTAG 型号（SDK 未提供 NTAG 型号常量）。 */
    fun probeUltralight(ul: MifareUltralight): UlSpec {
        fun canRead(page: Int): Boolean =
            runCatching { ul.readPages(page) != null }.getOrDefault(false)
        return when {
            canRead(226) -> UlSpec("NTAG216", 231, 225)
            canRead(130) -> UlSpec("NTAG215", 135, 129)
            canRead(46) -> UlSpec("MIFARE Ultralight C", 48, 39)
            canRead(40) -> UlSpec("NTAG213", 45, 39)
            else -> UlSpec("MIFARE Ultralight", 16, 15)
        }
    }

    private fun readNdef(tag: Tag): List<NdefRecordData> {
        val ndef = Ndef.get(tag) ?: return emptyList()
        ndef.connect()
        try {
            val msg = ndef.cachedNdefMessage ?: ndef.ndefMessage ?: return emptyList()
            return msg.records.map { r ->
                val typeStr = String(r.type, Charsets.US_ASCII)
                var text: String? = null
                var uri: String? = null
                if (r.tnf == NdefRecord.TNF_WELL_KNOWN && typeStr == "U") {
                    uri = runCatching { r.toUri()?.toString() }.getOrNull()
                } else if (r.tnf == NdefRecord.TNF_WELL_KNOWN && typeStr == "T") {
                    text = decodeTextRecord(r.payload)
                } else if (typeStr == "text/plain") {
                    text = String(r.payload, Charsets.UTF_8)
                }
                NdefRecordData(
                    tnf = r.tnf.toInt(),
                    typeHex = r.type.toHex(),
                    payloadHex = r.payload.toHex(),
                    text = text,
                    uri = uri,
                )
            }
        } finally {
            runCatching { ndef.close() }
        }
    }

    private fun decodeTextRecord(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val status = payload[0].toInt() and 0xFF
        val langLen = status and 0x3F
        if (1 + langLen > payload.size) return null
        val charset = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
        return String(payload, 1 + langLen, payload.size - 1 - langLen, charset)
    }
}
