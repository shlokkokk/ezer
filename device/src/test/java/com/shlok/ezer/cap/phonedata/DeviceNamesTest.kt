package com.shlok.ezer.cap.phonedata

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceNamesTest {
    @Test fun onlyNamesBecomePartOfACommand() {
        listOf("android", "com.whatsapp", "com.example.App_2", "android.permission.CAMERA").forEach { assertTrue(it, isName(it)) }
        listOf("", " ", "com.a;reboot", "com.a b", "com.a\nreboot", "\$(id)", "`id`", "com.a|sh", "-k", "com.a&&x", ".com", "com..a", "com.a.").forEach { assertFalse(it, isName(it)) }
    }
}
