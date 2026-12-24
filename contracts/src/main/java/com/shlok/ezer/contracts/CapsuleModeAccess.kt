package com.shlok.ezer.contracts

interface CapsuleModeAccess {
    fun currentModeName(): String
    fun setModeByName(name: String): String?

    interface Owner {
        val capsuleModeAccess: CapsuleModeAccess
    }
}
