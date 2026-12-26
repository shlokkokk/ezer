package com.shlok.ezer.core.engine.safety.gate

/** Thrown when the target app could not be restored to the foreground. */
class TargetAppRestoreFailed(val packageName: String, message: String) : Exception(message) {
    companion object {
        const val CODE: String = "target_app_restore_failed"
    }
}
