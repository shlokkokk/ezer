package com.shlok.ezer.contracts

/**
 * Narrow lookup contract that maps a conversation ID to its project or workspace wire key.
 */
interface WorkspaceLookup {
    fun projectIdOf(conversationId: String): String?
    fun workspaceWireOf(conversationId: String): String
    fun isShared(conversationId: String): Boolean
}
