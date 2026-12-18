package com.nfcgo.app.nfc

import android.content.Context
import android.nfc.NdefMessage
import android.nfc.Tag
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.attack.AttackReport
import com.nfcgo.app.attack.KeyCracker
import com.nfcgo.app.attack.M1DumpEngine
import com.nfcgo.app.attack.M1KeyRing
import com.nfcgo.app.attack.M1Probe
import com.nfcgo.app.attack.MagicCard
import com.nfcgo.app.attack.MagicClone
import com.nfcgo.app.attack.MifareAttack
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.nfc.ndef.NdefWriter
import com.nfcgo.app.nfc.CardFormatter

/** 写卡流程状态机。 */
enum class WritePhase { Idle, Waiting, Writing, Done, Failed }

data class WriteProgress(val done: Int, val total: Int, val label: String)

/** 安全测试模块的攻击请求类型。 */
enum class AttackKind { Darkside, Nested, KeyScan, Clone, Raw, Offline, Probe, FullDump, MagicWrite, Verify, Format }

data class AttackRequest(
    val kind: AttackKind,
    val rawHex: String? = null,
    val cloneCardId: String? = null,
    val trace: String? = null,
    val writeMode: MagicCard.Mode = MagicCard.Mode.Full,
    val copyTrailer: Boolean = false,
    val sectorFilter: Set<Int>? = null,
)

/**
 * 读取 / 写入会话中枢：接收 NfcAdapter 回调并驱动 UI 状态。
 * 读卡与写卡共用同一个 reader-mode 回调，按当前状态分流。
 */
object NfcHub {

    // ---- 读取 ----
    var reading by mutableStateOf(false)
        private set
    var lastCard by mutableStateOf<NfcCard?>(null)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    // ---- 写入 ----
    var writePhase by mutableStateOf(WritePhase.Idle)
        private set
    var writeCard by mutableStateOf<NfcCard?>(null)
        private set
    var writeProgress by mutableStateOf(WriteProgress(0, 0, ""))
        private set
    var writeSummary by mutableStateOf<WriteSummary?>(null)
        private set
    var writeFatal by mutableStateOf<String?>(null)
        private set

    // ---- 安全测试 ----
    var attackRequest by mutableStateOf<AttackRequest?>(null)
        private set
    var attackRunning by mutableStateOf(false)
        private set
    /** 正在执行中的攻击类型（running 时非空），供页面显示对应的等待 / 进度文案。 */
    var runningKind by mutableStateOf<AttackKind?>(null)
        private set
    var attackReport by mutableStateOf<AttackReport?>(null)
        private set
    /** 最近一次 attackReport 对应的请求类型：页面可据此只展示自己触发的操作结果。 */
    var lastReportKind by mutableStateOf<AttackKind?>(null)
        private set
    var attackLog by mutableStateOf<List<String>>(emptyList())
        private set
    var attackProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var cloneSummary by mutableStateOf<MagicClone.Summary?>(null)
        private set

    /** 最近一次全卡转储生成的卡片（已保存到卡包）。 */
    var lastM1Card by mutableStateOf<NfcCard?>(null)
        private set

    /** 最近一次魔法卡写入报告。 */
    var lastMagicReport by mutableStateOf<MagicCard.Report?>(null)
        private set

    // ---- NDEF 写入（写入工坊） ----
    var ndefMessage by mutableStateOf<NdefMessage?>(null)
        private set
    var ndefLabel by mutableStateOf("")
        private set
    var ndefReport by mutableStateOf<NdefWriter.Report?>(null)
        private set

    private var copyKeysFlag = false

    fun onTagDiscovered(tag: Tag, context: Context) {
        // 卡片一直贴着时 reader-mode 会重复回调。写卡 / 攻击线程正在操作这张卡时，
        // 重复回调必须丢掉，否则会并发读写同一张卡，轻则数据错乱重则写坏块。
        if (writePhase == WritePhase.Writing || attackRunning || reading) return
        when {
            attackRequest != null -> handleAttack(tag, context)
            writePhase == WritePhase.Waiting && ndefMessage != null -> handleNdefWrite(tag, context)
            writePhase == WritePhase.Waiting && writeCard != null -> handleWrite(tag, context)
            else -> handleRead(tag, context)
        }
    }

    private fun handleRead(tag: Tag, context: Context) {
        if (reading) return
        reading = true
        lastError = null
        Thread {
            try {
                val card = TagReader.read(tag)
                lastCard = card
                vibrate(context, ok = true)
            } catch (e: Exception) {
                lastError = e.message ?: "读取失败"
                vibrate(context, ok = false)
            } finally {
                reading = false
            }
        }.start()
    }

    private fun handleWrite(tag: Tag, context: Context) {
        val card = writeCard ?: return
        writePhase = WritePhase.Writing
        writeProgress = WriteProgress(0, 0, "正在连接目标卡…")
        writeSummary = null
        writeFatal = null
        Thread {
            try {
                // 4K 卡有 256 块，逐块刷新进度会触发上百次重组；按 40ms 节流，
                // 人手感知不到差异，但 UI 线程轻松很多。
                var lastEmit = 0L
                val summary = TagWriter.write(
                    card = card,
                    tag = tag,
                    writeTrailer = copyKeysFlag,
                    onProgress = { d, t, l ->
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 40 || d >= t) {
                            lastEmit = now
                            writeProgress = WriteProgress(d, t, l)
                        }
                    },
                )
                writeSummary = summary
                writeFatal = summary.fatal
                // 一块都没写进去时不算成功：否则「全部跳过 / 认证全失败」也会显示写入完成。
                writePhase = if (summary.fatal == null && summary.ok > 0) WritePhase.Done else WritePhase.Failed
                vibrate(context, ok = summary.fatal == null && summary.failed == 0)
            } catch (e: Exception) {
                writeFatal = e.message ?: "写入失败"
                writePhase = WritePhase.Failed
                vibrate(context, ok = false)
            }
        }.start()
    }

    fun beginWrite(card: NfcCard, copyKeys: Boolean) {
        attackRequest = null // 防止残留的攻击请求在贴卡时被抢先执行
        copyKeysFlag = copyKeys
        writeCard = card
        ndefMessage = null
        writePhase = WritePhase.Waiting
        writeProgress = WriteProgress(0, 0, "")
        writeSummary = null
        writeFatal = null
    }

    /** 写入一段 NDEF 内容（文本 / Wi-Fi / 网址 / 媒体…）。 */
    fun beginNdefWrite(message: NdefMessage, label: String) {
        attackRequest = null // 防止残留的攻击请求在贴卡时被抢先执行
        ndefMessage = message
        ndefLabel = label
        writeCard = null
        copyKeysFlag = false
        writePhase = WritePhase.Waiting
        writeProgress = WriteProgress(0, 0, "")
        writeSummary = null
        writeFatal = null
        ndefReport = null
    }

    private fun handleNdefWrite(tag: Tag, context: Context) {
        val message = ndefMessage ?: return
        writePhase = WritePhase.Writing
        writeProgress = WriteProgress(0, 0, "正在写入 NDEF…")
        ndefReport = null
        Thread {
            try {
                val report = NdefWriter.write(tag, message)
                ndefReport = report
                writeSummary = WriteSummary(
                    ok = if (report.ok) 1 else 0,
                    failed = if (report.ok) 0 else 1,
                    skipped = 0,
                    lines = report.lines,
                    fatal = if (report.ok) null else report.lines.lastOrNull(),
                )
                writePhase = if (report.ok) WritePhase.Done else WritePhase.Failed
                vibrate(context, ok = report.ok)
            } catch (e: Exception) {
                writeFatal = e.message ?: "NDEF 写入失败"
                writePhase = WritePhase.Failed
                vibrate(context, ok = false)
            }
        }.start()
    }

    /** 进入新的写入页面时清掉上一次的结果卡片。 */
    fun clearNdefReport() {
        ndefReport = null
        writeFatal = null
    }

    fun resetForRetry() {
        writePhase = WritePhase.Waiting
        writeProgress = WriteProgress(0, 0, "")
        writeSummary = null
        writeFatal = null
        ndefReport = null
    }

    fun cancelWrite() {
        copyKeysFlag = false
        writeCard = null
        ndefMessage = null
        ndefLabel = ""
        ndefReport = null
        writePhase = WritePhase.Idle
        writeProgress = WriteProgress(0, 0, "")
        writeSummary = null
        writeFatal = null
    }

    private fun handleAttack(tag: Tag, context: Context) {
        val req = attackRequest ?: return
        attackRequest = null
        attackRunning = true
        runningKind = req.kind
        attackReport = null
        attackLog = emptyList()
        attackProgress = null
        cloneSummary = null

        // 日志由单条攻击线程顺序写入，UI 只取最后 14~16 行展示。
        // 原来每行都 (attackLog + line).takeLast(300) 复制整份旧列表（O(n²) 分配）；
        // 改为就地维护小环形缓冲，只保留 UI 用得到的行数，显著降低 GC 压力。
        val logBuffer = ArrayDeque<String>(32)
        fun log(line: String) {
            logBuffer.addLast(line)
            if (logBuffer.size > 24) logBuffer.removeFirst()
            attackLog = logBuffer.toList()
        }

        Thread {
            var succeeded = false
            try {
                val report = when (req.kind) {
                    AttackKind.Darkside -> MifareAttack.darkside(tag, ::log)
                    AttackKind.Nested -> MifareAttack.nested(tag, ::log)
                    AttackKind.KeyScan -> {
                        val r = KeyCracker.crack(tag, ::log) { d, t -> attackProgress = d to t }
                        AttackReport(
                            title = "密钥扫描",
                            ok = r.foundCount > 0,
                            lines = buildList {
                                add("UID ${r.uidHex} · 扇区 ${r.sectors}")
                                add("尝试 ${r.tried} 次 · 耗时 ${r.elapsedMs / 1000}s")
                                r.keys.forEach { k ->
                                    add("扇区 ${k.sector}：${k.keyA?.let { "KeyA $it" } ?: "KeyB ${k.keyB}"}")
                                }
                            },
                            conclusion = when {
                                r.universal -> "全卡密钥已恢复，可直接克隆到魔法卡"
                                r.foundCount > 0 -> "已恢复 ${r.foundCount}/${r.sectors} 个扇区密钥"
                                else -> "未命中，可扩充字典或使用 Darkside / Nested 采集"
                            },
                        )
                    }
                    AttackKind.Clone -> {
                        val cardId = req.cloneCardId ?: error("缺少源卡片")
                        val card = CardRepository.get(cardId) ?: error("源卡片不存在")
                        val s = MagicClone.clone(
                            card = card,
                            tag = tag,
                            copyTrailer = false,
                            onProgress = { d, t, label ->
                                attackProgress = d to t
                                if (d % 8 == 0 || d == t) log(label)
                            },
                            onLog = ::log,
                        )
                        cloneSummary = s
                        AttackReport(
                            title = "克隆到目标卡",
                            ok = s.ok > 0,
                            lines = buildList {
                                add("源 UID ${card.uidHex} → 目标 ${s.uidBefore} → ${s.uidAfter}")
                                add("写入 ${s.ok}/${s.totalBlocks} 块，失败 ${s.failed} 块")
                                add(if (s.uidWritten) "UID 已改写（目标为 UID 可写魔法卡）" else "UID 未改写（目标为普通卡，仅复制数据区）")
                            },
                            conclusion = if (s.ok > 0) "克隆完成" else "未写入任何数据块",
                        )
                    }
                    AttackKind.Raw -> MifareAttack.rawTransceive(tag, req.rawHex ?: "")
                    AttackKind.Offline -> MifareAttack.offlineVerify(req.trace ?: "")
                    AttackKind.Probe -> {
                        val r = M1Probe.probe(tag, ::log)
                        AttackReport(
                            title = "协议与 PRNG 探测",
                            ok = r.defaultKeyHit != null || r.weakPrng,
                            lines = r.lines,
                            conclusion = r.path,
                        )
                    }
                    AttackKind.FullDump -> {
                        M1KeyRing.init(context)
                        val r = M1DumpEngine.dump(tag, ::log) { d, t -> attackProgress = d to t }
                        CardRepository.save(r.card)
                        lastM1Card = r.card
                        AttackReport(
                            title = "全卡转储",
                            ok = r.ok,
                            lines = buildList {
                                addAll(r.lines)
                                r.card.mifareClassic?.let { add(M1DumpEngine.summaryLine(it)) }
                            },
                            conclusion = if (r.full) {
                                "转储完成并已存入卡包：${r.card.name}"
                            } else {
                                "已读取 ${r.sectorsRead}/${r.sectors} 扇区，已存入卡包：${r.card.name}"
                            },
                        )
                    }
                    AttackKind.MagicWrite -> {
                        M1KeyRing.init(context)
                        val cardId = req.cloneCardId ?: error("缺少源卡片")
                        val card = CardRepository.get(cardId) ?: error("源卡片不存在")
                        val kind = MagicCard.probe(tag, ::log)
                        val s = MagicCard.write(
                            card = card,
                            tag = tag,
                            mode = req.writeMode,
                            copyTrailer = req.copyTrailer,
                            sectorFilter = req.sectorFilter,
                            log = ::log,
                            progress = { d, t -> attackProgress = d to t },
                        )
                        lastMagicReport = s
                        AttackReport(
                            title = "写入魔法卡（${req.writeMode.label}）",
                            ok = s.success,
                            lines = buildList {
                                addAll(s.lines)
                                add("卡型：${kind.label} · ${MagicCard.describe(kind)}")
                            },
                            conclusion = when {
                                s.uidWritten && s.ok > 0 -> "写入完成且 UID 已改写，可直接刷卡测试"
                                s.ok > 0 -> "数据写入完成，UID 未改写"
                                else -> "未写入任何块：确认目标卡是 Gen1a / CUID，或先解锁"
                            },
                        )
                    }
                    AttackKind.Verify -> {
                        val cardId = req.cloneCardId ?: error("缺少源卡片")
                        val card = CardRepository.get(cardId) ?: error("源卡片不存在")
                        val (same, total) = MagicCard.verify(card, tag, req.sectorFilter)
                        AttackReport(
                            title = "回读校验",
                            ok = total > 0 && same == total,
                            lines = listOf("一致 $same / $total 块"),
                            conclusion = if (total == 0) "无法读取目标卡数据（密钥不符或卡质量问题）"
                            else if (same == total) "目标卡与源转储完全一致"
                            else "存在不一致块，可能被访问位限制或写入失败",
                        )
                    }
                    AttackKind.Format -> {
                        val r = CardFormatter.format(tag) { d, t, _ -> attackProgress = d to t }
                        AttackReport(
                            title = "格式化 · ${r.kind.label}",
                            ok = r.fatal == null && r.ok > 0,
                            lines = buildList {
                                if (r.backdoor) add("Gen1a 后门已解锁，绕过认证写坏访问位的扇区")
                                addAll(r.lines)
                            },
                            conclusion = when {
                                r.fatal != null -> "格式化失败：${r.fatal}"
                                r.kind == CardFormatter.Kind.Unsupported -> r.fatal ?: "卡类型不支持"
                                r.failed > 0 -> "完成 ${r.ok} 块，${r.failed} 块失败；失败的扇区可能仍写坏，请重贴重试"
                                r.ok > 0 -> "已恢复到初始状态，密钥 FFFFFFFFFFFF / 访问位 FF078069，可重新写入"
                                else -> "没有可写入的块"
                            },
                        )
                    }
                }
                succeeded = report.ok
                lastReportKind = req.kind
                attackReport = report
            } catch (e: Exception) {
                lastReportKind = req.kind
                attackReport = AttackReport(
                    "执行出错",
                    false,
                    listOf(e.message ?: "未知错误"),
                    "执行中断",
                )
            } finally {
                attackRunning = false
                runningKind = null
                attackProgress = null
                // 按实际结果震动：原来恒为 ok=true，失败/异常也响成功音，误导用户。
                vibrate(context, ok = succeeded)
            }
        }.start()
    }

    fun beginAttack(request: AttackRequest, keepLastReport: Boolean = false) {
        attackRequest = request
        if (!keepLastReport) {
            attackReport = null
            lastReportKind = null
            attackLog = emptyList()
        }
        attackRunning = false
    }

    fun cancelAttack() {
        KeyCracker.cancel()
        attackRequest = null
        attackReport = null
        lastReportKind = null
        attackRunning = false
        runningKind = null
        attackLog = emptyList()
        attackProgress = null
    }

    /** 只清掉上一次的结果卡片（详情页进入时调用），不动进行中的请求。 */
    fun clearLastOpReport() {
        if (attackRequest == null && !attackRunning) {
            attackReport = null
            lastReportKind = null
        }
    }

    fun clearLastCard() {
        lastCard = null
        lastError = null
    }

    private fun vibrate(context: Context, ok: Boolean) {
        runCatching {
            val effect = if (Build.VERSION.SDK_INT >= 29) {
                VibrationEffect.createPredefined(
                    if (ok) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_DOUBLE_CLICK
                )
            } else {
                VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(effect)
        }
    }
}
