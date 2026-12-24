package com.shlok.ezer.cap.phone.shell

import kotlinx.coroutines.flow.StateFlow
import com.shlok.ezer.shell.IEzerShell

interface ShellBinding {
    
    val shell: StateFlow<IEzerShell?>

    
    val dropped: StateFlow<Boolean>

    fun bind()

    
    fun unbind()

    
    fun reconnect()
}
