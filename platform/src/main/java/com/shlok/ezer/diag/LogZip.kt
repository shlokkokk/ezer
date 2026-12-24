package com.shlok.ezer.diag

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Everything Ezer wrote down about itself, in one file to send. Keys, addresses and emails are masked on the way. */
object LogZip {
    const val DIAGNOSTICS = "diagnostics.txt"

    /** [diagnostics] is masked by whoever made it. */
    fun write(out: OutputStream, diagnostics: String?, logs: List<File>, crashes: List<File>) {
        ZipOutputStream(out).use { zip ->
            diagnostics?.let { text(zip, DIAGNOSTICS, it) }
            add(zip, logs, crashes)
        }
    }

    fun add(zip: ZipOutputStream, logs: List<File>, crashes: List<File>) {
        logs.filter { it.isFile }.forEach { text(zip, "logs/${it.name}", LogRedaction.sanitize(it.readText())) }
        crashes.filter { it.isFile }.forEach { text(zip, "crash/${it.name}", LogRedaction.sanitize(it.readText())) }
    }

    fun text(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}
