package com.shlok.ezer.mcp.ui

import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.shlok.ezer.core.engine.remote.RelayGateway
import com.shlok.ezer.core.engine.remote.RelayState
import com.shlok.ezer.mcp.McpRuntime
import com.shlok.ezer.settings.RelayConfig
import com.shlok.ezer.settings.TailscaleSettings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.theme.EzerIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp

@Composable
internal fun GatewayPage(runtime: McpRuntime, onCopy: (String) -> Unit) {
    val tailscaleConfig by runtime.tailscaleSettings.config.collectAsStateWithLifecycle()
    val relayConfig by runtime.relaySettings.config.collectAsStateWithLifecycle()
    val mode = remember(tailscaleConfig, relayConfig) { runtime.remoteMode }
    if (mode == TailscaleSettings.TAILSCALE && runtime.tailscale != null)
        UseGateway(tailscaleOn = tailscaleConfig.on, onUseGateway = { runtime.setRemoteMode(TailscaleSettings.GATEWAY) })
    else GatewaySection(runtime, onCopy,
        onUseTailscale = runtime.tailscale?.let { { runtime.setRemoteMode(TailscaleSettings.TAILSCALE) } })
}

@Composable
internal fun UseGateway(tailscaleOn: Boolean, onUseGateway: () -> Unit) {
    GroupCard {
        ListRow(EzerIcons.Cloud, S.mcp.relayUseGateway, S.mcp.connectGatewayUseSub, first = true) {
            EzerButton(S.mcp.connectUse, onUseGateway, kind = ButtonKind.Tonal, size = ButtonSize.Small,
                enabled = !tailscaleOn, modifier = Modifier.testTag("remote-use-gateway"))
        }
    }
    FooterNote(if (tailscaleOn) S.mcp.connectGatewayLogoutFirst else S.mcp.relayIntro)
}

@Composable
private fun GatewaySection(runtime: McpRuntime, onCopy: (String) -> Unit, onUseTailscale: (() -> Unit)?) {
    val config by runtime.relaySettings.config.collectAsStateWithLifecycle()
    val state by runtime.relayState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<RelayFailure?>(null) }
    fun change(pairing: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true; failure = null
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { failure = relayFailure(pairing, e) }
            finally { busy = false }
        }
    }
    RelayControls(config, state, busy, failure,
        onPair = { url, code -> change(pairing = true) { runtime.pairRelay(url, code) } },
        onEnabled = { on -> change { runtime.setRelayEnabled(on) } },
        onUnpair = { change { runtime.unpairRelay() } },
        onCopyAddress = { config.gateway?.let { onCopy(RelayGateway.parse(it).newBuilder().encodedPath("/mcp").build().toString()) } },
        onCopyConfig = { change {
            runtime.relaySettings.pairing()?.let { p ->
                val token = runtime.tokenClients.newToken()
                runtime.issueToken(token, com.shlok.ezer.core.engine.remote.TokenClients.FROM_CONFIG)
                val text = McpRuntime.clientConfig(RelayGateway.parse(p.gateway).newBuilder().encodedPath("/mcp").build().toString(), token)
                withContext(Dispatchers.Main) { onCopy(text) }
            }
        } },
        onUseTailscale = onUseTailscale)
}

@Composable
internal fun RelayControls(config: RelayConfig, state: RelayState, busy: Boolean, failure: RelayFailure?,
    onPair: (String, String) -> Unit, onEnabled: (Boolean) -> Unit, onUnpair: () -> Unit,
    onCopyAddress: () -> Unit, onCopyConfig: () -> Unit,
    
    onUseTailscale: (() -> Unit)? = null) {
    var gateway by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val ask = rememberAsk()
    if (!config.paired) {
        GroupCard {
            ListRow(EzerIcons.Link, S.mcp.relayPairTitle, note = S.mcp.relayPairSub, first = true)
            InputRow(S.mcp.relayGateway, gateway, { if (!busy) gateway = it.take(2048) },
                "https://ezer.example.com", keyboard = KeyboardType.Uri, modifier = Modifier.testTag("relay-gateway"))
            InputRow(S.mcp.relayCode, code, { if (!busy) code = it.take(64) },
                S.mcp.relayCodeHint, secret = true, keyboard = KeyboardType.Password, modifier = Modifier.testTag("relay-code"))
            EzerButton(if (busy) S.mcp.relayBusy else S.mcp.relayPair, {
                onPair(gateway.trim(), code.trim()); code = ""
            }, Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).testTag("relay-pair"),
                enabled = !busy && code.trim().length in 8..64 && runCatching { RelayGateway.parse(gateway) }.isSuccess)
        }
    } else {
        val status = when {
            !config.enabled -> S.mcp.relayDisabled
            state == RelayState.Online -> S.mcp.relayOnline
            state == RelayState.Unauthorized -> S.mcp.relayUnauthorized
            state == RelayState.Incompatible -> S.mcp.relayIncompatible
            state == RelayState.Replaced -> S.mcp.relayReplaced
            state == RelayState.Offline -> S.mcp.relayOffline
            else -> S.mcp.relayConnecting
        }
        GroupCard {
            ListRow(EzerIcons.Link, S.mcp.relayEnable, status, first = true) {
                EzerSwitch(config.enabled, { on ->
                    if (on) ask(Question(S.mcp.relayAskTitle, S.mcp.relayAskBody, S.mcp.turnOnYes)) { onEnabled(true) } else onEnabled(false)
                }, Modifier.testTag("relay-enabled"), enabled = !busy)
            }
            ListRow(null, S.mcp.relayGateway, config.gateway)
            RowActions {
                EzerButton(S.mcp.relayCopyAddress, onCopyAddress, size = ButtonSize.Small, enabled = !busy)
                EzerButton(S.mcp.copyConfig, onCopyConfig, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
            }
            RowActions {
                EzerButton(S.mcp.relayUnpair, { confirm = true }, kind = ButtonKind.Text, size = ButtonSize.Small, enabled = !busy)
            }
        }
        FooterNote(S.mcp.relayClientHelp)
    }
    FooterNote(S.mcp.relayIntro)
    if (onUseTailscale != null && !config.paired) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        EzerButton(S.mcp.relayUseTailscale, onUseTailscale, kind = ButtonKind.Text, size = ButtonSize.Small,
            modifier = Modifier.testTag("remote-use-tailscale"))
    }
    if (failure != null) FooterNote(when (failure) {
        RelayFailure.PairingRejected -> S.mcp.relayPairRejected
        RelayFailure.PairingRateLimited -> S.mcp.relayPairRateLimited
        RelayFailure.Generic -> S.mcp.relayFailed
    })
    if (confirm) EzerDialog(onDismissRequest = { confirm = false },
        title = { Text(S.mcp.relayUnpair) }, text = { Text(S.mcp.relayUnpairBody) },
        confirmButton = { TextButton({ confirm = false; onUnpair() }) { Text(S.mcp.relayUnpair) } },
        dismissButton = { TextButton({ confirm = false }) { Text(S.design.cancel) } })
}
