package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

object KeyPoolCopy {
    
    fun keys(count: Int): String = S.settings.modelKeysCount(count = count)

    
    fun sectionTitle(count: Int): String = when (count) {
        0 -> S.settings.modelKeysTitle
        1 -> S.settings.modelKeysPoolOne
        else -> S.settings.modelKeysPoolMany(keys = keys(count))
    }

    
    fun footerNote(count: Int): String? = when {
        count > 1 -> S.settings.modelKeysRotateNote
        count == 1 -> S.settings.modelKeysAddMoreNote
        else -> null
    }

    
    fun detectedAdd(count: Int): String = S.settings.modelKeysDetectedAdd(keys = keys(count))

    
    fun detectedChange(count: Int): String = S.settings.modelKeysDetectedChange(count = count)

    
    fun detectedSetup(count: Int): String = S.settings.modelKeysDetectedSetup(keys = keys(count))

    
    fun addConfirm(count: Int, save: String): String =
        if (count > 1) S.settings.modelKeyAddCount(count = count) else save

    
    fun providerLine(line: String, count: Int): String =
        if (count > 1) S.settings.modelProviderLinePool(provider = line, keys = keys(count)) else line

    
    fun providersSubtitle(providers: Int, keysInPool: Int): String {
        if (providers == 0) return S.settings.modelProvidersNone
        val count = S.settings.modelsProvidersCount(providers = providers)
        return if (keysInPool > 1) S.settings.modelProvidersKeysInPool(providers = count, keys = keys(keysInPool)) else count
    }
}
