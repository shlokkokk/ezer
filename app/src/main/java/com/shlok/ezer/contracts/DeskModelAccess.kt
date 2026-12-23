package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.model.ChatModel

interface DeskModelAccess {
    fun model(context: Context, effortCap: ((String?) -> String?)? = null): ChatModel?
    val phoneEffortCap: (String?) -> String?

    interface Owner {
        val deskModelAccess: DeskModelAccess
    }
}
