package com.shlok.ezer.contracts

/** The last failed sign-in, as shown in the diagnostics text. */
data class ChatGptSignInFailureRecord(val atMs: Long, val kind: String, val code: String?, val detail: String)
