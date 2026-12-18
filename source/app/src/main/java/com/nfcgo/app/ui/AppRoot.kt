package com.nfcgo.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.nfcgo.app.data.AppPrefs
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.data.LegalPrefs
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.nfc.WritePhase
import com.nfcgo.app.ui.about.AboutScreen
import com.nfcgo.app.ui.attack.AttackHomeScreen
import com.nfcgo.app.ui.components.AttackGlyph
import com.nfcgo.app.ui.components.NfcWaves
import com.nfcgo.app.ui.components.WalletGlyph
import com.nfcgo.app.ui.home.HomeScreen
import com.nfcgo.app.ui.legal.TermsScreen
import com.nfcgo.app.ui.settings.SettingsScreen
import com.nfcgo.app.ui.theme.NFCGOTheme
import com.nfcgo.app.ui.tools.M1WorkbenchScreen
import com.nfcgo.app.ui.tools.ToolScreen
import com.nfcgo.app.ui.wallet.DetailScreen
import com.nfcgo.app.ui.wallet.WriteScreen
import com.nfcgo.app.ui.wallet.WalletScreen
import com.nfcgo.app.ui.write.ComposeScreen
import com.nfcgo.app.ui.write.WriteKind
import com.nfcgo.app.ui.write.WriterScreen

private fun declineAndUninstall(context: android.content.Context) {
    val pkgUri = android.net.Uri.parse("package:${context.packageName}")
    val launched = runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_DELETE, pkgUri))
        true
    }.getOrDefault(false)
    if (!launched) {
        runCatching {
            context.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    pkgUri,
                ),
            )
        }
    }
    // 不强制结束自己：卸载确认框属于系统，关掉宿主 Activity 可能把它一起带走。
    // 用户取消卸载后回到协议页，可以再次选择同意或退出。
}

sealed interface Screen {
    data object Home : Screen
    data object Wallet : Screen
    data object Compose : Screen
    data object Attack : Screen
    data object About : Screen
    data object Settings : Screen
    data class Writer(val kind: String) : Screen
    data class Detail(val cardId: String) : Screen
    data class Write(val cardId: String) : Screen
    data class Tools(val cardId: String) : Screen
    data class M1Workbench(val cardId: String) : Screen
}

/** 路由串：仅用于 rememberSaveable 恢复导航栈，旋转/分屏后不回到首页。 */
private fun Screen.toKey(): String = when (this) {
    Screen.Home -> "home"
    Screen.Wallet -> "wallet"
    Screen.Compose -> "compose"
    Screen.Attack -> "attack"
    Screen.About -> "about"
    Screen.Settings -> "settings"
    is Screen.Writer -> "writer|$kind"
    is Screen.Detail -> "detail|$cardId"
    is Screen.Write -> "write|$cardId"
    is Screen.Tools -> "tools|$cardId"
    is Screen.M1Workbench -> "m1|$cardId"
}

private fun screenFromKey(key: String): Screen {
    val parts = key.split('|', limit = 2)
    return when (parts[0]) {
        "wallet" -> Screen.Wallet
        "compose" -> Screen.Compose
        "attack" -> Screen.Attack
        "about" -> Screen.About
        "settings" -> Screen.Settings
        "writer" -> Screen.Writer(parts.getOrElse(1) { "Text" })
        "detail" -> Screen.Detail(parts.getOrElse(1) { "" })
        "write" -> Screen.Write(parts.getOrElse(1) { "" })
        "tools" -> Screen.Tools(parts.getOrElse(1) { "" })
        "m1" -> Screen.M1Workbench(parts.getOrElse(1) { "" })
        else -> Screen.Home
    }
}

/** 导航栈的保存规则：序列化成路由串列表。 */
private val ScreenStackSaver = listSaver<MutableState<List<Screen>>, String>(
    save = { state -> state.value.map { it.toKey() } },
    restore = { keys -> mutableStateOf(keys.map(::screenFromKey).ifEmpty { listOf(Screen.Home) }) },
)

@Composable
fun NFCGOApp() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CardRepository.init(context.applicationContext) }
    AppPrefs.init(context)
    // 写入工坊首页的滚动位置提升到根层：进入二级编辑页再返回时维持原位，不回到顶部。
    val composeScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }

    NFCGOTheme(themeColorKey = AppPrefs.themeColor, darkMode = AppPrefs.darkMode) {
        var accepted by remember { mutableStateOf(LegalPrefs.accepted(context)) }
        if (!accepted) {
            TermsScreen(
                onAccept = {
                    LegalPrefs.accept(context)
                    accepted = true
                },
                onDecline = { declineAndUninstall(context) },
            )
            return@NFCGOTheme
        }

        var stack by rememberSaveable(saver = ScreenStackSaver) {
            mutableStateOf(listOf<Screen>(Screen.Home))
        }
        // 转场方向：+1 前进（新页从右进、旧页往左退），-1 返回（反向）。
        var direction by remember { mutableIntStateOf(1) }
        // 点类型卡片进入编辑页时，用「从卡片位置展开」转场；记录被点卡片的中心。
        var expandCard by remember { mutableStateOf(false) }
        var cardCenter by remember { mutableStateOf(Offset.Zero) }
        var contentOrigin by remember { mutableStateOf(Offset.Zero) }
        var contentSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val current = stack.last()

        // 底部导航点击脉冲：被点的图标先放大再回弹，给出「点开」的即时反馈。
        var pulseTab by remember { mutableIntStateOf(-1) }
        LaunchedEffect(pulseTab) {
            if (pulseTab >= 0) {
                kotlinx.coroutines.delay(260)
                pulseTab = -1
            }
        }
        fun tabScale(index: Int, selected: Boolean): Float {
            val base = if (selected) 1f else 0.96f
            return if (pulseTab == index) 1.22f else base
        }

        fun leaveSubScreenIfActive() {
            if (current is Screen.Write && NfcHub.writePhase == WritePhase.Waiting) {
                NfcHub.cancelWrite()
            }
            if ((current is Screen.Compose || current is Screen.Writer) &&
                NfcHub.writePhase == WritePhase.Waiting
            ) {
                NfcHub.cancelWrite()
            }
            if ((current is Screen.Tools || current is Screen.Compose ||
                    current is Screen.M1Workbench || current is Screen.Detail ||
                    current is Screen.Home) &&
                NfcHub.attackRequest != null
            ) {
                NfcHub.cancelAttack()
            }
        }

        fun pop() {
            if (stack.size > 1) {
                leaveSubScreenIfActive()
                direction = -1
                stack = stack.dropLast(1)
            }
        }

        fun go(screen: Screen) {
            leaveSubScreenIfActive()
            direction = 1
            stack = stack + screen
        }

        fun tabIndex(s: Screen): Int = when (s) {
            is Screen.Home -> 0
            is Screen.Wallet -> 1
            is Screen.Compose -> 2
            is Screen.Attack -> 3
            else -> -1
        }

        fun switchTab(screen: Screen) {
            leaveSubScreenIfActive()
            // 按底部 tab 的左右位置决定方向：往右的 tab 前进，往左的返回，符合空间直觉。
            val from = tabIndex(stack.first())
            val to = tabIndex(screen)
            direction = if (to >= from) 1 else -1
            expandCard = false
            stack = listOf(screen)
        }

        BackHandler(enabled = stack.size > 1) { pop() }

        val showBar = current is Screen.Home || current is Screen.Wallet ||
            current is Screen.Compose || current is Screen.Attack

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AnimatedVisibility(visible = showBar) {
                    // NavigationBar 自带 systemBars insets，这里不能再加 padding，否则底部会多空一条。
                    NavigationBar {
                        NavigationBarItem(
                            selected = current is Screen.Home,
                            onClick = { pulseTab = 0; switchTab(Screen.Home) },
                            icon = {
                                val s by animateFloatAsState(
                                    tabScale(0, current is Screen.Home),
                                    spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                                    label = "tab0",
                                )
                                Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }) {
                                    NfcWaves(Modifier.size(26.dp), tint = LocalContentColor.current)
                                }
                            },
                            label = { Text("读取") },
                        )
                        NavigationBarItem(
                            selected = current is Screen.Wallet,
                            onClick = { pulseTab = 1; switchTab(Screen.Wallet) },
                            icon = {
                                val s by animateFloatAsState(
                                    tabScale(1, current is Screen.Wallet),
                                    spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                                    label = "tab1",
                                )
                                Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }) {
                                    WalletGlyph(Modifier.size(26.dp), tint = LocalContentColor.current)
                                }
                            },
                            label = { Text("卡包") },
                        )
                        NavigationBarItem(
                            selected = current is Screen.Compose,
                            onClick = { pulseTab = 2; switchTab(Screen.Compose) },
                            icon = {
                                val s by animateFloatAsState(
                                    tabScale(2, current is Screen.Compose),
                                    spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                                    label = "tab2",
                                )
                                Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            },
                            label = { Text("写入") },
                        )
                        NavigationBarItem(
                            selected = current is Screen.Attack,
                            onClick = { pulseTab = 3; switchTab(Screen.Attack) },
                            icon = {
                                val s by animateFloatAsState(
                                    tabScale(3, current is Screen.Attack),
                                    spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                                    label = "tab3",
                                )
                                Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }) {
                                    AttackGlyph(Modifier.size(26.dp), tint = LocalContentColor.current)
                                }
                            },
                            label = { Text("攻击") },
                        )
                    }
                }
            },
        ) { padding ->
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    val enteringWriter = targetState is Screen.Writer
                    val leavingWriter = initialState is Screen.Writer
                    when {
                        // 从被点的类型卡片位置展开 / 收回编辑页，像把一个卡片拉成整页。
                        expandCard && (enteringWriter || leavingWriter) -> {
                            val origin = if (contentSize.width > 0 && contentSize.height > 0) {
                                TransformOrigin(
                                    ((cardCenter.x - contentOrigin.x) / contentSize.width)
                                        .coerceIn(0f, 1f),
                                    ((cardCenter.y - contentOrigin.y) / contentSize.height)
                                        .coerceIn(0f, 1f),
                                )
                            } else {
                                TransformOrigin(0.5f, 0.5f)
                            }
                            val spec = spring<Float>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
                            if (enteringWriter) {
                                (scaleIn(spec, initialScale = 0.12f, transformOrigin = origin) +
                                    fadeIn(tween(200, easing = FastOutSlowInEasing))) togetherWith
                                    (scaleOut(tween(180), targetScale = 0.94f) +
                                        fadeOut(tween(140)))
                            } else {
                                (scaleIn(tween(180), initialScale = 0.94f) +
                                    fadeIn(tween(140))) togetherWith
                                    (scaleOut(spec, targetScale = 0.12f, transformOrigin = origin) +
                                        fadeOut(tween(200, easing = FastOutSlowInEasing)))
                            }
                        }
                        else -> {
                            // 普通页面：小幅位移 + 缩放，方向遵循「从哪来回哪去」。
                            val forward = direction >= 0
                            val spec = tween<IntOffset>(260, easing = FastOutSlowInEasing)
                            val sizeSpec = tween<Float>(260, easing = FastOutSlowInEasing)
                            val enter = slideInHorizontally(spec) { w -> if (forward) w / 12 else -w / 12 } +
                                scaleIn(sizeSpec, initialScale = 0.96f) +
                                fadeIn(tween(200, easing = FastOutSlowInEasing))
                            val exit = slideOutHorizontally(spec) { w -> if (forward) -w / 12 else w / 12 } +
                                scaleOut(sizeSpec, targetScale = 0.96f) +
                                fadeOut(tween(160, easing = FastOutSlowInEasing))
                            enter togetherWith exit
                        }
                    }
                },
                label = "screen",
            ) { screen ->
                Box(
                    Modifier
                        .padding(padding)
                        // 把外层已让出的 insets 标成已消费，避免子页面 Scaffold 再算一遍，
                        // 造成底部多一条、滚动区看起来「悬空」。
                        .consumeWindowInsets(padding)
                        .onGloballyPositioned { coords ->
                            contentOrigin = Offset(coords.boundsInWindow().left, coords.boundsInWindow().top)
                            contentSize = coords.size
                        },
                ) {
                    when (screen) {
                        Screen.Home -> HomeScreen(
                            onOpenCard = { go(Screen.Detail(it)) },
                            onOpenWallet = { switchTab(Screen.Wallet) },
                            onOpenSettings = { go(Screen.Settings) },
                        )
                        Screen.Settings -> SettingsScreen(onBack = { pop() })
                        Screen.About -> AboutScreen(onBack = { pop() })
                        Screen.Wallet -> WalletScreen(
                            onOpenCard = { go(Screen.Detail(it)) },
                            onGoRead = { switchTab(Screen.Home) },
                        )
                        Screen.Compose -> ComposeScreen(
                            onPick = { kind, center ->
                                cardCenter = center
                                expandCard = true
                                go(Screen.Writer(kind.name))
                            },
                            scrollState = composeScroll,
                        )
                        is Screen.Writer -> WriterScreen(
                            kind = runCatching { WriteKind.valueOf(screen.kind) }
                                .getOrDefault(WriteKind.Text),
                            onBack = { pop() },
                        )
                        Screen.Attack -> AttackHomeScreen(
                            onOpenWorkbench = { go(Screen.M1Workbench(it)) },
                            onOpenDetail = { go(Screen.Detail(it)) },
                            onGoRead = { switchTab(Screen.Home) },
                        )
                        is Screen.Detail -> DetailScreen(
                            cardId = screen.cardId,
                            onBack = { pop() },
                            onWrite = { go(Screen.Write(screen.cardId)) },
                            onTools = { go(Screen.Tools(screen.cardId)) },
                            onM1 = { go(Screen.M1Workbench(screen.cardId)) },
                            onClosed = { pop() },
                        )
                        is Screen.M1Workbench -> M1WorkbenchScreen(
                            cardId = screen.cardId,
                            onBack = { pop() },
                        )
                        is Screen.Write -> WriteScreen(
                            cardId = screen.cardId,
                            onBack = { pop() },
                        )
                        is Screen.Tools -> ToolScreen(
                            cardId = screen.cardId,
                            onBack = { pop() },
                        )
                    }
                }
            }
        }
    }
}
