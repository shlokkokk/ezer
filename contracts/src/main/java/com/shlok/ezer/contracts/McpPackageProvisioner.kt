package com.shlok.ezer.contracts

import com.shlok.ezer.core.engine.mcpclient.McpPackageSpec

interface McpPackageProvisioner {
    suspend fun prepare(workspace: String, spec: McpPackageSpec, confirmed: Boolean): List<String>
}
