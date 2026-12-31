package com.shlok.ezer.core.engine.trigger

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val EDITOR_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)

fun formatPlanEditorTime(atMs: Long, zone: String): String = formatPlanEditorTime(LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), ZoneId.of(zone)))

fun formatPlanEditorTime(at: LocalDateTime): String = at.format(EDITOR_TIME)

/** What the editor shows, or an ISO time with its own offset, as the clock on the wall in [zone]. */
fun parsePlanEditorTime(text: String, zone: String): LocalDateTime? = runCatching {
    val place = ZoneId.of(zone.trim())
    wallTime(text) ?: isoTime(text)?.atZone(place)?.toLocalDateTime()
}.getOrNull()

/** The moment [text] stands for. In a repeated hour it is the first, in a gap it moves forward. */
internal fun momentOfEditorTime(text: String, zone: ZoneId): Long? =
    runCatching { (isoTime(text) ?: wallTime(text)?.atZone(zone)?.toInstant())?.toEpochMilli() }.getOrNull()

private fun wallTime(text: String): LocalDateTime? = runCatching { LocalDateTime.parse(text.trim(), EDITOR_TIME) }.getOrNull()

private fun isoTime(text: String): Instant? = runCatching { OffsetDateTime.parse(text.trim()).toInstant() }.getOrNull()
