package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.MifareSafety
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.NfcA
import com.nfcgo.app.data.NfcCard
import java.util.Locale

/**
 * 魔法卡（UID 可写卡）写入引擎 —— 把转储“伪造”成一张能过读卡器的卡。
 *
 * 覆盖市面上的四类卡：
 *  - Gen1a：`40 / 43` 后门解锁，此后无需认证即可读写任意块（含块 0）；
 *  - Gen2 / CUID：块 0 与普通块一样可写，需正常认证；
 *  - Gen3 / APDU 卡：ISO-DEP 通道下发 `90 F0 CC` 改 UID（尽力而为）；
 *  - 普通卡：只能写数据块，UID 保持目标卡自身（读卡器若只校验数据即可通过）。
 *
 * 关键细节：
 *  - 块 0 布局为 UID(4) + BCC + SAK + ATQA(2) + 厂商(8)，改写 UID 时 BCC 必须同步重算；
 *  - 4K 卡后 8 个扇区是 16 块结构，块地址 0..255；
 *  - 尾块最后写：写入后扇区密钥切换为源卡密钥，再写数据就会认证失败；
 *  - 写完回读校验，UID 与数据分别比对。
 */
object MagicCard {

    enum class Kind(val label: String) {
        Gen1a("Gen1a 后门卡"),
        Gen2Cuid("Gen2 / CUID 直写卡"),
        Gen3Apdu("Gen3 / APDU 卡"),
        Standard("普通卡（UID 只读）"),
        Unknown("未识别"),
    }

    enum class Mode(val label: String) {
        Full("全镜像（UID + 数据 + 可选密钥）"),
        UidOnly("仅 UID（极简克隆，UID-only 读卡器）"),
        DataOnly("仅数据（保留本卡 UID）"),
    }

    data class Report(
        val ok: Int,
        val failed: Int,
        val skipped: Int,
        val kind: Kind,
        val uidBefore: String,
        val uidAfter: String,
        val uidWritten: Boolean,
        val totalBlocks: Int,
        val lines: List<String>,
    ) {
        val success: Boolean get() = ok > 0
    }

    // ------------------------------------------------------------ RAW 通道

    private class Raw(private val nfcA: NfcA) {

        fun transceive(data: ByteArray): ByteArray? = runCatching { nfcA.transceive(data) }.getOrNull()

        fun auth(block: Int, key: ByteArray, keyB: Boolean): Boolean {
            val cmd = ByteArray(8)
            cmd[0] = if (keyB) 0x61 else 0x60
            cmd[1] = block.toByte()
            key.copyInto(cmd, 2, 0, 6)
            val resp = transceive(cmd) ?: return false
            return resp.size == 4
        }

        fun readBlock(block: Int): ByteArray? {
            val resp = transceive(byteArrayOf(0x30, block.toByte())) ?: return null
            return if (resp.size == 16) resp else null
        }

        fun writeBlock(block: Int, data: ByteArray): Boolean {
            if (data.size != 16) return false
            val cmd = ByteArray(18)
            cmd[0] = 0xA0.toByte()
            cmd[1] = block.toByte()
            data.copyInto(cmd, 2)
            val resp = transceive(cmd) ?: return false
            return resp.size == 1 && (resp[0].toInt() and 0xFF) == 0x0A
        }

        /**
         * Gen1a 后门解锁。
         *
         * 不同手机的 NFC 控制器对 1 字节帧的封装不一致：有的按 7 bit 短帧发送（正解），
         * 有的会补 CRC。这里两种形态都试一次，命中即返回。
         */
        fun unlockGen1a(): Boolean {
            // 变体 1：两个独立的 1 字节短帧 40 / 43
            val a = transceive(byteArrayOf(0x40))
            if (a != null && a.size == 1 && (a[0].toInt() and 0xFF) == 0x0A) {
                val b = transceive(byteArrayOf(0x43))
                if (b != null && b.size == 1 && (b[0].toInt() and 0xFF) == 0x0A) return true
            }
            // 变体 2：一条 2 字节帧 40 43
            val c = transceive(byteArrayOf(0x40, 0x43))
            return c != null && c.size == 1 && (c[0].toInt() and 0xFF) == 0x0A
        }
    }

    // -------------------------------------------------------------- 工具

    fun blocksInSector(sector: Int): Int = if (sector < 32) 4 else 16

    fun sectorFirstBlock(sector: Int): Int = if (sector < 32) sector * 4 else 128 + (sector - 32) * 16

    fun bcc(uid4: ByteArray): Byte = MifareSafety.bcc(uid4)

    /** 由 UID 重新生成块 0 的 BCC（保持 SAK / ATQA / 厂商字节不变）。 */
    fun fixBlock0Bcc(block0: ByteArray): ByteArray = MifareSafety.fixBlock0Bcc(block0, 4)

    // ------------------------------------------------------------ 类型探测

    /**
     * 探测卡型。会尝试 Gen1a 后门（只发 40/43，不写数据，安全）。
     */
    fun probe(tag: Tag, log: (String) -> Unit = {}): Kind {
        val nfcA = NfcA.get(tag) ?: return Kind.Unknown
        nfcA.connect()
        nfcA.timeout = 3000
        try {
            val raw = Raw(nfcA)
            if (raw.unlockGen1a()) {
                log("40 / 43 应答 0x0A：Gen1a 后门卡，块 0 可直接改写")
                return Kind.Gen1a
            }
            val block0 = raw.readBlock(0)
            if (block0 == null) {
                return if (IsoDep.get(tag) != null) Kind.Gen3Apdu else Kind.Unknown
            }
            // 用常见密钥认证后原样回写块 0：成功即 CUID / Gen2
            for (k in M1KeyRing.all(tag.id.toHex()).take(80)) {
                if (raw.auth(0, k.hexToBytes(), keyB = false) || raw.auth(0, k.hexToBytes(), keyB = true)) {
                    if (raw.writeBlock(0, block0)) {
                        log("块 0 可写（密钥 $k）：Gen2 / CUID 之类直写卡")
                        return Kind.Gen2Cuid
                    }
                    break
                }
            }
            return Kind.Standard
        } finally {
            runCatching { nfcA.close() }
        }
    }

    // ------------------------------------------------------------ 写入

    fun write(
        card: NfcCard,
        tag: Tag,
        mode: Mode,
        copyTrailer: Boolean,
        sectorFilter: Set<Int>? = null,
        log: (String) -> Unit = {},
        progress: ((Int, Int) -> Unit)? = null,
    ): Report {
        val dump = card.mifareClassic ?: error("源卡没有 MIFARE Classic 转储")
        val nfcA = NfcA.get(tag) ?: error("目标卡不是 NfcA / MIFARE 标签")
        val uidBefore = tag.id.toHex()
        val lines = mutableListOf<String>()
        var ok = 0
        var failed = 0
        var skipped = 0
        var uidWritten = false

        nfcA.connect()
        nfcA.timeout = 5000
        val raw = Raw(nfcA)

        // 1) 卡型与解锁
        val unlocked = raw.unlockGen1a()
        val kind = when {
            unlocked -> Kind.Gen1a
            IsoDep.get(tag) != null -> Kind.Gen3Apdu
            else -> Kind.Standard
        }
        lines += "目标卡：${kind.label}${if (unlocked) "（已解锁）" else ""}"
        if (kind == Kind.Gen3Apdu) {
            writeApduUid(tag, dump.sectors.firstOrNull()?.blocks?.firstOrNull()?.hex, lines)
        }

        // 2) 计划写入的块
        val plan = mutableListOf<Triple<Int, Int, ByteArray>>() // sector, block, data
        val states = HashMap<Int, Pair<String?, String?>>()      // 目标卡当前可用密钥
        for (s in dump.sectors) {
            if (sectorFilter != null && s.index !in sectorFilter) continue
            val n = blocksInSector(s.index)
            for (i in 0 until n) {
                val isTrailer = i == n - 1
                val isBlock0 = s.index == 0 && i == 0
                if (mode == Mode.UidOnly && !isBlock0) continue
                if (mode == Mode.DataOnly && isBlock0) continue
                if (isTrailer && !copyTrailer) { skipped++; continue }
                var data = blockBytes(s, i)
                if (data == null) { skipped++; continue }
                // 块 0：按【源卡】UID 的实际字节数判断是否校准 BCC。
                // 只有 4 字节 UID 布局的第 4 字节才是 BCC；7 字节 UID 的第 4 字节是 UID 本身，
                // 若按 4 字节去算会篡改 UID，直接把卡写砖。长度必须取源卡转储，不是目标卡。
                val sourceUidBytes = (card.uidHex.length / 2).coerceAtMost(7)
                if (isBlock0 && sourceUidBytes == 4) {
                    data = MifareSafety.fixBlock0Bcc(data, 4)
                }
                // 尾块：源卡转储里的访问位可能是非法组合（半砖卡、手工乱填），照抄会把
                // 目标卡也锁死。非法时退回出厂合法访问位 FF078069，只保留密钥字节。
                if (isTrailer && !MifareSafety.validTrailer(data)) {
                    val safe = data.copyOf()
                    safe[6] = 0xFF.toByte(); safe[7] = 0x07; safe[8] = 0x80.toByte(); safe[9] = 0x69
                    lines += "扇区 ${s.index} 尾块访问位非法，已改用 FF078069 防止锁死"
                    data = safe
                }
                plan += Triple(s.index, i, data)
            }
            val kA = s.keyAHex
            val kB = s.keyBHex
            states[s.index] = kA to kB
        }
        val total = plan.size.coerceAtLeast(1)
        var done = 0

        try {
            // 3) 逐块写入（按扇区聚合；尾块放最后）
            for (s in dump.sectors) {
                val items = plan.filter { it.first == s.index }.sortedBy { it.second }
                if (items.isEmpty()) continue
                if (items.any { it.second == 0 && it.first == 0 }) {
                    // BCC 已在 plan 阶段按源卡 UID 长度校准过，这里直接用，不再按目标卡长度误改。
                    val data = items.first { it.second == 0 && it.first == 0 }.third
                    val okWrite = if (unlocked) raw.writeBlock(0, data) else writeWithAuth(raw, 0, data, states[0])
                    if (okWrite) {
                        ok++; uidWritten = true
                        log("块 0（UID + BCC）写入成功")
                    } else {
                        failed++
                        log("块 0 写入被拒绝：目标卡 UID 只读（换 Gen1a / CUID 卡）")
                    }
                    done++
                    progress?.invoke(done, total)
                }

                for ((sec, idx, data) in items) {
                    if (sec == 0 && idx == 0) continue
                    val abs = sectorFirstBlock(sec) + idx
                    val isTrailer = idx == blocksInSector(sec) - 1
                    val okWrite = if (unlocked) raw.writeBlock(abs, data)
                    else writeWithAuth(raw, sec, data, states[sec], abs)
                    if (okWrite) ok++ else failed++
                    if (isTrailer && okWrite) {
                        val next = dump.sectors.firstOrNull { it.index == sec }?.let {
                            it.keyAHex to it.keyBHex
                        }
                        if (next != null) states[sec] = next
                    }
                    done++
                    progress?.invoke(done, total)
                    if (done % 8 == 0) log("写入 ${done}/${plan.size} 块（扇区 $sec 块 $idx）")
                }
            }
        } finally {
            runCatching { nfcA.close() }
        }

        // 4) 回读校验
        val uidAfter = runCatching {
            val again = NfcA.get(tag) ?: return@runCatching uidBefore
            again.connect()
            val b0 = Raw(again).readBlock(0)
            again.close()
            b0?.copyOfRange(0, 4)?.toHex() ?: uidBefore
        }.getOrDefault(uidBefore)
        if (uidAfter != uidBefore) uidWritten = true
        lines += "UID：$uidBefore → $uidAfter${if (uidWritten) "（已改写）" else "（未改写）"}"
        lines += "写入 $ok 块，失败 $failed 块，跳过 $skipped 块"

        return Report(ok, failed, skipped, kind, uidBefore, uidAfter, uidWritten, plan.size, lines)
    }

    private fun blockBytes(
        sector: com.nfcgo.app.data.SectorDump,
        index: Int,
    ): ByteArray? {
        val n = blocksInSector(sector.index)
        val isTrailer = index == n - 1
        if (isTrailer) {
            val ka = sector.keyAHex?.hexToBytes() ?: return null
            val kb = sector.keyBHex?.hexToBytes() ?: byteArrayOf(
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
                0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            )
            val access = sector.accessBitsHex?.hexToBytes()
                ?.takeIf { it.size == 4 }
                ?: byteArrayOf(0xFF.toByte(), 0x07, 0x80.toByte(), 0x69)
            return ByteArray(16).also {
                ka.copyInto(it, 0)
                access.copyInto(it, 6)
                kb.copyInto(it, 10)
            }
        }
        val b = sector.blocks.firstOrNull { it.index == index } ?: return null
        if (!b.readable || b.hex.length != 32) return null
        return b.hex.hexToBytes()
    }

    private fun writeWithAuth(
        raw: Raw,
        sector: Int,
        data: ByteArray,
        keys: Pair<String?, String?>?,
        absBlock: Int = sectorFirstBlock(sector),
    ): Boolean {
        val candidates = buildList {
            keys?.first?.let { add(it) }
            keys?.second?.let { add(it) }
            addAll(listOf("FFFFFFFFFFFF", "A0A1A2A3A4A5", "000000000000"))
        }.distinct()
        val blockForAuth = absBlock
        for (k in candidates) {
            if (raw.auth(blockForAuth, k.hexToBytes(), keyB = false)) {
                return raw.writeBlock(absBlock, data)
            }
            if (raw.auth(blockForAuth, k.hexToBytes(), keyB = true)) {
                return raw.writeBlock(absBlock, data)
            }
        }
        return false
    }

    /**
     * Gen3 / APDU 卡尽力改写 UID（不同固件命令不一致，逐个尝试）。
     */
    private fun writeApduUid(tag: Tag, block0Hex: String?, lines: MutableList<String>) {
        val uid = block0Hex?.take(8)?.hexToBytes() ?: return
        val iso = IsoDep.get(tag) ?: return
        runCatching {
            iso.connect()
            iso.timeout = 3000
            val apdu = byteArrayOf(0x90.toByte(), 0xF0.toByte(), 0xCC.toByte(), 0x00, 0x10) + uid
            val resp = iso.transceive(apdu)
            lines += "Gen3 APDU 改 UID：${resp.toHex()}"
            iso.close()
        }.onFailure { lines += "Gen3 APDU 通道不可用：${it.message}" }
    }

    // ------------------------------------------------------------ 校验

    /** 回读目标卡并逐块与源转储比对，返回 (一致块数, 总数)。 */
    fun verify(card: NfcCard, tag: Tag, sectorFilter: Set<Int>? = null): Pair<Int, Int> {
        val dump = card.mifareClassic ?: return 0 to 0
        val nfcA = NfcA.get(tag) ?: return 0 to 0
        nfcA.connect()
        nfcA.timeout = 3000
        val raw = Raw(nfcA)
        var same = 0
        var total = 0
        try {
            for (s in dump.sectors) {
                if (sectorFilter != null && s.index !in sectorFilter) continue
                val authKey = s.keyAHex ?: s.keyBHex
                if (authKey != null) {
                    val useB = s.keyAHex == null
                    if (!raw.auth(sectorFirstBlock(s.index), authKey.hexToBytes(), useB)) continue
                }
                for (b in s.blocks) {
                    val abs = sectorFirstBlock(s.index) + b.index
                    val got = raw.readBlock(abs) ?: continue
                    if (b.hex.length != 32) continue
                    total++
                    if (got.toHex() == b.hex) same++
                }
            }
        } finally {
            runCatching { nfcA.close() }
        }
        return same to total
    }

    fun describe(kind: Kind): String = when (kind) {
        Kind.Gen1a -> "后门解锁后可整卡改写，含 UID"
        Kind.Gen2Cuid -> "块 0 直写，正常认证即可"
        Kind.Gen3Apdu -> "APDU 通道改 UID，兼容性看固件"
        Kind.Standard -> "UID 只读，只能复制数据区"
        Kind.Unknown -> "无法识别，先试写数据块"
    }

    fun uidOnlyNote(): String = String.format(
        Locale.US,
        "只写块 0：冒用原卡 UID + BCC + SAK/ATQA，适合只校验 UID 的读卡器（门禁、道闸、梯控的常见实现）",
    )
}
