package com.shlok.ezer.chat.ui

import com.shlok.ezer.chat.ChatTarget

import com.shlok.ezer.cap.phone.setup.PhoneSetupPrompt
import com.shlok.ezer.cap.web.KeptPage
import com.shlok.ezer.chat.Exchange
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.engine.frontdesk.DeskTaskView
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState

internal fun phoneSetupRow(need: PhoneSetupPrompt.Need?, conversationId: String?, exchanges: List<Exchange>): Int? {
    if (need == null || exchanges.isEmpty()) return null
    if (need.conversationId != null && need.conversationId != conversationId) return null
    val match = need.runId?.let { rid -> exchanges.indexOfFirst { it.runId == rid } } ?: -1
    return if (match >= 0) match else -1
}

internal fun chatItemKeys(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
    desk: DeskCards = DeskCards.None,
): List<String> = buildList {
    if (exchanges.isEmpty() && !hasBlocked && calls.isEmpty()) add("empty")
    exchanges.forEachIndexed { index, ex ->
        calls.before(index).forEach { add(it.key) }
        if (timeMarkAt(exchanges, index, calls) != null) add(timeMarkKey(index))
        if (ex.deskReply != null) {
            if (ex.goal.isNotEmpty()) add("u$index")
            add("r$index")
            desk.at(index).forEach { add(deskCardKey(it.taskId)) }
            if (ex.deskPhotos.isNotEmpty()) add("p$index")
            if (ex.deskVideos.isNotEmpty()) add("vi$index")
            if (ex.miniapps.isNotEmpty()) add("ma$index")
            if (ex.files.isNotEmpty()) add("f$index")
            return@forEachIndexed
        }
        if (ex.goal.isNotEmpty()) add("u$index")
        ex.steers.filterNot { it.state == SteerState.Withdrawn }.forEach { note -> add("m$index-${note.id}") }
        if (directCardShown(ex)) add("s$index")
        if (!ex.draft.isNullOrBlank()) add("d$index")
        add("r$index")
        if (KeptRow.of(ex, kept) != null) add("k$index")
        if (ex.audios.isNotEmpty()) add("au$index")
        if (ex.photos.isNotEmpty()) add("p$index")
        if (ex.videos.isNotEmpty()) add("vi$index")
        if (ex.miniapps.isNotEmpty()) add("ma$index")
        if (ex.files.isNotEmpty()) add("f$index")
        if (ex.runId != null && (ex.memoryNotes.isNotEmpty() || ex.skillNotes.isNotEmpty())) add("m$index")
        if (phoneSetupRow == index) add("ps$index")
    }
    calls.tail.forEach { add(it.key) }
    needs.forEach { add(needCardKey(it)) }
    if (phoneSetupRow == -1 && exchanges.isNotEmpty()) add("phone-setup")
    if (hasBlocked) add("blocked")
}

internal fun chatItemCount(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
    desk: DeskCards = DeskCards.None,
): Int = chatItemKeys(exchanges, kept, phoneSetupRow, hasBlocked, calls, needs, desk).size

internal class DeskCards private constructor(private val byTurn: Map<Int, List<DeskTaskView>>) {
    fun at(turn: Int): List<DeskTaskView> = byTurn[turn].orEmpty()

    
    val carded: Set<String> = byTurn.values.flatten().mapTo(HashSet()) { it.taskId }

    companion object {
        val None = DeskCards(emptyMap())

        fun of(exchanges: List<Exchange>, views: List<DeskTaskView>): DeskCards {
            if (views.isEmpty()) return None
            val byId = views.associateBy { it.taskId }
            val seen = HashSet<String>()
            val byTurn = HashMap<Int, List<DeskTaskView>>()
            exchanges.forEachIndexed { i, ex ->
                if (ex.deskReply == null) return@forEachIndexed
                val cards = ex.deskCards.mapNotNull { id -> byId[id]?.takeIf { seen.add(id) } }
                if (cards.isNotEmpty()) byTurn[i] = cards
            }
            return DeskCards(byTurn)
        }
    }
}

internal fun deskCardKey(taskId: String) = "dt-$taskId"

internal fun needCardKey(taskId: String) = "need-$taskId"

internal const val TIME_MARK_GAP_MS = 5 * 60_000L

internal fun timeMarkKey(index: Int) = "t$index"

internal val Exchange.timeMs: Long? get() = atMs ?: startedAt.takeIf { it > 0L }

internal fun timeMarkAt(exchanges: List<Exchange>, index: Int, calls: CallMarks): Long? {
    if (calls.before(index).isNotEmpty()) return null
    val at = exchanges.getOrNull(index)?.timeMs ?: return null
    val previous = (index - 1 downTo 0).firstNotNullOfOrNull { exchanges[it].timeMs }
    return at.takeIf { previous == null || at - previous > TIME_MARK_GAP_MS }
}

internal fun chatTargetKey(exchanges: List<Exchange>, target: ChatTarget): String? {
    if (target is ChatTarget.Call) return callStartKey(target.callId)
    val turn = target.turnIndex
    val ex = exchanges.getOrNull(turn) ?: return null
    return when (target) {
        is ChatTarget.Message -> {
            val note = target.steerIndex?.let { visibleSteer(ex, it) }
            val showSteps = ex.status.isActive() && !(ex.status == ExchangeStatus.Working && !ex.draft.isNullOrBlank())
            if (target.steerIndex != null && note != null && !showSteps) "m$turn-${note.id}" else turnStartKey(turn, ex)
        }
        is ChatTarget.Reply -> turnStartKey(turn, ex)
        is ChatTarget.Files -> if (ex.files.isNotEmpty()) "f$turn" else turnStartKey(turn, ex)
        is ChatTarget.Status -> "r$turn"
        is ChatTarget.Call -> callStartKey(target.callId)
    }
}

private fun visibleSteer(ex: Exchange, index: Int): SteerNote? =
    ex.steers.filterNot { it.state == SteerState.Withdrawn }.getOrNull(index)

private fun turnStartKey(turnIndex: Int, ex: Exchange): String =
    if (ex.goal.isNotEmpty()) "u$turnIndex" else "r$turnIndex"

private val ChatTarget.turnIndex: Int
    get() = when (this) {
        is ChatTarget.Message -> this.turnIndex
        is ChatTarget.Reply -> this.turnIndex
        is ChatTarget.Files -> this.turnIndex
        is ChatTarget.Status -> this.turnIndex
        is ChatTarget.Call -> -1
    }
