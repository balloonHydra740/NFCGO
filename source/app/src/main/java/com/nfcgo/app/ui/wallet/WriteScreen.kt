@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.wallet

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.WritePhase
import com.nfcgo.app.ui.components.ReaderHalo

@Composable
fun WriteScreen(cardId: String, onBack: () -> Unit) {
    val card = CardRepository.get(cardId)
    var copyKeys by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("复制写入") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (card == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("卡片不存在")
            }
            return@Scaffold
        }

        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 源卡片信息
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "源卡片：${card.name}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            card.tagType,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 安全提示
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(16.dp)) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "写入前请注意",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            "目标卡的数据将被覆盖。普通卡的 UID（扇区 0 块 0）只读；" +
                                "需要连同 UID 一起复制时，请使用安全测试工具里的「克隆到 UID 可写卡」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            if (card.mifareClassic != null) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "同时复制密钥与访问位",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "会把源卡的密钥与访问控制写入目标卡，可能永久改变目标卡权限。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = copyKeys,
                            onCheckedChange = { copyKeys = it },
                            enabled = NfcHub.writePhase == WritePhase.Idle,
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // 阶段切换直接换内容：AnimatedContent 的交叉淡入会让新旧两屏叠在一起，
            // 出现“请贴近卡片”和“取消”按钮重叠的排版问题（见 issue 截图）。
            when (NfcHub.writePhase) {
                WritePhase.Idle -> {
                    ReaderHalo(
                        modifier = Modifier.size(200.dp),
                        active = false,
                        tint = MaterialTheme.colorScheme.primary,
                        ringColor = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Spacer(Modifier.height(22.dp))
                    Text("准备好目标卡后点击下方按钮", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { NfcHub.beginWrite(card, copyKeys) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("开始复制（贴近目标卡）") }
                }

                WritePhase.Waiting -> {
                    ReaderHalo(
                        modifier = Modifier.size(200.dp),
                        active = true,
                        tint = MaterialTheme.colorScheme.primary,
                        ringColor = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Spacer(Modifier.height(22.dp))
                    Text("请将目标卡片贴近手机背面", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "识别到目标卡后将自动开始写入",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(
                        onClick = { NfcHub.cancelWrite() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("取消") }
                }

                WritePhase.Writing -> {
                    val p = NfcHub.writeProgress
                    Text("正在写入…", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (p.total > 0) p.done.toFloat() / p.total else 0f
                        },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "${p.done} / ${p.total} · ${p.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                WritePhase.Done -> {
                    val summary = NfcHub.writeSummary
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "写入完成：成功 ${summary?.ok ?: 0} 块" +
                                    (if ((summary?.failed ?: 0) > 0) "，失败 ${summary?.failed}" else ""),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    SummaryLines()
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { NfcHub.resetForRetry() },
                            modifier = Modifier.weight(1f),
                        ) { Text("再复制一张") }
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(
                            onClick = {
                                NfcHub.cancelWrite()
                                onBack()
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("完成") }
                    }
                }

                WritePhase.Failed -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                NfcHub.writeFatal ?: "写入失败",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    SummaryLines()
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = { NfcHub.resetForRetry() },
                            modifier = Modifier.weight(1f),
                        ) { Text("再试一次") }
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(
                            onClick = {
                                NfcHub.cancelWrite()
                                onBack()
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("完成") }
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SummaryLines() {
    val lines = NfcHub.writeSummary?.lines ?: return
    if (lines.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            lines.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
