@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.hce.HcePrefs
import com.nfcgo.app.nfc.AttackKind
import com.nfcgo.app.attack.AttackReport
import com.nfcgo.app.nfc.AttackRequest
import com.nfcgo.app.attack.Bypass
import com.nfcgo.app.attack.Forge
import com.nfcgo.app.attack.M1Crypto
import com.nfcgo.app.attack.M1DumpEngine
import com.nfcgo.app.attack.M1KeyRing
import com.nfcgo.app.attack.MagicCard
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.attack.SelfTest
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.common.SectionHeader
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.animatedProgress
import com.nfcgo.app.ui.components.pressFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * M1 伪造工作台：把“读卡 → 恢复密钥 → 伪造数据 → 写魔法卡 → 终端放行”串成一条流水线。
 */
@Composable
fun M1WorkbenchScreen(cardId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeId by remember { mutableStateOf(cardId) }
    // 只跟随“进入本页之后新产生的转储”，避免打开别的卡时被上一次转储顶掉
    var seenDumpId by remember { mutableStateOf(NfcHub.lastM1Card?.id) }
    LaunchedEffect(NfcHub.lastM1Card) {
        val dumped = NfcHub.lastM1Card
        if (dumped != null && dumped.id != seenDumpId) {
            seenDumpId = dumped.id
            activeId = dumped.id
        }
    }
    val card = CardRepository.get(activeId)

    var keyText by remember { mutableStateOf("") }
    var keyImportMsg by remember { mutableStateOf<String?>(null) }
    var trace by remember { mutableStateOf("") }
    var traceResult by remember { mutableStateOf<List<String>>(emptyList()) }
    var selftestLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var sectorFilterText by remember { mutableStateOf("") }
    var copyTrailer by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(MagicCard.Mode.UidOnly) }
    var forgeNotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var diffLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var hceEnabled by remember { mutableStateOf(HcePrefs.enabledCardId(context) == activeId) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("M1 伪造工作台") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (card == null) {
            Column(Modifier.padding(padding).fillMaxSize()) { Text("卡片不存在", Modifier.padding(20.dp)) }
            return@Scaffold
        }

        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            TargetCard(card.name, card.uidHex, card.tagType, card.mifareClassic?.let {
                M1DumpEngine.summaryLine(it)
            } ?: "无 M1 转储")

            AnimatedVisibility(
                visible = NfcHub.attackRequest != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 6 },
                exit = fadeOut(tween(140)),
            ) {
                Column {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            NfcWaves(Modifier.size(28.dp), active = true,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                when (NfcHub.attackRequest?.kind) {
                                    AttackKind.MagicWrite -> "请贴近目标魔法卡 / 空白卡…"
                                    AttackKind.Verify -> "请贴近已写入的卡…"
                                    else -> "请贴近原卡…"
                                },
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            TextButton(onClick = { NfcHub.cancelAttack() }) { Text("取消") }
                        }
                    }
                }
            }

            if (NfcHub.attackRunning) {
                Spacer(Modifier.height(10.dp))
                NfcHub.attackProgress?.let { (d, t) ->
                    val fraction = animatedProgress(if (t > 0) d.toFloat() / t else 0f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("进度 $d / $t", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // ---------------------------------------------------------- ① 转储
            Spacer(Modifier.height(20.dp))
            SectionHeader("① 密钥与全卡转储", "复用优先 + 字典 + UID 派生")

            OpCard(
                title = "全卡转储",
                desc = "逐扇区尝试候选密钥，按 KeyA 读尾块取出 KeyB 并验证；" +
                    "结果自动存入卡包，可直接用于克隆与伪造。",
                button = "开始转储（贴原卡）",
                enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
            ) { NfcHub.beginAttack(AttackRequest(AttackKind.FullDump)) }

            Spacer(Modifier.height(10.dp))
            OpCard(
                title = "协议与 PRNG 探测",
                desc = "判定卡片代次、PRNG 是否静态/弱随机、默认密钥是否可用，" +
                    "给出该走字典、嵌套还是 hardnested / mfkey64。",
                button = "开始探测",
                enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
            ) { NfcHub.beginAttack(AttackRequest(AttackKind.Probe)) }

            Spacer(Modifier.height(12.dp))
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("密钥库导入", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "支持 PM3 / mfoc / MCT 的输出文本（Found Key: A [xxxx]、0x…、纯 12 位 hex 字典）。" +
                            "当前自定义密钥 ${M1KeyRing.customKeys().size} 条。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = keyText,
                        onValueChange = { keyText = it },
                        label = { Text("粘贴密钥 / 工具输出") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val keys = M1KeyRing.parseToolOutput(keyText)
                            val added = M1KeyRing.addKeys(keys)
                            keyImportMsg = "解析 ${keys.size} 条，新增 $added 条"
                            keyText = ""
                        }, enabled = keyText.isNotBlank()) { Text("导入") }
                        OutlinedButton(onClick = {
                            keyImportMsg = "已清空自定义密钥"
                            M1KeyRing.clearCustom()
                        }) { Text("清空") }
                    }
                    keyImportMsg?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val d = card.mifareClassic ?: return@OutlinedButton
                        val dir = context.getExternalFilesDir(null) ?: context.filesDir
                        val f = File(dir, "m1_${card.uidHex}.mfd")
                        f.writeBytes(M1DumpEngine.toMfd(d))
                        val k = File(dir, "m1_${card.uidHex}.keys.txt")
                        k.writeText(M1DumpEngine.keysText(d))
                        forgeNotes = listOf("已导出：${f.absolutePath}", "密钥表：${k.absolutePath}")
                    },
                    enabled = card.mifareClassic != null,
                    modifier = Modifier.weight(1f),
                ) { Text("导出 .mfd / 密钥") }
            }

            // ---------------------------------------------------------- ② 伪造
            Spacer(Modifier.height(22.dp))
            SectionHeader("② 伪造数据", "有效期 / 权限位 / 计数")

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("扇区筛选（留空 = 全部）", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = sectorFilterText,
                        onValueChange = { sectorFilterText = it },
                        label = { Text("例如 1,3,5") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    val ops = listOf(
                        Forge.Op.DatesPlusYear, Forge.Op.DatesPlusFive, Forge.Op.FullAccess,
                        Forge.Op.FillDataFF, Forge.Op.FillData00, Forge.Op.ResetCounters,
                    )
                    ops.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()) {
                            row.forEach { op ->
                                OutlinedButton(
                                    onClick = {
                                        val dump = card.mifareClassic ?: return@OutlinedButton
                                        val sectors = parseSectors(sectorFilterText) ?: dump.sectors.map { it.index }.toSet()
                                        val r = Forge.apply(dump, op, sectors)
                                        val derived = Forge.deriveCard(card, r.dump, op.label)
                                        CardRepository.save(derived)
                                        activeId = derived.id
                                        forgeNotes = r.notes.ifEmpty { listOf("已生成派生卡：${derived.name}") }
                                    },
                                    enabled = card.mifareClassic != null,
                                    modifier = Modifier.weight(1f),
                                ) { Text(op.label.substringBefore("（"), style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }

                    if (forgeNotes.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                forgeNotes.take(12).forEach {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            val others = CardRepository.cards.filter { it.id != card.id && it.mifareClassic != null }
            if (others.isNotEmpty()) {
                ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("与同系统卡对比", style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold)
                        Text(
                            "选另一张已转储的卡做逐字节差异，差异位置通常就是有效期 / 权限 / 计数字段。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        others.take(4).forEach { other ->
                            TextButton(onClick = {
                                val a = card.mifareClassic
                                val b = other.mifareClassic
                                diffLines = if (a != null && b != null) {
                                    Forge.diff(a, b).ifEmpty { listOf("两张卡在可读块上完全一致") }
                                } else emptyList()
                            }) { Text("对比：${other.name}") }
                        }
                        diffLines.take(10).forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // ---------------------------------------------------------- ③ 写入
            Spacer(Modifier.height(22.dp))
            SectionHeader("③ 写入魔法卡", "Gen1a / Gen2 / CUID / Gen3")

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MagicCard.Mode.entries.forEach { m ->
                            FilterChip(
                                selected = mode == m,
                                onClick = { mode = m },
                                label = {
                                    Text(
                                        when (m) {
                                            MagicCard.Mode.UidOnly -> "仅 UID"
                                            MagicCard.Mode.Full -> "全镜像"
                                            MagicCard.Mode.DataOnly -> "仅数据"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (mode) {
                            MagicCard.Mode.UidOnly -> "只写块 0（UID + BCC + SAK/ATQA）：对付只认 UID 的门禁最有效"
                            MagicCard.Mode.Full -> "写 UID + 数据区；尾块是否写由下面开关决定"
                            MagicCard.Mode.DataOnly -> "保留目标卡 UID，只覆盖数据区"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("同时写入扇区尾块（源卡密钥）", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "读卡器用非默认密钥认证时必须开；写完后目标卡密钥被改写。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = copyTrailer, onCheckedChange = { copyTrailer = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            NfcHub.beginAttack(
                                AttackRequest(
                                    kind = AttackKind.MagicWrite,
                                    cloneCardId = card.id,
                                    writeMode = mode,
                                    copyTrailer = copyTrailer,
                                    sectorFilter = parseSectors(sectorFilterText),
                                ),
                            )
                        },
                        enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("写入目标卡（贴目标卡）") }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                NfcHub.beginAttack(
                                    AttackRequest(kind = AttackKind.MagicWrite, cloneCardId = card.id,
                                        writeMode = MagicCard.Mode.Full, copyTrailer = true),
                                )
                            },
                            enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
                            modifier = Modifier.weight(1f),
                        ) { Text("整卡强刷（含密钥）") }
                        OutlinedButton(
                            onClick = {
                                NfcHub.beginAttack(
                                    AttackRequest(kind = AttackKind.Verify, cloneCardId = card.id),
                                )
                            },
                            enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
                            modifier = Modifier.weight(1f),
                        ) { Text("回读校验") }
                    }
                }
            }

            // ---------------------------------------------------------- ④ 放行
            Spacer(Modifier.height(22.dp))
            SectionHeader("④ 终端放行策略", "按成功率升级")

            val plan = Bypass.plan(card)
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("画像：${plan.profile}", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "数据扇区 ${plan.dataSectors} · 已取得密钥 ${plan.keyedSectors}/${card.mifareClassic?.sectorCount ?: 0}" +
                            " · 推断终端：${Bypass.terminalGuess(card)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    plan.steps.forEach { step ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("第 ${step.order} 步 · ${step.title}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold)
                                Text(step.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        NfcHub.beginAttack(
                                            AttackRequest(
                                                kind = AttackKind.MagicWrite,
                                                cloneCardId = card.id,
                                                writeMode = step.mode,
                                                copyTrailer = step.copyTrailer,
                                            ),
                                        )
                                    },
                                    enabled = !NfcHub.attackRunning && NfcHub.attackRequest == null,
                                ) { Text("执行这一步") }
                            }
                        }
                    }
                    plan.notes.forEach {
                        Text("· $it", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ---------------------------------------------------------- ⑤ 离线
            Spacer(Modifier.height(22.dp))
            SectionHeader("⑤ 离线恢复与自检", "Crypto1 / mfkey64")

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("抓包恢复密钥（mfkey64）", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "粘贴一次完整认证的抓包：UID / NT / {NR} / {AR} / {AT}（PM3、逻辑分析仪、嗅探器都可）。" +
                            "64 bit keystream 反推 48 bit 密钥，全程离线。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = trace,
                        onValueChange = { trace = it },
                        label = { Text("例如 UID=14579F69 NT=CE844261 {NR}=F8049CCB {AR}=0525C84F {AT}=9431CC40") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            scope.launch {
                                val (keys, err) = withContext(Dispatchers.Default) {
                                    M1Crypto.recoverFromTraceText(trace)
                                }
                                traceResult = if (keys.isEmpty()) {
                                    listOf(err ?: "未恢复")
                                } else {
                                    keys.map { "恢复密钥：$it" }
                                }
                                keys.forEach { M1KeyRing.addKeys(listOf(it)) }
                            }
                        }, enabled = trace.isNotBlank()) { Text("恢复") }
                        OutlinedButton(onClick = {
                            scope.launch {
                                traceResult = withContext(Dispatchers.Default) { SelfTest.runAll() }
                            }
                        }) { Text("算法自检") }
                    }
                    traceResult.take(20).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ---------------------------------------------------------- HCE
            Spacer(Modifier.height(18.dp))
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("手机模拟此卡（HCE）", style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold)
                            Text(
                                "只对 ISO-DEP（CPU 卡）终端有效；M1 读卡器在 14443-3 选中，" +
                                    "手机无法模拟，必须用 UID 魔法卡。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = hceEnabled,
                            onCheckedChange = {
                                hceEnabled = it
                                HcePrefs.setEnabled(context, if (it) card.id else null)
                            },
                        )
                    }
                }
            }

            // ---------------------------------------------------------- 日志
            if (NfcHub.attackLog.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                SectionHeader("执行日志")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        NfcHub.attackLog.takeLast(16).forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = NfcHub.attackReport != null,
                enter = fadeIn(tween(220)) + slideInVertically(tween(300)) { it / 8 },
                exit = fadeOut(tween(140)),
            ) {
                Column {
                    Spacer(Modifier.height(16.dp))
                    NfcHub.attackReport?.let { report -> ReportCard(report) }
                }
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

private fun parseSectors(text: String): Set<Int>? {
    if (text.isBlank()) return null
    val set = text.split(",", "，", " ", ";").mapNotNull { it.trim().toIntOrNull() }.toSet()
    return set.ifEmpty { null }
}

@Composable
private fun TargetCard(name: String, uid: String, tagType: String, summary: String) {
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(tagType, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("UID ${uid.spacedHex()}", style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(summary, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(name, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OpCard(
    title: String,
    desc: String,
    button: String,
    enabled: Boolean,
    onRun: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(desc, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Button(onClick = onRun, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(button)
            }
        }
    }
}

@Composable
private fun ReportCard(report: AttackReport) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (report.ok) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (report.ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (report.ok) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text(report.title, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            report.lines.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                report.conclusion,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (report.ok) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.error,
            )
        }
    }
}
