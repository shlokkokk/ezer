package com.shlok.ezer.core.screen.uistate

import kotlin.math.hypot

data class ElementLocator(
    val role: String,
    val name: String,
    val resourceId: String?,
    val centerX: Int,
    val centerY: Int,
    val context: String?,
    val hint: Boolean = false,
    val inList: Boolean = false,
)

sealed interface Relocation {
    
    data class Found(val index: Int) : Relocation
    
    data object Moved : Relocation
    
    data object Ambiguous : Relocation
    
    data object Gone : Relocation
}

const val RELOCATE_MAX_SHIFT = 0.15

const val SAME_SPOT_SHIFT = 0.02

fun relocate(previous: ElementLocator, before: List<ElementLocator>, after: List<ElementLocator>, shortSide: Int): Relocation {
    if (previous.name.isBlank() && previous.resourceId.isNullOrBlank()) return Relocation.Ambiguous
    val spot = shortSide * SAME_SPOT_SHIFT
    val still by lazy { stationary(before, after, spot) }
    fun same(e: ElementLocator) = e.role == previous.role && e.name == previous.name && e.resourceId == previous.resourceId
    val candidates = after.withIndex().filter { same(it.value) }
    if (candidates.isEmpty()) {
        if (previous.resourceId.isNullOrBlank() || !still) return Relocation.Gone
        val inPlace = after.withIndex().filter { (_, e) ->
            e.role == previous.role && e.resourceId == previous.resourceId && shift(e, previous) <= spot
        }
        val found = inPlace.singleOrNull() ?: return Relocation.Gone
        val renamedAlike = previous.hint || stripDigits(found.value.name) == stripDigits(previous.name)
        return if (renamedAlike) Relocation.Found(found.index) else Relocation.Gone
    }
    if (candidates.size > 1 || before.count(::same) > 1) return Relocation.Ambiguous
    val (index, found) = candidates.single()
    val moved = shift(found, previous)
    if (moved > shortSide * RELOCATE_MAX_SHIFT) return Relocation.Moved
    if (found.context != previous.context && !(still && moved <= spot && !previous.inList)) return Relocation.Moved
    return Relocation.Found(index)
}

private fun stripDigits(s: String) = s.filterNot { it.isDigit() || it.isWhitespace() }

private fun shift(a: ElementLocator, b: ElementLocator) =
    hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

internal fun stationary(before: List<ElementLocator>, after: List<ElementLocator>, spot: Double): Boolean {
    fun key(e: ElementLocator) = Triple(e.role, e.name, e.resourceId)
    val afterByKey = after.filter { it.name.isNotBlank() }.groupBy(::key)
    var shared = 0
    var inPlace = 0
    for ((k, list) in before.filter { it.name.isNotBlank() }.groupBy(::key)) {
        val a = afterByKey[k]?.singleOrNull() ?: continue
        if (list.size != 1) continue
        shared++
        if (shift(list[0], a) <= spot) inPlace++
    }
    return shared >= 2 && inPlace >= shared * 0.8
}

interface TextField {
    fun read(): String?
    fun write(text: String): Boolean
    
    fun retry(text: String): Boolean = write(text)
}

private fun normText(s: String) = s.filterNot { it.isWhitespace() }

fun ambiguousFieldReadback(shown: String, placeholder: String?, typing: String?): Boolean {
    val label = placeholder?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val wanted = typing?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val value = shown.trim()
    if (!value.startsWith(label) || !value.endsWith(wanted)) return false
    val separatorLength = value.length - label.length - wanted.length
    if (separatorLength <= 0) return false
    return value.substring(label.length, label.length + separatorLength).all { it.isWhitespace() }
}

suspend fun typeAndVerify(
    field: TextField,
    text: String,
    attempts: Int = 2,
    settle: suspend () -> Unit = {},
    reacted: () -> Boolean = { false },
    secret: Boolean = false,
): Verification {
    if (secret) {
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    val want = normText(text)
    var baseline = field.read() ?: run {
        return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
    }
    if (want.isNotEmpty() && normText(baseline) == want) {
        val cleared = field.write("")
        settle()
        baseline = field.read() ?: return if (cleared) Verification.UNKNOWN else Verification.MISMATCH
        if (normText(baseline) == want) {
            return if (field.write(text)) Verification.UNKNOWN else Verification.MISMATCH
        }
    }
    var stuck = true
    var wrote = false
    repeat(attempts) { attempt ->
        val accepted = if (attempt == 0) field.write(text) else field.retry(text)
        if (!accepted) return@repeat
        wrote = true
        settle()
        val actual = field.read() ?: return Verification.UNKNOWN
        if (normText(actual) == want) return Verification.MATCH
        if (actual != baseline) stuck = false
    }
    return if (wrote && stuck && reacted()) Verification.UNKNOWN else Verification.MISMATCH
}
