package com.shlok.ezer.settings

data class MemorySwitches(
    
    val useMemory: Boolean = true,
    
    val autoRemember: Boolean = true,
    
    val learnSkills: Boolean = true,
    
    val rememberTasks: Boolean = true,
) {
    val taskMemoryEnabled: Boolean get() = useMemory && rememberTasks
}
