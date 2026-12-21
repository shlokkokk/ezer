package com.shlok.ezer.takeover

import android.app.Activity
import android.os.Bundle

class TakeoverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.let { TakeoverHost.current?.handleAction(this, it) }
        finish()
    }
}
