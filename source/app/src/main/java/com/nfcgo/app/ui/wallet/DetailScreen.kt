@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.wallet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nfcgo.app.attack.AttackReport
import com.nfcgo.app.attack.MagicCard
import com.nfcgo.app.data.BlockData
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.MifareClassicDump
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.data.PageData
import com.nfcgo.app.data.UltralightDump
import com.nfcgo.app.hce.HcePrefs
import com.nfcgo.app.nfc.AttackKind
import com.nfcgo.app.nfc.AttackRequest
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.common.ConfirmDeleteDialog
import com.nfcgo.app.ui.common.RenameDialog
import com.nfcgo.app.ui.common.SectionHeader
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.pressFeedback
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DetailScreen(
    cardId: String,
    onBack: () -> Unit,
    onWrite: () -> Unit,
    onTools: () -> Unit,
    onM1: () -> Unit,
    onClosed: () -> Unit,
) {
    val card = CardRepository.get(cardId)

    if (card == null) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("卡片详情") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("卡片不存在")
            }
        }
        return
    }

    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showFormatConfirm by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var emulating by remember { mutableStateOf(HcePrefs.enabledCardId(context) == card.id) }
    // 进入详情页清掉上一次操作的报告卡片，避免别的页面残留结果显示在这里。
    LaunchedEffect(cardId) { NfcHub.clearLastOpReport() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(card.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showRename = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "重命名")
                    }
                    IconButton(onClick = { showDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "删除")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            HeaderCard(
                card = card,
                emulating = emulating,
                onToggleEmulate = {
                    val next = !emulating
                    HcePrefs.setEnabled(context, if (next) card.id else null)
                    emulating = next
                },
                onWrite = onWrite,
                onTools = onTools,
                onM1 = onM1,
                onFullClone = {
                    NfcHub.beginAttack(
                        AttackRequest(
                            kind = AttackKind.MagicWrite,
                            cloneCardId = card.id,
                            writeMode = MagicCard.Mode.Full,
                            copyTrailer = true,
                        ),
                    )
                },
                onFormat = { showFormatConfirm = true },
            )

            QuickOpStatus()

            if (card.ndefRecords.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                NdefSection(card)
            }
            card.mifareClassic?.let { dump ->
                Spacer(Modifier.height(20.dp))
                MifareSection(dump)
            }
            card.ultralight?.let { dump ->
                Spacer(Modifier.height(20.dp))
                UltralightSection(dump)
            }
            if (card.mifareClassic == null && card.ultralight == null && card.ndefRecords.isEmpty()) {
                Spacer(Modifier.height(20.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        "这张卡只读取了 UID 与技术信息，没有完整的可复制数据。",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            SectionHeader("支持技术")
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    card.techList.joinToString("、") { it.substringAfterLast('.') },
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (showRename) {
        RenameDialog(
            initial = card.name,
            onDismiss = { showRename = false },
            onConfirm = {
                CardRepository.rename(card.id, it)
                showRename = false
            },
        )
    }
    if (showDelete) {
        ConfirmDeleteDialog(
            cardName = card.name,
            onDismiss = { showDelete = false },
            onConfirm = {
                CardRepository.delete(card.id)
                showDelete = false
                onClosed()
            },
        )
    }
    if (showFormatConfirm) {
        AlertDialog(
            onDismissRequest = { showFormatConfirm = false },
            icon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
            title = { Text("格式化目标卡？") },
            text = {
                Text(
                    "贴卡后会把目标卡数据块清零、尾块恢复出厂密钥（FFFFFFFFFFFF / 访问位 FF078069），" +
                        "UID 保持不变。可用于救回写坏访问位的卡，或把门禁卡清成可重新写入的空白卡。" +
                        "此操作会清除目标卡上的全部数据，不可恢复。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showFormatConfirm = false
                    NfcHub.beginAttack(AttackRequest(kind = AttackKind.Format))
                }) { Text("开始格式化") }
            },
            dismissButton = {
                TextButton(onClick = { showFormatConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun HeaderCard(
    card: NfcCard,
    emulating: Boolean,
    onToggleEmulate: () -> Unit,
    onWrite: () -> Unit,
    onTools: () -> Unit,
    onM1: () -> Unit,
    onFullClone: () -> Unit,
    onFormat: () -> Unit,
) {
    // 用 LocalConfiguration 观察 locale：切换系统语言时日期格式会跟着变，
    // 直接 Locale.getDefault() 不可观察，切换语言不会重组。
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val createdText = remember(card.createdAt, locale) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", locale).format(Date(card.createdAt))
    }
    ElevatedCard(
        Modifier.fillMaxWidth().pressFeedback(),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        Text(
                            card.tagType.firstOrNull()?.uppercase() ?: "卡",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.tagType,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        createdText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    "UID  ${card.shortUid}",
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                )
            }

            val meta = buildList {
                card.atqaHex?.let { add("ATQA $it") }
                card.sakHex?.let { add("SAK $it") }
                if (card.sizeBytes > 0) add("${card.sizeBytes} 字节")
                card.historicalBytesHex?.let { add("HIST ${it.take(16)}…") }
            }
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.take(3).forEach {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                it,
                                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            // 完整复制放首位：UID + 全数据 + 密钥一次贴卡写入，带 BCC/访问位加固。
            // 只有 M1 转储能走这条路；无转储的卡禁用，避免点了报“源卡没有 M1 转储”。
            Button(
                onClick = onFullClone,
                modifier = Modifier.fillMaxWidth(),
                enabled = card.mifareClassic != null && !NfcHub.attackRunning && NfcHub.attackRequest == null,
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (card.mifareClassic != null) "完整复制到新卡（UID + 数据 + 密钥）"
                    else "完整复制（需先做 M1 全卡转储）",
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onFormat,
                modifier = Modifier.fillMaxWidth(),
                enabled = (card.mifareClassic != null || card.ultralight != null || card.ndefRecords.isNotEmpty()) &&
                    !NfcHub.attackRunning && NfcHub.attackRequest == null,
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("格式化目标卡（初始状态 / 救砖）")
            }
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onWrite, modifier = Modifier.fillMaxWidth()) {
                Text("仅数据复制（不含 UID，通用写卡）")
            }
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(onClick = onToggleEmulate, modifier = Modifier.fillMaxWidth()) {
                Text(if (emulating) "已启用手机模拟 · 点按关闭" else "手机模拟此卡（隔空开门）")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onTools, modifier = Modifier.fillMaxWidth()) {
                Text("安全测试工具")
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onM1, modifier = Modifier.fillMaxWidth()) {
                Text("M1 伪造工作台（克隆 / 改数据 / 过终端）")
            }
        }
    }
}

@Composable
private fun NdefSection(card: NfcCard) {
    SectionHeader("NDEF 数据", "${card.ndefRecords.size} 条记录")
    card.ndefRecords.forEachIndexed { i, r ->
        ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    when {
                        r.uri != null -> "URI"
                        r.text != null -> "文本"
                        else -> "记录 $i（类型 ${r.typeHex}）"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                r.uri?.let { uri ->
                    Text(
                        uri,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                r.text?.let { text ->
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
                if (r.payloadHex.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        r.payloadHex.spacedHex(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun MifareSection(dump: MifareClassicDump) {
    val readableSectors = dump.sectors.count { s -> s.blocks.any { it.readable } }
    SectionHeader("扇区数据", "$readableSectors/${dump.sectorCount} 扇区已读")
    dump.sectors.forEach { sector ->
        var expanded by remember(sector.index) { mutableStateOf(sector.index == 0) }
        ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "扇区 ${sector.index}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val keyInfo = buildString {
                        sector.keyAHex?.let { append("A:$it ") }
                        sector.keyBHex?.let { append("B:$it") }
                    }
                    if (keyInfo.isNotBlank()) {
                        Text(
                            keyInfo.trim(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1.2f),
                        )
                    }
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                        )
                    }
                }
                AnimatedVisibility(expanded) {
                    Column {
                        Spacer(Modifier.height(4.dp))
                        sector.blocks.forEach { b ->
                            BlockRow(b, isTrailer = b.index == sector.blocks.size - 1)
                        }
                        if (sector.authKeyType != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "使用密钥 ${sector.authKeyType} 认证",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun BlockRow(b: BlockData, isTrailer: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "%02d".format(b.index),
            Modifier.width(28.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = FontFamily.Monospace,
        )
        if (b.readable) {
            Text(
                b.hex.spacedHex(),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        } else {
            Text(
                "—— 不可读（密钥未知）",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (isTrailer && b.readable) {
            Text(
                "尾块",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

@Composable
private fun UltralightSection(dump: UltralightDump) {
    val readablePages = dump.pages.count { it.readable }
    SectionHeader("页数据", "$readablePages/${dump.pages.size} 页已读")
    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            dump.pages.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "%02d".format(p.index),
                        Modifier.width(28.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (p.readable) {
                        Text(
                            p.hex.spacedHex(),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    } else {
                        Text(
                            "—— 不可读",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (p.index < 4) {
                        Text(
                            "系统",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }
    }
}

/** 贴卡等待 / 进度 / 结果，供详情页的一次性操作（完整复制、格式化）复用。 */
@Composable
private fun QuickOpStatus() {
    val request = NfcHub.attackRequest
    if (request == null && !NfcHub.attackRunning && NfcHub.attackReport == null) return

    Spacer(Modifier.height(12.dp))
    if (request != null) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                NfcWaves(Modifier.size(28.dp), active = true, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.width(12.dp))
                Text(
                    when (request.kind) {
                        AttackKind.Format -> "请贴近要格式化的卡…"
                        AttackKind.MagicWrite -> "请贴近目标卡（完整复制）…"
                        else -> "请贴近卡片…"
                    },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                TextButton(onClick = { NfcHub.cancelAttack() }) { Text("取消") }
            }
        }
    }
    if (NfcHub.attackRunning) {
        Spacer(Modifier.height(10.dp))
        NfcHub.attackProgress?.let { (d, t) ->
            LinearProgressIndicator(
                progress = { if (t > 0) d.toFloat() / t else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("进度 $d / $t", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val report = NfcHub.attackReport
    if (report != null && request == null && !NfcHub.attackRunning) {
        Spacer(Modifier.height(10.dp))
        QuickReportCard(report)
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { NfcHub.cancelAttack() }, modifier = Modifier.fillMaxWidth()) {
            Text("收起结果")
        }
    }
}

@Composable
private fun QuickReportCard(report: AttackReport) {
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
            report.lines.take(12).forEach {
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
