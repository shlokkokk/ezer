package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.i18n.trPlural

object KeyPoolCopy {
    
    fun keys(count: Int): String = trPlural(R.plurals.model_keys_count, count)

    
    fun sectionTitle(count: Int): String = when (count) {
        0 -> tr(R.string.model_keys_title)
        1 -> tr(R.string.model_keys_pool_one)
        else -> tr(R.string.model_keys_pool_many, keys(count))
    }

    
    fun footerNote(count: Int): String? = when {
        count > 1 -> tr(R.string.model_keys_rotate_note)
        count == 1 -> tr(R.string.model_keys_add_more_note)
        else -> null
    }

    
    fun detectedAdd(count: Int): String = tr(R.string.model_keys_detected_add, keys(count))

    
    fun detectedChange(count: Int): String = trPlural(R.plurals.model_keys_detected_change, count)

    
    fun detectedSetup(count: Int): String = tr(R.string.model_keys_detected_setup, keys(count))

    
    fun addConfirm(count: Int, save: String): String =
        if (count > 1) trPlural(R.plurals.model_key_add_count, count) else save

    
    fun providerLine(line: String, count: Int): String =
        if (count > 1) tr(R.string.model_provider_line_pool, line, keys(count)) else line

    
    fun providersSubtitle(providers: Int, keysInPool: Int): String {
        if (providers == 0) return tr(R.string.model_providers_none)
        val count = trPlural(R.plurals.models_providers_count, providers)
        return if (keysInPool > 1) tr(R.string.model_providers_keys_in_pool, count, keys(keysInPool)) else count
    }
}
