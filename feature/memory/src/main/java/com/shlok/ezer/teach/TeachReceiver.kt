package com.shlok.ezer.teach

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class TeachReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val runtime = TeachRuntime.orNull(context) ?: return
        when (intent.action) {
            TeachNotifier.PAUSE -> runtime.pause()
            TeachNotifier.RESUME -> runtime.resume()
            TeachNotifier.END -> runtime.end()
            TeachNotifier.DISCARD -> runtime.discard()
        }
    }
}
