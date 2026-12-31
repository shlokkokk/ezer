package com.shlok.ezer.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    @Test
    fun comparesNumericParts() {
        assertTrue(AppVersion.isNewer("0.2.0", "0.1.0"))
        assertTrue(AppVersion.isNewer("0.10.0", "0.9.9"))
        assertTrue(AppVersion.isNewer("1.0", "0.99.99"))
        assertFalse(AppVersion.isNewer("0.1.0", "0.1.0"))
        assertFalse(AppVersion.isNewer("0.1.0", "0.2.0"))
    }

    @Test
    fun ignoresLeadingVAndMissingParts() {
        assertEquals(0, AppVersion.compare("v0.2.0", "0.2.0"))
        assertEquals(0, AppVersion.compare("V1.2", "1.2.0"))
        assertTrue(AppVersion.isNewer("v0.1.1", "0.1"))
        assertEquals("0.2.0", AppVersion.normalize(" v0.2.0 "))
    }

    @Test
    fun releaseBeatsPrerelease() {
        assertTrue(AppVersion.isNewer("0.2.0", "0.2.0-beta.1"))
        assertFalse(AppVersion.isNewer("0.2.0-beta.1", "0.2.0"))
        assertTrue(AppVersion.isNewer("0.2.0-beta.1", "0.1.0"))
        assertTrue(AppVersion.isNewer("0.2.0-beta.2", "0.2.0-beta.1"))
        assertTrue(AppVersion.isNewer("0.2.0-beta.10", "0.2.0-beta.9"))
        assertTrue(AppVersion.isNewer("0.2.0-rc.1", "0.2.0-beta.3"))
        assertTrue(AppVersion.isNewer("0.2.0-beta.1", "0.2.0-beta"))
    }

    @Test
    fun buildMetadataIgnored() {
        assertEquals(0, AppVersion.compare("0.2.0+65fcf92", "0.2.0"))
    }

    /** The step from the numbers used while Ezer was built, and what comes after it. */
    @Test fun theFirstFullVersionIsNewerThanEveryEarlierOne() {
        for (old in listOf("0.1.0", "0.1.67", "0.1.67-logs", "0.99.99", "1.0.0-logs")) org.junit.Assert.assertTrue(old, AppVersion.isNewer("v1.0.0", old))
        for (same in listOf("1.0.0", "v1.0.0", "1.0", "1.0.0+build")) org.junit.Assert.assertFalse(same, AppVersion.isNewer(same, "1.0.0"))
        org.junit.Assert.assertFalse(AppVersion.isNewer("0.1.67", "1.0.0"))
        org.junit.Assert.assertTrue(AppVersion.isNewer("1.0.10", "1.0.9"))
    }
}
