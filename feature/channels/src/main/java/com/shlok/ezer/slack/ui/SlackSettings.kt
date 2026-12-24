package com.shlok.ezer.slack.ui

import android.content.Intent
import com.shlok.ezer.core.run.ChannelPairing
import com.shlok.ezer.ui.components.EzerTextField
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.channel.ui.ChannelDetails
import com.shlok.ezer.channel.ui.ChannelGroupMentionSection
import com.shlok.ezer.core.cap.slack.SlackApi
import com.shlok.ezer.core.cap.slack.SlackAuthException
import com.shlok.ezer.core.cap.slack.SlackBotIdentity
import com.shlok.ezer.core.cap.slack.SlackSocketDisabledException
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.slack.SlackPairingSession
import com.shlok.ezer.slack.SlackRuntime
import com.shlok.ezer.ui.QrCodeImage
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

@Composable
fun SlackEntryStatus(runtime: SlackRuntime): String {
    val account by runtime.account.collectAsStateWithLifecycle()
    val state by runtime.state.collectAsStateWithLifecycle()
    val current = state
    return when {
        account == null -> S.channels.slackEntryUnbound
        current is ChannelConnectionState.NeedsBinding -> S.channels.slackEntryAuthFailed
        !account!!.enabled -> S.channels.slackEntryPaused
        current is ChannelConnectionState.Connected -> S.channels.slackEntryConnected
        current is ChannelConnectionState.Failed && current.message == SlackRuntime.SOCKET_DISABLED ->
            S.channels.slackEntrySocketDisabled
        current is ChannelConnectionState.Failed -> S.channels.slackEntryNetworkError
        else -> S.channels.slackEntryReconnecting
    }
}

@Composable
fun SlackSettingsScreen(
    runtime: SlackRuntime,
    onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val account by runtime.account.collectAsStateWithLifecycle()
    val state by runtime.state.collectAsStateWithLifecycle()

    var rawBotToken by rememberSaveable { mutableStateOf("") }
    var rawAppToken by rememberSaveable { mutableStateOf("") }
    var showBotToken by rememberSaveable { mutableStateOf(false) }
    var showAppToken by rememberSaveable { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifyError by remember { mutableStateOf<String?>(null) }
    var verifiedBot by remember { mutableStateOf<SlackBotIdentity?>(null) }
    var pairing by remember { mutableStateOf<SlackPairingSession?>(null) }
    var pairingError by remember { mutableStateOf<String?>(null) }
    var confirmUnbind by remember { mutableStateOf(false) }
    var sendingTest by remember { mutableStateOf(false) }

    val resources = androidx.compose.ui.platform.LocalResources.current
    val confirmedMsg = S.channels.slackPairConfirmedReply

    LaunchedEffect(pairing, verifiedBot) {
        val currentPairing = pairing ?: return@LaunchedEffect
        val bot = verifiedBot ?: return@LaunchedEffect
        pairingError = null
        try {
            runtime.awaitPairing(rawBotToken, rawAppToken, bot, currentPairing.code, confirmedMsg)
            pairing = null
            verifiedBot = null
            rawBotToken = ""
            rawAppToken = ""
            context.showNotice(S.channels.slackPairSuccess)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SlackAuthException) {
            pairing = null
            pairingError = S.channels.slackErrorInvalidTokens
        } catch (_: SlackSocketDisabledException) {
            pairing = null
            pairingError = S.channels.slackErrorSocketDisabled
        } catch (e: Exception) {
            pairing = null
            pairingError = e.message ?: S.channels.slackErrorPairingFailed
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pairing = null
            verifiedBot = null
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            context.showNotice(S.channels.slackOpenLinkFailed)
        }
    }

    PageScaffold(
        title = S.design.slackTitle,
        onBack = {
            pairing = null
            verifiedBot = null
            onBack()
        },
    ) {

        val bound = account
        if (bound == null) {
            if (verifiedBot == null || pairing == null) {
                GroupLabel(S.channels.slackStep1Title)
                GroupCard {
                    val copyManifest = {
                        clipboard.setText(AnnotatedString(SlackApi.appManifestJson()))
                        context.showNotice(S.channels.slackManifestCopied)
                    }
                    ListRow(
                        icon = EzerIcons.Copy,
                        title = S.channels.slackStep1Item1Title,
                        first = true,
                        onClick = copyManifest,
                    ) {
                        EzerButton(
                            S.design.chatCopy,
                            onClick = copyManifest,
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.External,
                        title = S.channels.slackStep1Item2Title,
                        subtitle = S.channels.slackStep1Item2Sub,
                        onClick = { openUrl(SlackApi.APPS_PORTAL_URL) },
                    ) {
                        EzerButton(
                            S.channels.slackOpenShort,
                            onClick = { openUrl(SlackApi.APPS_PORTAL_URL) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Key,
                        title = S.channels.slackStep1Item3Title,
                        subtitle = S.channels.slackStep1Item3Sub,
                    )
                }

                GroupLabel(S.channels.slackTokensLabel)
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EzerTextField(
                            value = rawBotToken,
                            onValueChange = {
                                rawBotToken = it
                                verifyError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(S.channels.slackBotTokenLabel) },
                            placeholder = { Text(S.channels.slackBotTokenPlaceholder) },
                            singleLine = true,
                            visualTransformation = if (showBotToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawBotToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(S.channels.slackPaste) }
                                    TextButton(onClick = { showBotToken = !showBotToken }) {
                                        Text(if (showBotToken) S.design.hide else S.design.show)
                                    }
                                }
                            },
                        )
                        EzerTextField(
                            value = rawAppToken,
                            onValueChange = {
                                rawAppToken = it
                                verifyError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(S.channels.slackAppTokenLabel) },
                            placeholder = { Text(S.channels.slackAppTokenPlaceholder) },
                            singleLine = true,
                            visualTransformation = if (showAppToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawAppToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(S.channels.slackPaste) }
                                    TextButton(onClick = { showAppToken = !showAppToken }) {
                                        Text(if (showAppToken) S.design.hide else S.design.show)
                                    }
                                }
                            },
                        )
                        verifyError?.let { err ->
                            Text(err, style = EzerType.Caption, color = c.bad)
                        }
                        pairingError?.let { err ->
                            Text(err, style = EzerType.Caption, color = c.bad)
                        }
                        EzerButton(
                            text = (if (verifying) S.channels.slackVerifying else S.channels.slackVerifyTokens),
                            enabled = !verifying && rawBotToken.isNotBlank() && rawAppToken.isNotBlank(),
                            onClick = {
                                val bot = SlackApi.sanitizeToken(rawBotToken)
                                val app = SlackApi.sanitizeToken(rawAppToken)
                                if (!SlackApi.isValidBotTokenFormat(bot)) {
                                    verifyError = S.channels.slackErrorBotTokenFormat
                                    return@EzerButton
                                }
                                if (!SlackApi.isValidAppTokenFormat(app)) {
                                    verifyError = S.channels.slackErrorAppTokenFormat
                                    return@EzerButton
                                }
                                verifying = true
                                verifyError = null
                                pairingError = null
                                scope.launch {
                                    try {
                                        val identity = runtime.verifyTokens(bot, app)
                                        verifiedBot = identity
                                        pairing = runtime.generatePairingSession(identity)
                                    } catch (_: SlackAuthException) {
                                        verifyError = S.channels.slackErrorInvalidTokens
                                    } catch (e: Exception) {
                                        verifyError = e.message ?: S.channels.slackErrorVerifyFailed
                                    } finally {
                                        verifying = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                val bot = verifiedBot!!
                val session = pairing!!
                GroupLabel(S.channels.slackStep2Title)
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            S.channels.slackBotVerified(bot = bot.user.ifBlank { "Ezer" }, workspace = bot.team),
                            style = EzerType.Body,
                            color = c.ink,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QrCodeImage(
                            content = session.dmUrl,
                            description = S.channels.slackQrDesc,
                            modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth(0.55f),
                        )
                        Text(
                            ChannelPairing.command(session.code),
                            style = EzerType.Title.copy(fontFamily = FontFamily.Monospace),
                            color = c.ink,
                        )
                    }
                    Hairline(start = 16.dp)
                    val copyPair = {
                        clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                        context.showNotice(S.channels.slackCodeCopied)
                    }
                    ListRow(
                        icon = EzerIcons.Copy,
                        title = S.channels.slackPairStep1Title,
                        subtitle = ChannelPairing.command(session.code),
                        first = true,
                        onClick = copyPair,
                    ) {
                        EzerButton(
                            S.design.chatCopy,
                            onClick = copyPair,
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Message,
                        title = S.channels.slackPairStep2Title,
                        subtitle = S.channels.slackPairStep2Sub,
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            openUrl(session.dmUrl)
                        },
                    ) {
                        EzerButton(
                            S.channels.slackOpenDmShort,
                            onClick = {
                                clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                                openUrl(session.dmUrl)
                            },
                            kind = ButtonKind.Primary,
                            size = ButtonSize.Small,
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                S.channels.slackWaitingPair,
                                style = EzerType.Caption,
                                color = c.ink3,
                            )
                        }
                        TextButton(
                            onClick = {
                                pairing = null
                                verifiedBot = null
                            },
                        ) {
                            Text(S.channels.slackChangeTokens)
                        }
                    }
                }
            }
        } else {
            val current = state
            val socketDisabled = current is ChannelConnectionState.Failed && current.message == SlackRuntime.SOCKET_DISABLED
            val (statusTitle, statusBody, statusTone) = when {
                current is ChannelConnectionState.Connected -> Triple(
                    S.channels.slackStatusConnected,
                    S.channels.slackStatusConnectedDetail(workspace = bound.teamName.ifBlank { bound.teamId }),
                    TileTone.Ok,
                )
                current is ChannelConnectionState.NeedsBinding -> Triple(
                    S.channels.slackStatusAuthFailed,
                    S.channels.slackErrorInvalidTokens,
                    TileTone.Bad,
                )
                current is ChannelConnectionState.Off -> Triple(
                    S.channels.slackStatusPaused,
                    S.channels.slackStatusPausedDetail,
                    TileTone.Neutral,
                )
                socketDisabled -> Triple(
                    S.channels.slackStatusSocketDisabled,
                    S.channels.slackErrorSocketDisabled,
                    TileTone.Bad,
                )
                current is ChannelConnectionState.Failed -> Triple(
                    S.channels.slackStatusNetworkError,
                    S.channels.slackStatusNetworkErrorDetail,
                    TileTone.Warn,
                )
                else -> Triple(
                    S.channels.slackStatusConnecting,
                    S.channels.slackStatusConnectingDetail,
                    TileTone.Accent,
                )
            }

            StateCard(
                icon = if (current is ChannelConnectionState.Connected) EzerIcons.Check else EzerIcons.Exclaim,
                title = statusTitle,
                subtitle = statusBody,
                tone = statusTone,
            )

            if (socketDisabled || current is ChannelConnectionState.NeedsBinding) {
                EzerButton(S.channels.slackOpenPortal, { openUrl(SlackApi.APPS_PORTAL_URL) }, Modifier.fillMaxWidth().padding(bottom = 12.dp), kind = ButtonKind.Secondary)
            }

            GroupLabel(S.channels.slackAccountSection)
            GroupCard {
                ListRow(
                    icon = EzerIcons.Spark,
                    title = S.channels.slackWorkspaceLabel,
                    detail = bound.teamName.ifBlank { bound.teamId },
                    first = true,
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = S.channels.slackOwnerLabel,
                    detail = bound.ownerUserId,
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = S.channels.slackReceiveTitle,
                    onClick = {
                        val target = !bound.enabled
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                        }
                    },
                ) {
                    EzerSwitch(
                        checked = bound.enabled,
                        onCheckedChange = { target ->
                            scope.launch {
                                withContext(Dispatchers.IO) { runtime.setEnabled(target) }
                            }
                        },
                    )
                }
            }

            GroupLabel(S.channels.slackActionsSection)
            GroupCard {
                ListRow(
                    icon = EzerIcons.Message,
                    title = (if (sendingTest) S.channels.slackSendingTest else S.channels.slackSendTest),
                    first = true,
                    onClick = if (!sendingTest && bound.enabled) ({
                        sendingTest = true
                        val testText = S.channels.slackTestMessage
                        scope.launch {
                            try {
                                runtime.sendTestMessage(testText)
                                context.showNotice(S.channels.slackTestSent)
                            } catch (e: Exception) {
                                context.showNotice(e.message ?: S.channels.slackTestFailed)
                            } finally {
                                sendingTest = false
                            }
                        }
                    }) else null,
                )
                ListRow(
                    icon = EzerIcons.Refresh,
                    title = S.channels.slackOpenBotDm,
                    onClick = { openUrl(SlackApi.dmDeepLink(bound.teamId, bound.botUserId)) },
                )
                ListRow(
                    icon = EzerIcons.Exclaim,
                    title = S.channels.slackUnbind,
                    titleColor = c.bad,
                    onClick = { confirmUnbind = true },
                )
            }

            val groupPolicy by runtime.groupPolicy.collectAsStateWithLifecycle()
            ChannelGroupMentionSection(
                policy = groupPolicy,
                onPolicyChange = { next ->
                    scope.launch { withContext(Dispatchers.IO) { runtime.setGroupPolicy(next) } }
                },
                setupSteps = listOf(
                    S.channels.slackGroupStep1Title to S.channels.slackGroupStep1Sub,
                    S.channels.slackGroupStep2Title to S.channels.slackGroupStep2Sub,
                    S.channels.slackGroupStep3Title to S.channels.slackGroupStep3Sub,
                ),
            )
        }

        val supported = S.channels.slackSupported
        ChannelDetails(
            listOf(S.channels.slackFooter, S.channels.slackGroupOldApp),
            S.channels.slackCapabilitiesTitle,
            listOf(S.channels.slackCapText, S.channels.slackCapImages, S.channels.slackCapLongReplies, S.channels.slackCapPhone).map { it to supported },
        )
    }

    if (confirmUnbind) {
        EzerDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(S.channels.slackUnbind) },
            text = { Text(S.channels.slackUnbindConfirm) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnbind = false
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                        }
                    },
                ) { Text(S.channels.slackUnbind, color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(S.design.cancel) }
            },
        )
    }
}
