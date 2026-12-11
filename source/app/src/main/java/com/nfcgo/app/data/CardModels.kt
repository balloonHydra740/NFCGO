package com.nfcgo.app.data

/** 一条 NDEF 记录（读卡时解析）。 */
data class NdefRecordData(
    val tnf: Int,
    val typeHex: String,
    val payloadHex: String,
    val text: String? = null,
    val uri: String? = null,
)

/** MIFARE Classic 的一个块。 */
data class BlockData(val index: Int, val hex: String, val readable: Boolean)

/** MIFARE Classic 的一个扇区。 */
data class SectorDump(
    val index: Int,
    val blocks: List<BlockData>,
    val keyAHex: String? = null,
    val keyBHex: String? = null,
    val accessBitsHex: String? = null,
    val authKeyType: String? = null,
)

/** MIFARE Ultralight/NTAG 的一个页。 */
data class PageData(val index: Int, val hex: String, val readable: Boolean)

data class MifareClassicDump(
    val type: String,
    val sectorCount: Int,
    val sectors: List<SectorDump>,
)

data class UltralightDump(val type: String, val pages: List<PageData>)

/** 卡包中的一张卡片（完整转储）。 */
data class NfcCard(
    val id: String,
    val name: String,
    val createdAt: Long,
    val uidHex: String,
    val techList: List<String>,
    val tagType: String,
    val sizeBytes: Int,
    val atqaHex: String? = null,
    val sakHex: String? = null,
    val historicalBytesHex: String? = null,
    val ndefRecords: List<NdefRecordData> = emptyList(),
    val mifareClassic: MifareClassicDump? = null,
    val ultralight: UltralightDump? = null,
) {
    val shortUid: String get() = uidHex.chunked(2).joinToString(" ")
}
