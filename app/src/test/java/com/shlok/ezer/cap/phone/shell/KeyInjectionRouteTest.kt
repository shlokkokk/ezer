package com.shlok.ezer.cap.phone.shell

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyInjectionRouteTest {
    @Test fun resolvesUidOnAndroid13Plus() {
        assertEquals(10086, ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun belowAndroid13HasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 32, packageName = "com.foo", userId = 0) { _, _ -> 10086 })
    }

    @Test fun nullPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = null, userId = 0) { _, _ -> 10086 })
    }

    @Test fun missingPackageHasNoTargetedRoute() {
        assertNull(ShellService.resolveTargetUid(sdkInt = 33, packageName = "com.foo", userId = 0) { _, _ -> -1 })
    }

    
    @Test fun permissionDenialIsRecognisedThroughReflectionWrapping() {
        val denied = SecurityException("Injecting input events requires the caller to have the INJECT_EVENTS permission.")
        assertTrue(ShellService.deniedByPermission(InvocationTargetException(denied)))
        assertTrue(ShellService.deniedByPermission(denied))
        assertFalse(ShellService.deniedByPermission(InvocationTargetException(IllegalArgumentException())))
        assertFalse(ShellService.deniedByPermission(NoSuchMethodException("injectInputEvent")))
    }
}
