package com.shlok.ezer.capsule

import android.content.Context
import com.shlok.ezer.contracts.CapsulePins
import com.shlok.ezer.contracts.CapsulePlace
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.settings.RecommendedTaskStore

class CapsuleMiniAppPins(private val app: Context, private val canTalk: () -> Boolean) : CapsulePins {
    private val prefs get() = CapsulePrefs.get(app)

    private fun slotOf(miniAppId: String) = LaunchSlot(LaunchEntry.MiniApp, miniAppId)

    override fun isPinned(miniAppId: String): Boolean = slotOf(miniAppId) in prefs.capsuleSlots()

    override fun places(miniAppNames: () -> Map<String, String>): List<CapsulePlace> {
        val slots = prefs.capsuleSlots()
        val saved = if (slots.none { it.entry == LaunchEntry.Saved }) emptyList()
        else (app as? RecommendedTaskStore.Owner)?.recommendedTasks?.run {
            ensureLoaded(seed = { TaskUiCopy.recommendationSeeds() }, retired = { TaskUiCopy.retiredRecommendationSeeds(app) })
            tasks.value
        }.orEmpty()
        val names = if (slots.none { it.entry == LaunchEntry.MiniApp }) emptyMap()
        else runCatching(miniAppNames).getOrDefault(emptyMap())
        return slots.map { slot ->
            val label = when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.title
                LaunchEntry.MiniApp -> names[slot.taskId]
                else -> null
            } ?: CapsuleLauncher.label(slot.entry)
            CapsulePlace(label, launchIcon(slot.entry))
        }
    }

    override fun pin(index: Int, miniAppId: String) {
        val now = prefs.capsuleSlots()
        val mine = slotOf(miniAppId)
        if (mine !in now) prefs.setCapsuleSlots(CapsuleLauncher.replace(now, index, mine))
    }

    override fun unpin(miniAppId: String) {
        val slots = prefs.capsuleSlots()
        val next = CapsuleLauncher.unpin(slots, miniAppId, canTalk())
        if (next != slots) prefs.setCapsuleSlots(next)
    }
}
