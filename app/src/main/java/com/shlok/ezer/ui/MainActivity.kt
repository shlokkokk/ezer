package com.shlok.ezer.ui

import com.shlok.ezer.strings.app
import com.shlok.ezer.ui.components.ProvideOwnerCheck
import com.shlok.ezer.ui.components.StartScene
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import com.shlok.ezer.ui.components.EzerNoticeHost
import com.shlok.ezer.ui.components.KeyboardDismissArea
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.ThemeWipe
import com.shlok.ezer.ui.theme.pictureOf
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.systemBarsFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.chat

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
    private var requestedNewChat by mutableStateOf(false)
    private var requestedUpdate by mutableStateOf(false)
    private var keyShortcut by mutableStateOf<KeyShortcut?>(null)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) com.shlok.ezer.settings.AutoPermissions.refused(this, com.shlok.ezer.settings.SystemPermission.Notifications)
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
        val request = MainRequest.of(intent)
        if (openPages) {
            openPages(request)
            takeVoiceCall(intent)
        }
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        if (PageRequests.takeShare(restored, shareHandled, isShareIntent(intent), intent.flags)) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (openPages) takeDraftText(request)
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
            !requestedNewChat &&
            !requestedUpdate &&
            requestedSharedDraft == null &&
            !isShareIntent(intent)
        val firstStart = coldMainLaunch && FirstStart.take(this)
        setContent {
            val chosen = com.shlok.ezer.settings.rememberAppearance()
            val chosenDark = chosen.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            var showSplash by rememberSaveable { mutableStateOf(coldMainLaunch) }
            ThemeWipe(
                chosen to chosenDark, colours = { (look, dark) -> Triple(dark, look.accent, look.skin.accentHue) },
                reduceMotion = animationsOff(this), picture = { pictureOf(window) },
            ) { (appearance, dark) ->
                // Again whenever the app comes to the front: the window that starts the app may leave its own icon colour behind.
                androidx.lifecycle.compose.LifecycleResumeEffect(dark) { systemBarsFor(dark); onPauseOrDispose {} }
                androidx.compose.runtime.CompositionLocalProvider(
                    com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
                    com.shlok.ezer.chat.ui.LocalChatSlots provides com.shlok.ezer.rememberEzerChatSlots(),
                    com.shlok.ezer.ui.components.LocalSettingsPaths provides androidx.compose.runtime.remember { com.shlok.ezer.ui.components.SettingsPaths() },
                ) {
                    EzerTheme(appearance = appearance, dark = dark, reduceMotion = animationsOff(this)) {
                        ProvideOwnerCheck { Box(Modifier.fillMaxSize()) {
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
                                            showNotice(S.chat.shareDraftFailed)
                                        }
                                    },
                                    openTeach = openTeach,
                                    onTeachOpened = { openTeach = false },
                                    requestedCallStandby = requestedCallStandby,
                                    onCallStandbyOpened = { requestedCallStandby = false },
                                    openCapsuleSettings = openCapsuleSettings,
                                    onCapsuleSettingsOpened = { openCapsuleSettings = false },
                                    keyShortcut = keyShortcut, onKeyShortcutDone = { keyShortcut = null },
                                    requestedNewChat = requestedNewChat,
                                    onNewChatOpened = { requestedNewChat = false },
                                    requestedUpdate = requestedUpdate,
                                    onUpdateOpened = { requestedUpdate = false },
                                )
                            }
                            EzerNoticeHost()
                            if (showSplash) {
                                StartScene(
                                    first = firstStart && !EzerTheme.reduceMotion,
                                    name = Strings.assistant, tagline = S.app.splashTagline, onFinished = { showSplash = false },
                                )
                            }
                        } }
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
        val request = MainRequest.of(intent)
        if (request.conversation != null || request.teach || request.newChat) {
            com.shlok.ezer.chat.ui.ChatViewModel.of(this).cancelPendingSharedDraft()
        }
        openPages(request)
        takeVoiceCall(intent)
        requestedSharedDraft?.let { com.shlok.ezer.chat.SharedDraftStore.of(this).discard(it.draft.attachments) }
        requestedSharedDraft = null
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(request)
    }

    override fun onKeyShortcut(keyCode: Int, event: android.view.KeyEvent): Boolean {
        keyShortcut = KeyShortcut.of(event) ?: return super.onKeyShortcut(keyCode, event)
        return true
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<android.view.KeyboardShortcutGroup>, menu: android.view.Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += KeyShortcut.group()
    }

    private fun openPages(request: MainRequest) {
        requestedConversation = request.conversation
        requestedCalls = request.calls
        requestedCallHistoryId = request.callHistoryId
        if (request.callStandby) requestedCallStandby = true
        if (request.capsuleSettings) openCapsuleSettings = true
        if (request.newChat) requestedNewChat = true
        if (request.update) requestedUpdate = true
        if (request.teach) {
            openTeach = true
            com.shlok.ezer.teach.TeachRuntime.of(application).prefill(request.teachGoal)
        }
    }

    private fun takeDraftText(request: MainRequest) {
        val text = request.draftText ?: return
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
        showNotice(S.chat.shareDraftFailed)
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

    private fun takeVoiceCall(intent: Intent) {
        val asked = runCatching { intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false) }.getOrDefault(false)
        if (!asked) return
        val fromOwnButton = com.shlok.ezer.contracts.OwnVoiceCallTap.use(
            intent.getStringExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_VOICE_CALL_PASS))
        if (fromOwnButton) voiceCallSignal++ else EzerLog.w(TAG, "ignored a voice call request from outside")
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
        intent.removeExtra(com.shlok.ezer.contracts.AppIntentExtras.EXTRA_VOICE_CALL_PASS)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_CONVERSATION
        const val EXTRA_OPEN_VOICE_CALL = com.shlok.ezer.contracts.AppIntentExtras.EXTRA_OPEN_VOICE_CALL
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val TAG = "EzerMain"

        @Volatile var foreground: Boolean = false
    }
}
