package com.shlok.ezer.telegram.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shlok.ezer.channel.ui.ChannelDetails
import com.shlok.ezer.channel.ui.ChannelGroupMentionSection
import com.shlok.ezer.core.engine.channels.TelegramApi
import com.shlok.ezer.core.engine.channels.TelegramBotInfo
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.telegram.TelegramRuntime
import com.shlok.ezer.ui.QrCodeImage
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

@Composable
fun TelegramEntryStatus(state: ChannelConnectionState, bound: Boolean) {
    val (text, tone) = when (state) {
        ChannelConnectionState.Connected -> S.channels.telegramStatusConnected to PillTone.Ok
        ChannelConnectionState.Connecting -> S.channels.telegramStatusConnecting to PillTone.Accent
        ChannelConnectionState.Off -> S.channels.telegramStatusPaused to PillTone.Neutral
        is ChannelConnectionState.Failed -> S.channels.telegramStatusFailed to PillTone.Warn
        ChannelConnectionState.NeedsBinding -> if (bound) {
            S.channels.telegramStatusRebind to PillTone.Warn
        } else {
            S.channels.telegramStatusDisconnected to PillTone.Neutral
        }
    }
    StatusPill(text, tone)
}

private data class PairingSession(
    val token: String,
    val bot: TelegramBotInfo,
    val code: String,
) {
    val deepLink: String get() = "https://t.me/${bot.username}?start=$code"
}

@Composable
fun TelegramSettingsScreen(runtime: TelegramRuntime, onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by runtime.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors

    var account by remember { mutableStateOf(runtime.store.account()) }
    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<PairingSession?>(null) }
    var pairingJob by remember { mutableStateOf<Job?>(null) }
    var setupError by remember { mutableStateOf<String?>(null) }
    var actionBusy by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirmUnbind by remember { mutableStateOf(false) }

    val welcomeText = S.channels.telegramPairWelcome
    val invalidTokenText = S.channels.telegramTokenInvalid
    val verifyFailedText = S.channels.telegramVerifyFailed
    val pairFailedText = S.channels.telegramPairFailed
    val testMessageText = S.channels.telegramTestMessage
    val testOkText = S.channels.telegramTestOk
    val actionFailedText = S.channels.telegramActionFailed

    LaunchedEffect(state) {
        account = runtime.store.account()
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        pairingJob = null
        pairing = null
        verifying = false
        setupError = null
    }

    DisposableEffect(Unit) {
        onDispose { pairingJob?.cancel() }
    }

    fun startVerificationAndPairing() {
        if (verifying || pairingJob != null) return
        val cleaned = TelegramApi.sanitizeToken(tokenInput)
        if (!TelegramApi.isValidTokenFormat(cleaned)) {
            setupError = invalidTokenText
            return
        }
        verifying = true
        setupError = null
        actionFeedback = null
        scope.launch {
            try {
                val bot = runtime.verifyBotToken(cleaned)
                if (bot.username.isBlank()) {
                    setupError = verifyFailedText
                    verifying = false
                    return@launch
                }
                val code = runtime.generatePairCode()
                val session = PairingSession(cleaned, bot, code)
                pairing = session
                verifying = false
                pairingJob = scope.launch {
                    try {
                        val paired = runtime.awaitPairing(cleaned, bot, code, welcomeText)
                        account = paired
                        tokenInput = ""
                        pairing = null
                        pairingJob = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        setupError = e.message?.takeIf { it.isNotBlank() } ?: pairFailedText
                        pairing = null
                        pairingJob = null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setupError = e.message?.takeIf { it.isNotBlank() } ?: verifyFailedText
                verifying = false
            }
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    val bound = account != null

    PageScaffold(S.design.telegramTitle, onBack, Modifier.imePadding()) {

        val (statusTitle, statusSub, statusIcon, statusTone) = when (val s = state) {
            ChannelConnectionState.Connected -> Quad(
                S.channels.telegramStateConnected,
                account?.let { "@${it.botUsername}" }.orEmpty(),
                EzerIcons.Check,
                TileTone.Ok,
            )
            ChannelConnectionState.Connecting -> Quad(
                S.channels.telegramStateConnecting,
                S.channels.telegramStateConnectingSub,
                EzerIcons.Refresh,
                TileTone.Accent,
            )
            ChannelConnectionState.Off -> Quad(
                S.channels.telegramStatePaused,
                S.channels.telegramStatePausedSub,
                EzerIcons.Chats,
                TileTone.Neutral,
            )
            is ChannelConnectionState.Failed -> Quad(
                S.channels.telegramStateFailed,
                s.message,
                EzerIcons.Exclaim,
                TileTone.Warn,
            )
            ChannelConnectionState.NeedsBinding -> Quad(
                S.channels.telegramStateUnbound,
                "",
                EzerIcons.Chats,
                TileTone.Neutral,
            )
        }
        StateCard(statusIcon, statusTitle, statusSub, statusTone)

        val currentPairing = pairing
        if (currentPairing != null) {
            GroupLabel(S.channels.telegramPairStep2Label)
            EzerCard(Modifier.padding(bottom = 12.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StatusPill("@${currentPairing.bot.username}", PillTone.Ok)
                    Spacer(Modifier.height(12.dp))
                    QrCodeImage(
                        currentPairing.deepLink,
                        S.channels.telegramPairQrHint,
                        Modifier.size(216.dp).testTag("telegram-qr"),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        S.channels.telegramPairQrHint,
                        style = EzerType.Hint,
                        color = c.ink2,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    EzerButton(
                        S.channels.telegramOpenInTelegram,
                        onClick = { openUrl(currentPairing.deepLink) },
                        modifier = Modifier.fillMaxWidth().testTag("telegram-open-pair"),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        EzerButton(
                            S.channels.telegramCopyPairLink,
                            onClick = {
                                clipboard.setText(AnnotatedString(currentPairing.deepLink))
                                actionFeedback = S.design.diagnosticsCopied to true
                            },
                            modifier = Modifier.weight(1f),
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                        EzerButton(
                            S.design.cancel,
                            onClick = ::cancelPairing,
                            modifier = Modifier.weight(1f),
                            kind = ButtonKind.Secondary,
                            size = ButtonSize.Small,
                        )
                    }
                }
            }
        } else if (!bound) {
            GroupLabel(S.channels.telegramSetupGuideLabel)
            GroupCard {
                val openBotFather = {
                    clipboard.setText(AnnotatedString("/newbot"))
                    openUrl("https://t.me/BotFather")
                }
                ListRow(
                    EzerIcons.Plus,
                    S.channels.telegramStep1Title,
                    subtitle = S.channels.telegramStep1Sub,
                    first = true,
                    onClick = openBotFather,
                ) {
                    EzerButton(
                        S.channels.telegramOpenBotfather,
                        onClick = openBotFather,
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("telegram-open-botfather"),
                    )
                }
                ListRow(
                    EzerIcons.Key,
                    S.channels.telegramStep2Title,
                    subtitle = S.channels.telegramStep2Sub,
                )
            }

            GroupLabel(S.channels.telegramTokenLabel)
            GroupCard {
                InputRow(
                    label = S.channels.telegramBotToken,
                    value = tokenInput,
                    onChange = { tokenInput = it; setupError = null },
                    placeholder = "123456789:ABCdef...",
                    first = true,
                    secret = !showToken,
                    keyboard = KeyboardType.Ascii,
                    modifier = Modifier.testTag("telegram-token-input"),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = {
                            clipboard.getText()?.text?.let { pasted ->
                                tokenInput = pasted.trim()
                                setupError = null
                            }
                        }) { Text(S.channels.telegramPaste) }
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(if (showToken) S.design.hide else S.design.show)
                        }
                    }
                }
            }

            setupError?.let { FooterNote(it, Modifier.testTag("telegram-setup-error"), color = c.bad) }

            EzerButton(
                if (verifying) S.channels.telegramVerifying else S.channels.telegramVerifyAndPair,
                onClick = ::startVerificationAndPairing,
                modifier = Modifier.fillMaxWidth().testTag("telegram-verify-pair"),
                enabled = !verifying && tokenInput.isNotBlank(),
            )
        } else {
            val boundAccount = account!!
            GroupLabel(S.channels.telegramConnection)
            GroupCard {
                val receiving = state !is ChannelConnectionState.Off && state !is ChannelConnectionState.NeedsBinding
                ListRow(
                    EzerIcons.Message,
                    S.channels.telegramReceive,
                    first = true,
                ) {
                    EzerSwitch(
                        receiving,
                        { target ->
                            actionBusy = true
                            actionFeedback = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    actionFeedback = actionFailedText to false
                                } finally {
                                    actionBusy = false
                                }
                            }
                        },
                        Modifier.testTag("telegram-enabled"), enabled = !actionBusy,
                    )
                }
                ListRow(EzerIcons.Hash, S.channels.telegramBotLabel) {
                    RowValue("@${boundAccount.botUsername}")
                }
                ListRow(EzerIcons.Person, S.channels.telegramOwnerLabel) {
                    val ownerText = boundAccount.ownerUsername?.let { "@$it" }
                        ?: boundAccount.ownerDisplayName
                        ?: boundAccount.ownerUserId.toString()
                    RowValue(ownerText)
                }
                Hairline(start = 16.dp)
                RowActions(Modifier.padding(top = 12.dp)) {
                    EzerButton(
                        S.channels.telegramTestSend,
                        onClick = {
                            if (actionBusy) return@EzerButton
                            actionBusy = true
                            actionFeedback = null
                            scope.launch {
                                try {
                                    runtime.sendTestMessage(testMessageText)
                                    actionFeedback = testOkText to true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    actionFeedback = (e.message ?: actionFailedText) to false
                                } finally {
                                    actionBusy = false
                                }
                            }
                        },
                        size = ButtonSize.Small,
                        kind = ButtonKind.Tonal,
                        enabled = !actionBusy,
                        modifier = Modifier.testTag("telegram-test-send"),
                    )
                    EzerButton(
                        S.channels.telegramOpenBotChat,
                        onClick = { openUrl("https://t.me/${boundAccount.botUsername}") },
                        size = ButtonSize.Small,
                        kind = ButtonKind.Tonal,
                    )
                }
            }

            TextButton(
                onClick = { confirmUnbind = true },
                modifier = Modifier.fillMaxWidth().testTag("telegram-unbind"),
                enabled = !actionBusy,
            ) {
                Text(S.channels.telegramUnbind, color = c.bad)
            }

            val groupPolicy by runtime.groupPolicy.collectAsStateWithLifecycle()
            ChannelGroupMentionSection(
                policy = groupPolicy,
                onPolicyChange = { next ->
                    scope.launch { withContext(Dispatchers.IO) { runtime.setGroupPolicy(next) } }
                },
                setupSteps = listOf(
                    S.channels.telegramGroupStep1Title to S.channels.telegramGroupStep1Sub,
                    S.channels.telegramGroupStep2Title to S.channels.telegramGroupStep2Sub,
                    S.channels.telegramGroupStep3Title to S.channels.telegramGroupStep3Sub,
                ),
                enabled = !actionBusy,
            )
        }

        actionFeedback?.let { (msg, ok) ->
            FooterNote(msg, color = if (ok) c.ok else c.bad)
        }

        val supported = S.channels.telegramSupported
        ChannelDetails(
            listOf(
                S.channels.telegramSetupGuideNote,
                S.channels.telegramTokenPrivacyNote,
                S.channels.telegramFooter,
                S.channels.telegramGroupAdminAlt,
            ),
            S.channels.telegramCapabilities,
            listOf(
                S.channels.telegramCapText, S.channels.telegramCapImages, S.channels.telegramCapLongReplies, S.channels.telegramCapPhone,
            ).map { it to supported },
        )
    }

    if (confirmUnbind) {
        EzerDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(S.channels.telegramUnbindTitle) },
            text = { Text(S.channels.telegramUnbindConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = false
                    if (actionBusy) return@TextButton
                    actionBusy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                            account = null
                            actionFeedback = null
                        } finally {
                            actionBusy = false
                        }
                    }
                }) { Text(S.channels.telegramUnbind, color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(S.design.cancel) }
            },
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
