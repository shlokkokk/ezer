package com.shlok.ezer.cap.sandbox

import kotlinx.serialization.Serializable

@Serializable
data class SharedFile(val name: String, val size: Long = 0, val savedAs: String = "", val uri: String = "", val sha256: String? = null)
