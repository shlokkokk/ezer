package com.shlok.ezer.capsule.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.capsule.R
import com.shlok.ezer.capsule.CapsuleLauncher
import com.shlok.ezer.capsule.LaunchEntry
import com.shlok.ezer.capsule.LaunchSlot
import com.shlok.ezer.capsule.launchIcon
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.ReorderableRow
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.components.rememberReorderableRowsState
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.voice.SpeechChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

@Composable
fun CapsuleEntriesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val flags = remember { CapsulePrefs.get(context) }
    val store = remember {
        (context.applicationContext as? com.shlok.ezer.settings.RecommendedTaskStore.Owner)?.recommendedTasks?.apply {
            ensureLoaded(seed = { TaskUiCopy.recommendationSeeds() }, retired = { TaskUiCopy.retiredRecommendationSeeds(context.applicationContext) })
        }
    }
    val saved by remember(store) { store?.tasks ?: MutableStateFlow(emptyList()) }.collectAsStateWithLifecycle()
    val slots by remember(flags) { flags.capsuleSlotsChanges() }.collectAsStateWithLifecycle(flags.capsuleSlots())
    val holdToTalk by remember(flags) { flags.capsuleHoldToTalkChanges() }.collectAsStateWithLifecycle(flags.capsuleHoldToTalk())
    val speech by remember { (context.applicationContext as? com.shlok.ezer.voice.SpeechSettings.Owner)?.speech?.choice ?: MutableStateFlow(SpeechChoice.Off) }.collectAsStateWithLifecycle()
    val hasMiniApp = slots.any { it.entry == LaunchEntry.MiniApp }
    val miniApps by produceState<Map<String, String>?>(null, hasMiniApp) {
        value = if (!hasMiniApp) null else withContext(Dispatchers.IO) {
            MiniAppsAccess.of(context).namesOrNull()
        }
    }
    val shown = CapsuleLauncher.resolve(slots, saved, canTalk = speech != SpeechChoice.Off, miniApps = miniApps)
    var swapping by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val reorder = rememberReorderableRowsState(
        ids = slots.map(CapsuleLauncher::key), scroll = scroll,
        onStart = {},
        onSave = { order ->
            flags.setCapsuleSlots(CapsuleLauncher.reorder(slots, order))
            true
        },
    )
    val c = EzerTheme.colors

    PageScaffold(stringResource(DesignR.string.capsule_entries_title), onBack, scrollState = scroll,
        viewportModifier = Modifier.onGloballyPositioned { reorder.viewport = it.boundsInWindow() }) {
        GroupLabel(stringResource(R.string.capsule_entries_auto))
        GroupCard(note = stringResource(R.string.capsule_entries_auto_foot)) {
            ListRow(
                EzerIcons.Clock, stringResource(R.string.capsule_entries_status), stringResource(R.string.capsule_entries_status_detail),
                first = true, titleColor = c.ink3,
            )
            ListRow(EzerIcons.EyeOff, stringResource(R.string.capsule_arc_hide), stringResource(R.string.capsule_entries_hide_detail), titleColor = c.ink3)
        }

        GroupLabel(stringResource(R.string.capsule_entries_fixed))
        GroupCard(note = stringResource(R.string.capsule_entries_fixed_foot)) {
            slots.forEachIndexed { index, slot ->
                val id = CapsuleLauncher.key(slot)
                key(id) {
                    ReorderableRow(reorder, id, index, "capsule-entry-drag-$index") { first, dragHandle ->
                        val task = savedTask(slot, saved)
                        ListRow(
                            launchIcon(slot.entry), slotLabel(slot, task, miniApps),
                            subtitle = shown.getOrNull(index)?.takeIf { slot.entry.hasId && it != slot }
                                ?.let { stringResource(R.string.capsule_entries_deleted_detail, slotLabel(it, savedTask(it, saved), miniApps)) },
                            first = first, titleMaxLines = 1,
                            onClick = { if (!reorder.busy) swapping = index },
                            modifier = Modifier.testTag("capsule-entry-$index"),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (slots.size > CapsuleLauncher.MIN_SLOTS) {
                                    IconButton(
                                        onClick = { if (!reorder.busy) flags.setCapsuleSlots(CapsuleLauncher.removeSlot(slots, index)) },
                                        modifier = Modifier.testTag("capsule-entry-remove-$index"),
                                    ) {
                                        Icon(
                                            EzerIcons.Close,
                                            contentDescription = stringResource(R.string.capsule_entries_remove),
                                            modifier = Modifier.size(18.dp),
                                            tint = c.ink3,
                                        )
                                    }
                                }
                                dragHandle()
                            }
                        }
                    }
                }
            }
            if (slots.size < CapsuleLauncher.MAX_SLOTS) {
                ListRow(
                    EzerIcons.Plus,
                    stringResource(R.string.capsule_entries_add),
                    first = false,
                    titleColor = c.accent,
                    onClick = { if (!reorder.busy) adding = true },
                    modifier = Modifier.testTag("capsule-entry-add"),
                )
            }
        }

        GroupCard(note = stringResource(R.string.capsule_entries_hold_to_talk_foot)) {
            ListRow(
                EzerIcons.Mic, stringResource(DesignR.string.capsule_entries_hold_to_talk), first = true,
                onClick = { flags.setCapsuleHoldToTalk(!holdToTalk) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HOLD_TO_TALK),
            ) {
                EzerSwitch(holdToTalk, flags::setCapsuleHoldToTalk, Modifier.testTag("capsule-hold-to-talk"))
            }
        }
    }

    val index = swapping
    val current = index?.let(slots::getOrNull)
    if (index != null && current != null) {
        val title = stringResource(R.string.capsule_entries_swap, slotLabel(current, savedTask(current, saved), miniApps))
        val actions = CapsuleLauncher.candidates(slots, saved).map { candidate ->
            SheetAction(slotLabel(candidate, savedTask(candidate, saved)), launchIcon(candidate.entry)) {
                flags.setCapsuleSlots(CapsuleLauncher.replace(slots, index, candidate))
            }
        }
        ActionSheet(title, actions, onDismiss = { swapping = null })
    }
    if (adding) {
        val actions = CapsuleLauncher.candidatesForAdd(slots, saved).map { candidate ->
            SheetAction(slotLabel(candidate, savedTask(candidate, saved), miniApps), launchIcon(candidate.entry)) {
                flags.setCapsuleSlots(CapsuleLauncher.addSlot(slots, candidate))
            }
        }
        ActionSheet(stringResource(R.string.capsule_entries_add_title), actions, onDismiss = { adding = false })
    }
}

private fun savedTask(slot: LaunchSlot, saved: List<RecommendedTask>): RecommendedTask? =
    if (slot.entry == LaunchEntry.Saved) saved.firstOrNull { it.id == slot.taskId } else null

@Composable
private fun slotLabel(slot: LaunchSlot, task: RecommendedTask?, miniApps: Map<String, String>? = null): String = when (slot.entry) {
    LaunchEntry.MiniApp -> when (val name = miniAppSlotName(slot.taskId, miniApps)) {
        MiniAppSlotName.Loading -> CapsuleLauncher.label(slot.entry)
        is MiniAppSlotName.Named -> name.name
        MiniAppSlotName.Deleted -> stringResource(R.string.miniapp_capsule_deleted)
    }
    LaunchEntry.Saved -> task?.title ?: stringResource(R.string.capsule_entries_deleted)
    else -> CapsuleLauncher.label(slot.entry)
}

internal sealed interface MiniAppSlotName {
    data object Loading : MiniAppSlotName
    data class Named(val name: String) : MiniAppSlotName
    data object Deleted : MiniAppSlotName
}

internal fun miniAppSlotName(appId: String?, miniApps: Map<String, String>?): MiniAppSlotName = when {
    miniApps == null -> MiniAppSlotName.Loading
    else -> miniApps[appId]?.let(MiniAppSlotName::Named) ?: MiniAppSlotName.Deleted
}
