package com.shlok.ezer.mcp.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.ConfirmDialog
import com.shlok.ezer.ui.components.Question
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.chat.ChatTitleFormat
import com.shlok.ezer.core.engine.remote.OAuthClientInfo
import com.shlok.ezer.core.engine.remote.RelayState
import com.shlok.ezer.core.engine.remote.RemoteTransport
import com.shlok.ezer.core.engine.remote.TokenClientInfo
import com.shlok.ezer.core.engine.remote.TokenClients
import com.shlok.ezer.core.engine.remote.TokenKind
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.i18n.conversationTime
import com.shlok.ezer.core.engine.remote.TailscaleNode
import com.shlok.ezer.mcp.McpRuntime
import com.shlok.ezer.mcp.McpServerState
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

internal enum class ConnectPage { Home, Remote, Ai, Conversations, Add, Other, Gateway, Cli }

internal data class ConnectAiUi(
    val server: McpServerState,
    val usb: Boolean,
    val wifi: Boolean,
    val port: Int,
    val addresses: List<String> = emptyList(),
    
    val token: String? = null,
    
    val tailscaleMode: Boolean = true,
    
    val tailscaleOn: Boolean = false,
    val tailscale: TailscaleNode.State = TailscaleNode.State.Off,
    val relayPaired: Boolean = false,
    val relayEnabled: Boolean = false,
    val relayState: RelayState = RelayState.Off,
    
    val publicBase: String? = null,
    
    val clients: List<OAuthClientInfo> = emptyList(),
    
    val tokenClients: List<TokenClientInfo> = emptyList(),
    val code: String = "",
    
    val conversations: Int = 0,
    
    val conversationList: List<ConversationSummary> = emptyList(),
    
    val selected: String? = null,
    
    val prompt: String = "",
) {
    
    val ais: List<ConnectedAi> get() = (clients.map {
        ConnectedAi("oauth:${it.id}", it.name, RemoteTransport.Relay, ConnectHow.Code, it.host.takeIf { h -> h.isNotEmpty() }, it.approvedAt, it.lastUsedAt)
    } + tokenClients.map {
        val how = when (it.kind) {
            TokenKind.Usb -> ConnectHow.Usb
            TokenKind.Shared -> ConnectHow.Shared
            TokenKind.Own -> when (it.source) {
                TokenClients.FROM_HEADER -> ConnectHow.Header
                TokenClients.FROM_CONFIG -> ConnectHow.Config
                TokenClients.FROM_CLI -> ConnectHow.Cli
                else -> ConnectHow.Message
            }
        }
        ConnectedAi("token:${it.id}", it.name, it.via, how, null, it.firstAt, it.lastAt)
    }).sortedByDescending { it.lastAt ?: it.firstAt }
    val aiCount: Int get() = clients.size + tokenClients.size
    
    val selectedAi: ConnectedAi? get() = selected?.let { k -> ais.firstOrNull { it.key == k } }
    val remoteOn: Boolean get() = if (tailscaleMode) tailscaleOn else relayPaired && relayEnabled
    val remoteReady: Boolean get() = remoteOn && (if (tailscaleMode) tailscale is TailscaleNode.State.Ready else relayState == RelayState.Online)
    
    val remoteMcp: String? get() = publicBase?.takeIf { remoteReady }?.let { it.trimEnd('/') + "/mcp" }
    val local: Boolean get() = usb || wifi
    private val localFailure: String? get() = (server as? McpServerState.Failed)?.message?.takeIf { local }
    
    val localMcp: String? get() = when {
        wifi -> addresses.firstOrNull()?.let { McpRuntime.url(it, port) }
        usb -> McpRuntime.url("127.0.0.1", port)
        else -> null
    }
    
    val configUrl: String? get() = remoteMcp ?: if (wifi) addresses.firstOrNull()?.let { McpRuntime.url(it, port) } else null
    
    val setupMessageHasAddress: Boolean get() = remoteMcp != null

    
    val hero: ConnectHero get() {
        val ts = tailscale
        return when {
            remoteReady -> ConnectHero.Ready(remoteMcp!!, (ts as? TailscaleNode.State.Ready)?.user.takeIf { tailscaleMode })
            remoteOn && tailscaleMode -> when (ts) {
                is TailscaleNode.State.Login -> ConnectHero.Login(ts.url)
                is TailscaleNode.State.Funnel -> ConnectHero.Funnel(ts.user, ts.url)
                is TailscaleNode.State.Failed -> ConnectHero.TailscaleFailed
                else -> ConnectHero.Starting
            }
            remoteOn -> ConnectHero.Gateway(relayState)
            localFailure != null -> ConnectHero.LocalFailed(localFailure!!)
            local -> ConnectHero.Local(localMcp.takeIf { server is McpServerState.Listening })
            else -> ConnectHero.Off
        }
    }
}

internal enum class ConnectHow { Code, Message, Header, Config, Cli, Shared, Usb }

internal data class ConnectedAi(
    val key: String, val name: String, val via: RemoteTransport, val how: ConnectHow, val host: String?,
    val firstAt: Long, val lastAt: Long?,
) {
    
    val removable: Boolean get() = how != ConnectHow.Usb
}

internal sealed interface ConnectHero {
    
    data class Ready(val address: String, val user: String?) : ConnectHero
    data object Starting : ConnectHero
    data class Login(val url: String) : ConnectHero
    data class Funnel(val user: String, val url: String) : ConnectHero
    data object TailscaleFailed : ConnectHero
    
    data class Gateway(val state: RelayState) : ConnectHero
    
    data class Local(val address: String?) : ConnectHero
    data class LocalFailed(val message: String) : ConnectHero
    data object Off : ConnectHero
}

internal class ConnectActions(
    val go: (ConnectPage) -> Unit = {},
    val home: () -> Unit = {},
    val copy: (String) -> Unit = {},
    val openUrl: (String) -> Unit = {},
    val startTailscale: () -> Unit = {},
    val cancelTailscale: () -> Unit = {},
    val logoutTailscale: () -> Unit = {},
    val usb: (Boolean) -> Unit = {},
    val wifi: (Boolean) -> Unit = {},
    val fixPort: () -> Unit = {},
    val copyConfig: () -> Unit = {},
    
    val issue: (String) -> Unit = {},
    val newCode: () -> Unit = {},
    val openAi: (String) -> Unit = {},
    
    val removeAi: (String) -> Unit = {},
    val openConversation: ((String) -> Unit)? = null,
    val openDocs: () -> Unit = {},
)

@Composable
internal fun ConnectPage.title(): String = (when (this) {
    ConnectPage.Home -> S.design.mcpTitle
    ConnectPage.Remote -> S.mcp.relayRow
    ConnectPage.Ai -> S.mcp.connectAis
    ConnectPage.Conversations -> S.mcp.externalTitle
    ConnectPage.Add -> S.mcp.connectAdd
    ConnectPage.Other -> S.mcp.connectOther
    ConnectPage.Gateway -> S.mcp.connectGateway
    ConnectPage.Cli -> S.mcp.connectCli
})

@Composable
internal fun ColumnScope.ConnectHome(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false, now: Long = System.currentTimeMillis()) {
    Hero(ui, a, busy)
    val ais = ui.ais
    val setup = ui.hero.let { it is ConnectHero.Off || it is ConnectHero.Login || it is ConnectHero.Funnel || it is ConnectHero.Starting }
    if (!setup || ais.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GroupCard {
            ListRow(EzerIcons.Plus, S.mcp.connectAdd, S.mcp.connectAddSub, first = true,
                onClick = { a.go(ConnectPage.Add) }, modifier = Modifier.testTag("connect-add")) { RowChevron() }
        }
        if (ais.isNotEmpty() || ui.conversations > 0) {
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(EzerIcons.ListChecks, S.mcp.externalTitle, first = true,
                    onClick = { a.go(ConnectPage.Conversations) }, modifier = Modifier.testTag("external-conversations-open")) {
                    if (ui.conversations > 0) RowValue(S.mcp.externalCount(count = ui.conversations))
                    RowChevron()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GroupLabel(S.mcp.connectAis)
        GroupCard(Modifier.testTag("connect-ais")) {
            if (ais.isEmpty()) ListRow(null, S.mcp.connectAisEmpty, first = true)
            ais.forEachIndexed { i, ai ->
                val time = ai.lastAt?.let { S.mcp.relayWebUsed(time = ago(it, now)) }
                    ?: S.mcp.relayWebApproved(time = ago(ai.firstAt, now))
                ListRow(null, aiLabel(ai), time, first = i == 0, titleMaxLines = 1, titleTag = viaTag(ai.via),
                    onClick = { a.openAi(ai.key) }, modifier = Modifier.testTag("connect-ai-$i")) { RowChevron() }
            }
        }
        if (ais.isNotEmpty()) FooterNote(S.mcp.connectAisFoot)
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(EzerIcons.Link, S.mcp.connectOther, S.mcp.connectOtherSub, first = true,
            onClick = { a.go(ConnectPage.Other) }, modifier = Modifier.testTag("connect-other")) { RowChevron() }
    }
}

@Composable
private fun ago(t: Long, now: Long): String =
    if (now - t < DateUtils.MINUTE_IN_MILLIS) S.mcp.connectJustNow
    else DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun viaTag(via: RemoteTransport): String = when (via) {
    RemoteTransport.Relay -> S.mcp.connectTagRemote
    RemoteTransport.Network -> "Wi-Fi"
    RemoteTransport.Usb -> "USB"
}

@Composable
internal fun aiLabel(ai: ConnectedAi): String = when {
    ai.how == ConnectHow.Code -> ai.name
    ai.name.isEmpty() -> S.mcp.connectUnnamed
    else -> clientLabel(ai.name)
}

@Composable
private fun Hero(ui: ConnectAiUi, a: ConnectActions, busy: Boolean) {
    val h = ui.hero
    val open = if (ui.tailscaleMode) a.startTailscale else ({ a.go(ConnectPage.Gateway) })
    GroupCard(Modifier.testTag("connect-hero")) {
        when (h) {
            is ConnectHero.Ready -> ListRow(EzerIcons.Globe, S.mcp.relayRow, first = true, tone = TileTone.Ok,
                onClick = { a.go(if (ui.tailscaleMode) ConnectPage.Remote else ConnectPage.Gateway) },
                modifier = Modifier.testTag("connect-remote")) {
                RowValue(S.mcp.connectReadyValue, ValueTone.Ok)
                RowChevron()
            }
            is ConnectHero.Login -> {
                ListRow(EzerIcons.Globe, S.mcp.tsLoginTitle, first = true, tone = TileTone.Warn)
                HeroBody(S.mcp.tsLoginSub) {
                    EzerButton(S.mcp.tsLogin, { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-login"))
                    Cancel(busy, a.cancelTailscale)
                }
            }
            is ConnectHero.Funnel -> {
                ListRow(EzerIcons.Globe, S.mcp.tsFunnelPending, first = true, tone = TileTone.Warn)
                HeroBody(S.mcp.tsFunnelBody(account = h.user)) {
                    if (h.url.isNotEmpty()) EzerButton(S.mcp.tsFunnel, { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-funnel"))
                    Cancel(busy, a.cancelTailscale)
                }
            }
            ConnectHero.Starting -> {
                ListRow(EzerIcons.Globe, S.mcp.tsStarting, first = true)
                HeroBody { Cancel(busy, a.cancelTailscale) }
            }
            ConnectHero.TailscaleFailed -> {
                ListRow(EzerIcons.Globe, S.mcp.tsFailed, S.mcp.connectDownBody, first = true, tone = TileTone.Bad,
                    onClick = { a.go(ConnectPage.Remote) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.Gateway -> {
                ListRow(EzerIcons.Globe, relayStatus(h.state), first = true,
                    tone = if (h.state in setOf(RelayState.Unauthorized, RelayState.Incompatible, RelayState.Replaced)) TileTone.Bad else TileTone.Neutral,
                    onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.LocalFailed -> {
                ListRow(EzerIcons.Exclaim, S.mcp.failed(message = h.message), first = true, tone = TileTone.Bad) {
                    Pill(S.mcp.changePort, a.fixPort, "connect-fix-port")
                }
            }
            is ConnectHero.Local -> ListRow(EzerIcons.Usb, if (h.address == null) S.mcp.starting else S.mcp.connectLocalTitle,
                S.mcp.connectLocalHint, first = true) {
                Pill(S.mcp.connectGoOpen, open, "connect-open-remote", enabled = !busy)
            }
            ConnectHero.Off -> {
                ListRow(EzerIcons.Globe, S.mcp.connectIntroTitle, first = true)
                HeroBody(if (ui.tailscaleMode) S.mcp.connectIntroBody else S.mcp.connectIntroBodyGateway) {
                    if (ui.tailscaleMode) EzerButton(S.mcp.tsLoginTitle, a.startTailscale,
                        Modifier.fillMaxWidth().testTag("ts-start"), enabled = !busy)
                    else EzerButton(S.mcp.connectSetupRemote, { a.go(ConnectPage.Gateway) },
                        Modifier.fillMaxWidth().testTag("connect-setup-gateway"))
                }
            }
        }
    }
}

private fun relayStatus(state: RelayState): String = when (state) {
    RelayState.Online -> S.mcp.relayOnline
    RelayState.Unauthorized -> S.mcp.relayUnauthorized
    RelayState.Incompatible -> S.mcp.relayIncompatible
    RelayState.Replaced -> S.mcp.relayReplaced
    RelayState.Offline -> S.mcp.relayOffline
    else -> S.mcp.relayConnecting
}

@Composable
private fun HeroBody(text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (text != null) Text(text, style = EzerType.Body, color = EzerTheme.colors.ink2)
        content()
    }
}

@Composable
private fun Cancel(busy: Boolean, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        EzerButton(S.mcp.tsCancel, onCancel, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy,
            modifier = Modifier.testTag("ts-cancel"))
    }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit, tag: String? = null, enabled: Boolean = true) {
    EzerButton(text, onClick, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = enabled,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
}

@Composable
private fun Danger(text: String, onClick: () -> Unit, tag: String? = null) {
    Text(text, (if (tag != null) Modifier.testTag(tag) else Modifier).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 6.dp), style = EzerType.Body, color = EzerTheme.colors.bad)
}

@Composable
private fun ValueRow(title: String?, value: String, copy: (String) -> Unit, shown: String = value, tag: String? = null,
                     copyTag: String? = tag?.let { "$it-action" }, enabled: Boolean = true, more: @Composable () -> Unit = {}) {
    val c = EzerTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = EzerTheme.rowInset, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (title != null) Text(title, style = EzerType.Body, color = c.ink)
            Text(shown, if (tag != null) Modifier.testTag(tag) else Modifier, style = EzerType.Hint, color = c.ink2,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(S.mcp.copy, { copy(value) }, copyTag, enabled)
            more()
        }
    }
}

@Composable
private fun StepRow(n: String?, title: String, first: Boolean = false, value: (@Composable () -> Unit)? = null, action: @Composable () -> Unit) {
    val c = EzerTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (n != null) 48.dp else 16.dp).height(0.5.dp).background(c.hair))
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = EzerTheme.rowInset, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n != null) Box(Modifier.padding(end = 12.dp).size(20.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Text(n, style = EzerType.Micro.copy(fontWeight = FontWeight.SemiBold), color = c.ink2)
            }
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = EzerType.Body, color = c.ink)
                value?.invoke()
            }
            action()
        }
    }
}

@Composable
private fun Mono(text: String, tag: String? = null) {
    Text(text, if (tag != null) Modifier.testTag(tag) else Modifier, style = EzerType.Hint, color = EzerTheme.colors.ink2,
        fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private fun masked(token: String) = token.take(6) + "…" + token.takeLast(4)

@Composable
internal fun ColumnScope.ConnectRemote(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false) {
    var confirm by remember { mutableStateOf(false) }
    val ts = ui.tailscale
    GroupCard {
        when (ts) {
            is TailscaleNode.State.Ready -> {
                ListRow(EzerIcons.Globe, S.mcp.tsReadyTitle, S.mcp.tsReadySub(account = ts.user), first = true, tone = TileTone.Ok)
                ListRow(null, S.mcp.connectMcpAddress) { Mono("${ts.url}/mcp", "ts-address") }
            }
            is TailscaleNode.State.Failed -> ListRow(EzerIcons.Globe, S.mcp.tsFailed, first = true, tone = TileTone.Bad)
            is TailscaleNode.State.Funnel -> ListRow(EzerIcons.Globe, S.mcp.tsWaitFunnel(account = ts.user), first = true, tone = TileTone.Warn)
            else -> ListRow(EzerIcons.Globe, S.mcp.tsStarting, first = true)
        }
    }
    if (ui.tailscaleOn) {
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(null, S.mcp.tsLogout, first = true, titleColor = EzerTheme.colors.bad,
                onClick = if (busy) null else ({ confirm = true }), modifier = Modifier.testTag("ts-logout"))
        }
        FooterNote(S.mcp.tsLogoutSub)
    }
    if (confirm) EzerDialog(onDismissRequest = { confirm = false },
        title = { Text(S.mcp.tsLogout) }, text = { Text(S.mcp.tsLogoutBody) },
        confirmButton = { TextButton({ confirm = false; a.logoutTailscale() }) { Text(S.mcp.tsLogout) } },
        dismissButton = { TextButton({ confirm = false }) { Text(S.design.cancel) } })
}

@Composable
internal fun ColumnScope.ConnectAiDetail(ui: ConnectAiUi, a: ConnectActions, now: Long = System.currentTimeMillis()) {
    val context = LocalContext.current
    val ai = ui.selectedAi ?: run { ListRow(null, S.mcp.connectAiGone, first = true); return }
    var confirm by remember { mutableStateOf(false) }
    val date = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH) }
    GroupCard(Modifier.testTag("connect-ai-info")) {
        ListRow(null, S.mcp.connectAiVia, first = true) { RowValue(when (ai.via) {
            RemoteTransport.Usb -> S.mcp.connectViaUsb
            RemoteTransport.Network -> S.mcp.connectViaWifi
            RemoteTransport.Relay -> S.mcp.connectViaRemote
        }) }
        ListRow(null, S.mcp.connectAiHow) { RowValue(when (ai.how) {
            ConnectHow.Code -> S.mcp.connectHowCode
            ConnectHow.Message -> S.mcp.connectHowMessage
            ConnectHow.Header -> S.mcp.connectHowHeader
            ConnectHow.Config -> S.mcp.connectHowConfig
            ConnectHow.Cli -> S.mcp.connectHowCli
            ConnectHow.Shared -> S.mcp.connectHowShared
            ConnectHow.Usb -> S.mcp.connectHowUsb
        }) }
        ai.host?.let { ListRow(null, S.mcp.connectAiFrom) { RowValue(it) } }
        ListRow(null, S.mcp.connectAiFirst) { RowValue(date(ai.firstAt)) }
        ai.lastAt?.let { ListRow(null, S.mcp.connectAiLast) {
            RowValue(ago(it, now))
        } }
    }
    val mine = ui.conversationList.filter { it.belongsTo(ai) }
    Spacer(Modifier.height(8.dp))
    GroupLabel(S.mcp.connectAiConvs)
    GroupCard(Modifier.testTag("connect-ai-convs")) {
        if (mine.isEmpty()) ListRow(null, S.mcp.connectAiNoConvs, first = true)
        mine.forEachIndexed { i, c ->
            ListRow(null, ChatTitleFormat.plainTitle(c.title), c.updatedAt.takeIf { it != 0L }?.let { conversationTime(it, now) },
                first = i == 0, titleMaxLines = 1, onClick = a.openConversation?.let { open -> { open(c.id) } },
                modifier = Modifier.testTag("connect-ai-conv-$i"))
        }
    }
    Spacer(Modifier.height(12.dp))
    if (ai.removable) {
        val sharing = if (ai.how == ConnectHow.Shared) ui.ais.filter { it.how == ConnectHow.Shared && it.key != ai.key } else emptyList()
        val label = aiLabel(ai)
        GroupCard {
            ListRow(null, S.mcp.connectAiRemove(app = label), first = true, titleColor = EzerTheme.colors.bad,
                onClick = { confirm = true }, modifier = Modifier.testTag("connect-ai-remove"))
        }
        FooterNote(S.mcp.connectRemoveFoot)
        if (confirm) {
            val others = sharing.map { aiLabel(it) }.joinToString(S.mcp.connectListSep)
            ConfirmDialog(
                Question(S.mcp.connectAiRemoveTitle(app = label), if (sharing.isEmpty()) S.mcp.connectAiRemoveBody else S.mcp.connectSharedBody(others = others), S.mcp.relayWebRemove),
                onConfirm = { confirm = false; a.removeAi(ai.key) }, onDismiss = { confirm = false },
            )
        }
    } else FooterNote(S.mcp.connectUsbUnplug)
}

private fun ConversationSummary.belongsTo(ai: ConnectedAi): Boolean {
    val v = via?.takeIf { it.isNotBlank() }
    if (v == null) return ai.name == "ezer-cli" && origin == ConversationSummary.Origin.Computer
    return if (ai.how == ConnectHow.Code) v == ai.name else ai.name.isNotEmpty() && TokenClients.normalize(v) == ai.name
}

@Composable
private fun clientLabel(raw: String): String = when (raw.lowercase()) {
    "ezer-cli" -> S.mcp.connectClientCli
    "claude-code" -> "Claude Code"
    "codex", "codex-mcp-client" -> "Codex"
    "cursor", "cursor-vscode" -> "Cursor"
    else -> raw
}

@Composable
internal fun ColumnScope.ConnectAdd(ui: ConnectAiUi, a: ConnectActions) {
    val c = EzerTheme.colors
    Text(S.mcp.connectAddIntro, Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 2.dp, bottom = 12.dp),
        style = EzerType.Hint, color = c.ink2)
    val mcp = ui.remoteMcp
    Way(EzerIcons.Key, S.mcp.connectWayHeader, "connect-way-config") {
        val url = ui.configUrl
        val token = ui.token
        if (url != null && token != null) {
            StepRow(null, S.mcp.connectStepServerUrl, first = true, value = { Mono(url) }) {
                Pill(S.mcp.copy, { a.copy(url) }, "connect-server-url-action")
            }
            StepRow(null, S.mcp.connectStepHeaderName, value = { Mono(HEADER) }) {
                Pill(S.mcp.copy, { a.copy(HEADER) }, "connect-header-name-action")
            }
            StepRow(null, S.mcp.connectStepHeaderValue, value = { Mono("Bearer " + masked(token)) }) {
                Pill(S.mcp.copy, { a.copy("Bearer $token"); a.issue(TokenClients.FROM_HEADER) }, "connect-header-value-action")
            }
            OrSeparator(S.mcp.connectOrConfig)
            ListRow(null, S.mcp.connectWayConfigField, S.mcp.connectConfigHasAll, first = true) {
                Pill(S.mcp.copy, a.copyConfig, "connect-copy-config-action")
            }
        } else NeedRemote(a)
    }
    WayOr()
    Way(EzerIcons.Link, S.mcp.connectWayUrl, "connect-way-url") {
        if (mcp != null) {
            StepRow(null, S.mcp.connectStepUrl, first = true, value = { Mono(mcp, "connect-web-address") }) {
                Pill(S.mcp.copy, { a.copy(mcp) }, "connect-web-address-action")
            }
            StepRow(null, S.mcp.connectStepCode, value = {
                Text(ui.code.chunked(3).joinToString(" "), Modifier.testTag("relay-web-code"),
                    style = EzerType.Heading.copy(letterSpacing = 3.sp), color = c.ink)
            }) { Pill(S.mcp.relayWebNewCode, a.newCode, "relay-web-code-action") }
        } else NeedRemote(a)
    }
    WayOr()
    Way(EzerIcons.Message, S.mcp.connectWayText, "connect-way-text") {
        StepRow(null, S.mcp.connectStepMessage, first = true, value = {
            Text(if (ui.setupMessageHasAddress) S.mcp.connectTextHasToken else S.mcp.connectTextTokenOnly,
                style = EzerType.Hint, color = c.ink3)
        }) { Pill(S.mcp.copy, { a.copy(ui.prompt); a.issue(TokenClients.FROM_MESSAGE) }, "computer-copy-ai-action") }
    }
}

@Composable
private fun WayOr() {
    Text(S.mcp.connectOr, Modifier.fillMaxWidth().padding(bottom = 8.dp), style = EzerType.Hint,
        color = EzerTheme.colors.ink3, textAlign = TextAlign.Center)
}

private const val HEADER = "Authorization"

@Composable
private fun OrSeparator(text: String) {
    val c = EzerTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).background(c.fill))
    Row(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
        Text(text, Modifier.padding(horizontal = 10.dp), style = EzerType.Hint, color = c.ink3)
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
    }
}

@Composable
private fun NeedRemote(a: ConnectActions) {
    StepRow("!", S.mcp.connectNeedRemote, first = true) { Pill(S.mcp.connectGoOpen, a.home) }
}

@Composable
private fun Way(icon: ImageVector, title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val c = EzerTheme.colors
    GroupCard(Modifier.testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 15.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = c.ink2)
            Text(title, Modifier.padding(start = 10.dp), style = EzerType.BodyStrong, color = c.ink)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        content()
    }
}

@Composable
internal fun ColumnScope.ConnectOther(ui: ConnectAiUi, a: ConnectActions) {
    val ask = rememberAsk()
    GroupLabel(S.mcp.connectNearGroup)
    GroupCard(note = if (ui.wifi) S.mcp.wifiFoot else null) {
        ListRow(EzerIcons.Usb, S.mcp.usbTitle, S.mcp.usbSub, first = true) { EzerSwitch(ui.usb, a.usb, Modifier.testTag("mcp-usb")) }
        ListRow(EzerIcons.Wifi, S.mcp.networkTitle, S.mcp.wifiSub) { EzerSwitch(ui.wifi, { on ->
                if (on) ask(Question(S.mcp.wifiAskTitle, S.mcp.wifiAskBody, S.mcp.turnOnYes)) { a.wifi(true) } else a.wifi(false)
            }, Modifier.testTag("mcp-enabled")) }
        (ui.server as? McpServerState.Failed)?.takeIf { ui.local }?.let { f ->
            ListRow(EzerIcons.Exclaim, S.mcp.failed(message = f.message), tone = TileTone.Bad) {
                Pill(S.mcp.changePort, a.fixPort)
            }
        }
        if (ui.wifi) {
            if (ui.addresses.isEmpty()) ListRow(EzerIcons.Link, S.mcp.noAddress)
            ui.addresses.forEach { address ->
                ValueRow(S.mcp.connectLocalAddress, "http://$address:${ui.port}", a.copy, tag = "computer-address")
            }
        }
    }
    GroupLabel(S.mcp.connectFarGroup)
    GroupCard {
        ListRow(EzerIcons.Cloud, S.mcp.connectGateway, S.mcp.connectGatewaySub, first = true,
            onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-gateway")) {
            if (!ui.tailscaleMode && ui.relayPaired) RowValue(S.mcp.connectInUse)
            RowChevron()
        }
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(EzerIcons.Terminal, S.mcp.connectCli, S.mcp.connectCliSub, first = true,
            onClick = { a.go(ConnectPage.Cli) }, modifier = Modifier.testTag("connect-cli")) { RowChevron() }
    }
}

@Composable
internal fun ColumnScope.ConnectCli(ui: ConnectAiUi, a: ConnectActions) {
    GroupCard {
        ValueRow(S.mcp.token, ui.token.orEmpty(), { a.copy(it); a.issue(TokenClients.FROM_CLI) },
            shown = ui.token?.let(::masked) ?: "…", copyTag = "connect-cli-token", enabled = ui.token != null)
        ListRow(null, S.mcp.connectCliDocs, onClick = a.openDocs,
            modifier = Modifier.testTag("computer-manual")) { RowChevron() }
    }
    FooterNote(S.mcp.connectCliBody)
}
