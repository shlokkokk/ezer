package com.shlok.ezer.cap.sandbox

sealed interface WorkspaceKey {
    val wire: String

    data class Conversation(val id: String) : WorkspaceKey {
        override val wire: String get() = id
    }

    data class Project(val id: String) : WorkspaceKey {
        init {
            require(isValidProjectId(id)) { "invalid project workspace id: $id" }
        }

        override val wire: String get() = "$PROJECT_PREFIX$id"
    }

    companion object {
        private const val PROJECT_PREFIX = "p:"
        private val PROJECT_ID = Regex("[A-Za-z0-9_-]{1,64}")

        
        fun isValidProjectId(id: String?): Boolean = id != null && PROJECT_ID.matches(id)

        fun parse(wire: String): WorkspaceKey =
            if (wire.startsWith(PROJECT_PREFIX)) {
                val id = wire.removePrefix(PROJECT_PREFIX)
                if (isValidProjectId(id)) Project(id) else Conversation(wire)
            } else {
                Conversation(wire)
            }
    }
}
