package com.shlok.ezer.diag

import android.util.Log
import com.shlok.ezer.core.workspace.AtomicFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Warnings and errors, and the story of the app: starts, pages, tasks, freezes and why it ended. All of it stays on the phone. */
object EzerLog {
    const val CAPACITY = 300
    const val DIR = "logs"
    const val RECENT = "recent.log"
    const val PREVIOUS = "previous.log"
    const val LOGCAT = "logcat.txt"
    /** Every line since long ago, across starts. When full it becomes [STORY_OLD] and a new one begins. */
    const val STORY = "app.log"
    const val STORY_OLD = "app-old.log"
    internal const val STORY_MAX = 1024 * 1024
    private const val PENDING_MAX = 256 * 1024
    private const val FRAMES = 4
    private const val LOGCAT_LINES = 500
    private const val LOGCAT_WAIT_S = 3L

    private val ring = ArrayDeque<String>(CAPACITY)
    @Volatile private var dir: File? = null
    @Volatile private var dirty = false
    private val pending = StringBuilder()
    private var writing = false
    private val storyFile = Any()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "ezer-log").apply { isDaemon = true } }
    internal var background: (Runnable) -> Unit = writer::execute

    internal var clock: () -> Long = System::currentTimeMillis
    
    internal var logcat: (level: Char, tag: String, msg: String, tr: Throwable?) -> Unit = { level, tag, msg, tr ->
        runCatching {
            when (level) {
                'E' -> Log.e(tag, msg, tr)
                'W' -> Log.w(tag, msg, tr)
                else -> Log.i(tag, msg, tr)
            }
        }
    }

    
    fun init(filesDir: File) {
        val d = File(filesDir, DIR)
        dir = d
        runCatching {
            d.mkdirs()
            val recent = File(d, RECENT)
            if (recent.isFile) recent.renameTo(File(d, PREVIOUS).also { it.delete() })
        }
        synchronized(ring) { writeSoon() }
    }

    /** Something normal that helps to understand a later problem. Never names what the user wrote, read or opened. */
    fun i(tag: String, msg: String) = add('I', tag, msg, null)

    fun w(tag: String, msg: String, tr: Throwable? = null) = add('W', tag, msg, tr)

    fun e(tag: String, msg: String, tr: Throwable? = null) = add('E', tag, msg, tr)

    private fun add(level: Char, tag: String, msg: String, tr: Throwable?) {
        logcat(level, tag, msg, tr)
        val line = buildString {
            append(STAMP.get()!!.format(Date(clock()))).append(' ').append(level).append('/').append(tag).append(": ").append(msg)
            if (tr != null) {
                append(" | ").append(CrashRecords.headline(tr))
                tr.stackTrace.take(FRAMES).forEach { append("\n    at ").append(it) }
            }
        }
        synchronized(ring) {
            if (level != 'I') {
                if (ring.size >= CAPACITY) ring.removeFirst()
                ring.addLast(line)
                dirty = true
            }
            if (pending.length + line.length < PENDING_MAX) pending.append(line).append('\n')
            writeSoon()
        }
    }

    /** Written at once and not every few minutes: Android can end the app without a word. Many lines at a time become one write. */
    private fun writeSoon() {
        if (writing || dir == null || pending.isEmpty()) return
        writing = true
        background { writeStory() }
    }

    private fun writeStory() = synchronized(storyFile) {
        val text = synchronized(ring) {
            writing = false
            pending.toString().also { pending.setLength(0) }
        }
        val d = dir
        if (d != null && text.isNotEmpty()) runCatching {
            d.mkdirs()
            val story = File(d, STORY)
            if (story.length() + text.length > STORY_MAX) story.renameTo(File(d, STORY_OLD).also { it.delete() })
            story.appendText(text)
        }
    }

    
    fun recent(): List<String> = synchronized(ring) { ring.toList() }

    
    fun flush(): File? {
        val d = dir ?: return null
        writeStory()
        val text = synchronized(ring) {
            if (!dirty) return d
            dirty = false
            ring.joinToString("\n", postfix = "\n")
        }
        runCatching {
            d.mkdirs()
            AtomicFiles.write(File(d, RECENT), text, durable = false, move = AtomicFiles.Move.Rename)
        }
        return d
    }

    
    fun snapshotLogcat(lines: Int = LOGCAT_LINES): File? {
        val d = dir ?: return null
        return runCatching {
            val p = ProcessBuilder("logcat", "-d", "-t", "$lines", "*:W").redirectErrorStream(true).start()
            val out = File(d.apply { mkdirs() }, LOGCAT)
            p.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            if (!p.waitFor(LOGCAT_WAIT_S, TimeUnit.SECONDS)) p.destroy()
            out.takeIf { it.length() > 0 }
        }.getOrNull()
    }

    
    fun files(): List<File> {
        val d = dir ?: return emptyList()
        return listOf(RECENT, PREVIOUS, LOGCAT, STORY_OLD, STORY).map { File(d, it) }.filter { it.isFile }
    }

    internal fun clearForTest() = synchronized(ring) {
        ring.clear()
        pending.setLength(0)
        dirty = false
        writing = false
        dir = null
    }

    private val STAMP = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
}
