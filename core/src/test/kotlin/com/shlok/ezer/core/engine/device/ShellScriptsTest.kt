package com.shlok.ezer.core.engine.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The scripts and commands run in a real shell here. A hostile value only ever tries to make a marker file in the
 * test's own folder, so a mistake in the quoting shows and does no harm.
 */
class ShellScriptsTest {
    @get:Rule val folder = TemporaryFolder()

    @Before
    fun `needs a shell`() = assumeTrue(File("/bin/sh").canExecute())

    private val marker get() = File(folder.root, "broken-out")
    private val hostile get() = "n'; : > ${marker.path}; '"

    private class Ran(val out: String, val code: Int)

    private fun start(script: String, env: Map<String, String> = emptyMap(), path: String? = null): Process =
        ProcessBuilder("/bin/sh", "-c", script).directory(folder.root).redirectErrorStream(true).apply {
            environment() += env
            if (path != null) environment()["PATH"] = path
        }.start()

    private fun finish(process: Process): Ran {
        val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue("it ends", process.waitFor(20, TimeUnit.SECONDS))
        return Ran(out, process.exitValue())
    }

    private fun run(script: String, input: String? = null, path: String? = null): Ran {
        val process = start(script, path = path)
        if (input != null) process.outputStream.use { it.write(input.toByteArray()) }
        return finish(process)
    }

    /** The very script of the phone, with the places where this computer keeps the same programs. */
    private val rootScript = RootCommandScript.build("/bin/sh", killers = listOf("kill"), sessions = listOf("/system/bin/setsid", "setsid"))

    private fun root(command: String, path: String? = null) = start(rootScript, mapOf("c" to command), path)

    /** A folder with only the named programs in it, as on a phone that lacks some. */
    private fun onlyWith(vararg names: String): String {
        val dir = folder.newFolder()
        for (name in names) {
            val real = listOf("/usr/bin/$name", "/bin/$name").map(::File).first { it.exists() }
            Files.createSymbolicLink(File(dir, name).toPath(), real.toPath())
        }
        return dir.path
    }

    private fun alive(mark: String) = File("/proc").listFiles().orEmpty().count { p ->
        p.name.all(Char::isDigit) && runCatching { "sleep\u0000$mark" in File(p, "cmdline").readText() }.getOrDefault(false)
    }

    private fun waitUntil(done: () -> Boolean) {
        val end = System.nanoTime() + 8_000_000_000L
        while (!done() && System.nanoTime() < end) Thread.sleep(20)
    }

    // Root commands

    @Test
    fun `a root command gives back its own exit code and output`() {
        for (code in listOf(0, 1, 7, 126, 127, 137)) {
            val ran = finish(root("echo out; echo err >&2; exit $code"))
            assertEquals("out\nerr\n", ran.out)
            assertEquals(code, ran.code)
        }
        assertEquals(127, finish(root("no_such_program_x")).code)
    }

    @Test
    fun `a root command gets an empty input, not ours`() = assertEquals("done\n", finish(root("cat; echo done")).out)

    @Test
    fun `closing the input ends every child, also one that ignores polite signals`() {
        val mark = "31" + (100_000..999_999).random()
        val process = root("trap '' TERM HUP INT; sleep $mark & (sleep $mark & sleep $mark) & wait")
        waitUntil { alive(mark) >= 3 }
        assertEquals("they run", 3, alive(mark))
        process.outputStream.close()
        waitUntil { alive(mark) == 0 }
        assertEquals("nobody is left", 0, alive(mark))
        assertTrue(process.waitFor(5, TimeUnit.SECONDS))
    }

    @Test
    fun `a phone without setsid still runs the command and gives its code`() {
        for (path in listOf(onlyWith("sh", "cat", "sleep"), onlyWith("sh"))) {
            val ran = finish(root("echo hi; exit 5", path))
            assertEquals("hi\n", ran.out)
            assertEquals(5, ran.code)
        }
    }

    @Test
    fun `a phone without kill still runs the command and gives its code`() {
        // kill is built into the shell, so a function that fails stands in for a phone that lacks it.
        val process = start("kill() { return 127; }\n" + rootScript, mapOf("c" to "echo hi; exit 5"))
        val ran = finish(process)
        assertTrue(ran.out, ran.out.startsWith("hi\n"))
        assertEquals(5, ran.code)
    }

    // Quoting

    @Test
    fun `any value stays one word, in every command`() {
        val nasty = listOf("'", "$(echo x)", "`echo x`", "\n", ";", "a b", "\\", "\"", "*", "~", hostile, "/a b/it's.apk", "\$HOME", "-n", "\u00fc\uD83D\uDE00")
        for (value in nasty + nasty.map { "x$it'y" } + "") assertEquals(value + "|", run("printf '%s|' ${CommandQuoting.quote(value)}").out)
        for (value in nasty) {
            fun words(program: String, command: String) = run("$program() { for w in \"\$@\"; do printf '%s|' \"\$w\"; done; }; $command").out
            assertEquals("grant|$value|${CommandQuoting.WRITE_SECURE_SETTINGS}|", words("pm", CommandQuoting.grantWriteSecureSettings(value)))
            assertEquals("revoke|$value|${CommandQuoting.WRITE_SECURE_SETTINGS}|", words("pm", CommandQuoting.revokeWriteSecureSettings(value)))
            assertEquals("deviceidle|whitelist|+$value|", words("cmd", CommandQuoting.whitelistAdd(value)))
            assertEquals("deviceidle|whitelist|-$value|", words("cmd", CommandQuoting.whitelistRemove(value)))
            assertEquals("put|secure|enabled_accessibility_services|$value|", words("settings", CommandQuoting.writeAccessibility(value).first()))
        }
        assertFalse(marker.exists())
    }

    @Test
    fun `a checked command tells its exit code, with and without a last line break`() {
        val cases = listOf(
            Triple("echo a", 0, "a"), Triple("printf abc", 0, "abc"), Triple("(echo no >&2; exit 3)", 3, "no"),
            Triple("(printf '__ezer_exit=0'; exit 1)", 1, "__ezer_exit=0"),
        )
        for ((command, code, body) in cases) {
            val out = run(CommandQuoting.checked(command)).out
            assertEquals(command, code, CommandQuoting.exitCode(out))
            assertEquals(command, body, CommandQuoting.body(out))
        }
        assertEquals(null, CommandQuoting.exitCode("cut before the en"))
        assertEquals("exit 3", CommandQuoting.reason("\n__ezer_exit=3\n"))
        assertEquals("java.lang.X: no", CommandQuoting.reason("java.lang.X: no\n\tat a.b(C.java:1)\n\t... 5 more\n__ezer_exit=1"))
    }

    // Starting the helper

    /** Stand-ins for `id`, `setsid` and `app_process` that write down what they were given. */
    private fun fakePhone(uid: Int, helperRuns: Boolean = true): Pair<String, File> {
        val dir = folder.newFolder()
        val seen = File(dir, "seen")
        fun program(name: String, text: String) = File(dir, name).apply { writeText("#!/bin/sh\n$text\n"); setExecutable(true) }
        program("setsid", "exec \"\$@\"")
        program("id", "echo $uid")
        program("sleep", "")
        program("pidof", "[ \"\$1\" = com.shlok.ezer:helper ] && $helperRuns")
        program(
            "app_process",
            "read -r n; { printf 'CLASSPATH=%s\\nstdin=%s\\n' \"\$CLASSPATH\" \"\$n\"; printf '%s\\n' \"\$@\"; } > '${seen.path}.part'; mv '${seen.path}.part' '${seen.path}'",
        )
        return "${dir.path}:${System.getenv("PATH")}" to seen
    }

    private fun linesOf(file: File): List<String> {
        waitUntil { file.exists() }
        return file.readLines()
    }

    private val apk get() = File(folder.root, "a b/it's.apk").apply { parentFile.mkdirs(); writeText("x") }.path

    @Test
    fun `the helper gets its words and the nonce, and the nonce is on no command line`() {
        val (path, seen) = fakePhone(2_000)
        val command = HandoffProtocol.command(apk, "com.shlok.ezer.debug", 10_123, "ab,cd")
        assertFalse(hostile in command)
        run(command, input = HandoffProtocol.stdinLine(hostile).toString(Charsets.UTF_8), path = path)
        val got = linesOf(seen)
        assertEquals(listOf("CLASSPATH=$apk", "stdin=$hostile"), got.take(2))
        assertEquals(HandoffProtocol.helperArgs("com.shlok.ezer.debug", 10_123, "ab,cd").drop(2), got.drop(2))
        assertFalse(marker.exists())
    }

    @Test
    fun `a root start says first who it is`() {
        val (path, _) = fakePhone(0)
        val out = run(HandoffProtocol.rootCommand(apk, "com.shlok.ezer", 10_123, "ab"), input = "n\n", path = path).out
        assertEquals("0", out.lines().first())
        assertEquals(0, SuProbeHelper.uid(out))
    }

    private fun usb(apkPath: String, nonce: String = "ab12") =
        HandoffProtocol.usbScript(apkPath, "com.shlok.ezer", 10_123, "pin", nonce, "/storage/emulated/0/Android/usb-start.sh")

    @Test
    fun `the USB file starts the helper for the shell user only`() {
        val (shell, seen) = fakePhone(2_000)
        assertEquals(0, run(usb(apk, hostile), path = shell).code)
        assertEquals("stdin=$hostile", linesOf(seen)[1])
        for (uid in listOf(0, 10_123, 1_002_000)) {
            val (path, none) = fakePhone(uid)
            val ran = run(usb(apk), path = path)
            assertEquals(1, ran.code)
            assertTrue(ran.out, "adb shell sh /sdcard/Android/usb-start.sh" in ran.out)
            Thread.sleep(100)
            assertFalse(none.exists())
        }
        assertFalse(marker.exists())
    }

    @Test
    fun `the USB file says when the app was updated, and holds no nonce while a helper is connected`() {
        val (path, seen) = fakePhone(2_000)
        val ran = run(usb("/gone/base.apk"), path = path)
        assertEquals(1, ran.code)
        assertTrue(ran.out, "updated" in ran.out)
        assertFalse(seen.exists())
        fun file(connected: Boolean) = HandoffProtocol.usbFile(
            connected, apk, "com.shlok.ezer", 10_123, { "pin" }, { if (connected) error("no nonce is made") else "secret" }, "/sdcard/u.sh",
        )
        assertTrue("secret" in file(connected = false))
        val stub = run(file(connected = true), path = path)
        assertEquals(0, stub.code)
        assertTrue(stub.out, "already running" in stub.out)
        val gone = run(file(connected = true), path = fakePhone(2_000, helperRuns = false).first)
        assertEquals(1, gone.code)
        assertTrue(gone.out, "not running" in gone.out)
    }

    @Test
    fun `the USB file says whether the helper came up, and gives the whole command for the next time`() {
        val ran = run(usb(apk), path = fakePhone(2_000).first)
        assertTrue(ran.out, "is starting" in ran.out && "After a restart" in ran.out)
        val dead = run(usb(apk), path = fakePhone(2_000, helperRuns = false).first)
        assertEquals(1, dead.code)
        assertTrue(dead.out, "did not start" in dead.out && "adb tcpip 5555; " in dead.out)
    }
}
