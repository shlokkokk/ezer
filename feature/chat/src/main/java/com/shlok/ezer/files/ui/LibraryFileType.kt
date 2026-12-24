package com.shlok.ezer.files.ui

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat

/** The library indexes names, so categories remain available for offline and missing files. */
internal enum class LibraryFileType(val label: () -> String) {
    Image(S.chat::fileLibraryTypeImage),
    Pdf(S.chat::fileLibraryTypePdf),
    Audio(S.chat::fileLibraryTypeAudio),
    Video(S.chat::fileLibraryTypeVideo),
    Other(S.chat::fileLibraryTypeOther);

    companion object {
        fun of(name: String): LibraryFileType {
            val extension = name.substringAfterLast('.', "").lowercase()
            if (name.lastIndexOf('.') <= 0) return Other
            return when (extension) {
                "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "avif", "ico", "tif", "tiff" -> Image
                "pdf" -> Pdf
                "mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "aif", "aiff", "amr", "mka" -> Audio
                "mp4", "m4v", "mov", "webm", "mkv", "avi", "3gp", "3g2", "wmv", "mpeg", "mpg", "ogv", "flv" -> Video
                else -> Other
            }
        }
    }
}
