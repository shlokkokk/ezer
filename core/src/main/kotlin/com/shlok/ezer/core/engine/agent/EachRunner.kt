package com.shlok.ezer.core.engine.agent

import kotlinx.coroutines.CancellationException

enum class EachOnError {
    Stop,
    Skip,
}

data class EachOutcome(
    val processed: Int,
    val failed: Int,
    val stoppedAt: String? = null,
)

object EachRunner {
    const val MAX_ITEMS = 100_000
    const val GUARD_STOP_KEY = "__guard__"

    suspend fun <T> run(
        items: Sequence<T>,
        onError: EachOnError = EachOnError.Stop,
        maxItems: Int = MAX_ITEMS,
        keyOf: (T) -> String = { it.toString() },
        action: suspend (Int, T) -> Boolean,
    ): EachOutcome {
        val cap = maxItems.coerceIn(0, MAX_ITEMS)
        var processed = 0
        var failed = 0
        for (item in items) {
            if (processed >= cap) {
                return EachOutcome(processed, failed, stoppedAt = GUARD_STOP_KEY)
            }
            val ok = try {
                action(processed, item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            processed++
            if (!ok) {
                failed++
                if (onError == EachOnError.Stop) {
                    return EachOutcome(processed, failed, stoppedAt = keyOf(item))
                }
            }
        }
        return EachOutcome(processed, failed, stoppedAt = null)
    }
}
