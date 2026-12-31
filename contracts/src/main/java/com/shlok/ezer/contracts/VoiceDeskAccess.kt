package com.shlok.ezer.contracts

import com.shlok.ezer.core.engine.frontdesk.DeskBackground
import com.shlok.ezer.core.engine.frontdesk.DeskToolExecutor
import com.shlok.ezer.core.engine.frontdesk.DeskWords
import com.shlok.ezer.core.engine.frontdesk.FrontDesk

interface VoiceDeskAccess {
    fun desk(conversationId: String): FrontDesk
    fun executor(conversationId: String, words: DeskWords): DeskToolExecutor
    fun background(conversationId: String): DeskBackground
}
