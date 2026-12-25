package com.shlok.ezer.core.engine.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Runs the script in a real shell with stand-ins for the phone's commands. */
class UsbConnectionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun theConnectionFileIsWhatComputersRead() {
        assertEquals("""
            {
                "api_version": 1,
                "api_url": "http://127.0.0.1:8765/api/v1",
                "transport": "streamable-http",
                "url": "http://127.0.0.1:8765/mcp",
                "headers": {
                    "Authorization": "Bearer tok"
                },
                "token": "tok",
                "port": 8765,
                "forward": "adb forward tcp:8765 tcp:8765",
                "boot": "17"
            }
        """.trimIndent() + "\n", UsbConnection.info(8765, "tok", "17"))
    }

    private inner class Phone(val uid: Int = 2000, val boot: String = "17", am: String = "echo Starting service", helper: String? = null) {
        val home = File(folder.newFolder(), "it's here").apply { mkdirs() }
        val info = File(home, "mcp-usb.json")
        val log = File(home, "log")
        private val bin = File(home, "bin").apply { mkdirs() }

        init {
            command("id", "echo $uid"); command("settings", "echo \$@ >> \"\$LOG\"; echo $boot"); command("sleep", "echo sleep >> \"\$LOG\"")
            command("am", "echo am \$@ >> \"\$LOG\"; $am")
            if (helper != null) File(home, "helper.sh").writeText(helper)
        }

        private fun command(name: String, body: String) = File(bin, name).apply { writeText("#!/bin/sh\n$body\n"); setExecutable(true) }

        fun run(vararg args: String): Pair<Int, String> {
            val script = File(home, "connect.sh").apply {
                writeText(UsbConnection.script(path, File(home, "helper.sh").path, info.path, "pkg/.Svc\$In", "a.ON", "a.OFF", 8765))
            }
            val p = ProcessBuilder(listOf("sh", script.path) + args).redirectErrorStream(true)
                .apply { environment()["PATH"] = "${bin.path}:${environment()["PATH"]}"; environment()["LOG"] = log.path; environment()["INFO"] = info.path }.start()
            val out = p.inputStream.bufferedReader().readText()
            return p.waitFor() to out
        }
        val logged get() = if (log.exists()) log.readText() else ""
    }

    private val on = "printf '%s' '{\"boot\":   \"17\", \"token\": \"tok\"}' > \"\$INFO\""

    @Test fun turningOnWaitsForThisBootAndShowsTheConnection() {
        val phone = Phone(am = on, helper = "echo helped")
        val (code, out) = phone.run()
        assertEquals(out, 0, code)
        assertTrue(out, "helped" in out && "adb forward tcp:8765 tcp:8765" in out && "\"tok\"" in out)
        assertTrue(phone.logged, "am start-foreground-service -n pkg/.Svc\$In -a a.ON" in phone.logged)
    }

    @Test fun aFileOfAnEarlierBootIsNotTaken() {
        val phone = Phone(boot = "18").apply { info.writeText("{\"boot\": \"17\", \"token\": \"old\"}") }
        val (code, out) = phone.run()
        assertEquals(1, code)
        assertFalse(out, "\"old\"" in out)
        assertEquals(15, Regex("sleep").findAll(phone.logged).count())
    }

    @Test fun onlyTheComputerCanRunIt() {
        for (args in listOf(emptyArray(), arrayOf("off"))) {
            val phone = Phone(uid = 10_123, am = on)
            val (code, out) = phone.run(*args)
            assertEquals(1, code)
            assertTrue(out, "adb shell sh" in out)
            assertEquals("", phone.logged)
        }
    }

    @Test fun errorsOfThePhoneAreShown() {
        for (error in listOf("Error: Not found", "java.lang.SecurityException: no")) {
            val (code, out) = Phone(am = "echo '$error'").run()
            assertEquals(1, code)
            assertTrue(out, error in out && "up to date" in out)
            assertEquals(1, Phone(am = "echo '$error'").run("off").first)
        }
    }

    @Test fun withoutTheHelperAccessStillTurnsOn() {
        val (code, out) = Phone(am = on, helper = "exit 3").run()
        assertEquals(0, code)
        assertTrue(out, "tasks that operate apps must wait" in out)
        assertEquals(0, Phone(am = on).run().first)
    }

    @Test fun turningOffWaitsUntilTheTokenIsGone() {
        val gone = Phone(am = "rm -f \"\$INFO\"").apply { info.writeText("{}") }
        assertEquals(0, gone.run("off").first)
        assertTrue("a.OFF" in gone.logged)
        val stuck = Phone().apply { info.writeText("{}") }
        val (code, out) = stuck.run("off")
        assertEquals(1, code)
        assertTrue(out, "on the phone" in out)
        assertEquals(10, Regex("sleep").findAll(stuck.logged).count())
    }
}
