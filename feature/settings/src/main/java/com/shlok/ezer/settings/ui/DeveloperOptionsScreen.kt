package com.shlok.ezer.settings.ui

import com.shlok.ezer.platform.AppLaunch
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.agent.SpeedFlags
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

data class DevSwitch(
    val id: String, val title: String, val subtitle: String, val checked: Boolean, val change: (Boolean) -> SpeedFlags,
)

object DeveloperSwitches {
    fun experimental(flags: SpeedFlags): List<DevSwitch> = listOf(
        DevSwitch("deep-links", S.settings.devDeepLinks, S.settings.devDeepLinksSub, flags.deepLinks) { flags.copy(deepLinks = it) },
    )
}

data class GroundingSetting(val model: String, val verified: Boolean)

object GroundingCopy {
    val GROUP: String get() = S.settings.capVision
    val TITLE: String get() = S.settings.devGrounding

    fun subtitle(model: String) = S.settings.devGroundingSub(model = model)
}

@Composable
fun DeveloperOptionsScreen(
    speed: SpeedFlags,
    onSpeed: (SpeedFlags) -> Unit,
    onBack: () -> Unit,
    grounding: GroundingSetting? = null,
    onGrounding: (Boolean) -> Unit = {},
    onOpenRunStats: (() -> Unit)? = null,
    
    onOpenProactiveDiag: (() -> Unit)? = null,
    
    onMiniAppSelfTest: (suspend () -> List<String>)? = null,
    traceRows: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val gallery = remember(context) { AppLaunch.componentGallery(context) }
    var selfTest by remember { mutableStateOf<String?>(null) }
    PageScaffold(S.settings.developer, onBack, scrollState = scrollState) {
        GroupLabel(S.settings.devExperiments)
        GroupCard {
            DeveloperSwitches.experimental(speed).forEachIndexed { i, s ->
                ListRow(null, s.title, s.subtitle, first = i == 0, onClick = { onSpeed(s.change(!s.checked)) }) {
                    EzerSwitch(s.checked, { onSpeed(s.change(it)) }, Modifier.testTag("dev-${s.id}"))
                }
            }
            if (grounding != null) {
                ListRow(null, GroundingCopy.TITLE, GroundingCopy.subtitle(grounding.model), onClick = { onGrounding(!grounding.verified) }) {
                    EzerSwitch(grounding.verified, onGrounding, Modifier.testTag("dev-grounding-verified"))
                }
            }
        }
        GroupLabel(S.settings.devRunLog)
        GroupCard {
            traceRows?.invoke()
            if (onOpenRunStats != null) {
                ListRow(null, S.design.metricsTitle, onClick = onOpenRunStats) { RowChevron() }
            }
            if (onOpenProactiveDiag != null) {
                ListRow(null, S.design.proactiveDiagTitle, onClick = onOpenProactiveDiag, modifier = Modifier.testTag("dev-proactive-diag")) { RowChevron() }
            }
        }
        if (onMiniAppSelfTest != null || gallery != null) {
            GroupLabel(S.settings.devTools)
            GroupCard {
                if (onMiniAppSelfTest != null) {
                    val running = S.settings.devMiniappSelftestRunning
                    val passed = S.settings.devMiniappSelftestPassed
                    ListRow(
                        null, S.settings.devMiniappSelftest, selfTest ?: S.settings.devMiniappSelftestSub, first = true,
                        onClick = {
                            if (selfTest != running) {
                                selfTest = running
                                scope.launch {
                                    val fails = runCatching { onMiniAppSelfTest() }.getOrElse { listOf("self-test crashed: $it") }
                                    selfTest = if (fails.isEmpty()) passed else S.settings.devMiniappSelftestFailed(count = fails.size, checks = fails.joinToString("; "))
                                }
                            }
                        },
                        modifier = Modifier.testTag("dev-miniapp-selftest"),
                    ) { RowChevron() }
                }
                if (gallery != null) {
                    ListRow(
                        null, S.settings.devComponentGallery, S.settings.devComponentGallerySub, first = onMiniAppSelfTest == null,
                        onClick = { context.startActivity(gallery) }, modifier = Modifier.testTag("dev-component-gallery"),
                    ) { RowChevron() }
                }
            }
        }
    }
}
