package com.shlok.ezer.i18n

import android.content.res.Resources
import com.shlok.ezer.platform.R
import java.util.Locale
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

interface UiTexts {
    fun string(@StringRes id: Int, args: Array<out Any?>): String
    fun plural(@PluralsRes id: Int, count: Int, args: Array<out Any?>): String
}

object UiText {
    @Volatile
    var source: UiTexts? = null

    internal fun require(): UiTexts = source ?: error("UiText.source is not installed")
}

fun tr(@StringRes id: Int, vararg args: Any?): String = UiText.require().string(id, args)

fun trPlural(@PluralsRes id: Int, count: Int, vararg args: Any?): String = UiText.require().plural(id, count, args)

class ResourceTexts(private val resources: () -> Resources) : UiTexts {
    override fun string(id: Int, args: Array<out Any?>): String =
        if (args.isEmpty()) resources().getString(id) else resources().getString(id, *args)

    override fun plural(id: Int, count: Int, args: Array<out Any?>): String =
        resources().getQuantityString(id, count, *(if (args.isEmpty()) arrayOf(count) else args))
}

fun uiLocale(): Locale = Locale.forLanguageTag(tr(R.string.ui_locale))
