package com.shlok.ezer.i18n

import java.util.Locale

/** File and storage sizes as shown to the user. */
fun byteSize(bytes: Long): String = when {
    bytes >= (1L shl 30) - (1L shl 20) / 20 -> "%.1f GB".format(Locale.ROOT, bytes.toDouble() / (1L shl 30))
    bytes >= (1L shl 20) - 512 -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / (1L shl 20))
    bytes >= 1L shl 10 -> "%.0f KB".format(Locale.ROOT, bytes.toDouble() / (1L shl 10))
    else -> "$bytes B"
}
