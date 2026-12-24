package com.shlok.ezer.mcp.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.mcp.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.chat.ChatTitleFormat
import com.shlok.ezer.core.remote.OAuthClientInfo
import com.shlok.ezer.core.remote.RelayState
import com.shlok.ezer.core.remote.RemoteTransport
import com.shlok.ezer.core.remote.TokenClientInfo
import com.shlok.ezer.core.remote.TokenClients
import com.shlok.ezer.core.remote.TokenKind
import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.i18n.conversationTime
import com.shlok.ezer.core.remote.TailscaleNode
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
internal fun ConnectPage.title(): String = stringResource(when (this) {
    ConnectPage.Home -> DesignR.string.mcp_title
    ConnectPage.Remote -> R.string.mcp_relay_row
    ConnectPage.Ai -> R.string.connect_ais
    ConnectPage.Conversations -> R.string.mcp_external_title
    ConnectPage.Add -> R.string.connect_add
    ConnectPage.Other -> R.string.connect_other
    ConnectPage.Gateway -> R.string.connect_gateway
    ConnectPage.Cli -> R.string.connect_cli
})

@Composable
internal fun ColumnScope.ConnectHome(ui: ConnectAiUi, a: ConnectActions, busy: Boolean = false, now: Long = System.currentTimeMillis()) {
    Hero(ui, a, busy)
    val ais = ui.ais
    val setup = ui.hero.let { it is ConnectHero.Off || it is ConnectHero.Login || it is ConnectHero.Funnel || it is ConnectHero.Starting }
    if (!setup || ais.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        GroupCard {
            ListRow(EzerIcons.Plus, stringResource(R.string.connect_add), stringResource(R.string.connect_add_sub), first = true,
                onClick = { a.go(ConnectPage.Add) }, modifier = Modifier.testTag("connect-add")) { RowChevron() }
        }
        if (ais.isNotEmpty() || ui.conversations > 0) {
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(EzerIcons.ListChecks, stringResource(R.string.mcp_external_title), first = true,
                    onClick = { a.go(ConnectPage.Conversations) }, modifier = Modifier.testTag("external-conversations-open")) {
                    if (ui.conversations > 0) RowValue(stringResource(R.string.mcp_external_count, ui.conversations))
                    RowChevron()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GroupLabel(stringResource(R.string.connect_ais))
        GroupCard(Modifier.testTag("connect-ais")) {
            if (ais.isEmpty()) ListRow(null, stringResource(R.string.connect_ais_empty), first = true)
            ais.forEachIndexed { i, ai ->
                val time = ai.lastAt?.let { stringResource(R.string.relay_web_used, ago(it, now)) }
                    ?: stringResource(R.string.relay_web_approved, ago(ai.firstAt, now))
                ListRow(null, aiLabel(ai), time, first = i == 0, titleMaxLines = 1, titleTag = viaTag(ai.via),
                    onClick = { a.openAi(ai.key) }, modifier = Modifier.testTag("connect-ai-$i")) { RowChevron() }
            }
        }
        if (ais.isNotEmpty()) FooterNote(stringResource(R.string.connect_ais_foot))
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(EzerIcons.Link, stringResource(R.string.connect_other), stringResource(R.string.connect_other_sub), first = true,
            onClick = { a.go(ConnectPage.Other) }, modifier = Modifier.testTag("connect-other")) { RowChevron() }
    }
}

@Composable
private fun ago(t: Long, now: Long): String =
    if (now - t < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.connect_just_now)
    else DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
private fun viaTag(via: RemoteTransport): String = when (via) {
    RemoteTransport.Relay -> stringResource(R.string.connect_tag_remote)
    RemoteTransport.Network -> "Wi-Fi"
    RemoteTransport.Usb -> "USB"
}

@Composable
internal fun aiLabel(ai: ConnectedAi): String = when {
    ai.how == ConnectHow.Code -> ai.name
    ai.name.isEmpty() -> stringResource(R.string.connect_unnamed)
    else -> clientLabel(ai.name)
}

@Composable
private fun Hero(ui: ConnectAiUi, a: ConnectActions, busy: Boolean) {
    val h = ui.hero
    val open = if (ui.tailscaleMode) a.startTailscale else ({ a.go(ConnectPage.Gateway) })
    GroupCard(Modifier.testTag("connect-hero")) {
        when (h) {
            is ConnectHero.Ready -> ListRow(EzerIcons.Globe, stringResource(R.string.mcp_relay_row), first = true, tone = TileTone.Ok,
                onClick = { a.go(if (ui.tailscaleMode) ConnectPage.Remote else ConnectPage.Gateway) },
                modifier = Modifier.testTag("connect-remote")) {
                RowValue(stringResource(R.string.connect_ready_value), ValueTone.Ok)
                RowChevron()
            }
            is ConnectHero.Login -> {
                ListRow(EzerIcons.Globe, stringResource(R.string.ts_login_title), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_login_sub)) {
                    EzerButton(stringResource(R.string.ts_login), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-login"))
                    Cancel(busy, a.cancelTailscale)
                }
            }
            is ConnectHero.Funnel -> {
                ListRow(EzerIcons.Globe, stringResource(R.string.ts_funnel_pending), first = true, tone = TileTone.Warn)
                HeroBody(stringResource(R.string.ts_funnel_body, h.user)) {
                    if (h.url.isNotEmpty()) EzerButton(stringResource(R.string.ts_funnel), { a.openUrl(h.url) }, Modifier.fillMaxWidth().testTag("ts-funnel"))
                }
            }
            ConnectHero.Starting -> {
                ListRow(EzerIcons.Globe, stringResource(R.string.ts_starting), first = true)
                HeroBody { Cancel(busy, a.cancelTailscale) }
            }
            ConnectHero.TailscaleFailed -> {
                ListRow(EzerIcons.Globe, stringResource(R.string.ts_failed), stringResource(R.string.connect_down_body), first = true, tone = TileTone.Bad,
                    onClick = { a.go(ConnectPage.Remote) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.Gateway -> {
                ListRow(EzerIcons.Globe, stringResource(relayStatus(h.state)), first = true,
                    tone = if (h.state == RelayState.Unauthorized || h.state == RelayState.Incompatible) TileTone.Bad else TileTone.Neutral,
                    onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-remote")) { RowChevron() }
            }
            is ConnectHero.LocalFailed -> {
                ListRow(EzerIcons.Exclaim, stringResource(R.string.mcp_failed, h.message), first = true, tone = TileTone.Bad) {
                    Pill(stringResource(R.string.mcp_change_port), a.fixPort, "connect-fix-port")
                }
            }
            is ConnectHero.Local -> ListRow(EzerIcons.Usb, stringResource(if (h.address == null) R.string.mcp_starting else R.string.connect_local_title),
                stringResource(R.string.connect_local_hint), first = true) {
                Pill(stringResource(R.string.connect_go_open), open, "connect-open-remote", enabled = !busy)
            }
            ConnectHero.Off -> {
                ListRow(EzerIcons.Globe, stringResource(R.string.connect_intro_title), first = true)
                HeroBody(stringResource(if (ui.tailscaleMode) R.string.connect_intro_body else R.string.connect_intro_body_gateway)) {
                    if (ui.tailscaleMode) EzerButton(stringResource(R.string.ts_login_title), a.startTailscale,
                        Modifier.fillMaxWidth().testTag("ts-start"), enabled = !busy)
                    else EzerButton(stringResource(R.string.connect_setup_remote), { a.go(ConnectPage.Gateway) },
                        Modifier.fillMaxWidth().testTag("connect-setup-gateway"))
                }
            }
        }
    }
}

private fun relayStatus(state: RelayState): Int = when (state) {
    RelayState.Online -> R.string.relay_online
    RelayState.Unauthorized -> R.string.relay_unauthorized
    RelayState.Incompatible -> R.string.relay_incompatible
    RelayState.Offline -> R.string.relay_offline
    else -> R.string.relay_connecting
}

@Composable
private fun HeroBody(text: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (text != null) Text(text, style = EzerType.Body, color = EzerTheme.colors.ink2)
        content()
    }
}

@Composable
private fun Cancel(busy: Boolean, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        EzerButton(stringResource(R.string.ts_cancel), onCancel, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy,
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
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (title != null) Text(title, style = EzerType.Body, color = c.ink)
            Text(shown, if (tag != null) Modifier.testTag(tag) else Modifier, style = EzerType.Hint, color = c.ink2,
                fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.mcp_copy), { copy(value) }, copyTag, enabled)
            more()
        }
    }
}

@Composable
private fun StepRow(n: String?, title: String, first: Boolean = false, value: (@Composable () -> Unit)? = null, action: @Composable () -> Unit) {
    val c = EzerTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (n != null) 48.dp else 16.dp).height(0.5.dp).background(c.hair))
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n != null) Box(Modifier.padding(end = 12.dp).size(20.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Text(n, style = EzerType.Hint.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = c.ink2)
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
                ListRow(EzerIcons.Globe, stringResource(R.string.ts_ready_title), stringResource(R.string.ts_ready_sub, ts.user), first = true, tone = TileTone.Ok)
                ListRow(null, stringResource(R.string.connect_mcp_address)) { Mono("${ts.url}/mcp", "ts-address") }
            }
            is TailscaleNode.State.Failed -> ListRow(EzerIcons.Globe, stringResource(R.string.ts_failed), first = true, tone = TileTone.Bad)
            is TailscaleNode.State.Funnel -> ListRow(EzerIcons.Globe, stringResource(R.string.ts_wait_funnel, ts.user), first = true, tone = TileTone.Warn)
            else -> ListRow(EzerIcons.Globe, stringResource(R.string.ts_starting), first = true)
        }
    }
    if (ui.tailscaleOn) {
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(null, stringResource(R.string.ts_logout), first = true, titleColor = EzerTheme.colors.bad,
                onClick = if (busy) null else ({ confirm = true }), modifier = Modifier.testTag("ts-logout"))
        }
        FooterNote(stringResource(R.string.ts_logout_sub))
    }
    if (confirm) EzerDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.ts_logout)) }, text = { Text(stringResource(R.string.ts_logout_body)) },
        confirmButton = { TextButton({ confirm = false; a.logoutTailscale() }) { Text(stringResource(R.string.ts_logout)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(DesignR.string.cancel)) } })
}

@Composable
internal fun ColumnScope.ConnectAiDetail(ui: ConnectAiUi, a: ConnectActions, now: Long = System.currentTimeMillis()) {
    val context = LocalContext.current
    val ai = ui.selectedAi ?: run { ListRow(null, stringResource(R.string.connect_ai_gone), first = true); return }
    var confirm by remember { mutableStateOf(false) }
    val date = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH) }
    GroupCard(Modifier.testTag("connect-ai-info")) {
        ListRow(null, stringResource(R.string.connect_ai_via), first = true) { RowValue(stringResource(when (ai.via) {
            RemoteTransport.Usb -> R.string.connect_via_usb
            RemoteTransport.Network -> R.string.connect_via_wifi
            RemoteTransport.Relay -> R.string.connect_via_remote
        })) }
        ListRow(null, stringResource(R.string.connect_ai_how)) { RowValue(stringResource(when (ai.how) {
            ConnectHow.Code -> R.string.connect_how_code
            ConnectHow.Message -> R.string.connect_how_message
            ConnectHow.Header -> R.string.connect_how_header
            ConnectHow.Config -> R.string.connect_how_config
            ConnectHow.Cli -> R.string.connect_how_cli
            ConnectHow.Shared -> R.string.connect_how_shared
            ConnectHow.Usb -> R.string.connect_how_usb
        })) }
        ai.host?.let { ListRow(null, stringResource(R.string.connect_ai_from)) { RowValue(it) } }
        ListRow(null, stringResource(R.string.connect_ai_first)) { RowValue(date(ai.firstAt)) }
        ai.lastAt?.let { ListRow(null, stringResource(R.string.connect_ai_last)) {
            RowValue(ago(it, now))
        } }
    }
    val mine = ui.conversationList.filter { it.belongsTo(ai) }
    Spacer(Modifier.height(8.dp))
    GroupLabel(stringResource(R.string.connect_ai_convs))
    GroupCard(Modifier.testTag("connect-ai-convs")) {
        if (mine.isEmpty()) ListRow(null, stringResource(R.string.connect_ai_no_convs), first = true)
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
            ListRow(null, stringResource(R.string.connect_ai_remove, label), first = true, titleColor = EzerTheme.colors.bad,
                onClick = { if (sharing.isEmpty()) a.removeAi(ai.key) else confirm = true }, modifier = Modifier.testTag("connect-ai-remove"))
        }
        FooterNote(stringResource(R.string.connect_remove_foot))
        if (confirm) {
            val others = sharing.map { aiLabel(it) }.joinToString(stringResource(R.string.connect_list_sep))
            EzerDialog(onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.connect_ai_remove, label)) },
                text = { Text(stringResource(R.string.connect_shared_body, others)) },
                confirmButton = { TextButton({ confirm = false; a.removeAi(ai.key) }) { Text(stringResource(R.string.relay_web_remove)) } },
                dismissButton = { TextButton({ confirm = false }) { Text(stringResource(DesignR.string.cancel)) } })
        }
    } else FooterNote(stringResource(R.string.connect_usb_unplug))
}

private fun ConversationSummary.belongsTo(ai: ConnectedAi): Boolean {
    val v = via?.takeIf { it.isNotBlank() }
    if (v == null) return ai.name == "ezer-cli" && origin == ConversationSummary.Origin.Computer
    return if (ai.how == ConnectHow.Code) v == ai.name else ai.name.isNotEmpty() && TokenClients.normalize(v) == ai.name
}

@Composable
private fun clientLabel(raw: String): String = when (raw.lowercase()) {
    "ezer-cli" -> stringResource(R.string.connect_client_cli)
    "claude-code" -> "Claude Code"
    "codex", "codex-mcp-client" -> "Codex"
    "cursor", "cursor-vscode" -> "Cursor"
    else -> raw
}

@Composable
internal fun ColumnScope.ConnectAdd(ui: ConnectAiUi, a: ConnectActions) {
    val c = EzerTheme.colors
    Text(stringResource(R.string.connect_add_intro), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
        style = EzerType.Hint, color = c.ink2)
    val mcp = ui.remoteMcp
    Way(EzerIcons.Key, stringResource(R.string.connect_way_header), "connect-way-config") {
        val url = ui.configUrl
        val token = ui.token
        if (url != null && token != null) {
            StepRow(null, stringResource(R.string.connect_step_server_url), first = true, value = { Mono(url) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(url) }, "connect-server-url-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_name), value = { Mono(HEADER) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(HEADER) }, "connect-header-name-action")
            }
            StepRow(null, stringResource(R.string.connect_step_header_value), value = { Mono("Bearer " + masked(token)) }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy("Bearer $token"); a.issue(TokenClients.FROM_HEADER) }, "connect-header-value-action")
            }
            OrSeparator(stringResource(R.string.connect_or_config))
            ListRow(null, stringResource(R.string.connect_way_config_field), stringResource(R.string.connect_config_has_all), first = true) {
                Pill(stringResource(R.string.mcp_copy), a.copyConfig, "connect-copy-config-action")
            }
        } else NeedRemote(a)
    }
    WayOr()
    Way(EzerIcons.Link, stringResource(R.string.connect_way_url), "connect-way-url") {
        if (mcp != null) {
            StepRow(null, stringResource(R.string.connect_step_url), first = true, value = { Mono(mcp, "connect-web-address") }) {
                Pill(stringResource(R.string.mcp_copy), { a.copy(mcp) }, "connect-web-address-action")
            }
            StepRow(null, stringResource(R.string.connect_step_code), value = {
                Text(ui.code.chunked(3).joinToString(" "), Modifier.testTag("relay-web-code"),
                    style = EzerType.Title.copy(fontSize = 20.sp, letterSpacing = 3.sp), color = c.ink)
            }) { Pill(stringResource(R.string.relay_web_new_code), a.newCode, "relay-web-code-action") }
        } else NeedRemote(a)
    }
    WayOr()
    Way(EzerIcons.Message, stringResource(R.string.connect_way_text), "connect-way-text") {
        StepRow(null, stringResource(R.string.connect_step_message), first = true, value = {
            Text(stringResource(if (ui.setupMessageHasAddress) R.string.connect_text_has_token else R.string.connect_text_token_only),
                style = EzerType.Hint, color = c.ink3)
        }) { Pill(stringResource(R.string.mcp_copy), { a.copy(ui.prompt); a.issue(TokenClients.FROM_MESSAGE) }, "computer-copy-ai-action") }
    }
}

@Composable
private fun WayOr() {
    Text(stringResource(R.string.connect_or), Modifier.fillMaxWidth().padding(bottom = 8.dp), style = EzerType.Hint,
        color = EzerTheme.colors.ink3, textAlign = TextAlign.Center)
}

private const val HEADER = "Authorization"

@Composable
private fun OrSeparator(text: String) {
    val c = EzerTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).background(c.fill))
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
        Text(text, Modifier.padding(horizontal = 10.dp), style = EzerType.Hint, color = c.ink3)
        Box(Modifier.weight(1f).height(0.5.dp).background(c.hair))
    }
}

@Composable
private fun NeedRemote(a: ConnectActions) {
    StepRow("!", stringResource(R.string.connect_need_remote), first = true) { Pill(stringResource(R.string.connect_go_open), a.home) }
}

@Composable
private fun Way(icon: ImageVector, title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    val c = EzerTheme.colors
    GroupCard(Modifier.testTag(tag)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 15.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = c.ink2)
            Text(title, Modifier.padding(start = 10.dp), style = EzerType.BodyStrong, color = c.ink)
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        content()
    }
}

@Composable
internal fun ColumnScope.ConnectOther(ui: ConnectAiUi, a: ConnectActions) {
    GroupLabel(stringResource(R.string.connect_near_group))
    GroupCard(note = if (ui.wifi) stringResource(R.string.mcp_wifi_foot) else null) {
        ListRow(EzerIcons.Usb, stringResource(R.string.mcp_usb_title), stringResource(R.string.mcp_usb_sub), first = true,
            onClick = { a.usb(!ui.usb) }) { EzerSwitch(ui.usb, a.usb, Modifier.testTag("mcp-usb")) }
        ListRow(EzerIcons.Wifi, stringResource(R.string.mcp_network_title), stringResource(R.string.mcp_wifi_sub),
            onClick = { a.wifi(!ui.wifi) }) { EzerSwitch(ui.wifi, a.wifi, Modifier.testTag("mcp-enabled")) }
        (ui.server as? McpServerState.Failed)?.takeIf { ui.local }?.let { f ->
            ListRow(EzerIcons.Exclaim, stringResource(R.string.mcp_failed, f.message), tone = TileTone.Bad) {
                Pill(stringResource(R.string.mcp_change_port), a.fixPort)
            }
        }
        if (ui.wifi) {
            if (ui.addresses.isEmpty()) ListRow(EzerIcons.Link, stringResource(R.string.mcp_no_address))
            ui.addresses.forEach { address ->
                ValueRow(stringResource(R.string.connect_local_address), "http://$address:${ui.port}", a.copy, tag = "computer-address")
            }
        }
    }
    GroupLabel(stringResource(R.string.connect_far_group))
    GroupCard {
        ListRow(EzerIcons.Cloud, stringResource(R.string.connect_gateway), stringResource(R.string.connect_gateway_sub), first = true,
            onClick = { a.go(ConnectPage.Gateway) }, modifier = Modifier.testTag("connect-gateway")) {
            if (!ui.tailscaleMode && ui.relayPaired) RowValue(stringResource(R.string.connect_in_use))
            RowChevron()
        }
    }
    Spacer(Modifier.height(12.dp))
    GroupCard {
        ListRow(EzerIcons.Terminal, stringResource(R.string.connect_cli), stringResource(R.string.connect_cli_sub), first = true,
            onClick = { a.go(ConnectPage.Cli) }, modifier = Modifier.testTag("connect-cli")) { RowChevron() }
    }
}

@Composable
internal fun ColumnScope.ConnectCli(ui: ConnectAiUi, a: ConnectActions) {
    GroupCard {
        ValueRow(stringResource(R.string.mcp_token), ui.token.orEmpty(), { a.copy(it); a.issue(TokenClients.FROM_CLI) },
            shown = ui.token?.let(::masked) ?: "…", copyTag = "connect-cli-token", enabled = ui.token != null)
        ListRow(null, stringResource(R.string.connect_cli_docs), onClick = a.openDocs,
            modifier = Modifier.testTag("computer-manual")) { RowChevron() }
    }
    FooterNote(stringResource(R.string.connect_cli_body))
}
