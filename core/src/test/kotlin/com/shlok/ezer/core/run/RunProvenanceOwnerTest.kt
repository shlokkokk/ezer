package com.shlok.ezer.core.run

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProvenanceOwnerTest {
    @Test fun childFollowsItsParent() {
        assertTrue(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = true).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = false).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, groupChat = true, ownerParent = true).ownerTask)
    }
}
