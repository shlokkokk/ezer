package com.shlok.ezer.cap.phonedata

import android.content.Context
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.InsertRecordsResponse
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.Metadata
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.SleepSessionRecord
import android.health.connect.datatypes.StepsRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.health.connect.datatypes.WeightRecord
import android.health.connect.datatypes.units.Energy
import android.health.connect.datatypes.units.Length
import android.health.connect.datatypes.units.Mass
import android.os.Build
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class HealthData(private val context: Context) {
    companion object {
        private const val PAGE = 1_000
        private const val MAX_PAGES = 100
        private val types = listOf("STEPS", "HEART_RATE", "SLEEP", "DISTANCE", "ACTIVE_CALORIES_BURNED", "TOTAL_CALORIES_BURNED", "WEIGHT", "EXERCISE")
        private val writable = setOf("STEPS", "DISTANCE", "ACTIVE_CALORIES_BURNED", "WEIGHT")
        val permissions: List<String> = types.map { "android.permission.health.READ_$it" } + writable.map { "android.permission.health.WRITE_$it" }
    }

    suspend fun read(args: JsonObject): JsonObject {
        if (Build.VERSION.SDK_INT < 34) return failResult("health_unavailable", "Health Connect is built in from Android 14; this phone is older.")
        return read34(args)
    }

    suspend fun write(args: JsonObject): JsonObject {
        if (Build.VERSION.SDK_INT < 34) return failResult("health_unavailable", "Health Connect is built in from Android 14; this phone is older.")
        return write34(args)
    }

    @RequiresApi(34)
    private fun manager(): HealthConnectManager? = context.getSystemService(HealthConnectManager::class.java)

    @RequiresApi(34)
    private fun recordClass(type: String): Class<out Record>? = when (type) {
        "steps" -> StepsRecord::class.java
        "heart_rate" -> HeartRateRecord::class.java
        "sleep" -> SleepSessionRecord::class.java
        "distance" -> DistanceRecord::class.java
        "calories", "active_calories" -> ActiveCaloriesBurnedRecord::class.java
        "total_calories" -> TotalCaloriesBurnedRecord::class.java
        "weight" -> WeightRecord::class.java
        "exercise" -> ExerciseSessionRecord::class.java
        else -> null
    }

    @RequiresApi(34)
    private suspend fun read34(args: JsonObject): JsonObject {
        val hc = manager() ?: return failResult("health_unavailable", "Health Connect is not available on this phone.")
        val type = args.s("type") ?: "steps"
        val cls = recordClass(type) ?: return failResult("bad_type", "type is one of steps, heart_rate, sleep, distance, calories, total_calories, weight, exercise.")
        val now = System.currentTimeMillis()
        val from = parseTime(args.s("from")) ?: java.time.LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val to = parseTimeEnd(args.s("to")) ?: now
        val summed = type in setOf("steps", "distance", "calories", "active_calories", "total_calories")
        val limit = args.limit(500)
        // A total has to hold every record of the range, also those that do not fit into the answer.
        val (records, more) = readAll(hc, cls, from, to, limit, everything = summed)
        var total = 0.0
        val items = records.map { r -> buildJsonObject {
            put("source", r.metadata.dataOrigin.packageName)
            when (r) {
                is StepsRecord -> { span(r.startTime, r.endTime); put("count", r.count); total += r.count }
                is DistanceRecord -> { span(r.startTime, r.endTime); put("meters", r.distance.inMeters); total += r.distance.inMeters }
                is ActiveCaloriesBurnedRecord -> { span(r.startTime, r.endTime); put("kcal", r.energy.inCalories / 1000); total += r.energy.inCalories / 1000 }
                is TotalCaloriesBurnedRecord -> { span(r.startTime, r.endTime); put("kcal", r.energy.inCalories / 1000); total += r.energy.inCalories / 1000 }
                is WeightRecord -> { put("time", iso(r.time.toEpochMilli())); put("kg", r.weight.inGrams / 1000) }
                is HeartRateRecord -> { span(r.startTime, r.endTime); put("bpm", JsonArray(r.samples.map { JsonPrimitive(it.beatsPerMinute) })) }
                is SleepSessionRecord -> { span(r.startTime, r.endTime); put("minutes", (r.endTime.toEpochMilli() - r.startTime.toEpochMilli()) / 60_000); r.title?.let { put("title", it.toString()) } }
                is ExerciseSessionRecord -> { span(r.startTime, r.endTime); put("exercise_type", r.exerciseType); r.title?.let { put("title", it.toString()) } }
                else -> {}
            }
        } }
        return okResult {
            put("type", type); put("from", iso(from)); put("to", iso(to)); put("count", items.size)
            if (summed) put("total", total)
            put("records", JsonArray(items.take(limit)))
            if (items.size > limit) put("records_left_out", items.size - limit)
            if (more) put("truncated", if (summed) "There are more records than could be read: the total is too low. Ask for a shorter range." else "There are more records in this range. Ask for a shorter range to see them.")
            if (items.isEmpty()) put("note", "No records in Health Connect for this range. The phone's own health app may keep its data elsewhere; open that app if the user expects data.")
        }
    }

    /** The records and whether there are more. With [everything] page after page is read, up to [MAX_PAGES]. */
    @RequiresApi(34)
    private suspend fun <T : Record> readAll(
        hc: HealthConnectManager, cls: Class<T>, from: Long, to: Long, limit: Int, everything: Boolean,
    ): Pair<List<Record>, Boolean> {
        val records = mutableListOf<Record>()
        var token = -1L
        repeat(if (everything) MAX_PAGES else 1) {
            val page = readPage(hc, cls, from, to, if (everything) PAGE else limit, token)
            records += page.records
            token = page.nextPageToken
            if (token == -1L) return records to false
        }
        return records to true
    }

    @RequiresApi(34)
    private suspend fun <T : Record> readPage(
        hc: HealthConnectManager, cls: Class<T>, from: Long, to: Long, size: Int, token: Long,
    ): ReadRecordsResponse<T> {
        val request = ReadRecordsRequestUsingFilters.Builder(cls)
            .setTimeRangeFilter(TimeInstantRangeFilter.Builder().setStartTime(Instant.ofEpochMilli(from)).setEndTime(Instant.ofEpochMilli(to)).build())
            .setPageSize(size).apply { if (token != -1L) setPageToken(token) }.build()
        return suspendCancellableCoroutine { c ->
            hc.readRecords(request, context.mainExecutor, object : OutcomeReceiver<ReadRecordsResponse<T>, HealthConnectException> {
                override fun onResult(result: ReadRecordsResponse<T>) = c.resume(result)
                override fun onError(error: HealthConnectException) = c.resumeWithException(
                    if (error.errorCode == HealthConnectException.ERROR_SECURITY) SecurityException(error.message) else error)
            })
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.span(start: Instant, end: Instant) {
        put("start", iso(start.toEpochMilli())); put("end", iso(end.toEpochMilli()))
    }

    @RequiresApi(34)
    private suspend fun write34(args: JsonObject): JsonObject {
        val hc = manager() ?: return failResult("health_unavailable", "Health Connect is not available on this phone.")
        val f = args.obj("fields")
        val type = f.s("type") ?: args.s("target") ?: return failResult("missing_field", "fields.type is one of steps, distance, calories, weight.")
        val value = (f.s("value") ?: args.s("value"))?.toDoubleOrNull() ?: return failResult("missing_field", "fields.value must be a number.")
        val end = Instant.ofEpochMilli(parseTime(f.s("end")) ?: System.currentTimeMillis())
        val start = Instant.ofEpochMilli(parseTime(f.s("start")) ?: (end.toEpochMilli() - 60_000))
        val meta = Metadata.Builder().build()
        val record: Record = when (type) {
            "steps" -> StepsRecord.Builder(meta, start, end, value.toLong()).build()
            "distance" -> DistanceRecord.Builder(meta, start, end, Length.fromMeters(value)).build()
            "calories", "active_calories" -> ActiveCaloriesBurnedRecord.Builder(meta, start, end, Energy.fromCalories(value * 1000)).build()
            "weight" -> WeightRecord.Builder(meta, end, Mass.fromGrams(value * 1000)).build()
            else -> return failResult("bad_type", "Writable types: steps, distance, calories, weight.")
        }
        val ids: List<String> = suspendCancellableCoroutine { c ->
            hc.insertRecords(listOf(record), context.mainExecutor, object : OutcomeReceiver<InsertRecordsResponse, HealthConnectException> {
                override fun onResult(result: InsertRecordsResponse) = c.resume(result.records.map { it.metadata.id })
                override fun onError(error: HealthConnectException) = c.resumeWithException(
                    if (error.errorCode == HealthConnectException.ERROR_SECURITY) SecurityException(error.message) else error)
            })
        }
        val after = buildJsonObject { put("type", type); put("value", value); put("id", ids.firstOrNull()) }
        return readback(JsonNull, if (ids.isEmpty()) JsonNull else after)
    }
}
