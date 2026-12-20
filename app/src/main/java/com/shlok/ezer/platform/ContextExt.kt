package com.shlok.ezer.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/**
 * Unwraps [ContextWrapper] layers to locate the hosting [Activity], or `null` if this context
 * is not backed by an activity (for example an application or service context).
 */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
