package com.shlok.ezer.core.learn.knowledge

data class ScriptState(val file: String, val runnable: Boolean, val reason: String?)

interface BundledScripts {
    
    fun offered(): Boolean

    
    suspend fun ready(): Boolean

    
    fun scripts(skillDir: String): List<ScriptState>
}
