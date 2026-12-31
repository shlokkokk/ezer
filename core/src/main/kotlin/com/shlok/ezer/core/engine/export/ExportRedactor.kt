package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.export.RedactionLevel
import com.shlok.ezer.core.engine.run.record.Redactor

/** Masks secrets, and personal data on request. Always runs on the full text, before anything is cut. */
object ExportRedactor {
    const val MASK = Redactor.MASK

    fun apply(text: String, level: RedactionLevel): String {
        if (text.isEmpty()) return text
        val secretFree = SecretText.mask(PageValues.plain(text))
        return if (level == RedactionLevel.SecretsAndPii) PersonalText.mask(secretFree) else secretFree
    }

    /** Parameters of a web address name their secrets, so more can be masked there than in plain text. */
    fun url(address: String, level: RedactionLevel): String =
        apply(Redactor.network(url = PageValues.plain(address)).url.orEmpty(), level)

    /** A masked name keeps its file ending, so the file still opens. */
    fun fileName(name: String, level: RedactionLevel): String {
        val dot = name.lastIndexOf('.')
        val ending = if (dot > 0) name.substring(dot) else ""
        val whole = apply(apply(name.removeSuffix(ending), level) + ending, level)
        return if (whole != name && ending.drop(1).lowercase() in ENDINGS && !whole.endsWith(ending)) whole + ending else whole
    }

    private val ENDINGS = (
        "jpg jpeg png webp gif bmp heic heif svg pdf txt md csv tsv json xml html htm doc docx xls xlsx ppt pptx odt ods odp rtf epub " +
            "zip gz tar 7z rar mp3 wav m4a ogg opus flac aac mp4 mov mkv webm avi 3gp apk vcf ics log py js ts kt java c cpp h sh yaml yml toml sql db"
        ).split(' ').toSet()
}

/** Puts [mask] in place of the [ranges], which are in order and do not overlap. */
internal fun String.masked(ranges: List<IntRange>, mask: String = ExportRedactor.MASK): String {
    if (ranges.isEmpty()) return this
    val source = this
    return buildString(length) {
        var at = 0
        for (range in ranges) {
            append(source, at, range.first).append(mask)
            at = range.last + 1
        }
        append(source, at, source.length)
    }
}
