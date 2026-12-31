package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DevtoolsSocketTest {
    @Test fun acceptsOnlyThePidForm() {
        assertEquals(1921845, DevtoolsSocketHelper.pidOf("webview_devtools_remote_1921845"))
        assertEquals("webview_devtools_remote_42", DevtoolsSocketHelper.name(42))
        listOf(
            "webview_devtools_remote_", "webview_devtools_remote_0", "webview_devtools_remote_012", "webview_devtools_remote_12a",
            "webview_devtools_remote_12 ", "xwebview_devtools_remote_12", "chrome_devtools_remote", "webview_devtools_remote_-1",
            "webview_devtools_remote_99999999999", "webview_devtools_remote_12/../1", "webview_devtools_remote_1\n2",
        ).forEach { assertNull(it, DevtoolsSocketHelper.pidOf(it)) }
    }

    @Test fun readsRealUid() {
        val status = "Name:\tcom.example\nUmask:\t0077\nState:\tS (sleeping)\nUid:\t10117\t10117\t10117\t10117\nGid:\t10117\t10117\t10117\t10117\n"
        assertEquals(10117, DevtoolsSocketHelper.procUid(status))
        assertEquals(2000, DevtoolsSocketHelper.procUid("Uid:  2000 0 0 0"))
        assertNull(DevtoolsSocketHelper.procUid("Name:\tx\nGid:\t1\n"))
        assertNull(DevtoolsSocketHelper.procUid(""))
    }
}
