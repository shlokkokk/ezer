package com.shlok.ezer.slack.ui

import android.content.Intent
import com.shlok.ezer.core.run.ChannelPairing
import com.shlok.ezer.ui.components.EzerTextField
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.channels.R
import com.shlok.ezer.design.R as DesignR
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
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SlackEntryStatus(runtime: SlackRuntime): String {
    val account by runtime.account.collectAsStateWithLifecycle()
    val state by runtime.state.collectAsStateWithLifecycle()
    val current = state
    return when {
        account == null -> stringResource(R.string.slack_entry_unbound)
        current is ChannelConnectionState.NeedsBinding -> stringResource(R.string.slack_entry_auth_failed)
        !account!!.enabled -> stringResource(R.string.slack_entry_paused)
        current is ChannelConnectionState.Connected -> stringResource(R.string.slack_entry_connected)
        current is ChannelConnectionState.Failed && current.message == SlackRuntime.SOCKET_DISABLED ->
            stringResource(R.string.slack_entry_socket_disabled)
        current is ChannelConnectionState.Failed -> stringResource(R.string.slack_entry_network_error)
        else -> stringResource(R.string.slack_entry_reconnecting)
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
    val confirmedMsg = stringResource(R.string.slack_pair_confirmed_reply)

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
            Toast.makeText(context, resources.getString(R.string.slack_pair_success), Toast.LENGTH_SHORT).show()
        } catch (e: CancellationException) {
            throw e
        } catch (_: SlackAuthException) {
            pairing = null
            pairingError = resources.getString(R.string.slack_error_invalid_tokens)
        } catch (_: SlackSocketDisabledException) {
            pairing = null
            pairingError = resources.getString(R.string.slack_error_socket_disabled)
        } catch (e: Exception) {
            pairing = null
            pairingError = e.message ?: resources.getString(R.string.slack_error_pairing_failed)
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
            Toast.makeText(context, resources.getString(R.string.slack_open_link_failed), Toast.LENGTH_SHORT).show()
        }
    }

    PageScaffold(
        title = stringResource(DesignR.string.slack_title),
        onBack = {
            pairing = null
            verifiedBot = null
            onBack()
        },
    ) {

        val bound = account
        if (bound == null) {
            if (verifiedBot == null || pairing == null) {
                GroupLabel(stringResource(R.string.slack_step1_title))
                GroupCard {
                    val copyManifest = {
                        clipboard.setText(AnnotatedString(SlackApi.appManifestJson()))
                        Toast.makeText(context, resources.getString(R.string.slack_manifest_copied), Toast.LENGTH_SHORT).show()
                    }
                    ListRow(
                        icon = EzerIcons.Copy,
                        title = stringResource(R.string.slack_step1_item1_title),
                        first = true,
                        onClick = copyManifest,
                    ) {
                        EzerButton(
                            stringResource(DesignR.string.chat_copy),
                            onClick = copyManifest,
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.External,
                        title = stringResource(R.string.slack_step1_item2_title),
                        subtitle = stringResource(R.string.slack_step1_item2_sub),
                        onClick = { openUrl(SlackApi.APPS_PORTAL_URL) },
                    ) {
                        EzerButton(
                            stringResource(R.string.slack_open_short),
                            onClick = { openUrl(SlackApi.APPS_PORTAL_URL) },
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Key,
                        title = stringResource(R.string.slack_step1_item3_title),
                        subtitle = stringResource(R.string.slack_step1_item3_sub),
                    )
                }

                GroupLabel(stringResource(R.string.slack_tokens_label))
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
                            label = { Text(stringResource(R.string.slack_bot_token_label)) },
                            placeholder = { Text(stringResource(R.string.slack_bot_token_placeholder)) },
                            singleLine = true,
                            visualTransformation = if (showBotToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawBotToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(stringResource(R.string.slack_paste)) }
                                    TextButton(onClick = { showBotToken = !showBotToken }) {
                                        Text(stringResource(if (showBotToken) DesignR.string.hide else DesignR.string.show))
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
                            label = { Text(stringResource(R.string.slack_app_token_label)) },
                            placeholder = { Text(stringResource(R.string.slack_app_token_placeholder)) },
                            singleLine = true,
                            visualTransformation = if (showAppToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    TextButton(onClick = {
                                        clipboard.getText()?.text?.let { pasted ->
                                            rawAppToken = pasted.trim()
                                            verifyError = null
                                        }
                                    }) { Text(stringResource(R.string.slack_paste)) }
                                    TextButton(onClick = { showAppToken = !showAppToken }) {
                                        Text(stringResource(if (showAppToken) DesignR.string.hide else DesignR.string.show))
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
                            text = stringResource(if (verifying) R.string.slack_verifying else R.string.slack_verify_tokens),
                            enabled = !verifying && rawBotToken.isNotBlank() && rawAppToken.isNotBlank(),
                            onClick = {
                                val bot = SlackApi.sanitizeToken(rawBotToken)
                                val app = SlackApi.sanitizeToken(rawAppToken)
                                if (!SlackApi.isValidBotTokenFormat(bot)) {
                                    verifyError = resources.getString(R.string.slack_error_bot_token_format)
                                    return@EzerButton
                                }
                                if (!SlackApi.isValidAppTokenFormat(app)) {
                                    verifyError = resources.getString(R.string.slack_error_app_token_format)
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
                                        verifyError = resources.getString(R.string.slack_error_invalid_tokens)
                                    } catch (e: Exception) {
                                        verifyError = e.message ?: resources.getString(R.string.slack_error_verify_failed)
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
                GroupLabel(stringResource(R.string.slack_step2_title))
                GroupCard {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(R.string.slack_bot_verified, bot.user.ifBlank { "Ezer" }, bot.team),
                            style = EzerType.Body,
                            color = c.ink,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QrCodeImage(
                            content = session.dmUrl,
                            description = stringResource(R.string.slack_qr_desc),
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
                        Toast.makeText(context, resources.getString(R.string.slack_code_copied), Toast.LENGTH_SHORT).show()
                    }
                    ListRow(
                        icon = EzerIcons.Copy,
                        title = stringResource(R.string.slack_pair_step1_title),
                        subtitle = ChannelPairing.command(session.code),
                        first = true,
                        onClick = copyPair,
                    ) {
                        EzerButton(
                            stringResource(DesignR.string.chat_copy),
                            onClick = copyPair,
                            kind = ButtonKind.Tonal,
                            size = ButtonSize.Small,
                        )
                    }
                    ListRow(
                        icon = EzerIcons.Message,
                        title = stringResource(R.string.slack_pair_step2_title),
                        subtitle = stringResource(R.string.slack_pair_step2_sub),
                        onClick = {
                            clipboard.setText(AnnotatedString(ChannelPairing.command(session.code)))
                            openUrl(session.dmUrl)
                        },
                    ) {
                        EzerButton(
                            stringResource(R.string.slack_open_dm_short),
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
                                stringResource(R.string.slack_waiting_pair),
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
                            Text(stringResource(R.string.slack_change_tokens))
                        }
                    }
                }
            }
        } else {
            val current = state
            val socketDisabled = current is ChannelConnectionState.Failed && current.message == SlackRuntime.SOCKET_DISABLED
            val (statusTitle, statusBody, statusTone) = when {
                current is ChannelConnectionState.Connected -> Triple(
                    stringResource(R.string.slack_status_connected),
                    stringResource(R.string.slack_status_connected_detail, bound.teamName.ifBlank { bound.teamId }),
                    TileTone.Ok,
                )
                current is ChannelConnectionState.NeedsBinding -> Triple(
                    stringResource(R.string.slack_status_auth_failed),
                    stringResource(R.string.slack_error_invalid_tokens),
                    TileTone.Bad,
                )
                current is ChannelConnectionState.Off -> Triple(
                    stringResource(R.string.slack_status_paused),
                    stringResource(R.string.slack_status_paused_detail),
                    TileTone.Neutral,
                )
                socketDisabled -> Triple(
                    stringResource(R.string.slack_status_socket_disabled),
                    stringResource(R.string.slack_error_socket_disabled),
                    TileTone.Bad,
                )
                current is ChannelConnectionState.Failed -> Triple(
                    stringResource(R.string.slack_status_network_error),
                    stringResource(R.string.slack_status_network_error_detail),
                    TileTone.Warn,
                )
                else -> Triple(
                    stringResource(R.string.slack_status_connecting),
                    stringResource(R.string.slack_status_connecting_detail),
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
                EzerButton(stringResource(R.string.slack_open_portal), { openUrl(SlackApi.APPS_PORTAL_URL) }, Modifier.fillMaxWidth().padding(bottom = 12.dp), kind = ButtonKind.Secondary)
            }

            GroupLabel(stringResource(R.string.slack_account_section))
            GroupCard {
                ListRow(
                    icon = EzerIcons.Spark,
                    title = stringResource(R.string.slack_workspace_label),
                    detail = bound.teamName.ifBlank { bound.teamId },
                    first = true,
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = stringResource(R.string.slack_owner_label),
                    detail = bound.ownerUserId,
                )
                ListRow(
                    icon = EzerIcons.Message,
                    title = stringResource(R.string.slack_receive_title),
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

            GroupLabel(stringResource(R.string.slack_actions_section))
            GroupCard {
                ListRow(
                    icon = EzerIcons.Message,
                    title = stringResource(if (sendingTest) R.string.slack_sending_test else R.string.slack_send_test),
                    first = true,
                    onClick = if (!sendingTest && bound.enabled) ({
                        sendingTest = true
                        val testText = resources.getString(R.string.slack_test_message)
                        scope.launch {
                            try {
                                runtime.sendTestMessage(testText)
                                Toast.makeText(context, resources.getString(R.string.slack_test_sent), Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    e.message ?: resources.getString(R.string.slack_test_failed),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } finally {
                                sendingTest = false
                            }
                        }
                    }) else null,
                )
                ListRow(
                    icon = EzerIcons.Refresh,
                    title = stringResource(R.string.slack_open_bot_dm),
                    onClick = { openUrl(SlackApi.dmDeepLink(bound.teamId, bound.botUserId)) },
                )
                ListRow(
                    icon = EzerIcons.Exclaim,
                    title = stringResource(R.string.slack_unbind),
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
                    stringResource(R.string.slack_group_step1_title) to stringResource(R.string.slack_group_step1_sub),
                    stringResource(R.string.slack_group_step2_title) to stringResource(R.string.slack_group_step2_sub),
                    stringResource(R.string.slack_group_step3_title) to stringResource(R.string.slack_group_step3_sub),
                ),
            )
        }

        val supported = stringResource(R.string.slack_supported)
        ChannelDetails(
            listOf(stringResource(R.string.slack_footer), stringResource(R.string.slack_group_old_app)),
            stringResource(R.string.slack_capabilities_title),
            listOf(R.string.slack_cap_text, R.string.slack_cap_images, R.string.slack_cap_long_replies, R.string.slack_cap_phone).map { stringResource(it) to supported },
        )
    }

    if (confirmUnbind) {
        EzerDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(stringResource(R.string.slack_unbind)) },
            text = { Text(stringResource(R.string.slack_unbind_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUnbind = false
                        scope.launch {
                            withContext(Dispatchers.IO) { runtime.unbind() }
                        }
                    },
                ) { Text(stringResource(R.string.slack_unbind), color = c.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(stringResource(DesignR.string.cancel)) }
            },
        )
    }
}
