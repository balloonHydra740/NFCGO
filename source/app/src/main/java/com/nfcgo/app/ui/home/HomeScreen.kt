@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.home

import android.content.Intent
import android.nfc.NfcAdapter
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import com.nfcgo.app.ui.components.pressFeedback
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.nfc.AttackKind
import com.nfcgo.app.nfc.AttackRequest
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.ReaderHalo
import kotlinx.coroutines.delay

enum class NfcAvailability { Unsupported, Disabled, Ready }

@Composable
fun HomeScreen(
    onOpenCard: (String) -> Unit,
    onOpenWallet: () -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val adapter = remember { NfcAdapter.getDefaultAdapter(context) }

    var availability by remember {
        mutableStateOf(
            when {
                adapter == null -> NfcAvailability.Unsupported
                adapter.isEnabled -> NfcAvailability.Ready
                else -> NfcAvailability.Disabled
            }
        )
    }
    // 只在页面可见时低频轮询；写卡 / 攻击期间首页不在前台，不再空转重组。
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            val next = when {
                adapter == null -> NfcAvailability.Unsupported
                adapter.isEnabled -> NfcAvailability.Ready
                else -> NfcAvailability.Disabled
            }
            if (next != availability) availability = next
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("NFCGO", fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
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
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NfcStatusBar(availability)
            Spacer(Modifier.height(28.dp))

            ReaderHalo(
                modifier = Modifier.size(236.dp),
                active = NfcHub.reading,
                tint = MaterialTheme.colorScheme.primary,
                ringColor = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(Modifier.height(22.dp))
            val statusText = when {
                NfcHub.reading -> "正在读取卡片…"
                NfcHub.lastCard != null -> "读取成功"
                availability == NfcAvailability.Disabled -> "请先开启 NFC"
                else -> "将卡片贴近手机背面"
            }
            AnimatedContent(
                targetState = statusText,
                transitionSpec = {
                    (fadeIn(tween(200)) + slideInVertically(tween(240)) { it / 4 }) togetherWith
                        fadeOut(tween(120))
                },
                label = "readStatus",
            ) { text ->
                Text(text, style = MaterialTheme.typography.titleMedium)
            }
            if (NfcHub.lastError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    NfcHub.lastError ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (availability == NfcAvailability.Unsupported) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "当前设备没有 NFC 硬件，读取功能不可用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(28.dp))

            NfcHub.lastCard?.let { card ->
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    ResultCard(card = card, onOpenCard = onOpenCard)
                }
            }

            FormatEntrySection()

            RecentCardsSection(onOpenCard = onOpenCard, onOpenWallet = onOpenWallet)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun NfcStatusBar(availability: NfcAvailability) {
    val context = LocalContext.current
    val (text, color, container) = when (availability) {
        NfcAvailability.Ready -> Triple(
            "NFC 已开启",
            MaterialTheme.colorScheme.onPrimaryContainer,
            MaterialTheme.colorScheme.primaryContainer,
        )
        NfcAvailability.Disabled -> Triple(
            "NFC 已关闭",
            MaterialTheme.colorScheme.onTertiaryContainer,
            MaterialTheme.colorScheme.tertiaryContainer,
        )
        NfcAvailability.Unsupported -> Triple(
            "未检测到 NFC 硬件",
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant,
        )
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = container,
        modifier = Modifier.animateContentSize(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(10.dp).clip(CircleShape).background(color)
            )
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
            AnimatedVisibility(
                visible = availability == NfcAvailability.Disabled,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(120)),
            ) {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                    }
                }) { Text("去开启") }
            }
        }
    }
}

@Composable
private fun ResultCard(card: NfcCard, onOpenCard: (String) -> Unit) {
    var savedId by remember(card.uidHex) { mutableStateOf<String?>(null) }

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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (card.sizeBytes > 0) "${card.sizeBytes} 字节" else "仅 UID / 技术信息",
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
            if (card.ndefRecords.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                val preview = card.ndefRecords.firstOrNull { it.text != null }?.text
                    ?: card.ndefRecords.firstOrNull { it.uri != null }?.uri
                    ?: "NDEF 记录 ${card.ndefRecords.size} 条"
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth()) {
                val id = savedId
                if (id == null) {
                    Button(
                        onClick = {
                            CardRepository.save(card)
                            savedId = card.id
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("保存到卡包") }
                } else {
                    androidx.compose.material3.FilledTonalButton(
                        onClick = { onOpenCard(id) },
                        modifier = Modifier.weight(1f),
                    ) { Text("查看详情") }
                }
                Spacer(Modifier.width(12.dp))
                OutlinedButton(
                    onClick = { NfcHub.clearLastCard() },
                    modifier = Modifier.weight(1f),
                ) { Text("再读一张") }
            }
        }
    }
}

@Composable
private fun RecentCardsSection(onOpenCard: (String) -> Unit, onOpenWallet: () -> Unit) {
    val recent = CardRepository.cards.take(3)
    if (recent.isEmpty()) return
    Spacer(Modifier.height(28.dp))
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "最近的卡片",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpenWallet) { Text("全部") }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(recent, key = { it.id }) { c ->
            Surface(
                onClick = { onOpenCard(c.id) },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .animateItem(fadeInSpec = tween(220), fadeOutSpec = tween(140))
                    .pressFeedback(0.94f),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            c.tagType.firstOrNull()?.uppercase() ?: "卡",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        c.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 读取页的「格式化卡片」入口：等待贴卡 → 结果就地展示，不用跳别的页面。 */
@Composable
private fun FormatEntrySection() {
    val request = NfcHub.attackRequest
    if (request?.kind == AttackKind.Format) {
        Spacer(Modifier.height(18.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                NfcWaves(
                    Modifier.size(28.dp),
                    active = true,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "请贴近要格式化的卡…",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                TextButton(onClick = { NfcHub.cancelAttack() }) { Text("取消") }
            }
        }
        return
    }

    // 贴卡后 attackRequest 被消费转成 runningKind，等待条要接力成进度条，否则界面瞬间没反馈。
    if (NfcHub.attackRunning && NfcHub.runningKind == AttackKind.Format) {
        Spacer(Modifier.height(18.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NfcWaves(
                        Modifier.size(28.dp),
                        active = true,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "正在格式化…",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.height(8.dp))
                val p = NfcHub.attackProgress
                if (p != null && p.second > 0) {
                    LinearProgressIndicator(
                        progress = { p.first.toFloat() / p.second },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${p.first} / ${p.second}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        return
    }

    val report = NfcHub.attackReport
    if (report != null && NfcHub.lastReportKind == AttackKind.Format &&
        request == null && !NfcHub.attackRunning
    ) {
        Spacer(Modifier.height(18.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (report.ok) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (report.ok) Icons.Default.CheckCircle else Icons.Default.RestartAlt,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        report.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { NfcHub.cancelAttack() }) { Text("收起") }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    report.conclusion,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (report.ok) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.error,
                )
            }
        }
        return
    }

    Spacer(Modifier.height(18.dp))
    Surface(
        onClick = {
            if (NfcHub.attackRequest == null && !NfcHub.attackRunning) {
                NfcHub.beginAttack(AttackRequest(kind = AttackKind.Format))
            }
        },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().pressFeedback(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "格式化卡片（初始状态 / 救砖）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "贴卡恢复：清数据、密钥与访问位复位；门禁卡写坏也能救",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
