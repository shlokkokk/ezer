package com.shlok.ezer.core.engine.sandbox

/** What a file is: pictures by their first bytes, the rest by their name. */
internal object FileTypes {
    private const val UNKNOWN = "application/octet-stream"
    private const val OFFICE = "application/vnd.openxmlformats-officedocument"

    private val BY_ENDING = mapOf(
        "pdf" to "application/pdf", "zip" to "application/zip", "gz" to "application/gzip", "tar" to "application/x-tar", "7z" to "application/x-7z-compressed",
        "docx" to "$OFFICE.wordprocessingml.document", "xlsx" to "$OFFICE.spreadsheetml.sheet", "pptx" to "$OFFICE.presentationml.presentation",
        "doc" to "application/msword", "xls" to "application/vnd.ms-excel", "ppt" to "application/vnd.ms-powerpoint",
        "apk" to "application/vnd.android.package-archive", "sqlite" to "application/vnd.sqlite3", "db" to "application/vnd.sqlite3",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "m4a" to "audio/mp4", "ogg" to "audio/ogg", "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
        "ttf" to "font/ttf", "otf" to "font/otf",
    )

    fun of(path: String, start: ByteArray): String = picture(start) ?: BY_ENDING[path.substringAfterLast('/').substringAfterLast('.', "").lowercase()] ?: UNKNOWN

    /** One of the kinds a model can look at, or null. */
    fun picture(start: ByteArray): String? = when {
        start.has(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
        start.has(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
        start.has(0, 0x52, 0x49, 0x46, 0x46) && start.has(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
        start.has(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif"
        else -> null
    }

    private fun ByteArray.has(at: Int, vararg wanted: Int) = size >= at + wanted.size && wanted.indices.all { this[at + it].toInt() and 0xFF == wanted[it] }
}
