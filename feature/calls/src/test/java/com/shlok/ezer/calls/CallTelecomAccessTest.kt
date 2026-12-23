package com.shlok.ezer.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CallTelecomAccessTest {
    @Test fun recognizesExactShellPermissionDenialWithoutLeakingRawOutput() {
        val privateSuffix = "private-device-data"
        val output = """
            Exception occurred while executing 'set':
            java.lang.SecurityException: uid 2000 does not have android.permission.MANAGE_APP_OPS_MODES. $privateSuffix
        """.trimIndent()
        for (exitCode in listOf(255, 0)) {
            val result = CallTelecomCommandOutcome.classify(exitCode, output)
            assertEquals(CallTelecomCommandOutcome.SHELL_APP_OPS_DENIED, result)
            assertEquals(
                "The system won't let ADB change call-management permission (missing MANAGE_APP_OPS_MODES); can't enable phone companion",
                result.appOpsFailureMessage?.model,
            )
            assertFalse(result.appOpsFailureMessage!!.model.contains(privateSuffix))
        }
    }

    @Test fun successfulCommandWithDefaultReadbackReportsSystemRejection() {
        val result = CallTelecomCommandOutcome.classify(0, "")
        val readBack = CallPolicy.previousAppOpMode("No operations.\nDefault mode: default")
        assertEquals("Tried to grant it, but the system still reads call-management permission as default; can't enable phone companion",
            result.verificationFailure(readBack, false)?.model)
    }

    @Test fun defaultAppOpAcceptsAnEffectivePackageGrant() {
        assertEquals(null, CallTelecomCommandOutcome.OK.verificationFailure("default", true)?.model)
    }

    @Test fun failedReadbackIsNotReportedAsPermissionDenied() {
        assertEquals("The grant command ran, but call-management permission couldn't be read back; try again",
            CallTelecomCommandOutcome.OK.verificationFailure(null, false)?.model)
    }

    @Test fun allowedAppOpStillRequiresTelecomPermission() {
        assertEquals("Call-management permission reads allow, but the system call service still isn't authorized; can't enable phone companion",
            CallTelecomCommandOutcome.OK.verificationFailure("allow", false)?.model)
        assertEquals(null, CallTelecomCommandOutcome.OK.verificationFailure("allow", true)?.model)
    }

    @Test fun commandFailuresTakePriorityAndUnknownReadbackNeverLeaks() {
        for (outcome in listOf(CallTelecomCommandOutcome.FAILED, CallTelecomCommandOutcome.SHELL_APP_OPS_DENIED)) {
            assertEquals(outcome.appOpsFailureMessage?.model, outcome.verificationFailure("allow", true)?.model)
        }
        assertEquals("The grant command ran, but call-management permission couldn't be read back; try again",
            CallTelecomCommandOutcome.OK.verificationFailure("private-device-data", false)?.model)
        for (mode in listOf("ignore", "deny", "errored", "foreground")) {
            assertEquals("Tried to grant it, but the system still reads call-management permission as $mode; can't enable phone companion",
                CallTelecomCommandOutcome.OK.verificationFailure(mode, true)?.model)
        }
    }

    @Test fun unknownFailuresDoNotSuggestShellAppOpsPermissionDenial() {
        listOf(
            "java.lang.SecurityException: uid 2000 does not have android.permission.GRANT_RUNTIME_PERMISSIONS.",
            "java.lang.SecurityException: uid 10123 does not have android.permission.MANAGE_APP_OPS_MODES.",
            "log: read MANAGE_APP_OPS_MODES",
            "Unknown command: set",
        ).forEach {
            val result = CallTelecomCommandOutcome.classify(255, it)
            assertEquals(CallTelecomCommandOutcome.FAILED, result)
            assertEquals("The system didn't grant call-management permission", result.appOpsFailureMessage?.model)
        }
        assertEquals(CallTelecomCommandOutcome.OK, CallTelecomCommandOutcome.classify(0, ""))
    }

    @Test fun setupFromAnEarlierBootIsRedoneOnlyOnce() {
        assertEquals(true, preparedOnEarlierBoot("144", "145", preparedThisBoot = false))
        assertFalse(preparedOnEarlierBoot("145", "145", preparedThisBoot = false))
        assertFalse(preparedOnEarlierBoot("144", "145", preparedThisBoot = true))
        // Turned off (record removed) or never set up: nothing to redo.
        assertFalse(preparedOnEarlierBoot(null, "145", preparedThisBoot = false))
    }
}
