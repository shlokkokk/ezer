package com.shlok.ezer.chat

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    val restoredAt: Long? = null,
    val projectId: String? = null,
    val turnCount: Int = 0,
    val via: String? = null,
) {
    val origin: Origin? get() = via?.takeIf { it.isNotBlank() }?.let { Origin.Via(it) }
        ?: Origin.Computer.takeIf { com.shlok.ezer.core.engine.remote.RemoteTaskService.isConversation(id) }

    sealed interface Origin {
        data class Via(val name: String) : Origin
        data object Computer : Origin
    }
}

data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

data class PersonaSwitch(val at: Long, val from: String?, val to: String)

data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

data class PageOrigin(val url: String, val host: String, val title: String = "")
