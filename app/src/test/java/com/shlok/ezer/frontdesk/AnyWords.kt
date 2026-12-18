package com.shlok.ezer.frontdesk

import com.shlok.ezer.core.frontdesk.DeskWords

object AnyWords : DeskWords {
    override fun said(fragment: String): String = fragment
    override fun saidNow(fragment: String): String = fragment
}
