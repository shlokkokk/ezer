package com.shlok.ezer.chat

import com.shlok.ezer.data.R
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.core.agent.AttachedPage
import com.shlok.ezer.core.agent.AttachmentLines
import com.shlok.ezer.core.agent.QuoteMessage
import com.shlok.ezer.core.miniapp.PageValues
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural

object ChatTitleFormat {
    private val TAG: String get() = tr(PlatformR.string.screen_tag)
    private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")

    fun isPhotoFileName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in imageExtensions

    fun plainAttachments(text: String): String {
        val parsed = AttachmentLines.parse(text)
        if (parsed.files.isEmpty()) return text
        if (parsed.words.isNotEmpty()) return parsed.words
        val photos = parsed.files.filter { isPhotoFileName(it.first.substringAfterLast('/')) }
        val files = parsed.files.filterNot { isPhotoFileName(it.first.substringAfterLast('/')) }
        return when {
            photos.isNotEmpty() && files.isNotEmpty() -> tr(R.string.attach_photos_and_files)
            photos.size == 1 -> tr(R.string.attach_photo)
            photos.isNotEmpty() -> trPlural(R.plurals.attach_n_photos, photos.size)
            files.size == 1 -> files[0].first.substringAfterLast('/')
            files.isNotEmpty() -> tr(R.string.attach_file_and_more, files[0].first.substringAfterLast('/'), files.size)
            else -> ""
        }
    }

    fun plainTitle(text: String): String =
        TaskUiCopy.plainGoal(plainAttachments(QuoteMessage.words(AttachedPage.words(PageValues.plain(text))))) { TAG }
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
}
