package com.shlok.ezer.home

import com.shlok.ezer.chat.ConversationSummary
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.settings.RecommendedTask
import kotlinx.coroutines.flow.Flow

/** All that the home screen shows of Ezer. Others can see a home screen, so titles of chats are in it only with [titles] on. */
data class HomeFace(val name: String, val titles: Boolean, val task: Task?, val favourite: Favourite?, val chats: List<Chat>) {
    /** [id] is the chat it runs in. [others]: how many more tasks there are. */
    data class Task(val id: String, val needsUser: Boolean, val title: String?, val others: Int)

    /** A tap only writes [prompt] into the input box, so nothing starts by accident. */
    data class Favourite(val title: String, val prompt: String)

    data class Chat(val id: String, val title: String)

    companion object {
        const val CHATS = 3

        fun of(
            name: String, titles: Boolean, tasks: List<Pair<String, TaskState>>, chats: List<ConversationSummary>, saved: List<RecommendedTask>,
        ): HomeFace {
            val open = tasks.filter { (_, state) -> state !is TaskState.Terminal && state != TaskState.Idle }
            val first = open.firstOrNull { it.second.needsUser } ?: open.lastOrNull()
            val known = chats.associateBy { it.id }
            return HomeFace(
                name, titles,
                task = first?.let { (id, state) -> Task(id, state.needsUser, known[id]?.title?.takeIf { titles && it.isNotBlank() }, open.size - 1) },
                favourite = saved.firstOrNull()?.let { Favourite(it.title, it.prompt) },
                chats = if (titles) chats.filter { it.archivedAt == null && it.title.isNotBlank() }.sortedByDescending { it.updatedAt }.take(CHATS).map { Chat(it.id, it.title) } else emptyList(),
            )
        }
    }
}

private val TaskState.needsUser: Boolean
    get() = this is TaskState.WaitingInput || this is TaskState.WaitingConfirmation || this is TaskState.WaitingTakeover

/** Where the widget reads from. The system makes the widget, so nothing can be handed to it. */
interface HomeFaceOwner { val homeFace: Flow<HomeFace> }
