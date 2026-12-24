package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.strings.EnglishStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class KeyPoolCopyTest {
    @get:Rule val strings = EnglishStrings()

    @Test fun sectionTitleFollowsTheNumberOfKeys() {
        assertEquals("API keys", KeyPoolCopy.sectionTitle(0))
        assertEquals("API keys · 1 key", KeyPoolCopy.sectionTitle(1))
        assertEquals("API keys · 3 keys, used in turn", KeyPoolCopy.sectionTitle(3))
        assertEquals("API keys", KeyPoolCopy.sectionTitle(0))
        assertEquals("API keys · 1 key", KeyPoolCopy.sectionTitle(1))
        assertEquals("API keys · 3 keys, used in turn", KeyPoolCopy.sectionTitle(3))
    }

    @Test fun footerNoteOnlyOnceAKeyExists() {
        assertNull(KeyPoolCopy.footerNote(0))
        assertEquals("With more than one key, Ezer goes on with the next when one is at its limit.", KeyPoolCopy.footerNote(1))
        assertEquals("Ezer uses the keys in turn. A key that is at its limit or does not answer is left out until it works again.",
            KeyPoolCopy.footerNote(2))
        assertNull(KeyPoolCopy.footerNote(0))
        assertEquals("With more than one key, Ezer goes on with the next when one is at its limit.", KeyPoolCopy.footerNote(1))
        assertEquals("Ezer uses the keys in turn. A key that is at its limit or does not answer is left out until it works again.", KeyPoolCopy.footerNote(3))
    }

    @Test fun pastedKeyCountsAreSaidWhereverKeysArePasted() {
        assertEquals("2 keys found. All of them will be added.", KeyPoolCopy.detectedAdd(2))
        assertEquals("3 API keys found, used in turn", KeyPoolCopy.detectedChange(3))
        assertEquals("2 keys found. Ezer uses them in turn and skips one that is at its limit.", KeyPoolCopy.detectedSetup(2))
        assertEquals("2 keys found. All of them will be added.", KeyPoolCopy.detectedAdd(2))
        assertEquals("3 API keys found, used in turn", KeyPoolCopy.detectedChange(3))
        assertEquals("2 keys found. Ezer uses them in turn and skips one that is at its limit.", KeyPoolCopy.detectedSetup(2))
    }

    @Test fun addConfirmNamesTheCountOnlyForSeveralKeys() {
        assertEquals("Save", KeyPoolCopy.addConfirm(1, "Save"))
        assertEquals("Add 3 keys", KeyPoolCopy.addConfirm(3, "Save"))
        assertEquals("save", KeyPoolCopy.addConfirm(1, "save"))
        assertEquals("Add 3 keys", KeyPoolCopy.addConfirm(3, "save"))
    }

    @Test fun providerLineNamesThePoolOnlyForSeveralKeys() {
        assertEquals("deepseek-chat", KeyPoolCopy.providerLine("deepseek-chat", 1))
        assertEquals("deepseek-chat · 2 keys", KeyPoolCopy.providerLine("deepseek-chat", 2))
        assertEquals("deepseek-chat", KeyPoolCopy.providerLine("deepseek-chat", 0))
        assertEquals("deepseek-chat · 2 keys", KeyPoolCopy.providerLine("deepseek-chat", 2))
    }

    @Test fun providersSubtitleCountsProvidersWithThePluralForms() {
        assertEquals("No providers connected", KeyPoolCopy.providersSubtitle(0, 0))
        assertEquals("1 provider · 3 keys", KeyPoolCopy.providersSubtitle(1, 3))
        assertEquals("2 providers · 5 keys", KeyPoolCopy.providersSubtitle(2, 5))
        assertEquals("2 providers", KeyPoolCopy.providersSubtitle(2, 1))
        assertEquals("No providers connected", KeyPoolCopy.providersSubtitle(0, 0))
        assertEquals("1 provider · 3 keys", KeyPoolCopy.providersSubtitle(1, 3))
        assertEquals("2 providers", KeyPoolCopy.providersSubtitle(2, 1))
    }
}
