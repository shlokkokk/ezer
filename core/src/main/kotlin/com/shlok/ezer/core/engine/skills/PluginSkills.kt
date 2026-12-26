package com.shlok.ezer.core.engine.skills

import com.shlok.ezer.core.learn.knowledge.GuideInfo

const val PLUGIN_KIND = "plugin"

interface PluginSkills {
    fun entries(): List<GuideInfo>
    fun read(info: GuideInfo, file: String): String?
}
