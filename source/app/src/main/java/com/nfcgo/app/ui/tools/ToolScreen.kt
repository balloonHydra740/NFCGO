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
import com.nfcgo.app.attack.MifareAttack
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.common.SectionHeader
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.animatedProgress
import com.nfcgo.app.ui.components.pressFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ToolScreen(cardId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val card = CardRepository.get(cardId)
    val scope = rememberCoroutineScope()

    var rawCmd by remember { mutableStateOf("3000") }
    var lastRawRequest by remember { mutableStateOf<AttackRequest?>(null) }
    var offlineTrace by remember {
        mutableStateOf("UID=045A6B7C NT=0A0B0C0D NR=11223344 NRENC=C29BF5A3")
    }
    var offlineReport by remember { mutableStateOf<AttackReport?>(null) }
    var offlineBusy by remember { mutableStateOf(false) }
    var hceEnabled by remember { mutableStateOf(HcePrefs.enabledCardId(context) == cardId) }
    var aid by remember { mutableStateOf(HcePrefs.aid(context)) }
    var protocol by remember { mutableStateOf(HcePrefs.protocol(context)) }

    // RAW 控制台会话保持：本页可见时，执行完成后自动重新待命
    LaunchedEffect(NfcHub.attackReport) {
        val report = NfcHub.attackReport
        if (report != null && report.title == "RAW 透传") {
            lastRawRequest?.let { NfcHub.beginAttack(it, keepLastReport = true) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("安全测试工具") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (card == null) {
            Column(Modifier.padding(padding).fillMaxSize()) {
                Text("卡片不存在", Modifier.padding(20.dp))
            }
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
            TargetCard(cardName = card.name, uid = card.uidHex, tagType = card.tagType)

            // 等待贴卡
            AnimatedVisibility(
                visible = NfcHub.attackRequest != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 6 },
                exit = fadeOut(tween(140)),
            ) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            NfcWaves(
                                Modifier.size(30.dp),
                                active = true,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when (NfcHub.attackRequest?.kind) {
                                        AttackKind.Clone -> "请贴近目标空白卡 / 魔法卡…"
                                        AttackKind.Offline -> "离线校验，无需贴卡"
                                        else -> "请将目标卡片贴近手机背面…"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    kindLabel(NfcHub.attackRequest?.kind),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            TextButton(onClick = { NfcHub.cancelAttack() }) { Text("取消") }
                        }
                    }
                }
            }

            if (NfcHub.attackRunning) {
                Spacer(Modifier.height(14.dp))
                NfcHub.attackProgress?.let { (d, t) ->
                    val fraction = animatedProgress(if (t > 0) d.toFloat() / t else 0f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "进度 $d / $t",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionHeader("攻击与克隆", "针对 MIFARE Classic")

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "新增「M1 伪造工作台」：全卡转储 → 协议探测 → 伪造有效期/权限 → 写魔法卡 → " +
                        "按读卡器档次放行。卡片详情页可直接进入，本页保留采集与底层调试入口。",
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Spacer(Modifier.height(12.dp))

            ActionCard(
                title = "密钥扫描（万能卡）",
                description = "字典 + UID 派生密钥全扇区枚举。命中后即可完整转储，" +
                    "配合 UID 可写魔法卡实现门禁卡复制。",
                buttonText = "开始扫描",
                busy = NfcHub.attackRunning,
                onRun = { NfcHub.beginAttack(AttackRequest(AttackKind.KeyScan)) },
            )

            Spacer(Modifier.height(12.dp))
            ActionCard(
                title = "Darkside 采集（协议分析）",
                description = "原始 AUTH 握手采集：nonce、NAK、往返时延、PRNG 距离与奇偶校验反馈，" +
                    "用于判定卡片是否弱 PRNG；随后自动进入字典 / UID 派生密钥恢复。" +
                    "真正的 bit 级 darkside 需要读卡器可控 parity，手机 NFC 控制器不开放。",
                buttonText = "开始采集",
                busy = NfcHub.attackRunning,
                onRun = { NfcHub.beginAttack(AttackRequest(AttackKind.Darkside)) },
            )

            Spacer(Modifier.height(12.dp))
            ActionCard(
                title = "嵌套认证采集",
                description = "以已知密钥为起点，向其它扇区发起嵌套 AUTH 并记录加密响应与 nonce 距离，" +
                    "用于判断嵌套攻击的可行性；密钥恢复同样回落到字典 / 复用策略。",
                buttonText = "开始采集",
                busy = NfcHub.attackRunning,
                onRun = { NfcHub.beginAttack(AttackRequest(AttackKind.Nested)) },
            )

            Spacer(Modifier.height(12.dp))
            ActionCard(
                title = "克隆到 UID 可写卡",
                description = "把本卡完整转储写入目标卡。目标为 CUID / Gen1a 魔法卡时一并改写 UID，" +
                    "读卡器将识别为原卡。",
                buttonText = "开始克隆",
                busy = NfcHub.attackRunning,
                onRun = {
                    NfcHub.beginAttack(AttackRequest(AttackKind.Clone, cloneCardId = cardId))
                },
            )

            Spacer(Modifier.height(22.dp))
            SectionHeader("隔空模拟", "HCE / NFC-F")

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "卡模拟已${if (hceEnabled) "启用" else "关闭"}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (hceEnabled) "贴近读卡器即可用手机开门" else "启用后手机会以本卡身份响应读卡器",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = hceEnabled,
                            onCheckedChange = { on ->
                                HcePrefs.setEnabled(context, if (on) cardId else null)
                                hceEnabled = on
                            },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProtocolChip("ISO-DEP", protocol == "ISO-DEP") {
                            protocol = "ISO-DEP"
                            HcePrefs.setProtocol(context, "ISO-DEP")
                        }
                        ProtocolChip("NFC-F (FeliCa)", protocol == "NFC-F") {
                            protocol = "NFC-F"
                            HcePrefs.setProtocol(context, "NFC-F")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = aid,
                        onValueChange = {
                            aid = it.uppercase()
                            HcePrefs.setAid(context, it)
                        },
                        singleLine = true,
                        label = { Text("模拟 AID") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "读卡器选择该 AID 时返回本卡镜像；FF CA 00 00 00 与 FF B0 系列指令同样可用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            SectionHeader("底层研究")

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("RAW 命令控制台", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "向 NfcA 标签透传原始指令（hex），例如 3000 = 读块 0。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = rawCmd,
                            onValueChange = { rawCmd = it },
                            singleLine = true,
                            label = { Text("指令 (hex)") },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = {
                                val req = AttackRequest(AttackKind.Raw, rawCmd)
                                lastRawRequest = req
                                NfcHub.beginAttack(req)
                            },
                            enabled = !NfcHub.attackRunning && rawCmd.isNotBlank(),
                        ) { Text("发送") }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("离线密钥校验", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "粘贴一次认证报文（UID / NT / NR / NRENC），用 Crypto1 逐个候选密钥复现密文，" +
                            "命中即为正确密钥。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = offlineTrace,
                        onValueChange = { offlineTrace = it },
                        label = { Text("认证报文") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            offlineBusy = true
                            scope.launch {
                                offlineReport = withContext(Dispatchers.Default) {
                                    runCatching { MifareAttack.offlineVerify(offlineTrace) }
                                        .getOrElse {
                                            AttackReport("离线密钥校验", false, listOf(it.message ?: "解析失败"), "格式错误")
                                        }
                                }
                                offlineBusy = false
                            }
                        },
                        enabled = !offlineBusy && offlineTrace.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (offlineBusy) "校验中…" else "校验密钥") }
                }
            }

            // 实时日志
            if (NfcHub.attackLog.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                SectionHeader("执行日志")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        NfcHub.attackLog.takeLast(14).forEach { line ->
                            Text(
                                line,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = (NfcHub.attackReport ?: offlineReport) != null,
                enter = fadeIn(tween(220)) + slideInVertically(tween(300)) { it / 8 },
                exit = fadeOut(tween(140)),
            ) {
                Column {
                    Spacer(Modifier.height(16.dp))
                    (NfcHub.attackReport ?: offlineReport)?.let { report -> ReportCard(report) }
                }
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

private fun kindLabel(kind: AttackKind?): String = when (kind) {
    AttackKind.Darkside -> "Darkside 采集与密钥恢复"
    AttackKind.Nested -> "Nested 采集与密钥恢复"
    AttackKind.KeyScan -> "密钥扫描"
    AttackKind.Clone -> "写入目标卡"
    AttackKind.Raw -> "RAW 透传"
    AttackKind.Offline -> "离线校验"
    AttackKind.Probe -> "协议与 PRNG 探测"
    AttackKind.FullDump -> "全卡转储"
    AttackKind.MagicWrite -> "写入魔法卡"
    AttackKind.Verify -> "回读校验"
    AttackKind.Format -> "格式化卡"
    null -> ""
}

@Composable
private fun TargetCard(cardName: String, uid: String, tagType: String) {
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(tagType, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "UID ${uid.spacedHex()}",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                cardName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionCard(
    title: String,
    description: String,
    buttonText: String,
    busy: Boolean,
    onRun: () -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onRun,
                enabled = !busy && NfcHub.attackRequest == null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(buttonText) }
        }
    }
}

@Composable
private fun ProtocolChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val container = if (selected) MaterialTheme.colorScheme.secondaryContainer
    else MaterialTheme.colorScheme.surfaceVariant
    Surface(shape = RoundedCornerShape(10.dp), color = container, onClick = onClick) {
        Text(
            label,
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
                Text(
                    report.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            report.lines.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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


