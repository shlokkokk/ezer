package com.shlok.ezer.chat

import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.core.agent.Turn

/** Pure record-list transforms used by [ConversationStore] under its single monitor lock. */
internal object ConversationRecords {
    fun insertByTime(
        records: List<Pair<Turn, List<SharedFile>>>,
        record: Pair<Turn, List<SharedFile>>,
    ): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
    }

    fun editUserText(
        records: List<Pair<Turn, List<SharedFile>>>,
        turnIndex: Int,
        newUserText: String,
        maxEditHistory: Int,
    ): List<Pair<Turn, List<SharedFile>>> {
        val updated = records.toMutableList()
        updated[turnIndex] = updated[turnIndex].let { (t, fs) ->
            val history = (t.editHistory + t.userText).takeLast(maxEditHistory)
            t.copy(userText = newUserText, edited = true, editHistory = history) to fs
        }
        return updated
    }

    fun stripMemoryIds(
        records: List<Pair<Turn, List<SharedFile>>>,
        ids: Set<String>?,
    ): List<Pair<Turn, List<SharedFile>>> {
        fun keep(m: String) = ids != null && m !in ids
        return records.map { (t, fs) ->
            t.copy(
                memoryNotes = t.memoryNotes.filter { keep(it.memoryId) },
                usedMemory = t.usedMemory.filter(::keep),
            ) to fs
        }
    }
}
