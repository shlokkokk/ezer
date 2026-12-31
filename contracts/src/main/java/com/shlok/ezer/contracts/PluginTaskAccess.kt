package com.shlok.ezer.contracts

import com.shlok.ezer.core.engine.skills.PluginSkills
import com.shlok.ezer.core.tool.PluginToolSpec
import com.shlok.ezer.core.tool.ScriptRunner

interface PluginTaskAccess {
    fun skillsSnapshot(): PluginSkills
    fun toolSpecs(): List<PluginToolSpec>
    fun scriptRunner(): ScriptRunner
    fun promptTransform(modelName: () -> String): suspend (String) -> String

    interface Owner {
        val pluginTaskAccess: PluginTaskAccess
    }
}
