package com.shlok.ezer.contracts

import com.shlok.ezer.core.cap.mcp.McpResultStore

interface McpResultStoreFactory {
    fun open(workspaceKeyWire: String): McpResultStore

    interface Owner {
        val mcpResultStoreFactory: McpResultStoreFactory
    }
}
