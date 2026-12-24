package com.shlok.ezer.discord.ui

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
import com.shlok.ezer.core.cap.discord.DiscordApi
import com.shlok.ezer.core.cap.discord.DiscordAuthException
import com.shlok.ezer.core.cap.discord.DiscordBotIdentity
import com.shlok.ezer.channel.ChannelConnectionState
import com.shlok.ezer.discord.DiscordPairingSession
import com.shlok.ezer.discord.DiscordRuntime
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
fun DiscordEntryStatus(runtime: DiscordRuntime): String {
    val account by runtime.account.collectAsStateWithLifecycle()
    val state by runtime.state.collectAsStateWithLifecycle()
    return when {
        account == null -> S.channels.discordEntryUnbound
        state is ChannelConnectionState.NeedsBinding -> S.channels.discordEntryAuthFailed
        !account!!.enabled -> S.channels.discordEntryPaused
        state is ChannelConnectionState.Connected -> S.channels.discordEntryConnected
        state is ChannelConnectionState.Failed -> S.channels.discordEntryNetworkError
        else -> S.channels.discordEntryReconnecting
    }
}

@Composable
fun DiscordSettingsScreen(
    runtime: DiscordRuntime,
    onBack: () -> Unit,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val account by runtime.account.collectAsStateWithLifecycle()
    val state by runtime.state.collectAsStateWithLifecycle()

    var rawToken by rememberSaveable { mutableStateOf("") }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifyError by remember { mutableStateOf<String?>(null) }
    var verifiedBot by remember { mutableStateOf<DiscordBotIdentity?>(null) }
    var pairing by remember { mutableStateOf<DiscordPairingSession?>(null) }
    var pairingError by remember { mutableStateOf<String?>(null) }
    var confirmUnbind by remember { mutableStateOf(false) }
    var sendingTest by remember { mutableStateOf(false) }

    val resources = androidx.compose.ui.platform.LocalResources.current
    val confirmedMsg = S.channels.discordPairConfirmedReply

    LaunchedEffect(pairing, verifiedBot) {
        val currentPairing = pairing ?: return@LaunchedEffect
        val bot = verifiedBot ?: return@LaunchedEffect
        pairingError = null
        try {
            runtime.awaitPairing(rawToken, bot, currentPairing.code, confirmedMsg)
            pairing = null
            verifiedBot = null
            rawToken = ""
            context.showNotice(S.channels.discordPairSuccess)
        } catch (e: CancellationException) {
            throw e
        } catch (_: DiscordAuthException) {
            pairing = null
            pairingError = S.channels.discordErrorInvalidToken
        } catch (e: Exception) {
            pairing = null
            pairingError = e.message ?: S.channels.discordErrorPairingFailed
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
            context.showNotice(S.channels.discordOpenLinkFailed)
        }
    }

    PageScaffold(
        title = S.design.discordTitle,
        onBack = {
            pairing = null
            verifiedBot = null
            onBack()
        },
    ) {

        val bound = account
        if (bound == null) {
            if (verifiedBot == null || pairing == null) {
                GroupLabel(S.channels.discordStep1Title)
                GroupCard {
                    ListRow(
                        icon = EzerIcons.Plus,
                        title = S.channels.discordStep1Item1Title,
                        subtitle = S.channels.discordStep1Item1Sub,
                        first = true,
                        onClick = { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) },
                    ) {
                        EzerButton(
                            S.channels.discordOpenShort,
                            onClick = { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Key,
                        title = S.channels.discordStep1Item3Title,
                        subtitle = S.channels.discordStep1Item3Sub,
                    )
                }

                GroupLabel(S.channels.discordTokenLabel)
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EzerTextField(
                            value = rawToken,
                            onValueChange = {
                                rawToken = it
                                verifyError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(S.channels.discordTokenLabel) },
                            placeholder = { Text(S.channels.discordTokenPlaceholder) },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(S.channels.discordPaste) }
                                    TextButton(onClick = { showToken = !showToken }) {
                                        Text(if (showToken) S.design.hide else S.design.show)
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
                            text = (if (verifying) S.channels.discordVerifying else S.channels.discordVerifyToken),
                            enabled = !verifying && rawToken.isNotBlank(),
                            onClick = {
                                val cleaned = DiscordApi.sanitizeToken(rawToken)
                                if (!DiscordApi.isValidTokenFormat(cleaned)) {
                                    verifyError = S.channels.discordErrorTokenFormat
                                    return@EzerButton
                                }
                                verifying = true
                                verifyError = null
                                pairingError = null
                                scope.launch {
                                    try {
                                        val identity = runtime.verifyBotToken(cleaned)
                                        verifiedBot = identity
                                        pairing = runtime.generatePairingSession(identity)
                                    } catch (_: DiscordAuthException) {
                                        verifyError = S.channels.discordErrorInvalidToken
                                    } catch (e: Exception) {
                                        verifyError = e.message ?: S.channels.discordErrorVerifyFailed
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
                GroupLabel(S.channels.discordStep2Title)
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            S.channels.discordBotVerified(bot = bot.user.displayLabel()),
                            style = EzerType.Body,
                            color = c.ink,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QrCodeImage(
                            content = session.inviteUrl,
                            description = S.channels.discordQrDesc,
                            modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth(0.55f),
                        )
                        Text(
                            ChannelPairing.command(session.code),
                            style = EzerType.Title.copy(fontFamily = FontFamily.Monospace),
                            color = c.ink,
                        )
                    }
                    Hairline(start = 16.dp)
                    ListRow(
                        icon = EzerIcons.Plus,
                        title = S.channels.discordPairStep1Title,
                        subtitle = S.channels.discordPairStep1Sub,
                        first = true,
                        onClick = { openUrl(session.inviteUrl) },
                    ) {
                        EzerButton(
                            S.channels.discordAddBotShort,
                            onClick = { openUrl(session.inviteUrl) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Copy,
                        title = S.channels.discordPairStep2Title,
                        subtitle = ChannelPairing.command(session.code),
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            context.showNotice(S.channels.discordCodeCopied)
                        },
                    ) {
                        EzerButton(
                            S.design.chatCopy,
                            onClick = {
                                clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                                context.showNotice(S.channels.discordCodeCopied)
                            },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Message,
                        title = S.channels.discordPairStep3Title,
                        subtitle = S.channels.discordPairStep3Sub,
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            openUrl(session.dmUrl)
                        },
                    ) {
                        EzerButton(
                            S.channels.discordOpenDmShort,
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
                                S.channels.discordWaitingPair,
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
                            Text(S.channels.discordChangeToken)
                        }
                    }
                }
            }
        } else {
            val (statusTitle, statusBody, statusTone) = when (state) {
                is ChannelConnectionState.Connected -> Triple(
                    S.channels.discordStatusConnected,
                    S.channels.discordStatusConnectedDetail(bot = bound.botDisplayName.ifBlank { "@${bound.botUsername}" }),
                    TileTone.Ok,
                )
                is ChannelConnectionState.NeedsBinding -> Triple(
                    S.channels.discordStatusAuthFailed,
                    S.channels.discordErrorInvalidToken,
                    TileTone.Bad,
                )
                is ChannelConnectionState.Off -> Triple(
                    S.channels.discordStatusPaused,
                    S.channels.discordStatusPausedDetail,
                    TileTone.Neutral,
                )
                is ChannelConnectionState.Failed -> Triple(
                    S.channels.discordStatusNetworkError,
                    S.channels.discordStatusNetworkErrorDetail,
                    TileTone.Warn,
                )
                else -> Triple(
                    S.channels.discordStatusConnecting,
                    S.channels.discordStatusConnectingDetail,
                    TileTone.Accent,
                )
            }

            StateCard(
                icon = if (state is ChannelConnectionState.Connected) EzerIcons.Check else EzerIcons.Exclaim,
                title = statusTitle,
                subtitle = statusBody,
                tone = statusTone,
            )

            if (state is ChannelConnectionState.NeedsBinding) {
                EzerButton(S.channels.discordOpenPortal, { openUrl(DiscordApi.DEVELOPER_PORTAL_URL) }, Modifier.fillMaxWidth().padding(bottom = 12.dp), kind = ButtonKind.Secondary)
            }

            GroupLabel(S.channels.discordAccountSection)
            GroupCard {
                ListRow(
                    icon = EzerIcons.Spark,
                    title = S.channels.discordBotLabel,
                    detail = bound.botDisplayName.ifBlank { "@${bound.botUsername}" },
                    first = true,
                    onClick = { openUrl(DiscordApi.dmProfileUrl(bound.botUserId)) },
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = S.channels.discordOwnerLabel,
                    detail = bound.ownerUsername.ifBlank { bound.ownerUserId },
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = S.channels.discordReceiveTitle,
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

            GroupLabel(S.channels.discordActionsSection)
            GroupCard {
                ListRow(
                    icon = EzerIcons.Message,
                    title = (if (sendingTest) S.channels.discordSendingTest else S.channels.discordSendTest),
                    first = true,
                    onClick = if (!sendingTest && bound.enabled) ({
                        sendingTest = true
                        val testText = S.channels.discordTestMessage
                        scope.launch {
                            try {
                                runtime.sendTestMessage(testText)
                                context.showNotice(S.channels.discordTestSent)
                            } catch (e: Exception) {
                                context.showNotice(e.message ?: S.channels.discordTestFailed)
                            } finally {
                                sendingTest = false
                            }
                        }
                    }) else null,
                )
                ListRow(
                    icon = EzerIcons.Refresh,
                    title = S.channels.discordOpenBotDm,
                    onClick = { openUrl(DiscordApi.dmProfileUrl(bound.botUserId)) },
                )
                ListRow(
                    icon = EzerIcons.Exclaim,
                    title = S.channels.discordUnbind,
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
                    S.channels.discordGroupStep1Title to S.channels.discordGroupStep1Sub,
                    S.channels.discordGroupStep2Title to S.channels.discordGroupStep2Sub,
                    S.channels.discordGroupStep3Title to S.channels.discordGroupStep3Sub,
                ),
            )
        }

        val supported = S.channels.discordSupported
        ChannelDetails(
            listOf(S.channels.discordFooter, S.channels.discordPairWhy),
            S.channels.discordCapabilitiesTitle,
            listOf(S.channels.discordCapText, S.channels.discordCapImages, S.channels.discordCapLongReplies, S.channels.discordCapPhone).map { it to supported },
        )
    }

    if (confirmUnbind) {
        EzerDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(S.channels.discordUnbind) },
            text = { Text(S.channels.discordUnbindConfirm) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnbind = false
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                        }
                    },
                ) { Text(S.channels.discordUnbind, color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(S.design.cancel) }
            },
        )
    }
}
