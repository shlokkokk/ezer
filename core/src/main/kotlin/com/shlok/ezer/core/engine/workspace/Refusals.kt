package com.shlok.ezer.core.engine.workspace

import com.shlok.ezer.core.workspace.FdSysException
import com.shlok.ezer.core.workspace.FdSysException.Kind
import com.shlok.ezer.core.workspace.SandboxError

/** Every refusal of the gate. The codes are read by the model, by scripts and by callers. */
internal object Refusals {
    fun missing() = refusal(FileGate.FILE_NOT_FOUND, "The file does not exist.")
    fun notAFolder() = refusal(FileGate.FILE_NOT_FOUND, "A folder on this path is not a folder.")
    fun taken() = refusal(FileGate.FILE_EXISTS, "A file with this name already exists.")
    fun allNumbersTaken() = refusal(FileGate.FILE_EXISTS, "Too many files with this name.")
    fun notAFile() = refusal(FileGate.NOT_A_FILE, "Not a regular file (a directory, link or special file).")
    fun linkedFolder() = refusal(FileGate.NOT_A_FILE, "A folder on this path is a link; Ezer's file tools do not follow links. Use the real path.")
    fun hardLinked() = refusal(FileGate.LINKED_FILE, "The file has more than one hard link, so Ezer does not use it; copy it (cp) and use the copy.")
    fun outside() = refusal(FileGate.OUTSIDE, "The file is outside the allowed folder.")
    fun badPath() = refusal(FileGate.OUTSIDE, "The path is not allowed.")

    private fun refusal(code: String, message: String) = SandboxError(code, message, recoverable = true)

    /** Runs a step that opens a folder on the way. */
    inline fun <T> onFolder(step: () -> T): T = try {
        step()
    } catch (e: FdSysException) {
        throw when (e.kind) {
            Kind.NOT_FOUND -> missing()
            Kind.LINK -> linkedFolder()
            Kind.NOT_DIR, Kind.NOT_FILE, Kind.EXISTS -> notAFolder()
        }
    }

    /** Runs a step that opens the file itself. */
    inline fun <T> onFile(step: () -> T): T = try {
        step()
    } catch (e: FdSysException) {
        throw when (e.kind) {
            Kind.NOT_FOUND -> missing()
            Kind.EXISTS -> taken()
            Kind.LINK, Kind.NOT_FILE -> notAFile()
            Kind.NOT_DIR -> notAFolder()
        }
    }
}
