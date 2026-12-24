package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.components.LocalFocusTarget
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.device.CredentialUnlock
import com.shlok.ezer.settings.DeviceAccessSettings
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.task.TriggerRuntime
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

@Composable
fun ScreenOffGroup(settings: DeviceAccessSettings, onOpenPermission: (String) -> Unit) {
    val readiness = rememberScreenOffReadiness(settings)
    val missing = buildList {
        if (readiness.battery == PlanBatteryPolicy.Restricted) add(SettingsFocusKey.SCREEN_OFF_BATTERY)
        if (!readiness.exactAlarm) add(SettingsFocusKey.SCREEN_OFF_ALARM)
    }

    GroupLabel(S.design.plansScreenOffTitle)
    GroupCard(note = S.task.plansScreenOffFoot) {
        DeviceAccessSection(settings, unlockSupported = CredentialUnlock.supported())
        if (missing.isNotEmpty()) ListRow(
            EzerIcons.Exclaim, S.task.permScreenOffHint(count = missing.size), tone = TileTone.Warn,
            onClick = { onOpenPermission(missing.first()) },
            modifier = Modifier.testTag("plan-screen-off-permissions"),
        ) {
            RowValue(S.design.permGo, ValueTone.Link)
            RowChevron()
        }
    }
}

@Composable
private fun rememberScreenOffReadiness(settings: DeviceAccessSettings): ScreenOffReadiness {
    val context = LocalContext.current
    val config by settings.config.collectAsStateWithLifecycle()
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    val system = remember(resumes) { readSystem(context) }
    return ScreenOffReadiness(system.exactAlarm, system.battery, unlockReadiness(config, system.deviceSecure, CredentialUnlock.supported()))
}

@Composable
internal fun ScreenOffSummaryRow(settings: DeviceAccessSettings, onClick: () -> Unit) {
    val pending = rememberScreenOffReadiness(settings).pending
    if (pending == 0) return
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(EzerIcons.Alarm, S.task.plansScreenOffRow, first = true, onClick = onClick, modifier = Modifier.testTag("plan-screen-off")) {
            RowValue(S.task.plansScreenOffPending(count = pending), ValueTone.Warn)
            RowChevron()
        }
    }
}

private data class SystemState(val exactAlarm: Boolean, val battery: PlanBatteryPolicy, val deviceSecure: Boolean)

private fun readSystem(context: Context): SystemState {
    val battery = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PlanBatteryPolicy.Restricted
            power == null -> PlanBatteryPolicy.Unknown
            power.isIgnoringBatteryOptimizations(context.packageName) -> PlanBatteryPolicy.Unrestricted
            else -> PlanBatteryPolicy.Managed
        }
    }.getOrDefault(PlanBatteryPolicy.Unknown)
    val secure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    return SystemState(TriggerRuntime.canScheduleExactly(context), battery, secure)
}
