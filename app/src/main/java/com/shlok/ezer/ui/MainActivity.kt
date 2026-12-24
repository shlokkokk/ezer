package com.shlok.ezer.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.shlok.ezer.EzerRootHost
import com.shlok.ezer.feature.chat.R as ChatR
import com.shlok.ezer.calls.CallStandbyRecoveryJob
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.cap.phone.setup.DeveloperSettings
import com.shlok.ezer.cap.phone.setup.PairingNotifier
import com.shlok.ezer.chat.SharedDraft
import com.shlok.ezer.chat.SharedDraftImporter
import com.shlok.ezer.chat.ui.ShareContent
import com.shlok.ezer.chat.ui.isShareIntent
import com.shlok.ezer.chat.ui.readShare
import com.shlok.ezer.chat.ui.shareCanRead
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.SystemStatusMonitor
import com.shlok.ezer.settings.ui.Fix
import com.shlok.ezer.task.TaskService
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.systemBarsFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var monitor: SystemStatusMonitor
        private set
    private var requestedConversation by mutableStateOf<String?>(null)
    private var requestedCalls by mutableStateOf(false)
    private var requestedCallHistoryId by mutableStateOf<String?>(null)
    private var voiceCallSignal by mutableIntStateOf(0)
    private var requestedCallStandby by mutableStateOf(false)
    private var openTeach by mutableStateOf(false)
    private var openCapsuleSettings by mutableStateOf(false)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            com.shlok.ezer.chat.ui.ChatViewModel.of(application).cancelPendingSharedDraft()
        }
        val restored = savedInstanceState != null
        val openPages = PageRequests.openPages(restored, intent.flags)
        if (openPages) {
            requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
            requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
            requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
            takeVoiceCall(intent)
            takeCallStandby(intent)
            takeTeach(intent)
            takeCapsuleSettings(intent)
        }
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        if (PageRequests.takeShare(restored, shareHandled, isShareIntent(intent), intent.flags)) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (openPages) takeDraftText(intent)
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        val coldMainLaunch = savedInstanceState == null &&
            !animationsOff(this) &&
            requestedConversation == null &&
            !requestedCalls &&
            voiceCallSignal == 0 &&
            !requestedCallStandby &&
            !openTeach &&
            !openCapsuleSettings &&
            requestedSharedDraft == null &&
            !isShareIntent(intent)
        setContent {
            val appearance = com.shlok.ezer.settings.rememberAppearance()
            val dark = appearance.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            var showSplash by rememberSaveable { mutableStateOf(coldMainLaunch) }
            LaunchedEffect(dark) { systemBarsFor(dark) }
            androidx.compose.runtime.CompositionLocalProvider(
                com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
                com.shlok.ezer.chat.ui.LocalChatSlots provides com.shlok.ezer.rememberEzerChatSlots(),
            ) {
                EzerTheme(appearance = appearance, dark = dark, reduceMotion = animationsOff(this)) {
                    Box(Modifier.fillMaxSize()) {
                        KeyboardDismissArea(Modifier.fillMaxSize()) {
                            EzerRoot(
                                EzerRootHost.of(this@MainActivity), store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                                requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                                voiceCallSignal,
                                requestedSharedDraft,
                                onSharedDraftOpened = { accepted, draft ->
                                    requestedSharedDraft = null
                                    shareHandled = true
                                    setIntent(Intent(this@MainActivity, MainActivity::class.java))
                                    if (!accepted) {
                                        com.shlok.ezer.chat.SharedDraftStore.of(application).discard(draft.attachments)
                                        Toast.makeText(this@MainActivity, ChatR.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                openTeach = openTeach,
                                onTeachOpened = { openTeach = false },
                                requestedCallStandby = requestedCallStandby,
                                onCallStandbyOpened = { requestedCallStandby = false },
                                openCapsuleSettings = openCapsuleSettings,
                                onCapsuleSettingsOpened = { openCapsuleSettings = false },
                            )
                        }
                        if (showSplash) {
                            SplashOverlay(onFinished = { showSplash = false })
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            setIntent(intent, runCatching { currentCaller }.getOrNull())
        } else {
            setIntent(intent)
        }
        shareJob?.cancel()
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        if (requestedConversation != null || intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) {
            com.shlok.ezer.chat.ui.ChatViewModel.of(this).cancelPendingSharedDraft()
        }
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        takeCapsuleSettings(intent)
        requestedSharedDraft?.let { com.shlok.ezer.chat.SharedDraftStore.of(this).discard(it.draft.attachments) }
        requestedSharedDraft = null
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(intent)
    }

    private fun takeDraftText(intent: Intent) {
        val text = intent.getStringExtra(EXTRA_DRAFT_TEXT)?.takeIf { it.isNotBlank() } ?: return
        requestedSharedDraft = SharedDraftRequest(SharedDraft("", text), ++shareSerial, inCurrentConversation = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_IN_CURRENT, shareInCurrent)
        outState.putBoolean(STATE_SHARE_HANDLED, shareHandled)
        if (!shareHandled && verifiedShareUris.isNotEmpty()) {
            outState.putStringArrayList(STATE_VERIFIED_SHARE_URIS, ArrayList(verifiedShareUris))
        }
    }

    private fun rejectShare() {
        shareHandled = true
        setIntent(Intent(this, MainActivity::class.java))
        Toast.makeText(this, ChatR.string.share_draft_failed, Toast.LENGTH_SHORT).show()
    }

    private fun receiveShare(intent: Intent, inCurrentConversation: Boolean) {
        val content = readShare(intent) ?: return
        shareJob?.cancel()
        when (content) {
            ShareContent.Rejected -> rejectShare()
            is ShareContent.Text -> requestedSharedDraft = SharedDraftRequest(SharedDraft("", content.text), ++shareSerial, inCurrentConversation)
            is ShareContent.Files -> {
                val uriStrings = content.uris.map { it.toString() }
                if (verifiedShareUris != uriStrings && content.uris.any { !shareCanRead(intent, it, content.clipUris) }) {
                    return rejectShare()
                }
                verifiedShareUris = uriStrings
                shareJob = lifecycleScope.launch {
                    if (content.uris.size == 1) {
                        val skill = withContext(Dispatchers.IO) {
                            runCatching { com.shlok.ezer.memory.SkillImportFlow.readUri(this@MainActivity, content.uris[0]) }.getOrNull()
                                ?.takeIf { (name, bytes) -> com.shlok.ezer.memory.SkillImportFlow.looksLikeSkill(name, bytes) }
                        }
                        if (skill != null) {
                            shareHandled = true
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            com.shlok.ezer.memory.MemoryRuntime.of(this@MainActivity).requestOpen(com.shlok.ezer.memory.MemoryOpen(
                                import = com.shlok.ezer.memory.ui.SkillImportRequest(fileName = skill.first, bytes = skill.second)))
                            return@launch
                        }
                    }
                    val prepared = SharedDraftImporter(this@MainActivity, com.shlok.ezer.chat.SharedDraftStore.of(application))
                        .attachments(content.text, content.uris, content.type)
                    if (prepared == null) rejectShare()
                    else requestedSharedDraft = SharedDraftRequest(
                        prepared.draft, ++shareSerial, inCurrentConversation,
                        rejected = prepared.failures, overLimit = content.overLimit,
                    )
                }
            }
        }
    }

    private var updateWatch: Job? = null

    override fun onStart() {
        super.onStart()
        CallStandbyRecoveryJob.onOwnerOpenedApp(this)
        monitor.start()
        val updates = com.shlok.ezer.about.UpdateChecker.of(this)
        val automaticUpdates = com.shlok.ezer.about.AutomaticUpdates.of(this)
        val check = updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            automaticUpdates.watch(updates.state)
        }
        val startup = com.shlok.ezer.contracts.AppStartupOwner.of(this)
        startup.ensureMcpRunning()
        startup.ensureChannelsRunning()
        startup.resumeSkippedAutoStart()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        monitor.refresh()
    }

    override fun onStop() {
        updateWatch?.cancel()
        monitor.stop()
        foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        shareJob?.cancel()
        requestedSharedDraft?.let { com.shlok.ezer.chat.SharedDraftStore.of(application).discard(it.draft.attachments) }
        requestedSharedDraft = null
        if (isFinishing) {
            com.shlok.ezer.chat.ui.ChatViewModel.of(application).cancelPendingSharedDraft()
        }
        super.onDestroy()
    }

    private val phone get() = PhoneServices.of(this)

    private fun perform(fix: Fix) {
        when (fix) {
            Fix.OpenAccessibility -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fix.OpenAppInfo -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            Fix.AllowNotifications -> {
                val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
            }
            Fix.OpenAttentionChannel -> openChannelSettings(TaskService.CHANNEL_ATTENTION)
            Fix.OpenResultChannel -> openChannelSettings(TaskService.CHANNEL_RESULT)
            Fix.OpenPairingChannel -> openChannelSettings(PairingNotifier.ensureChannel(this).id)
            Fix.AddModel -> Unit
            Fix.OpenPhoneSetup, Fix.OpenPhoneHelper, Fix.RepairPhoneHelper -> Unit
            Fix.RetryPhoneHelper -> phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellControl.retry()
            }
            Fix.OpenAboutPhone -> openFirst(DeveloperSettings.aboutPhone())
            Fix.OpenDeveloperOptions -> openFirst(DeveloperSettings.developerOptionsPage())
            Fix.OpenUsbDebugging -> openFirst(DeveloperSettings.usbDebuggingPage())
            Fix.OpenWirelessDebugging -> openFirst(DeveloperSettings.wirelessDebuggingPage())
            Fix.OpenWifi -> openFirst(DeveloperSettings.wifiPage())
        }
    }

    private fun appNotificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    private fun openNotificationSettings() = open(appNotificationSettings())

    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    private fun openFirst(intents: List<Intent>) {
        val hit = intents.firstOrNull { it.resolveActivity(packageManager) != null } ?: intents.last()
        open(hit)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            EzerLog.w(TAG, "no activity for ${intent.action}", e)
        }
    }

    private fun takeTeach(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) return
        openTeach = true
        com.shlok.ezer.teach.TeachRuntime.of(application).prefill(intent.getStringExtra(EXTRA_TEACH_GOAL))
        intent.removeExtra(EXTRA_OPEN_TEACH)
    }

    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        val fromOwnButton = com.shlok.ezer.contracts.OwnVoiceCallTap.use(
            intent.getStringExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_VOICE_CALL_PASS))
        if (fromOwnButton) voiceCallSignal++ else EzerLog.w(TAG, "ignored a voice call request from outside")
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
        intent.removeExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_VOICE_CALL_PASS)
    }

    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    private fun takeCapsuleSettings(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CAPSULE_SETTINGS, false)) return
        openCapsuleSettings = true
        intent.removeExtra(EXTRA_OPEN_CAPSULE_SETTINGS)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CONVERSATION
        const val EXTRA_DRAFT_TEXT = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_DRAFT_TEXT
        const val EXTRA_OPEN_CALLS = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CALLS
        const val EXTRA_CALL_HISTORY_ID = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_CALL_HISTORY_ID
        const val EXTRA_OPEN_CALL_STANDBY = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CALL_STANDBY
        const val EXTRA_OPEN_TEACH = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_TEACH
        const val EXTRA_TEACH_GOAL = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_TEACH_GOAL
        const val EXTRA_OPEN_VOICE_CALL = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_VOICE_CALL
        const val EXTRA_OPEN_CAPSULE_SETTINGS = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CAPSULE_SETTINGS
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val TAG = "EzerMain"

        @Volatile var foreground: Boolean = false
    }
}
