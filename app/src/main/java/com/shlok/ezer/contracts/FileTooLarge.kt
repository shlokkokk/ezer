package com.shlok.ezer.contracts

import com.shlok.ezer.core.cap.sandbox.ShareRules

class FileTooLarge(val bytes: Long) : Exception("file is larger than ${ShareRules.MAX_BYTES shr 20} MB")
