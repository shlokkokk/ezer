package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** The values of a mini app: as the model and the page write them, as the database keeps them, and back. */
object Values {
    private const val DAY_MS = 86_400_000L

    /** More digits than fit into a whole number of the database. */
    private const val LONG_DIGITS = 19
    private val CENT = BigDecimal(100)

    /** "2026-11-30 9:05" and everything after it, such as seconds or an offset. */
    private val DAY_AND_TIME = Regex("(\\d{4}-\\d{2}-\\d{2})(?:T| +)(\\d{1,2})(:\\d{2}.*)")

    /** What [v] is stored as. The failure says what [name] expects, with an example the model can follow. */
    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> {
        if (v is JsonNull) return Result.success(null)
        return stored(col, v, Clock(nowMs, zone))?.let { Result.success(it) } ?: refused(name, col)
    }

    private fun stored(col: ColumnDecl, v: JsonElement, clock: Clock): Any? {
        if (col.type == ColType.json) return Json.encodeToString(JsonElement.serializer(), v)
        val given = v as? JsonPrimitive ?: return null
        val word = given.content.trim()
        return when (col.type) {
            ColType.text -> given.content
            ColType.number -> word.toBigDecimalOrNull()?.toDouble()?.takeIf(Double::isFinite)
            ColType.money -> word.toBigDecimalOrNull()?.let { runCatching { it.scaleByPowerOfTen(2) }.getOrNull() }?.let(::whole)
            ColType.bool -> when (word) { "true", "1" -> 1L; "false", "0" -> 0L; else -> null }
            ColType.time -> clock.moment(word)
            ColType.date -> clock.day(word)
            ColType.enum -> word.takeIf { given.isString && it in col.values }
            ColType.ref -> word.toBigDecimalOrNull()?.let(::exact)
            ColType.file -> word.takeIf { given.isString && insideFolder(it) }
            ColType.json -> null
        }
    }

    /** What the model and the page get for a stored [v]. Something that does not fit is shown as it is, never as 0. */
    fun fromDb(col: ColumnDecl, v: Any?): JsonElement {
        if (v == null) return JsonNull
        if (v is ByteArray) return JsonPrimitive("<${v.size} bytes>")
        if (v is Number) return when (col.type) {
            ColType.money -> JsonPrimitive(BigDecimal(v.toLong()).divide(CENT).toDouble())
            ColType.bool -> JsonPrimitive(v.toLong() != 0L)
            ColType.time, ColType.ref -> JsonPrimitive(v.toLong())
            ColType.number -> JsonPrimitive(v.toDouble())
            else -> JsonPrimitive(v)
        }
        val text = v.toString()
        return if (col.type == ColType.json) runCatching { Json.parseToJsonElement(text) }.getOrElse { JsonPrimitive(text) } else JsonPrimitive(text)
    }

    /** Checks a value of a database that came from outside. It has to be written the way [toDb] writes it. */
    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> {
        if (v == null) return Result.success(null)
        if (col.type == ColType.json) return (v as? String)?.let { text -> runCatching { Json.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(text)) } }?.takeIf { it.isSuccess } ?: refused(name, col)
        val fits = when (col.type) {
            ColType.text -> v is String
            ColType.number -> v is Number && v.toDouble().isFinite()
            ColType.money, ColType.time, ColType.ref -> v is Long
            ColType.bool -> v == 0L || v == 1L
            ColType.date -> v is String && v == runCatching { LocalDate.parse(v).toString() }.getOrNull()
            ColType.enum -> v is String && v in col.values
            ColType.file -> v is String && insideFolder(v)
            ColType.json -> false
        }
        return if (!fits) refused(name, col) else Result.success(if (col.type == ColType.number) (v as Number).toDouble() else v)
    }

    fun defaultOf(col: ColumnDecl, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Any? = col.default?.let { toDb("default", col, it, nowMs, zone).getOrThrow() }

    /** "now" and "today" give another value each time, a fixed one can be the default of the table itself. */
    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean = col.default != null && defaultOf(col, 0L, zone) != defaultOf(col, 2 * DAY_MS, zone)

    /** The day when [v] names nothing more exact than a day. */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val word = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        return if (word == "today") Clock(nowMs, zone).today else dayOf(word)
    }

    private class Clock(private val nowMs: Long, private val zone: ZoneId) {
        val today: LocalDate get() = local(nowMs)

        fun moment(word: String): Long? = when (word) {
            "now" -> nowMs
            "today" -> startOf(today)
            else -> word.toBigDecimalOrNull().let { n -> if (n != null) whole(n) else exactTime(word) ?: dayOf(word)?.let(::startOf) }
        }

        fun day(word: String): String? = (if (word == "today") today else dayOf(word) ?: exactTime(word)?.let(::local))?.toString()

        private fun local(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

        private fun startOf(day: LocalDate): Long? = runCatching { day.atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()

        /** A time without an offset is one of the zone of the phone. */
        private fun exactTime(word: String): Long? {
            val iso = DAY_AND_TIME.matchEntire(word)?.destructured?.let { (day, hour, rest) -> "${day}T${hour.padStart(2, '0')}$rest" } ?: word
            return runCatching { LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    private fun dayOf(word: String): LocalDate? = runCatching { LocalDate.parse(word) }.getOrNull()

    /** [n] rounded, null when it is too large. The size is looked at first: writing out a number such as 1e999999999 would never end. */
    private fun whole(n: BigDecimal): Long? {
        val digits = n.precision().toLong() - n.scale()
        if (digits < 0) return 0L
        return if (digits > LONG_DIGITS) null else exact(n.setScale(0, RoundingMode.HALF_UP))
    }

    private fun exact(n: BigDecimal): Long? = if (n.signum() != 0 && n.precision().toLong() - n.scale() > LONG_DIGITS) null else runCatching { n.longValueExact() }.getOrNull()

    /** A file of the mini app is named from its own folder and never leads out of it. */
    private fun insideFolder(path: String): Boolean = '\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun refused(name: String, col: ColumnDecl): Result<Any?> = Result.failure(IllegalArgumentException("$name: expected " + when (col.type) {
        ColType.text -> "a string"
        ColType.number, ColType.money -> "a number"
        ColType.bool -> "true, false, 0 or 1"
        ColType.time -> "milliseconds, \"now\", a local time like 2026-11-30T12:00, a date like 2026-11-30 or \"today\""
        ColType.date -> "a date like 2026-11-30 or \"today\""
        ColType.enum -> "one of ${col.values.joinToString(", ")}"
        ColType.ref -> "an integer row id"
        ColType.file -> "a relative path under data/files/"
        ColType.json -> "JSON"
    }))
}
