package com.shlok.ezer.diag

/**
 * Emits a fixed-label system trace section for Perfetto/benchmarking.
 *
 * Falls back cleanly on JVM unit tests where `android.os.Trace` is an unmocked stub.
 */
inline fun <T> traceSection(label: String, block: () -> T): T {
    val started = try {
        androidx.tracing.Trace.beginSection(label)
        true
    } catch (_: RuntimeException) {
        false
    }
    return try {
        block()
    } finally {
        if (started) {
            try {
                androidx.tracing.Trace.endSection()
            } catch (_: RuntimeException) {
            }
        }
    }
}
