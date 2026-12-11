@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.attack

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.NfcCard
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.components.AnimatedSection
import com.nfcgo.app.ui.components.AttackGlyph
import com.nfcgo.app.ui.components.pressFeedback

/**
 * 攻击 Tab：独立攻击层的入口。
 *
 * 顶部是能力说明，下面按卡包里的 M1 转储列出入口；点进「工作台」做
 * 全卡转储、伪造数据、写魔法卡、终端放行与离线恢复。
 */
@Composable
fun AttackHomeScreen(
    onOpenWorkbench: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    onGoRead: () -> Unit,
) {
    val m1Cards = CardRepository.cards.filter { it.mifareClassic != null }
    val otherCards = CardRepository.cards.filter { it.mifareClassic == null }

    Scaffold(
        topBar = { TopAppBar(title = { Text("攻击") }) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                AnimatedSection(0) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                                    AttackGlyph(
                                        Modifier.size(26.dp),
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "M1 攻击工作台",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    "全卡转储 · 协议探测 · 数据伪造 · 写魔法卡 · 终端放行 · mfkey64",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
            }

            if (m1Cards.isEmpty()) {
                item {
                    AnimatedSection(1) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(18.dp)) {
                                Text("还没有 M1 转储", style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "先到「读取」贴一张 MIFARE Classic 卡；或在详情页用全卡转储把密钥补齐，",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "转储完成后这里会出现工作台入口。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = onGoRead) { Text("去读取卡片") }
                            }
                        }
                    }
                }
            } else {
                item {
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("可攻击的卡片", style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${m1Cards.size} 张", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(m1Cards, key = { _, c -> c.id }) { index, card ->
                    AnimatedSection(index = index.coerceAtMost(6)) {
                        AttackCard(
                            card = card,
                            onWorkbench = { onOpenWorkbench(card.id) },
                            onDetail = { onOpenDetail(card.id) },
                        )
                    }
                }
            }

            if (otherCards.isNotEmpty()) {
                item {
                    Text(
                        "非 M1 卡片（${otherCards.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(otherCards, key = { it.id }) { card ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().pressFeedback(),
                        onClick = { onOpenDetail(card.id) },
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.outline,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    card.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${card.tagType} · 不在 M1 攻击面",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "只在自有卡片或书面授权的测试环境使用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun AttackCard(
    card: NfcCard,
    onWorkbench: () -> Unit,
    onDetail: () -> Unit,
) {
    val dump = card.mifareClassic ?: return
    val readable = dump.sectors.count { s -> s.blocks.any { it.readable } }
    val keyed = dump.sectors.count { it.keyAHex != null || it.keyBHex != null }

    ElevatedCard(
        Modifier.fillMaxWidth().pressFeedback(),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "M",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(card.name, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(
                        "UID ${card.uidHex.spacedHex()}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "可读 $readable/${dump.sectorCount} 扇区 · 密钥 $keyed 个 · ${card.tagType}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onWorkbench, modifier = Modifier.weight(1f)) {
                    Text("进入工作台")
                }
                OutlinedButton(onClick = onDetail, modifier = Modifier.weight(1f)) {
                    Text("卡片详情")
                }
            }
        }
    }
}
