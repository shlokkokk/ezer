package com.shlok.ezer.cap.sandbox

import android.content.Context

/** Supplied by the app shell so sandbox code reads proxy settings without depending on `settings`. */
@Volatile
var sandboxProxyProvider: (Context) -> String = { "" }
