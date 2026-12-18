@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcgo.app.ui.write

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nfcgo.app.attack.AttackReport
import com.nfcgo.app.nfc.AttackKind
import com.nfcgo.app.nfc.AttackRequest
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.WritePhase
import com.nfcgo.app.nfc.apps.AppEntry
import com.nfcgo.app.nfc.bt.BluetoothHelper
import com.nfcgo.app.nfc.apps.InstalledApps
import com.nfcgo.app.nfc.ndef.NdefStudio
import com.nfcgo.app.nfc.media.MediaCompressor
import com.nfcgo.app.nfc.music.MusicLinks
import com.nfcgo.app.nfc.media.MediaLinks
import com.nfcgo.app.nfc.wifi.WifiHelper
import com.nfcgo.app.ui.common.SectionHeader
import com.nfcgo.app.ui.components.AnimatedSection
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.animatedProgress
import com.nfcgo.app.ui.components.pressFeedback
import com.nfcgo.app.ui.scan.QrScannerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 单个写入页面共享的表单状态（每个类型页各持有一份）。 */
class WriterState {
    var f1 by mutableStateOf("")
    var f2 by mutableStateOf("")
    var f3 by mutableStateOf("")

    var appPkg by mutableStateOf("")
    var appLabel by mutableStateOf("")

    var musicUrl by mutableStateOf("")
    var musicServiceName by mutableStateOf<String?>(null)
    var musicResolved by mutableStateOf<MusicLinks.Resolved?>(null)
    var musicNote by mutableStateOf("")
    var musicBusy by mutableStateOf(false)

    var mediaLinkUrl by mutableStateOf("")
    var mediaLinkServiceName by mutableStateOf<String?>(null)
    var mediaLinkResolved by mutableStateOf<MediaLinks.Resolved?>(null)
    var mediaLinkNote by mutableStateOf("")
    var mediaLinkBusy by mutableStateOf(false)
    // false = 标准 https 链接（不附加 AAR，走 App Links）；true = 官方 scheme + AAR 强制进 App
    var mediaLinkForceApp by mutableStateOf(false)

    var mediaBytes by mutableStateOf<ByteArray?>(null)
    var mediaMime by mutableStateOf("")
    var mediaName by mutableStateOf("")
    var mediaNote by mutableStateOf("")
    var mediaBusy by mutableStateOf(false)
    var pendingUri by mutableStateOf<Uri?>(null)

    var cName by mutableStateOf("")
    var cOrg by mutableStateOf("")
    var cTitle by mutableStateOf("")
    var cPhone by mutableStateOf("")
    var cEmail by mutableStateOf("")
    var cUrl by mutableStateOf("")
    var cAddress by mutableStateOf("")
    var cNote by mutableStateOf("")

    fun currentMusic(): MusicLinks.Resolved? {
        val url = MusicLinks.extractUrl(musicUrl) ?: return null
        val chosen = musicServiceName?.let { MusicLinks.serviceByName(it) }
        return if (chosen != null) MusicLinks.resolve(url, chosen) else MusicLinks.detect(url)
    }

    fun currentMediaLink(): MediaLinks.Resolved? {
        val url = MediaLinks.extractUrl(mediaLinkUrl) ?: return null
        val chosen = mediaLinkServiceName?.let { MediaLinks.serviceByName(it) }
        return MediaLinks.detect(url, chosen)
    }

    fun toDraft(kind: WriteKind): NdefStudio.Draft = when (kind) {
        WriteKind.Text -> NdefStudio.Draft.Text(f1, f3.ifBlank { "zh" })
        WriteKind.Website -> NdefStudio.Draft.Website(f1)
        WriteKind.Phone -> NdefStudio.Draft.Phone(f1)
        WriteKind.Sms -> NdefStudio.Draft.Sms(f1, f2)
        WriteKind.Email -> NdefStudio.Draft.Email(f1, f2, f3)
        WriteKind.Wifi -> NdefStudio.Draft.Wifi(f1, f2, f3.ifBlank { "WPA" }, false)
        WriteKind.Bluetooth -> NdefStudio.Draft.Bluetooth(f1, f2)
        WriteKind.App -> NdefStudio.Draft.AppLaunch(appPkg)
        WriteKind.Shortcut -> NdefStudio.Draft.AppShortcut(appPkg, f2)
        WriteKind.Music -> NdefStudio.Draft.Music(
            currentMusic()?.uri
                ?: MusicLinks.extractUrl(musicUrl)?.let { MusicLinks.normalize(it) }
                ?: "",
            musicResolved?.service?.name ?: "",
        )
        WriteKind.MediaLink -> NdefStudio.Draft.MediaLink(
            currentMediaLink()?.let { if (mediaLinkForceApp && it.deepLink != null) it.deepLink else it.uri }
                ?: MediaLinks.extractUrl(mediaLinkUrl)?.let { MediaLinks.normalize(it) }
                ?: "",
            currentMediaLink()?.service?.name ?: "",
        )
        WriteKind.Contact -> NdefStudio.Draft.Contact(
            cName, cOrg, cTitle, cPhone, cEmail, cUrl, cAddress, cNote,
        )
        WriteKind.Image, WriteKind.Audio, WriteKind.File -> NdefStudio.Draft.Media(
            mediaMime.ifBlank { "application/octet-stream" },
            mediaBytes ?: ByteArray(0),
            mediaName,
        )
    }
}

/**
 * 每种内容一个独立编辑页：标题、专属表单、容量、预览、写入、结果。
 * 由类型选择页（[ComposeScreen]）点卡片进入，导航层负责返回。
 */
@Composable
fun WriterScreen(kind: WriteKind, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(kind) { WriterState() }

    LaunchedEffect(kind) {
        NfcHub.clearNdefReport()
        NfcHub.clearLastOpReport()
    }

    var aarOn by remember(kind) { mutableStateOf(false) }
    var aarPkg by remember(kind) { mutableStateOf("com.nfcgo.app") }
    var target by remember(kind) { mutableStateOf(888) }
    var capacityLabel by remember(kind) { mutableStateOf("NTAG215") }
    var buildInfo by remember(kind) { mutableStateOf<String?>(null) }
    var buildError by remember(kind) { mutableStateOf<String?>(null) }
    var showAppPicker by remember(kind) { mutableStateOf(false) }
    var continuousWrite by remember(kind) { mutableStateOf(false) }

    val apps by produceState(initialValue = emptyList<AppEntry>(), context) {
        value = withContext(Dispatchers.IO) { InstalledApps.launchable(context) }
    }

    val aarPackage: String? = when (kind) {
        WriteKind.Music -> state.currentMusic()?.service?.pkg
        // 媒体标准链接模式不附加 AAR：AAR 匹配不到 intent 过滤器时会直接拉起 App 首页并丢掉 URI。
        // 只有「强制进 App」模式才附加 AAR + 官方 scheme。
        WriteKind.MediaLink ->
            if (state.mediaLinkForceApp) state.currentMediaLink()?.service?.pkg else null
        WriteKind.App -> null // 主记录就是 AAR
        else -> aarPkg.takeIf { aarOn }
    }

    // 连续写入：写入成功后稍等片刻（留时间移开旧卡），自动再次进入等待贴卡，同一内容可连写多张。
    LaunchedEffect(NfcHub.ndefReport, continuousWrite) {
        val r = NfcHub.ndefReport
        if (continuousWrite && r != null && r.ok) {
            // 留一点时间看成功结果 + 移开旧卡，再自动进入下一次等待。
            kotlinx.coroutines.delay(1000)
            if (!continuousWrite) return@LaunchedEffect
            NdefStudio.build(state.toDraft(kind), aarPackage).onSuccess { built ->
                if (built.size <= target) {
                    buildInfo = "已编码 ${built.size} 字节，贴下一张标签继续写入"
                    NfcHub.beginNdefWrite(built.message, built.summary)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(kind.label) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                // targetSdk 36+ 键盘不再自动 resize 窗口，不处理 ime insets 时
                // 输入框和底部按钮会被键盘盖住。
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            val formatRunning = NfcHub.attackRunning && NfcHub.runningKind == AttackKind.Format
            AnimatedVisibility(
                visible = NfcHub.writePhase == WritePhase.Waiting ||
                    NfcHub.attackRequest != null || formatRunning,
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
                            when {
                                NfcHub.attackRequest != null -> "请贴近要格式化的卡…"
                                formatRunning -> "正在格式化…"
                                else -> "请贴近目标标签…"
                            },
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

            Spacer(Modifier.height(14.dp))
            AnimatedSection(0) {
                SectionHeader(kind.label, "专用写入页面")
            }

            AnimatedSection(1) {
                Column(Modifier.fillMaxWidth()) {
                    when (kind) {
                        WriteKind.Text -> TextEditor(state)
                        WriteKind.Website -> WebsiteEditor(state)
                        WriteKind.Phone -> PhoneEditor(state)
                        WriteKind.Sms -> SmsEditor(state)
                        WriteKind.Email -> EmailEditor(state)
                        WriteKind.Wifi -> WifiEditor(state)
                        WriteKind.Bluetooth -> BluetoothEditor(state)
                        WriteKind.App -> AppEditor(state, onPick = { showAppPicker = true })
                        WriteKind.Shortcut -> ShortcutEditor(state, onPick = { showAppPicker = true })
                        WriteKind.Music -> MusicEditor(state, context)
                        WriteKind.MediaLink -> MediaLinkEditor(state, context)
                        WriteKind.Contact -> ContactEditor(state)
                        WriteKind.Image, WriteKind.Audio, WriteKind.File ->
                            MediaEditor(state, kind, target, scope, context)
                    }
                }
            }

            AnimatedSection(2) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(14.dp))
                    if (kind != WriteKind.Music && kind != WriteKind.MediaLink && kind != WriteKind.App) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("附加 AAR（未安装时跳应用商店）",
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "在内容后追加一条 Android Application Record。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = aarOn, onCheckedChange = { aarOn = it })
                        }
                        if (aarOn) {
                            Field("AAR 包名", aarPkg) { aarPkg = it }
                        }
                    } else if (kind == WriteKind.Music) {
                        Text(
                            "音乐卡片会自动附加对应音乐 App 的 AAR，点卡后直接唤起 App。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (kind == WriteKind.MediaLink) {
                        Text(
                            "默认写标准 https 链接（碰卡走 App Links，最稳）；可在上方切换「强制进 App」用官方 scheme + AAR。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "「启动应用」本身就是 AAR 记录，无需再附加。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("目标标签容量", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val capacities = NdefStudio.CAPACITIES.filter { it.second > 0 } +
                            listOf("M1 1K（NDEF）" to 700, "M1 4K（NDEF）" to 3000)
                        capacities.forEach { (name, bytes) ->
                            FilterChip(
                                selected = target == bytes,
                                onClick = { target = bytes; capacityLabel = name },
                                label = { Text("$name ${bytes}B") },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "当前上限 $target 字节（$capacityLabel）。超出时先压缩媒体或换更大容量的标签。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(14.dp))
                    val draft = state.toDraft(kind)
                    val preview = NdefStudio.build(draft, aarPackage)
                    preview.getOrNull()?.let { built ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().animateContentSize(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(built.summary, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "编码后 ${built.size} 字节 · 记录 ${built.message.records.size} 条",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } ?: run {
                        Text(
                            "填好内容后这里会显示编码结果与体积。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    buildInfo?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    buildError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }

                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            buildInfo = null
                            buildError = null
                            val res = NdefStudio.build(state.toDraft(kind), aarPackage)
                            res.onFailure { buildError = it.message ?: "构建失败" }
                            res.onSuccess { built ->
                                if (built.size > target) {
                                    buildError = "内容 ${built.size} 字节 > 上限 $target 字节：" +
                                        "先压缩媒体或改选更大容量"
                                } else {
                                    buildInfo = "已编码 ${built.size} 字节，贴标签开始写入"
                                    NfcHub.beginNdefWrite(built.message, built.summary)
                                }
                            }
                        },
                        enabled = NfcHub.writePhase != WritePhase.Waiting,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("写入卡片") }

                    Spacer(Modifier.height(10.dp))
                    // 连续写入：写完自动回到「等待贴卡」，同一内容连续写多张不用每次点按钮。
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("连续写入", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "写入成功后自动再次等待贴卡，同一内容可连续写多张标签",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = continuousWrite,
                            onCheckedChange = { continuousWrite = it },
                        )
                    }

                    // 格式化结果（走 attackReport）
                    if (NfcHub.attackReport != null && NfcHub.lastReportKind == AttackKind.Format &&
                        NfcHub.attackRequest == null && !NfcHub.attackRunning
                    ) {
                        Spacer(Modifier.height(10.dp))
                        NfcHub.attackReport?.let { report -> FormatReportCard(report) }
                    }

                    Spacer(Modifier.height(16.dp))
                    AnimatedVisibility(
                        visible = NfcHub.ndefReport != null,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(300)) { it / 8 } +
                            scaleIn(tween(320), initialScale = 0.94f),
                        exit = fadeOut(tween(140)),
                    ) {
                        NfcHub.ndefReport?.let { r ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (r.ok) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth().animateContentSize(),
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            if (r.ok && r.verified) Icons.Default.CheckCircle
                                            else Icons.Default.Warning,
                                            contentDescription = null,
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            when {
                                                !r.ok -> "NDEF 写入失败"
                                                !r.verified -> "NDEF 已写入，回读未通过"
                                                else -> "NDEF 写入完成"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    r.lines.forEach {
                                        Text(it, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    // 写入失败才提示是否格式化（平时不占位）
                    if (NfcHub.ndefReport?.ok == false && NfcHub.attackReport == null) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "写入未成功，是否把目标卡格式化到初始状态后重试？",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "格式化会清空目标卡数据、复位密钥与访问位；门禁卡改过密钥也能处理，完成后可重新写入。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            if (NfcHub.attackRequest == null && !NfcHub.attackRunning) {
                                                NfcHub.beginAttack(AttackRequest(kind = AttackKind.Format))
                                            }
                                        },
                                    ) { Text("格式化卡片") }
                                    OutlinedButton(
                                        onClick = { NfcHub.clearNdefReport() },
                                    ) { Text("暂不") }
                                }
                            }
                        }
                    }

                    NfcHub.writeFatal?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            apps = apps,
            onDismiss = { showAppPicker = false },
            onSelect = {
                state.appPkg = it.pkg
                state.appLabel = it.label
                showAppPicker = false
            },
        )
    }
}

// ---------------------------------------------------------------- 各类型表单

@Composable
private fun TextEditor(s: WriterState) {
    Field("文本内容", s.f1) { s.f1 = it }
    Field("语言码（默认 zh）", s.f3) { s.f3 = it }
}

@Composable
private fun WebsiteEditor(s: WriterState) {
    Field("网址（可省略 https://）", s.f1) { s.f1 = it }
}

@Composable
private fun PhoneEditor(s: WriterState) {
    Field("电话号码", s.f1) { s.f1 = it }
}

@Composable
private fun SmsEditor(s: WriterState) {
    Field("电话号码", s.f1) { s.f1 = it }
    Field("短信内容", s.f2) { s.f2 = it }
}

@Composable
private fun EmailEditor(s: WriterState) {
    Field("收件人", s.f1) { s.f1 = it }
    Field("主题", s.f2) { s.f2 = it }
    Field("正文", s.f3) { s.f3 = it }
}

@Composable
private fun WifiEditor(s: WriterState) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    var showPaste by remember { mutableStateOf(false) }
    var pendingFill by remember { mutableStateOf(false) }

    fun applyWsc(wsc: WifiHelper.Wsc, source: String) {
        s.f1 = wsc.ssid
        s.f2 = wsc.password
        s.f3 = when {
            wsc.security.equals("NOPASS", ignoreCase = true) -> "开放"
            wsc.security.startsWith("SAE", ignoreCase = true) ||
                wsc.security.startsWith("WPA3", ignoreCase = true) -> "WPA3"
            wsc.security.equals("WEP", ignoreCase = true) -> "WEP"
            else -> "WPA"
        }
        note = "$source：${wsc.ssid}（${wsc.security}）"
    }

    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != android.app.Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val text = result.data?.getStringExtra(QrScannerActivity.EXTRA_TEXT)
        if (text.isNullOrBlank()) {
            note = "没有识别到二维码，换个角度再试"
            return@rememberLauncherForActivityResult
        }
        val wsc = WifiHelper.parseWsc(text)
        if (wsc == null) {
            note = "识别到的内容不是 Wi-Fi 二维码：${text.take(48)}"
        } else {
            applyWsc(wsc, "扫码解析")
        }
    }

    fun launchScanner() {
        runCatching {
            scanLauncher.launch(android.content.Intent(context, QrScannerActivity::class.java))
        }.onFailure { note = "无法打开相机：${it.message}" }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchScanner() else note = "需要相机权限才能扫码"
    }

    fun scan() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) launchScanner()
        else cameraPermission.launch(android.Manifest.permission.CAMERA)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && pendingFill) {
            val ssid = WifiHelper.currentSsid(context)
            if (ssid != null) {
                s.f1 = ssid
                note = "已填入当前 Wi-Fi：$ssid（密码仍需手填或扫码）"
            } else {
                note = "读不到当前 SSID：确认已连接 Wi-Fi 且系统定位已开启"
            }
        } else if (!granted) {
            note = "需要定位权限才能读取当前 SSID（Android 的系统限制）"
        }
        pendingFill = false
    }

    fun fillCurrent() {
        if (WifiHelper.hasLocationPermission(context)) {
            val ssid = WifiHelper.currentSsid(context)
            if (ssid != null) {
                s.f1 = ssid
                note = "已填入当前 Wi-Fi：$ssid（密码仍需手填或扫码）"
            } else {
                note = "读不到当前 SSID：确认已连接 Wi-Fi 且系统定位已开启"
            }
        } else {
            pendingFill = true
            permissionLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { fillCurrent() }, modifier = Modifier.weight(1f)) {
            Text("填入当前 Wi-Fi")
        }
        OutlinedButton(onClick = { scan() }, modifier = Modifier.weight(1f)) {
            Text("扫码解析")
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { showPaste = true }, modifier = Modifier.weight(1f)) {
            Text("粘贴内容")
        }
        OutlinedButton(
            onClick = { WifiHelper.openSettings(context) },
            modifier = Modifier.weight(1f),
        ) { Text("系统设置") }
    }
    if (note.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(note, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary)
    }
    Text(
        "扫码会打开相机实时识别 Wi-Fi 二维码（系统 Wi-Fi 分享页生成）；" +
            "也可以把二维码内容粘贴进来。Android 10+ 不允许应用直接读取已保存 Wi-Fi 的密码。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(8.dp))
    Field("Wi-Fi 名称（SSID）", s.f1) { s.f1 = it }
    Field("密码", s.f2) { s.f2 = it }
    Text("加密方式", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf("WPA", "WPA2", "WPA3", "开放").forEach { label ->
            FilterChip(
                selected = s.f3 == label || (label == "WPA" && s.f3.isBlank()),
                onClick = { s.f3 = label },
                label = { Text(label) },
            )
        }
    }

    if (showPaste) {
        WscPasteDialog(
            onDismiss = { showPaste = false },
            onApply = { wsc ->
                applyWsc(wsc, "粘贴解析")
                showPaste = false
            },
        )
    }
}

@Composable
private fun WscPasteDialog(
    onDismiss: () -> Unit,
    onApply: (WifiHelper.Wsc) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴 Wi-Fi 二维码内容") },
        text = {
            Column {
                Text(
                    "在系统 Wi-Fi 设置里点当前网络的「分享」，用扫码/识图工具读出文字，或直接把二维码内容复制过来。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    label = { Text("WIFI:T:WPA;S:名称;P:密码;;") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val wsc = WifiHelper.parseWsc(text)
                if (wsc == null) {
                    error = "解析失败：内容应形如 WIFI:T:WPA;S:名称;P:密码;;"
                } else {
                    onApply(wsc)
                }
            }) { Text("解析并填入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun BluetoothEditor(s: WriterState) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<BluetoothHelper.Paired>>(emptyList()) }
    var showPicker by remember { mutableStateOf(false) }
    var showEnableDialog by remember { mutableStateOf(false) }
    var pendingOpen by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && pendingOpen) {
            if (!BluetoothHelper.isBluetoothOn(context)) {
                showEnableDialog = true
            } else {
                openPickerInternal(context) { list, message ->
                    devices = list
                    note = message
                    showPicker = list.isNotEmpty()
                }
            }
        } else if (!granted) {
            note = "需要蓝牙权限才能读取已配对设备"
        }
        pendingOpen = false
    }

    fun openPicker() {
        val permission = BluetoothHelper.permission()
        if (!BluetoothHelper.hasPermission(context) && permission != null) {
            pendingOpen = true
            permissionLauncher.launch(permission)
            return
        }
        if (!BluetoothHelper.isBluetoothOn(context)) {
            showEnableDialog = true
            return
        }
        openPickerInternal(context) { list, message ->
            devices = list
            note = message
            showPicker = list.isNotEmpty()
        }
    }

    OutlinedButton(onClick = { openPicker() }, modifier = Modifier.fillMaxWidth()) {
        Text("从已配对设备选择")
    }
    if (note.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(note, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        "读取的是系统里已经配对/连接过的设备（名称 + MAC），可直接填进蓝牙 OOB 记录。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Field("MAC（AA:BB:CC:DD:EE:FF）", s.f1) { s.f1 = it }
    Field("设备名（可选）", s.f2) { s.f2 = it }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("选择已配对设备（${devices.size}）") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(devices, key = { it.mac }) { device ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = androidx.compose.ui.graphics.Color.Transparent,
                            modifier = Modifier.fillMaxWidth().pressFeedback(0.97f),
                            onClick = {
                                s.f1 = device.mac
                                s.f2 = device.name
                                note = "已选择：${device.name}（${device.mac}）"
                                showPicker = false
                            },
                        ) {
                            Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                                Text(device.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    device.mac,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text("关闭") } },
        )
    }

    if (showEnableDialog) {
        AlertDialog(
            onDismissRequest = { showEnableDialog = false },
            title = { Text("蓝牙未开启") },
            text = {
                Text(
                    "读取已配对设备需要先打开蓝牙。开启后返回本页，再点一次「从已配对设备选择」即可。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showEnableDialog = false
                    BluetoothHelper.openSettings(context)
                    note = "已打开系统蓝牙设置，开启后返回再点一次"
                }) { Text("去开启") }
            },
            dismissButton = {
                TextButton(onClick = { showEnableDialog = false }) { Text("取消") }
            },
        )
    }
}

/** 权限就绪后读取配对设备，返回列表和一句提示。 */
private fun openPickerInternal(
    context: android.content.Context,
    onResult: (List<BluetoothHelper.Paired>, String) -> Unit,
) {
    if (!BluetoothHelper.isBluetoothOn(context)) {
        onResult(emptyList(), "蓝牙未开启，请先在系统设置中打开蓝牙")
        return
    }
    val list = BluetoothHelper.pairedDevices(context)
    if (list.isEmpty()) {
        onResult(emptyList(), "没有已配对设备（先在系统设置里配对）")
    } else {
        onResult(list, "已读取 ${list.size} 个已配对设备")
    }
}

@Composable
private fun AppEditor(s: WriterState, onPick: () -> Unit) {
    val context = LocalContext.current
    OutlinedTextField(
        value = s.appPkg,
        onValueChange = { s.appPkg = it.trim() },
        label = { Text("应用包名（可手动输入）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
    val installedLabel = if (s.appPkg.isNotBlank()) {
        InstalledApps.labelOf(context, s.appPkg)
    } else null
    Text(
        when {
            s.appPkg.isBlank() -> "例如 com.tencent.mm；也可以从已安装应用里选"
            installedLabel != null -> "已安装：$installedLabel"
            else -> "本机未安装该应用（写卡后换机仍可打开）"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.appLabel.isBlank()) "从已安装应用选择" else "已选：${s.appLabel}（重新选择）")
    }
}

@Composable
private fun ShortcutEditor(s: WriterState, onPick: () -> Unit) {
    val context = LocalContext.current
    OutlinedTextField(
        value = s.appPkg,
        onValueChange = { s.appPkg = it.trim() },
        label = { Text("应用包名（可手动输入）") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
    val installedLabel = if (s.appPkg.isNotBlank()) {
        InstalledApps.labelOf(context, s.appPkg)
    } else null
    if (installedLabel != null) {
        Text("已安装：$installedLabel", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.appLabel.isBlank()) "从已安装应用选择" else "已选：${s.appLabel}（重新选择）")
    }
    Field("路径（可选，如 scan）", s.f2) { s.f2 = it }
}

@Composable
private fun MusicEditor(s: WriterState, context: android.content.Context) {
    val scope = rememberCoroutineScope()
    Text(
        "把音乐 App 的整段分享口令直接粘进来（例如「分享XX的单曲…: https://… (来自@网易云音乐)」），" +
            "自动提取链接、展开短链、识别曲目并生成深链。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = s.musicUrl,
        onValueChange = { s.musicUrl = it; s.musicResolved = null },
        label = { Text("歌曲分享链接 / 整段口令") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
    )
    Spacer(Modifier.height(8.dp))
    Text("目标音乐软件", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilterChip(
            selected = s.musicServiceName == null,
            onClick = { s.musicServiceName = null; s.musicResolved = null },
            label = { Text("自动") },
        )
        MusicLinks.services.take(7).forEach { svc ->
            FilterChip(
                selected = s.musicServiceName == svc.name,
                onClick = { s.musicServiceName = svc.name; s.musicResolved = null },
                label = { Text(svc.name) },
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                scope.launch {
                    s.musicBusy = true
                    val extracted = MusicLinks.extractUrl(s.musicUrl)
                    if (extracted == null) {
                        s.musicResolved = null
                        s.musicNote = "粘贴内容里没找到 http(s) 链接"
                    } else {
                        var prefix = ""
                        val chosen = s.musicServiceName?.let { MusicLinks.serviceByName(it) }
                        val needExpand = MusicLinks.shouldExpand(extracted, chosen)
                        var finalUrl = if (needExpand) {
                            val expanded = withContext(Dispatchers.IO) {
                                MusicLinks.expandShortLink(extracted)
                            }
                            if (expanded.isSuccess) {
                                val final = expanded.getOrThrow()
                                if (final != extracted) prefix = "已展开链接 → "
                                final
                            } else {
                                val reason = expanded.exceptionOrNull()?.message ?: "网络错误"
                                prefix = "链接展开失败（$reason），按原链接写入；"
                                extracted
                            }
                        } else extracted
                        // 展开后仍没识别出曲目 ID（如酷狗 chain= 分享页不跳转），抓页面里的 JSON 兜底
                        if (MusicLinks.detect(finalUrl, chosen)?.songId == null) {
                            val probed = withContext(Dispatchers.IO) {
                                MusicLinks.probePageForId(finalUrl)
                            }
                            if (probed != null) {
                                finalUrl = probed
                                prefix += "已从分享页提取曲目 → "
                            }
                        }
                        s.musicUrl = finalUrl
                        val r = s.currentMusic()
                        s.musicResolved = r
                        s.musicNote = prefix + (r?.note ?: "该平台暂未收录，将写入真实链接，由系统 App Links 打开")
                    }
                    s.musicBusy = false
                }
            },
            enabled = s.musicUrl.isNotBlank() && !s.musicBusy,
        ) { Text(if (s.musicBusy) "解析中…" else "解析链接") }
        OutlinedButton(
            onClick = {
                val r = s.musicResolved ?: return@OutlinedButton
                val ok = MusicLinks.canOpenLocally(context, r.uri)
                s.musicNote = if (ok) "本机可以打开：${r.uri}"
                else "本机没有能处理该链接的 App（仍可写入，换机后生效）"
            },
            enabled = s.musicResolved != null,
        ) { Text("本机测试") }
    }
    AnimatedVisibility(
        visible = s.musicResolved != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 8 },
        exit = fadeOut(tween(120)),
    ) {
        s.musicResolved?.let { r ->
            Column {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(
                            "${r.service.name} · ${r.songId?.let { "曲目 $it" } ?: "未识别曲目"}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            r.uri,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    if (s.musicNote.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            s.musicNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text(
        "会写入 AAR：对应音乐 App 的包名（未安装时跳应用商店）。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MediaLinkEditor(s: WriterState, context: android.content.Context) {
    val scope = rememberCoroutineScope()
    Text(
        "把分享口令、短链或深链直接粘进来（B站 / 抖音 / 小红书 / YouTube / X / GitHub），" +
            "自动展开短链、识别视频 / 主页 / 仓库并生成规范链接。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = s.mediaLinkUrl,
        onValueChange = { s.mediaLinkUrl = it; s.mediaLinkResolved = null },
        label = { Text("分享口令 / 链接 / 深链") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
    )
    Spacer(Modifier.height(8.dp))
    Text("目标平台", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilterChip(
            selected = s.mediaLinkServiceName == null,
            onClick = { s.mediaLinkServiceName = null; s.mediaLinkResolved = null },
            label = { Text("自动") },
        )
        MediaLinks.services.forEach { svc ->
            FilterChip(
                selected = s.mediaLinkServiceName == svc.name,
                onClick = { s.mediaLinkServiceName = svc.name; s.mediaLinkResolved = null },
                label = { Text(svc.name) },
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                scope.launch {
                    s.mediaLinkBusy = true
                    val extracted = MediaLinks.extractUrl(s.mediaLinkUrl)
                    if (extracted == null) {
                        s.mediaLinkResolved = null
                        s.mediaLinkNote = "粘贴内容里没找到 http(s) 链接"
                    } else {
                        val chosen = s.mediaLinkServiceName?.let { MediaLinks.serviceByName(it) }
                        var prefix = ""
                        var finalUrl = extracted
                        val needExpand = MediaLinks.isShortLink(extracted) ||
                            MediaLinks.detect(extracted, chosen)?.id == null
                        if (needExpand) {
                            val expanded = withContext(Dispatchers.IO) {
                                MediaLinks.expandShortLink(extracted)
                            }
                            if (expanded.isSuccess) {
                                val final = expanded.getOrThrow()
                                if (final != extracted) prefix = "已展开短链 → "
                                finalUrl = final
                            } else {
                                val reason = expanded.exceptionOrNull()?.message ?: "网络错误"
                                prefix = "短链展开失败（$reason），按原链接写入；"
                            }
                        }
                        val r = MediaLinks.detect(finalUrl, chosen)
                        s.mediaLinkUrl = finalUrl
                        s.mediaLinkResolved = r
                        // 默认标准 https 模式；不自动开启「强制进 App」，由用户按需切换
                        s.mediaLinkNote = prefix + (r?.note ?: "该平台暂未收录，将写入原链接")
                    }
                    s.mediaLinkBusy = false
                }
            },
            enabled = s.mediaLinkUrl.isNotBlank() && !s.mediaLinkBusy,
        ) { Text(if (s.mediaLinkBusy) "解析中…" else "解析链接") }
        OutlinedButton(
            onClick = {
                val r = s.mediaLinkResolved ?: return@OutlinedButton
                val target = if (s.mediaLinkForceApp && r.deepLink != null) r.deepLink else r.uri
                val ok = MediaLinks.canOpenLocally(context, target)
                s.mediaLinkNote = if (ok) "本机可以打开：${target.take(64)}"
                else "本机没有能处理该链接的 App（仍可写入，换机后生效）"
            },
            enabled = s.mediaLinkResolved != null,
        ) { Text("本机测试") }
    }
    AnimatedVisibility(
        visible = s.mediaLinkResolved != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 8 },
        exit = fadeOut(tween(120)),
    ) {
        s.mediaLinkResolved?.let { r ->
            Column {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(
                            "${r.service.name} · ${r.type.label}${r.id?.let { " · $it" } ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "网页链接：${r.uri}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        r.deepLink?.let {
                            Text(
                                "官方 scheme：$it",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("强制进 App", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (s.mediaLinkForceApp)
                                "写官方 scheme + AAR：必定唤起 App，但可能停在首页"
                            else
                                "关：写标准 https，碰卡走 App Links（最稳，推荐）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = s.mediaLinkForceApp,
                        onCheckedChange = { s.mediaLinkForceApp = it },
                        enabled = r.deepLink != null,
                    )
                }
            }
        }
    }
    if (s.mediaLinkNote.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            s.mediaLinkNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ContactEditor(s: WriterState) {
    Field("姓名", s.cName) { s.cName = it }
    Field("公司 / 组织（可选）", s.cOrg) { s.cOrg = it }
    Field("职位（可选）", s.cTitle) { s.cTitle = it }
    Field("电话（可选）", s.cPhone) { s.cPhone = it }
    Field("邮箱（可选）", s.cEmail) { s.cEmail = it }
    Field("网址（可选）", s.cUrl) { s.cUrl = it }
    Field("地址（可选）", s.cAddress) { s.cAddress = it }
    Field("备注（可选）", s.cNote) { s.cNote = it }
    Text(
        "写入 vCard 3.0（text/vcard），碰卡后联系人 App 会提示保存。字段越多占用的标签容量越大。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MediaEditor(
    s: WriterState,
    kind: WriteKind,
    target: Int,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            s.pendingUri = uri
            s.mediaName = MediaCompressor.displayName(context, uri)
            s.mediaMime = MediaCompressor.mimeOf(context, uri)
            s.mediaBytes = null
            s.mediaNote = "已选择 ${s.mediaName}（${MediaCompressor.human(MediaCompressor.sizeOf(context, uri).toInt())}），点“压缩到容量”"
        }
    }
    OutlinedButton(
        onClick = { picker.launch(kind.picker ?: "*/*") },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (s.mediaName.isBlank()) "选择${kind.label}文件" else "重新选择（${s.mediaName}）")
    }
    Spacer(Modifier.height(6.dp))
    if (s.mediaNote.isNotBlank()) {
        Text(s.mediaNote, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = {
            val uri = s.pendingUri ?: return@Button
            val targetKind = kind
            s.mediaBusy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    MediaCompressor.compressToFit(context, uri, target)
                }
                s.mediaBusy = false
                if (kind != targetKind) return@launch
                if (r.fits) {
                    s.mediaBytes = r.bytes
                    s.mediaMime = r.mime
                    s.mediaNote = "${r.note} · ${MediaCompressor.human(r.finalBytes)}"
                } else {
                    s.mediaBytes = null
                    s.mediaNote = r.note
                }
            }
        },
        enabled = s.pendingUri != null && !s.mediaBusy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (s.mediaBusy) "压缩中…" else "压缩到容量") }
    Spacer(Modifier.height(6.dp))
    Text(
        "图片 → WebP，音频 → AAC。492B 只适合文本类；图片建议 NTAG215（888B）以上。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---------------------------------------------------------------- 公共组件

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = false,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    )
}

@Composable
private fun AppPickerDialog(
    apps: List<AppEntry>,
    onDismiss: () -> Unit,
    onSelect: (AppEntry) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, apps) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.pkg.contains(query, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择应用（${apps.size} 个）") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("搜索应用名 / 包名") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                if (apps.isEmpty()) {
                    Text(
                        "没有读取到应用列表（可能是系统限制或尚未加载完）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(filtered, key = { it.pkg }) { app ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = androidx.compose.ui.graphics.Color.Transparent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pressFeedback(0.97f),
                                onClick = { onSelect(app) },
                            ) {
                                Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        app.pkg,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun FormatReportCard(report: AttackReport) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (report.ok) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (report.ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (report.ok) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Text(report.title, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { NfcHub.cancelAttack() }) { Text("收起") }
            }
            Spacer(Modifier.height(8.dp))
            report.lines.take(10).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Text(report.conclusion, style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (report.ok) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.error)
        }
    }
}
