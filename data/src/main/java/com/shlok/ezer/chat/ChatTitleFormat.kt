package com.shlok.ezer.chat

import com.shlok.ezer.core.engine.agent.talk.AttachedPage
import com.shlok.ezer.core.engine.agent.talk.AttachmentLines
import com.shlok.ezer.core.engine.agent.talk.QuoteMessage
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.i18n.TaskUiCopy
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.data
import com.shlok.ezer.strings.platform

object ChatTitleFormat {
    private val TAG: String get() = S.platform.screenTag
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
            photos.isNotEmpty() && files.isNotEmpty() -> S.data.attachPhotosAndFiles
            photos.size == 1 -> S.data.attachPhoto
            photos.isNotEmpty() -> S.data.attachNPhotos(count = photos.size)
            files.size == 1 -> files[0].first.substringAfterLast('/')
            files.isNotEmpty() -> S.data.attachFileAndMore(file = files[0].first.substringAfterLast('/'), count = files.size)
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
