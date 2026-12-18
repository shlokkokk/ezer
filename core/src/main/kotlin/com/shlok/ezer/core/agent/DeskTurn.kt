package com.shlok.ezer.core.agent

object DeskTurn {
    const val STATUS = "desk"
    const val REPORT_STATUS = "desk_report"

    
    const val RUN_PREFIX = "desk:"

    fun isDesk(t: Turn): Boolean = t.status == STATUS || t.status == REPORT_STATUS

    
    fun failure(t: Turn): String? = t.note?.takeIf { t.status == STATUS }
}
