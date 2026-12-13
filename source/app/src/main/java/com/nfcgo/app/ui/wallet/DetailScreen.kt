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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import com.nfcgo.app.data.BlockData
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.MifareClassicDump
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.data.PageData
import com.nfcgo.app.data.UltralightDump
import com.nfcgo.app.hce.HcePrefs
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.common.ConfirmDeleteDialog
import com.nfcgo.app.ui.common.RenameDialog
import com.nfcgo.app.ui.common.SectionHeader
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
    val context = LocalContext.current
    var emulating by remember { mutableStateOf(HcePrefs.enabledCardId(context) == card.id) }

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
            )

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
}

@Composable
private fun HeaderCard(
    card: NfcCard,
    emulating: Boolean,
    onToggleEmulate: () -> Unit,
    onWrite: () -> Unit,
    onTools: () -> Unit,
    onM1: () -> Unit,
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
            Button(onClick = onWrite, modifier = Modifier.fillMaxWidth()) {
                Text("复制到另一张卡")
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
