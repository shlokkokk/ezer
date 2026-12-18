package com.shlok.ezer.cap.phone.shell

internal object ShellClip {
    enum class Read {
        
        Empty,
        
        Has,
        
        Unreadable,
    }

    fun read(clipPresent: Boolean, hasPrimaryClip: Boolean, descriptionPresent: Boolean): Read = when {
        clipPresent -> Read.Has
        hasPrimaryClip || descriptionPresent -> Read.Unreadable
        else -> Read.Empty
    }

    
    enum class Now { Ours, Empty, Other, Unreadable }

    enum class Restore {
        
        PutBack,
        
        Clear,
        
        Leave,
    }

    
    fun restore(priorEmpty: Boolean, now: Now): Restore = when (now) {
        Now.Ours -> if (priorEmpty) Restore.Clear else Restore.PutBack
        Now.Empty -> if (priorEmpty) Restore.Leave else Restore.PutBack
        Now.Other, Now.Unreadable -> Restore.Leave
    }
}
