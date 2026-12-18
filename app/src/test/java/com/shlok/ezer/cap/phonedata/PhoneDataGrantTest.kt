package com.shlok.ezer.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PhoneDataGrantTest {
    private val own = "com.shlok.ezer"

    @Test fun appListWithOnlyEzerIsNotASuccessfulRead() {
        for (list in listOf(listOf(own), emptyList())) {
            try {
                requireOtherApps(list, own) { it }
                fail("a list with no app but Ezer must not count as read: $list")
            } catch (_: SecurityException) {
            }
        }
    }

    @Test fun appListWithOtherAppsPassesThrough() {
        val list = listOf(own, "android", "com.android.systemui")
        assertEquals(list, requireOtherApps(list, own) { it })
    }

    @Test fun vendorPermissionsCountOnlyWhereTheSystemDefinesThem() {
        assertEquals(emptyList<String>(), Access.Apps.applicablePermissions { false })
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Apps.applicablePermissions { it == GET_INSTALLED_APPS })
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Usage.applicablePermissions { true })
        assertEquals(Access.Contacts.permissions, Access.Contacts.applicablePermissions { false })
    }

    @Test fun appOpsAreSetOnceThenSkipped() {
        val first = grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = false, recheck = false)
        assertEquals(listOf("appops set --user 0 $own GET_USAGE_STATS allow"), first)
        assertTrue(grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = true, recheck = false).isEmpty())
    }

    
    @Test fun recheckReappliesEveryAppOpEvenIfRecordedAsApplied() {
        for (access in Access.entries.filter { it.appOps.isNotEmpty() }) {
            val cmds = grantCommands(own, 10, emptyList(), access.appOps, opsApplied = true, recheck = true)
            assertEquals(access.appOps.map { "appops set --user 10 $own $it allow" }, cmds)
        }
    }

    @Test fun missingRuntimePermissionsAreGrantedEveryTime() {
        val cmds = grantCommands(own, 0, listOf(GET_INSTALLED_APPS), emptyList(), opsApplied = true, recheck = false)
        assertEquals(listOf("pm grant --user 0 $own $GET_INSTALLED_APPS"), cmds)
        assertTrue(grantCommands(own, 0, emptyList(), emptyList(), opsApplied = false, recheck = true).isEmpty())
    }
}
