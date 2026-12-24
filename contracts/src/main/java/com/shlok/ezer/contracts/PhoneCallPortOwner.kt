package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.calls.PhoneCallPort

/** Narrow provider of [PhoneCallPort] when phone-call capability is enabled. */
interface PhoneCallPortOwner {
    fun activeCallPortOrNull(): PhoneCallPort?

    companion object {
        fun ofOrNull(context: Context): PhoneCallPortOwner? =
            context.applicationContext as? PhoneCallPortOwner
    }
}
