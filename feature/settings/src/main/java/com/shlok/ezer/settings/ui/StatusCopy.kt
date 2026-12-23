package com.shlok.ezer.settings.ui

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.task.R as TaskR
import com.shlok.ezer.device.R as DeviceR
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.core.agent.GoalChecklist
import com.shlok.ezer.core.agent.RunProgress
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.Problem
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.i18n.TaskStatusCopy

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
        tr(if (enabled) PlatformR.string.task_a11y_not_running else PlatformR.string.task_no_a11y)

    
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

    
    val ATTENTION_CHANNEL: String get() = tr(TaskR.string.channel_attention)
    val RESULT_CHANNEL: String get() = tr(TaskR.string.channel_result)
    val HEADS_UP_ACTION: String get() = tr(DeviceR.string.heads_up_action)

    
    fun headsUpFix(p: Problem.AttentionLowered): Fix = if (p.attention) Fix.OpenAttentionChannel else Fix.OpenResultChannel

    private fun headsUpTitle(p: Problem.AttentionLowered) =
        tr(R.string.heads_up_title, if (p.attention) ATTENTION_CHANNEL else RESULT_CHANNEL)

    private fun headsUpBody(p: Problem.AttentionLowered): String {
        val lead = if (p.attention) tr(R.string.heads_up_lead_attention) else tr(R.string.heads_up_lead_result)
        val also = if (p.attention && p.result) tr(R.string.heads_up_also, RESULT_CHANNEL) else ""
        return tr(R.string.heads_up_body, lead, also, HEADS_UP_ACTION)
    }

    private fun headsUpPath(p: Problem.AttentionLowered) =
        tr(R.string.heads_up_path, if (p.attention) ATTENTION_CHANNEL else RESULT_CHANNEL)

    fun banner(p: Problem): BannerCopy = when (p) {
        Problem.SystemTooOld -> BannerCopy(tr(R.string.banner_too_old), tr(R.string.banner_too_old_detail), tr(R.string.learn_more))
        is Problem.PhoneHelper -> when (val st = p.status) {
            BuiltinShellStatus.NotPaired -> BannerCopy(tr(R.string.banner_not_paired), tr(R.string.banner_not_paired_detail), tr(DeviceR.string.chat_go_settings))
            BuiltinShellStatus.WirelessDebuggingOff -> BannerCopy(tr(R.string.banner_wireless_off), tr(R.string.banner_wireless_off_detail), tr(DeviceR.string.heads_up_action))
            BuiltinShellStatus.Connecting -> BannerCopy(tr(R.string.banner_connecting), tr(R.string.banner_connecting_detail), tr(R.string.view))
            is BuiltinShellStatus.Failed ->
                if (st.reason == BuiltinShellFailure.NoWifi) BannerCopy(tr(R.string.banner_paused), PhoneSetupCopy.NO_WIFI_LINE, tr(R.string.view))
                else if (st.reason == BuiltinShellFailure.UsbHelperStopped) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body, tr(R.string.view),
                )
                else if (st.reason in PhoneSetupCopy.ROOT_FAILURES) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else tr(R.string.view),
                )
                else if (st.reason in PhoneSetupCopy.SHIZUKU_FAILURES) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.failure(st.reason).body,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else tr(R.string.fix_it),
                )
                else if (st.reason == BuiltinShellFailure.WifiNotAllowed) BannerCopy(
                    PhoneSetupCopy.failure(st.reason).title, PhoneSetupCopy.WIFI_NOT_ALLOWED_LINE, tr(DeviceR.string.heads_up_action),
                )
                else BannerCopy(
                    tr(R.string.banner_failed), PhoneSetupCopy.failure(st.reason).title,
                    if (PhoneSetupCopy.canReconnect(st)) PhoneSetupCopy.RECONNECT else tr(R.string.fix_it),
                )
            BuiltinShellStatus.Running -> error("not a problem")
        }
        is Problem.Accessibility -> when (p.state) {
            AccessibilityState.Off -> BannerCopy(
                tr(R.string.banner_a11y_off),
                tr(if (p.restrictedSettings) R.string.banner_a11y_restricted_detail else R.string.banner_a11y_off_detail),
                tr(R.string.turn_on_go),
            )
            AccessibilityState.EnabledNotRunning -> when {
                p.userLocked -> BannerCopy(tr(R.string.banner_a11y_locked), tr(R.string.banner_a11y_locked_detail), tr(R.string.view))
                p.restrictedSettings -> BannerCopy(
                    tr(R.string.banner_a11y_not_running), tr(R.string.banner_a11y_restricted_detail), tr(R.string.fix_it),
                )
                else -> BannerCopy(tr(R.string.banner_a11y_not_running), tr(R.string.banner_a11y_not_running_detail), tr(R.string.fix_it))
            }
            AccessibilityState.On -> error("not a problem")
        }
        Problem.NoModel -> BannerCopy(tr(R.string.banner_no_model), tr(R.string.banner_no_model_detail), tr(DesignR.string.add))
        Problem.NotificationsOff -> BannerCopy(tr(R.string.banner_notif_off), tr(R.string.banner_notif_off_detail), tr(R.string.allow))
        is Problem.AttentionLowered -> BannerCopy(headsUpTitle(p), headsUpBody(p) + "\n" + headsUpPath(p), HEADS_UP_ACTION)
        Problem.FocusMayLeak -> BannerCopy(tr(R.string.banner_focus), tr(R.string.banner_focus_detail), tr(R.string.learn_more))
    }

    fun explain(p: Problem, androidRelease: String): Explanation = when (p) {
        Problem.SystemTooOld -> Explanation(
            tr(R.string.explain_too_old),
            tr(R.string.explain_too_old_body, androidRelease),
            null, null,
        )
        is Problem.PhoneHelper -> Explanation(
            PhoneSetupCopy.TITLE, PhoneSetupCopy.INTRO, PhoneSetupCopy.DEGRADED_ACTION, Fix.OpenPhoneSetup,
        )
        is Problem.Accessibility -> when (p.state) {
            AccessibilityState.Off -> Explanation(
                tr(R.string.explain_a11y_off),
                tr(if (p.restrictedSettings) R.string.explain_a11y_restricted_off_body else R.string.explain_a11y_off_body),
                tr(DeviceR.string.chat_go_settings), Fix.OpenAccessibility,
                secondaryAction = if (p.restrictedSettings) PhoneSetupCopy.APP_INFO to Fix.OpenAppInfo else null,
            )
            AccessibilityState.EnabledNotRunning -> when {
                p.userLocked -> Explanation(
                    tr(R.string.banner_a11y_locked), tr(R.string.banner_a11y_locked_detail), null, null,
                )
                p.restrictedSettings -> Explanation(
                    tr(R.string.banner_a11y_not_running), tr(R.string.explain_a11y_restricted_body),
                    PhoneSetupCopy.APP_INFO, Fix.OpenAppInfo,
                )
                else -> Explanation(
                    tr(R.string.banner_a11y_not_running), tr(R.string.explain_a11y_not_running_body),
                    tr(DeviceR.string.chat_go_settings), Fix.OpenAccessibility,
                )
            }
            AccessibilityState.On -> error("not a problem")
        }
        Problem.NoModel -> Explanation(
            tr(R.string.explain_no_model), tr(R.string.explain_no_model_body),
            tr(DesignR.string.add), Fix.AddModel,
        )
        Problem.FocusMayLeak -> Explanation(
            tr(R.string.explain_focus),
            tr(R.string.explain_focus_body, androidRelease),
            null, null,
        )
        is Problem.AttentionLowered -> Explanation(
            headsUpTitle(p), headsUpBody(p) + "\n\n" + headsUpPath(p), HEADS_UP_ACTION, headsUpFix(p),
        )
        Problem.NotificationsOff -> Explanation(
            tr(DeviceR.string.explain_notif), tr(R.string.explain_notif_body),
            tr(R.string.allow), Fix.AllowNotifications,
        )
    }

    
    fun sandboxCommand(command: String, network: Boolean): String = sandboxLine(tr(PlatformR.string.sandbox_command_prefix), command, 40, network)

    
    fun sandboxScript(network: Boolean): String = tr(PlatformR.string.sandbox_script) + if (network) " · $SANDBOX_ONLINE" else ""

    
    fun sandboxProgress(text: String, network: Boolean): String = sandboxLine("", text, 60, network)

    val SANDBOX_ONLINE: String get() = tr(PlatformR.string.sandbox_online)

    
    val RUNTIME_PREPARING: String get() = tr(PlatformR.string.runtime_preparing)

    private fun sandboxLine(prefix: String, text: String, max: Int, network: Boolean): String {
        val one = com.shlok.ezer.cap.sandbox.BridgeProtocol.cleanProgress(text.replace(Regex("\\s+"), " "))
        val cut = if (one.codePointCount(0, one.length) > max) one.substring(0, one.offsetByCodePoints(0, max)) + "…" else one
        return prefix + cut + if (network) " · $SANDBOX_ONLINE" else ""
    }
}
