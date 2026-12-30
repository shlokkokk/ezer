package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCandidatesTest {
    private val phone = listOf(
        "com.hihonor.calculator" to "Calculator",
        "com.hihonor.notepad" to "Notes",
        "com.hihonor.deskclock" to "Clock",
        "com.android.settings" to "Settings",
        "com.whatsapp" to "WhatsApp",
        "com.tencent.weread" to "Kindle",
        "com.instagram.android" to "Instagram",
        "com.hihonor.camera" to "Camera",
        "com.gorgeous.lite" to "Lightcam",
        "com.tencent.zebra" to "PicsDaily",
        "com.example.longcat" to "LongCat Ledger",
    )

    
    private val system = AppKindLookup { kind ->
        when (kind) {
            AppKind.CALCULATOR -> listOf("com.hihonor.calculator")
            AppKind.CLOCK -> listOf("com.hihonor.deskclock")
            AppKind.CAMERA -> listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra")
            AppKind.NOTES -> emptyList()
            else -> emptyList()
        }
    }

    private suspend fun pkgs(text: String, lookup: AppKindLookup? = system, covered: Set<String> = emptySet(), others: List<String> = emptyList()) =
        AppCandidates.resolve(text, phone, lookup, covered, others).map { it.pkg }

    @Test fun kindResolvedBySystem() = runTest {
        assertEquals(listOf("com.hihonor.calculator"), pkgs("Use the phone's built-in calculator to divide 98765 by 25"))
    }

    
    @Test fun kindWordDiffersFromLabel() = runTest {
        assertEquals(listOf("com.hihonor.notepad"), pkgs("Create a new note in the phone's built-in Notes"))
        assertEquals(listOf("com.hihonor.notepad"), pkgs("Create a new note"))
    }

    
    @Test fun genericLabelIsNotAName() = runTest {
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("Set an alarm for seven tomorrow morning"))
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("Set an alarm"))
    }

    @Test fun longerNameWins() = runTest {
        assertEquals(listOf("com.tencent.weread"), pkgs("Open Kindle and look at the bookshelf"))
        assertEquals(listOf("com.whatsapp"), pkgs("Send Max a WhatsApp message"))
    }

    
    @Test fun wordRightAfterAnotherAppNameBelongsToIt() = runTest {
        assertEquals(listOf("com.instagram.android"), pkgs("Post a note on Instagram"))
        assertEquals(emptyList<String>(), pkgs("Look at Goodreads notes", others = listOf("Goodreads")))
        assertEquals(listOf("com.instagram.android"), pkgs("Open the notes in Instagram"))
        assertEquals(listOf("com.whatsapp", "com.hihonor.calculator"), pkgs("Open WhatsApp and the calculator"))
    }

    
    @Test fun adjacentAppNamesBothCount() = runTest {
        assertEquals(listOf("com.instagram.android", "com.whatsapp"), pkgs("Check both Instagram and WhatsApp"))
    }

    
    @Test fun severalOfAKindAreAllListedUpToTheLimit() = runTest {
        assertEquals(listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra"), pkgs("Take a photo with the camera"))
        val crowded = AppKindLookup { if (it == AppKind.CAMERA) phone.map { p -> p.first } else emptyList() }
        assertEquals(emptyList<String>(), pkgs("Take a photo with the camera", crowded))
    }

    @Test fun thirdPartyLabelNotInKnowledge() = runTest {
        assertEquals(listOf("com.example.longcat"), pkgs("Log lunch for 30 dollars in LongCat Ledger"))
    }

    @Test fun alreadyCoveredOrNothingMatchedGivesNothing() = runTest {
        assertEquals(emptyList<String>(), pkgs("Open Instagram", covered = setOf("com.instagram.android")))
        assertEquals(emptyList<String>(), pkgs("What is the weather like today"))
        assertNull(AppCandidates.line(emptyList()))
    }

    
    @Test fun lookupFailureFallsBackToLabels() = runTest {
        val broken = AppKindLookup { error("no") }
        assertEquals(listOf("com.hihonor.calculator"), pkgs("Work it out with the calculator", broken))
        assertEquals(listOf("com.hihonor.calculator"), pkgs("Work it out with the calculator", null))
    }

    @Test fun englishNeedsWordBoundary() = runTest {
        val en = listOf("com.example.notes" to "Notes", "com.example.calc" to "Calculator")
        assertEquals(listOf("com.example.calc"), AppCandidates.resolve("open the calculator", en, null).map { it.pkg })
        assertEquals(emptyList<String>(), AppCandidates.resolve("check the denotes field", en, null).map { it.pkg })
    }

    @Test fun lineNamesLabelPackageAndKind() = runTest {
        val line = AppCandidates.line(AppCandidates.resolve("Work it out with the calculator", phone, system))!!
        assertTrue(line, line.endsWith("Calculator (com.hihonor.calculator, calculator)"))
    }
}
