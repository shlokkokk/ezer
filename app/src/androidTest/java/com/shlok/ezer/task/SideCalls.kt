package com.shlok.ezer.task

import com.shlok.ezer.core.engine.prompt.Prompts

object SideCalls {
    private val MAIN_MARK by lazy { Prompts.system("identity").substringAfter("{{assistant}}").lineSequence().first().trim() }

    
    fun isMain(system: String): Boolean = MAIN_MARK in system

    
    fun isRole(system: String, role: String): Boolean = head(role) in system

    
    fun reply(system: String): String = when {
        isRole(system, "task_stages") -> "[]"
        isRole(system, "conversation_title") -> "Test chat"
        isRole(system, "intent_gate") -> "ACT"
        isRole(system, "verifier") -> ScriptedModel.PASS
        else -> "{}"
    }

    private fun head(role: String) = Prompts.role(role).lineSequence().first { it.isNotBlank() }.trim()
}
