@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.write

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nfcgo.app.attack.AttackReport
import com.nfcgo.app.data.AppPrefs
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.nfc.AttackKind
import com.nfcgo.app.nfc.AttackRequest
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.WritePhase
import com.nfcgo.app.nfc.spacedHex
import com.nfcgo.app.ui.common.SectionHeader
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContactMail
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.animatedProgress
import com.nfcgo.app.ui.components.pressFeedback
import com.nfcgo.app.ui.components.AttackGlyph

/**
 * 写入工坊首页：只做两件事——复制已有卡、选择要写入的内容类型。
 *
 * 点任意类型卡片会进入独立的编辑页（[WriterScreen]），每个类型有专属表单，
 * 不再把 14 套表单塞进同一页。
 */
@Composable
fun ComposeScreen(
    onPick: (WriteKind, androidx.compose.ui.geometry.Offset) -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    Scaffold(
        topBar = {
            // 写入工坊是底部 Tab 的根页，没有上级页面，不放返回箭头。
            TopAppBar(title = { Text("写入工坊") })
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp),
        ) {
            AnimatedVisibility(
                visible = NfcHub.writePhase == WritePhase.Waiting || NfcHub.attackRequest != null,
                enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 6 },
                exit = fadeOut(tween(140)),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        NfcWaves(
                            Modifier.size(28.dp),
                            active = true,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (NfcHub.attackRequest != null) "请贴近目标卡（克隆会话）"
                            else "请贴近目标标签…",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        TextButton(onClick = {
                            NfcHub.cancelWrite()
                            NfcHub.cancelAttack()
                        }) { Text("取消") }
                    }
                }
            }

            if (NfcHub.writePhase == WritePhase.Writing) {
                Spacer(Modifier.height(10.dp))
                val p = NfcHub.writeProgress
                val fraction = animatedProgress(if (p.total > 0) p.done.toFloat() / p.total else 0.3f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    "写入中… ${p.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---------------------------------------------------------- 克隆（可在设置里关闭）
            if (AppPrefs.showCloneSuggestion) {
            Spacer(Modifier.height(16.dp))
            SectionHeader("复制 / 克隆已有卡片", "MIFARE Classic")
            val m1Cards = CardRepository.cards.filter { it.mifareClassic != null }
            if (m1Cards.isEmpty()) {
                Text(
                    "卡包里还没有 M1 转储。先回读取页贴卡，或在「攻击」Tab 里做全卡转储。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                m1Cards.take(2).forEach { card ->
                    ElevatedCard(
                        Modifier.fillMaxWidth().pressFeedback(),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                card.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "UID ${card.uidHex.spacedHex()} · ${card.mifareClassic?.sectorCount} 扇区",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = { NfcHub.beginWrite(card, false) },
                                    modifier = Modifier.weight(1f),
                                ) { Text("复制数据") }
                                FilledTonalButton(
                                    onClick = {
                                        NfcHub.beginAttack(
                                            AttackRequest(
                                                kind = AttackKind.MagicWrite,
                                                cloneCardId = card.id,
                                                writeMode = com.nfcgo.app.attack.MagicCard.Mode.Full,
                                                copyTrailer = true,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("克隆含 UID") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            }

            // ---------------------------------------------------------- 类型
            Spacer(Modifier.height(16.dp))
            SectionHeader("写入", "点卡片进入专用编辑器")

            WriteKind.entries.chunked(2).forEachIndexed { rowIndex, row ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { kind ->
                        TypeCard(
                            kind = kind,
                            onClick = { center -> onPick(kind, center) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(20.dp))
            WriteHint()
            Spacer(Modifier.height(40.dp))
        }
    }

}

/** 类型 → Material 图标；相近语义共用一个图标，风格与尺寸天然统一。 */
private fun iconFor(kind: WriteKind) = when (kind) {
    WriteKind.Text -> Icons.Default.TextFields
    WriteKind.Website -> Icons.Default.Language
    WriteKind.Phone -> Icons.Default.Phone
    WriteKind.Sms -> Icons.Default.Sms
    WriteKind.Email -> Icons.Default.Email
    WriteKind.Wifi -> Icons.Default.Wifi
    WriteKind.Bluetooth -> Icons.Default.Bluetooth
    WriteKind.App -> Icons.Default.Apps
    WriteKind.Shortcut -> Icons.Default.Link
    WriteKind.Music -> Icons.Default.MusicNote
    WriteKind.MediaLink -> Icons.Default.Link
    WriteKind.Contact -> Icons.Default.ContactMail
    WriteKind.Image -> Icons.Default.Photo
    WriteKind.Audio -> Icons.Default.AudioFile
    WriteKind.File -> Icons.Default.Description
}

/** 默认收起的次要说明，不占用首屏视觉重量。 */
@Composable
private fun WriteHint() {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "收起说明" else "关于写卡")
    }
    AnimatedVisibility(visible = expanded) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                AttackGlyph(Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Text(
                    "写卡需要先进入对应编辑页；每个页面只负责一种内容，避免表单互相干扰。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TypeCard(
    kind: WriteKind,
    onClick: (androidx.compose.ui.geometry.Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    var cardCenter by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Surface(
        onClick = { onClick(cardCenter) },
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .pressFeedback(0.96f)
            .onGloballyPositioned { cardCenter = it.boundsInWindow().center },
    ) {
        Row(
            // 用 min 而不是固定值：默认 72dp 对齐，用户放大字号时还能撑开，不会裁字。
            Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(Modifier.size(38.dp).padding(9.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        iconFor(kind),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    kind.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    kind.desc,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // 固定两行高度：否则一行的和两行的卡片高度参差，网格看起来就是歪的。
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

