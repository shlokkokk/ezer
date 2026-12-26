package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.SignStyle
import java.time.temporal.ChronoField

private val TEMPLATE_VAR = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}")

fun templateParams(template: String): List<String> =
    TEMPLATE_VAR.findAll(template).map { it.groupValues[1] }.distinct().toList()

fun fillTemplate(template: String, values: Map<String, String>): String =
    TEMPLATE_VAR.replace(template) { m -> values[m.groupValues[1]] ?: m.value }

fun parseManifest(text: String): Result<MiniAppManifest> =
    runCatching { MiniAppJson.decodeFromString(MiniAppManifest.serializer(), text) }

/** Converts values between JSON, SQLite storage, and stored rows. */
object Values {
    private val LOCAL_DT: DateTimeFormatter = DateTimeFormatterBuilder()
        .append(DateTimeFormatter.ISO_LOCAL_DATE)
        .optionalStart().appendLiteral('T').optionalEnd()
        .optionalStart().appendLiteral(' ').optionalEnd()
        .appendValue(ChronoField.HOUR_OF_DAY, 1, 2, SignStyle.NOT_NEGATIVE)
        .appendLiteral(':')
        .appendValue(ChronoField.MINUTE_OF_HOUR, 2)
        .optionalStart().appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2)
        .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true).optionalEnd()
        .optionalEnd()
        .toFormatter()

    private val MONEY_MAX = BigDecimal("9999999999999999999.99")
    private val LONG_MIN = BigDecimal.valueOf(Long.MIN_VALUE)
    private val LONG_MAX = BigDecimal.valueOf(Long.MAX_VALUE)

    fun toDb(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Result<Any?> =
        runCatching { toDbRaw(name, col, v, nowMs, zone) }

    internal fun toDbRaw(name: String, col: ColumnDecl, v: JsonElement, nowMs: Long, zone: ZoneId): Any? {
        if (v is JsonNull) return null
        return when (col.type) {
            ColType.text -> primitiveText(name, v)
            ColType.number -> parseNumber(name, v)
            ColType.money -> parseMoney(name, v)
            ColType.bool -> parseBool(name, v)
            ColType.time -> parseTime(name, v, nowMs, zone)
            ColType.date -> parseDate(name, v, nowMs, zone)
            ColType.enum -> parseEnum(name, col, v)
            ColType.ref -> parseRef(name, v)
            ColType.json -> MiniAppJson.encodeToString(JsonElement.serializer(), v)
            ColType.file -> parseFile(name, v)
        }
    }

    fun fromDb(col: ColumnDecl, v: Any?): JsonElement {
        if (v == null) return JsonNull
        return when (col.type) {
            ColType.text, ColType.date, ColType.enum, ColType.file -> JsonPrimitive(v.toString())
            ColType.number -> when (v) {
                is Number -> JsonPrimitive(v.toDouble())
                else -> JsonPrimitive(v.toString().toDoubleOrNull() ?: 0.0)
            }
            ColType.money -> {
                val cents = (v as? Number)?.toLong() ?: v.toString().toLongOrNull() ?: 0L
                JsonPrimitive(cents / 100.0)
            }
            ColType.bool -> {
                val flag = when (v) {
                    is Boolean -> v
                    is Number -> v.toLong() != 0L
                    else -> v.toString().let { it != "0" && it != "false" }
                }
                JsonPrimitive(flag)
            }
            ColType.time, ColType.ref -> JsonPrimitive((v as? Number)?.toLong() ?: v.toString().toLongOrNull() ?: 0L)
            ColType.json -> runCatching { MiniAppJson.parseToJsonElement(v.toString()) }.getOrElse { JsonPrimitive(v.toString()) }
        }
    }

    fun fromStored(name: String, col: ColumnDecl, v: Any?): Result<Any?> =
        runCatching { fromStoredRaw(name, col, v) }

    internal fun fromStoredRaw(name: String, col: ColumnDecl, v: Any?): Any? {
        if (v == null) return null
        return when (col.type) {
            ColType.text -> (v as? String) ?: throw IllegalArgumentException("$name: expected text")
            ColType.number -> when (v) {
                is Number -> v.toDouble().also { if (!it.isFinite()) throw IllegalArgumentException("$name: not finite") }
                else -> throw IllegalArgumentException("$name: expected number")
            }
            ColType.money -> when (v) {
                is Long -> v
                is Int -> v.toLong()
                is Number -> {
                    val d = v.toDouble()
                    if (!d.isFinite() || d != Math.rint(d)) throw IllegalArgumentException("$name: expected integer cents")
                    d.toLong()
                }
                else -> throw IllegalArgumentException("$name: expected integer cents")
            }
            ColType.bool -> when (v) {
                is Long -> if (v == 0L || v == 1L) v else throw IllegalArgumentException("$name: expected 0 or 1")
                is Int -> if (v == 0 || v == 1) v.toLong() else throw IllegalArgumentException("$name: expected 0 or 1")
                else -> throw IllegalArgumentException("$name: expected 0 or 1")
            }
            ColType.time, ColType.ref -> when (v) {
                is Long -> v
                is Int -> v.toLong()
                else -> throw IllegalArgumentException("$name: expected integer")
            }
            ColType.date -> {
                val s = (v as? String) ?: throw IllegalArgumentException("$name: expected date string")
                runCatching { LocalDate.parse(s).toString() }.getOrElse {
                    throw IllegalArgumentException("$name: bad date \"$s\"")
                }
            }
            ColType.enum -> {
                val s = (v as? String) ?: throw IllegalArgumentException("$name: expected enum string")
                if (s in col.values) s else throw IllegalArgumentException("$name: \"$s\" is not one of ${col.values}")
            }
            ColType.json -> {
                val s = (v as? String) ?: throw IllegalArgumentException("$name: expected json string")
                runCatching { MiniAppJson.parseToJsonElement(s); s }.getOrElse {
                    throw IllegalArgumentException("$name: invalid json")
                }
            }
            ColType.file -> {
                val s = (v as? String) ?: throw IllegalArgumentException("$name: expected file path")
                if (isSafeFilePath(s)) s else throw IllegalArgumentException("$name: unsafe file path \"$s\"")
            }
        }
    }

    fun defaultOf(col: ColumnDecl, nowMs: Long = 0L, zone: ZoneId = ZoneOffset.UTC): Any? {
        val d = col.default ?: return null
        return toDb("default", col, d, nowMs, zone).getOrThrow()
    }

    fun defaultDependsOnNow(col: ColumnDecl, zone: ZoneId): Boolean {
        val d = col.default as? JsonPrimitive ?: return false
        if (!d.isString) return false
        val s = d.content.trim().lowercase()
        return when (col.type) {
            ColType.time -> s == "now" || s == "today"
            ColType.date -> s == "today"
            else -> false
        }
    }

    /** Returns the LocalDate if [v] represents a date-only value (YYYY-MM-DD or "today"). */
    fun dayOnly(v: JsonElement, nowMs: Long, zone: ZoneId): LocalDate? {
        val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
        return when {
            s.equals("today", ignoreCase = true) -> Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            else -> runCatching { LocalDate.parse(s) }.getOrNull()
        }
    }

    private fun primitiveText(name: String, v: JsonElement): String = when (v) {
        is JsonPrimitive -> v.content
        is JsonArray, is JsonObject -> throw IllegalArgumentException("$name: expected text")
    }

    private fun parseNumber(name: String, v: JsonElement): Double {
        val s = (v as? JsonPrimitive)?.content?.trim()
            ?: throw IllegalArgumentException("$name: expected number")
        val d = s.toDoubleOrNull()
        if (d == null || !d.isFinite()) throw IllegalArgumentException("$name: invalid number \"$s\"")
        return d
    }

    private fun parseMoney(name: String, v: JsonElement): Long {
        val p = (v as? JsonPrimitive) ?: throw IllegalArgumentException("$name: expected money amount")
        if (p.content == "true" || p.content == "false") {
            throw IllegalArgumentException("$name: expected money amount")
        }
        val bd = runCatching { BigDecimal(p.content.trim()) }.getOrElse {
            throw IllegalArgumentException("$name: invalid money amount \"${p.content}\"")
        }
        val intDigits = bd.abs().precision() - bd.scale()
        if (intDigits > 19 || bd.abs() > MONEY_MAX) {
            throw IllegalArgumentException("$name: money amount out of range")
        }
        val cents = bd.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP)
        if (cents < LONG_MIN || cents > LONG_MAX) {
            throw IllegalArgumentException("$name: money amount out of range")
        }
        return cents.longValueExact()
    }

    private fun parseBool(name: String, v: JsonElement): Long {
        val p = (v as? JsonPrimitive) ?: throw IllegalArgumentException("$name: expected boolean")
        return when (p.content.trim().lowercase()) {
            "true", "1" -> 1L
            "false", "0" -> 0L
            else -> throw IllegalArgumentException("$name: expected boolean")
        }
    }

    private fun parseTime(name: String, v: JsonElement, nowMs: Long, zone: ZoneId): Long {
        val p = (v as? JsonPrimitive) ?: throw IllegalArgumentException("$name: expected time")
        val s = p.content.trim()
        if (!p.isString) {
            val bd = runCatching { BigDecimal(s) }.getOrNull()
                ?: throw IllegalArgumentException("$name: invalid time \"$s\"")
            return bd.setScale(0, RoundingMode.HALF_UP).longValueExact()
        }
        return when {
            s.equals("now", ignoreCase = true) -> nowMs
            s.equals("today", ignoreCase = true) ->
                Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            else -> {
                s.toBigDecimalOrNull()?.let { return it.setScale(0, RoundingMode.HALF_UP).longValueExact() }
                runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
                runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()?.let { return it }
                runCatching { LocalDateTime.parse(s, LOCAL_DT).atZone(zone).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
                runCatching { LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
                throw IllegalArgumentException("$name: invalid time \"$s\"")
            }
        }
    }

    private fun parseDate(name: String, v: JsonElement, nowMs: Long, zone: ZoneId): String {
        val p = (v as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("$name: expected date string")
        val s = p.content.trim()
        if (s.equals("today", ignoreCase = true)) {
            return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().toString()
        }
        runCatching { LocalDate.parse(s).toString() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(s).atZoneSameInstant(zone).toLocalDate().toString() }.getOrNull()?.let { return it }
        runCatching { Instant.parse(s).atZone(zone).toLocalDate().toString() }.getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(s, LOCAL_DT).toLocalDate().toString() }.getOrNull()?.let { return it }
        throw IllegalArgumentException("$name: invalid date \"$s\"")
    }

    private fun parseEnum(name: String, col: ColumnDecl, v: JsonElement): String {
        val p = (v as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("$name: expected enum string")
        val s = p.content
        if (s !in col.values) throw IllegalArgumentException("$name: \"$s\" is not one of ${col.values}")
        return s
    }

    private fun parseRef(name: String, v: JsonElement): Long {
        val p = (v as? JsonPrimitive) ?: throw IllegalArgumentException("$name: expected integer row id")
        if (p.isString) throw IllegalArgumentException("$name: expected integer row id")
        val bd = runCatching { BigDecimal(p.content.trim()) }.getOrNull()
            ?: throw IllegalArgumentException("$name: expected integer row id")
        return runCatching { bd.longValueExact() }.getOrElse {
            throw IllegalArgumentException("$name: expected integer row id")
        }
    }

    private fun parseFile(name: String, v: JsonElement): String {
        val p = (v as? JsonPrimitive)?.takeIf { it.isString }
            ?: throw IllegalArgumentException("$name: expected file path")
        val s = p.content
        if (!isSafeFilePath(s)) throw IllegalArgumentException("$name: unsafe file path \"$s\"")
        return s
    }

    private fun isSafeFilePath(s: String): Boolean {
        if (s.isEmpty() || s.startsWith('/') || '\\' in s) return false
        return s.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
}
