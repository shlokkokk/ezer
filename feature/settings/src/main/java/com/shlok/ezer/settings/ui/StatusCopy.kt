package com.shlok.ezer.settings.ui

import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.settings

enum class Fix {
    OpenAccessibility, AllowNotifications, AddModel,
    
    OpenAttentionChannel, OpenResultChannel,
    
    OpenPairingChannel,
    
    OpenAppInfo,
    OpenPhoneSetup, RepairPhoneHelper, RetryPhoneHelper, OpenPhoneHelper,
    OpenAboutPhone, OpenDeveloperOptions, OpenUsbDebugging, OpenWirelessDebugging, OpenWifi,
}

data class BannerCopy(val title: String, val detail: String, val link: String)

data class Explanation(
    val title: String,
    val body: String,
    val action: String?,
    val fix: Fix?,
    val secondaryAction: Pair<String, Fix>? = null,
)

object StatusCopy {
    
    fun progress(p: RunProgress): String = TaskStatusCopy.progress(p)

    fun goals(goals: GoalChecklist): String = TaskStatusCopy.goals(goals)

    
    fun paymentLines(item: String?, amount: String?, address: String?): String? =
        TaskStatusCopy.paymentLines(item, amount, address)

    
    fun accessibilityUnavailable(enabled: Boolean): String =
        (if (enabled) S.platform.taskA11yNotRunning else S.platform.taskNoA11y)

    
    fun directFix(p: Problem): Fix? = when (p) {
        Problem.NotificationsOff -> Fix.AllowNotifications
        is Problem.AttentionLowered -> headsUpFix(p)
        Problem.NoModel -> Fix.AddModel
        is Problem.PhoneHelper -> when {
            PhoneSetupCopy.canReconnect(p.status) -> Fix.RetryPhoneHelper
            (p.status as? BuiltinShellStatus.Failed)?.reason == BuiltinShellFailure.ShizukuNotInstalled ||
                (p.status as? BuiltinShellStatus.Failed)?.reason == BuiltinShellFailure.ShizukuPermissionNeeded -> Fix.OpenPhoneHelper
            (p.status as? BuiltinShellStatus.Failed)?.fix == BuiltinShellFix.OpenWirelessDebugging -> Fix.OpenWirelessDebugging
            else -> Fix.OpenPhoneSetup
        }
        else -> null
    }

    
    val ATTENTION_CHANNEL: String get() = S.taskEngine.channelAttention
    val RESULT_CHANNEL: String get() = S.taskEngine.channelResult
    val HEADS_UP_ACTION: String get() = S.device.headsUpAction

    
    fun headsUpFix(p: Problem.AttentionLowered): Fix = if (p.attention) Fix.OpenAttentionChannel else Fix.OpenResultChannel

    private fun headsUpTitle(p: Problem.AttentionLowered) =
        S.settings.headsUpTitle(channel = if (p.attention) ATTENTION_CHANNEL else RESULT_CHANNEL)

    private fun headsUpBody(p: Problem.AttentionLowered): String {
        val lead = if (p.attention) S.settings.headsUpLeadAttention else S.settings.headsUpLeadResult
        val also = if (p.attention && p.result) S.settings.headsUpAlso(channel = RESULT_CHANNEL) else ""
        return S.settings.headsUpBody(reason = lead, also = also, button = HEADS_UP_ACTION)
    }

    private fun headsUpPath(p: Problem.AttentionLowered) =
        S.settings.headsUpPath(channel = if (p.attention) ATTENTION_CHANNEL else RESULT_CHANNEL)

    fun banner(p: Problem): BannerCopy = when (p) {
        Problem.SystemTooOld -> BannerCopy(S.settings.bannerTooOld, S.settings.bannerTooOldDetail, S.settings.learnMore)
        is Problem.PhoneHelper -> when (val st = p.status) {
            BuiltinShellStatus.NotPaired -> BannerCopy(S.settings.bannerNotPaired, S.settings.bannerNotPairedDetail, S.device.chatGoSettings)
            BuiltinShellStatus.WirelessDebuggingOff -> BannerCopy(S.settings.bannerWirelessOff, S.settings.bannerWirelessOffDetail, S.device.headsUpAction)
            BuiltinShellStatus.Connecting -> BannerCopy(S.settings.bannerConnecting, S.settings.bannerConnectingDetail, S.settings.view)
            is BuiltinShellStatus.Failed ->
                if (st.reason == BuiltinShellFailure.NoWifi) BannerCopy(S.settings.bannerPaused, PhoneSetupCopy.NO_WIFI_LINE, S.settings.view)
                else if (st.reason == BuiltinShellFailure.UsbHelperStopped) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body, S.settings.view,
                )
                else if (st.reason in PhoneSetupCopy.ROOT_FAILURES) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else S.settings.view,
                )
                else if (st.reason in PhoneSetupCopy.SHIZUKU_FAILURES) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else S.settings.fixIt,
                )
                else if (st.reason == BuiltinShellFailure.WifiNotAllowed) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.WIFI_NOT_ALLOWED_LINE, S.device.headsUpAction,
                )
                else BannerCopy(
                    S.settings.bannerFailed, PhoneSetupCopy.failure(st.reason).title,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else S.settings.fixIt,
                )
            BuiltinShellStatus.Running -> error("not a problem")
        }
        is Problem.Accessibility -> when (p.state) {
            AccessibilityState.Off -> BannerCopy(
                S.settings.bannerA11yOff,
                if (p.restrictedSettings) S.settings.bannerA11yRestrictedDetail else S.settings.bannerA11yOffDetail,
                S.settings.turnOnGo,
            )
            AccessibilityState.EnabledNotRunning -> when {
                p.userLocked -> BannerCopy(S.settings.bannerA11yLocked, S.settings.bannerA11yLockedDetail, S.settings.view)
                p.restrictedSettings -> BannerCopy(
                    S.settings.bannerA11yNotRunning, S.settings.bannerA11yRestrictedDetail, S.settings.fixIt,
                )
                else -> BannerCopy(S.settings.bannerA11yNotRunning, S.settings.bannerA11yNotRunningDetail, S.settings.fixIt)
            }
            AccessibilityState.On -> error("not a problem")
        }
        Problem.NoModel -> BannerCopy(S.settings.bannerNoModel, S.settings.bannerNoModelDetail, S.design.add)
        Problem.NotificationsOff -> BannerCopy(S.settings.bannerNotifOff, S.settings.bannerNotifOffDetail, S.settings.allow)
        is Problem.AttentionLowered -> BannerCopy(headsUpTitle(p), headsUpBody(p) + "\n" + headsUpPath(p), HEADS_UP_ACTION)
        Problem.FocusMayLeak -> BannerCopy(S.settings.bannerFocus, S.settings.bannerFocusDetail, S.settings.learnMore)
    }

    fun explain(p: Problem, androidRelease: String): Explanation = when (p) {
        Problem.SystemTooOld -> Explanation(
            S.settings.explainTooOld,
            S.settings.explainTooOldBody(androidRelease = androidRelease),
            null, null,
        )
        is Problem.PhoneHelper -> Explanation(
            PhoneSetupCopy.TITLE, PhoneSetupCopy.INTRO, PhoneSetupCopy.DEGRADED_ACTION, Fix.OpenPhoneSetup,
        )
        is Problem.Accessibility -> when (p.state) {
            AccessibilityState.Off -> Explanation(
                S.settings.explainA11yOff,
                if (p.restrictedSettings) S.settings.explainA11yRestrictedOffBody else S.settings.explainA11yOffBody,
                S.device.chatGoSettings, Fix.OpenAccessibility,
                secondaryAction = if (p.restrictedSettings) PhoneSetupCopy.APP_INFO to Fix.OpenAppInfo else null,
            )
            AccessibilityState.EnabledNotRunning -> when {
                p.userLocked -> Explanation(
                    S.settings.bannerA11yLocked, S.settings.bannerA11yLockedDetail, null, null,
                )
                p.restrictedSettings -> Explanation(
                    S.settings.bannerA11yNotRunning, S.settings.explainA11yRestrictedBody,
                    PhoneSetupCopy.APP_INFO, Fix.OpenAppInfo,
                )
                else -> Explanation(
                    S.settings.bannerA11yNotRunning, S.settings.explainA11yNotRunningBody,
                    S.device.chatGoSettings, Fix.OpenAccessibility,
                )
            }
            AccessibilityState.On -> error("not a problem")
        }
        Problem.NoModel -> Explanation(
            S.settings.explainNoModel, S.settings.explainNoModelBody,
            S.design.add, Fix.AddModel,
        )
        Problem.FocusMayLeak -> Explanation(
            S.settings.explainFocus,
            S.settings.explainFocusBody(androidRelease = androidRelease),
            null, null,
        )
        is Problem.AttentionLowered -> Explanation(
            headsUpTitle(p), headsUpBody(p) + "\n\n" + headsUpPath(p), HEADS_UP_ACTION, headsUpFix(p),
        )
        Problem.NotificationsOff -> Explanation(
            S.device.explainNotif, S.settings.explainNotifBody,
            S.settings.allow, Fix.AllowNotifications,
        )
    }

    
    fun sandboxCommand(command: String, network: Boolean): String = sandboxLine(S.platform.sandboxCommandPrefix, command, 40, network)

    
    fun sandboxScript(network: Boolean): String = S.platform.sandboxScript + if (network) " · $SANDBOX_ONLINE" else ""

    
    fun sandboxProgress(text: String, network: Boolean): String = sandboxLine("", text, 60, network)

    val SANDBOX_ONLINE: String get() = S.platform.sandboxOnline

    
    val RUNTIME_PREPARING: String get() = S.platform.runtimePreparing

    private fun sandboxLine(prefix: String, text: String, max: Int, network: Boolean): String {
        val one = com.shlok.ezer.cap.sandbox.BridgeProtocol.cleanProgress(text.replace(Regex("\\s+"), " "))
        val cut = if (one.codePointCount(0, one.length) > max) one.substring(0, one.offsetByCodePoints(0, max)) + "…" else one
        return prefix + cut + if (network) " · $SANDBOX_ONLINE" else ""
    }
}
