package com.shlok.ezer.task

import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.ExecutionWindow
import com.shlok.ezer.core.engine.trigger.PlanBook
import com.shlok.ezer.core.engine.trigger.normalizedCallNumbers
import com.shlok.ezer.core.trigger.TriggerDefinition
import com.shlok.ezer.core.trigger.TriggerSnapshot
import com.shlok.ezer.core.trigger.TriggerSource
import com.shlok.ezer.core.trigger.TriggerStore
import com.shlok.ezer.core.trigger.TriggerWindow
import com.shlok.ezer.core.trigger.TriggerWindowState
import com.shlok.ezer.core.engine.trigger.normalizedCalendarTimes
import com.shlok.ezer.core.engine.trigger.isValidExecutionWindow
import com.shlok.ezer.core.engine.workspace.DamagedFiles
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

@Serializable
private data class ConditionPlanState(
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMs: Long? = null,
    val lastValue: String? = null,
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    val lastFiredAtMs: Long? = null,
    val calendarTimes: List<String> = emptyList(),
    val source: TriggerSource = TriggerSource.Model,
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    val preauthorizedCallNumber: String? = null,
    
    val miniappId: String? = null,
    val miniappFeed: String? = null,
    
    val channelPeer: com.shlok.ezer.core.run.ChannelPeer? = null,

    val people: List<com.shlok.ezer.core.person.Person> = emptyList(),
    val openPeople: List<String> = emptyList(),
    val sendsAllowed: Boolean = false,
)

@Serializable
private data class ConditionPlanSnapshot(
    val states: Map<String, JsonElement> = emptyMap(),
    val primaryHash: String? = null,
    val previous: ConditionPlanVersion? = null,
    val unreadable: List<JsonElement> = emptyList(),
) {
    fun forPrimary(hash: String): ConditionPlanVersion = when {
        primaryHash == null || primaryHash == hash -> ConditionPlanVersion(hash, states, unreadable)
        previous?.primaryHash == hash -> previous
        else -> unreadable.mapNotNull { it.planId() }.toSet().let { kept ->
            ConditionPlanVersion(hash, states.filterKeys { it in kept }, unreadable)
        }
    }
}

/** [unreadable]: entries of the main file that this version cannot read, as they were. They wait here, so that older versions can read the main file. */
@Serializable
private data class ConditionPlanVersion(val primaryHash: String, val states: Map<String, JsonElement>,
    val unreadable: List<JsonElement> = emptyList())

private val CONDITION_JSON = Json { ignoreUnknownKeys = true }

private fun JsonElement.planId(): String? = ((this as? JsonObject)?.get("id") as? JsonPrimitive)?.content

/** One entry that cannot be read must not cost the others. Throws when it is not a plan file at all. */
private fun readSnapshot(text: String): Pair<TriggerSnapshot, List<JsonElement>> {
    runCatching { return Json.decodeFromString<TriggerSnapshot>(text) to emptyList() }
    val root = Json.parseToJsonElement(text).jsonObject
    require(root.keys == setOf("triggers", "windows"))
    val unreadable = mutableListOf<JsonElement>()
    fun <T : Any> read(part: String, entry: (JsonElement) -> T?): List<T> =
        root.getValue(part).jsonArray.mapNotNull { raw -> entry(raw).also { if (it == null) unreadable += raw } }
    return TriggerSnapshot(read("triggers", ::readPlan), read("windows", ::readWindow)) to unreadable
}

private fun readPlan(raw: JsonElement): TriggerDefinition? = runCatching { Json.decodeFromJsonElement<TriggerDefinition>(raw) }.getOrNull()

/** An occurrence with something unknown in it may have run, so its slot stays used. */
private fun readWindow(raw: JsonElement): TriggerWindow? = runCatching { Json.decodeFromJsonElement<TriggerWindow>(raw) }.recoverCatching {
    val due = raw.jsonObject.getValue("dueAtMs").jsonPrimitive.long
    TriggerWindow(raw.jsonObject.getValue("triggerId").jsonPrimitive.content, due, due, state = TriggerWindowState.Unknown)
}.getOrNull()

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

private fun TriggerDefinition.conditionState() = ConditionPlanState(
    notifyWhen, cooldownMs, lastValue, baselineValue, baselineAtMs, lastFiredAtMs, calendarTimes, source,
    executionWindowZone, executionWindows, preauthorizedCallNumber, miniappId, miniappFeed, channelPeer,
    people, openPeople, sendsAllowed,
)

private fun TriggerSnapshot.conditionStates(): Map<String, JsonElement> =
    triggers.associate { it.id to CONDITION_JSON.encodeToJsonElement(it.conditionState()) }

private fun TriggerDefinition.legacy() = copy(
    notifyWhen = ConditionNotify.BecomesMet,
    cooldownMs = null,
    lastValue = null,
    baselineValue = null,
    baselineAtMs = null,
    lastFiredAtMs = null,
    calendarTimes = emptyList(),
    source = TriggerSource.Model,
    executionWindowZone = null,
    executionWindows = emptyList(),
    preauthorizedCallNumber = null,
    miniappId = null,
    miniappFeed = null,
    channelPeer = null,
    people = emptyList(),
    openPeople = emptyList(),
    sendsAllowed = false,
)

private fun TriggerDefinition.withConditionState(state: ConditionPlanState?): TriggerDefinition {
    if (state == null) return this
    val times = state.calendarTimes.takeIf { it.firstOrNull() == calendarTime &&
        runCatching { normalizedCalendarTimes(it) == it }.getOrDefault(false) }.orEmpty()
    val executionZone = state.executionWindowZone.takeIf { zone ->
        state.executionWindows.isNotEmpty() && state.executionWindows.all(::isValidExecutionWindow) &&
            runCatching { java.time.ZoneId.of(zone) }.isSuccess
    }
    val plan = copy(
        source = state.source,
        calendarTimes = times,
        executionWindowZone = executionZone,
        executionWindows = if (executionZone == null) emptyList() else state.executionWindows,
        preauthorizedCallNumber = state.preauthorizedCallNumber?.let(::normalizedCallNumbers),
        miniappId = state.miniappId?.takeIf { state.miniappFeed != null },
        miniappFeed = state.miniappFeed?.takeIf { state.miniappId != null },
        channelPeer = state.channelPeer,
        people = state.people,
        openPeople = state.openPeople,
        sendsAllowed = state.sendsAllowed && state.people.isNotEmpty(),
    )
    if (conditionGoal == null) return plan
    return plan.copy(
        notifyWhen = state.notifyWhen,
        cooldownMs = state.cooldownMs?.takeIf { it > 0 },
        lastValue = state.lastValue,
        baselineValue = state.baselineValue,
        baselineAtMs = state.baselineAtMs,
        lastFiredAtMs = state.lastFiredAtMs,
    )
}

class FileTriggerStore(
    private val file: File,
    private val conditionFile: File = File(file.parentFile, file.name + ".conditions"),
) : TriggerStore {
    /** [kept]: entries that cannot be read, with [keptStates], their part of the condition file. */
    private data class Committed(val primaryHash: String?, val snapshot: TriggerSnapshot,
        val kept: List<JsonElement> = emptyList(), val keptStates: Map<String, JsonElement> = emptyMap()) {
        fun version(hash: String) = ConditionPlanVersion(hash, keptStates + snapshot.conditionStates(), kept)
    }

    private var committed = load()
    private var memory = PlanBook(committed.snapshot)

    @Synchronized override fun upsert(trigger: TriggerDefinition) { memory.upsert(trigger); save() }
    @Synchronized fun edit(trigger: TriggerDefinition, original: TriggerDefinition? = null): Boolean =
        memory.edit(trigger, original).also { if (it) save() }
    @Synchronized override fun remove(id: String) { memory.remove(id); save(removed = id) }
    @Synchronized override fun get(id: String) = memory.get(id)
    @Synchronized override fun all() = memory.all()
    @Synchronized override fun windows() = memory.windows()
    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> =
        memory.claimDue(nowMs, eligible).also { if (it.isNotEmpty()) save() }
    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? =
        memory.claimNow(id, nowMs)?.also { save() }
    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean =
        memory.mark(key, state, reason).also { if (it) save() }
    @Synchronized override fun undoFutureRuns(nowMs: Long): Boolean = memory.undoFutureRuns(nowMs).also { if (it) save() }
    @Synchronized override fun leaveUsedSlots(nowMs: Long): Boolean = memory.leaveUsedSlots(nowMs).also { if (it) save() }
    @Synchronized override fun retireDeliveredOneShots() { memory.retireDeliveredOneShots(); save() }

    private fun load(): Committed {
        val empty = Committed(null, TriggerSnapshot(emptyList(), emptyList()))
        if (!file.isFile) return empty
        val bytes: ByteArray
        val snapshot: TriggerSnapshot
        val unreadable: List<JsonElement>
        try {
            bytes = file.readBytes()
            val read = readSnapshot(bytes.toString(Charsets.UTF_8))
            snapshot = read.first
            unreadable = read.second
        } catch (_: Exception) {
            // The next save replaces both files.
            keepCopy(file)
            if (conditionFile.isFile) keepCopy(conditionFile)
            return empty
        }
        val hash = bytes.sha256()
        val conditions = readConditionSnapshot().forPrimary(hash)
        val ids = snapshot.triggers.mapTo(mutableSetOf()) { it.id }
        // What waits there may be readable by now, for example after an update.
        val (back, waiting) = conditions.unreadable.partition { raw -> readPlan(raw)?.let { ids.add(it.id) } == true }
        val kept = (unreadable + waiting).toMutableList()
        val plans = (snapshot.triggers + back.mapNotNull(::readPlan)).mapNotNull { plan ->
            runCatching { plan.withConditionState(conditions.states[plan.id]?.let { CONDITION_JSON.decodeFromJsonElement<ConditionPlanState>(it) }) }
                .getOrElse { kept += Json.encodeToJsonElement(plan.legacy()); null }
        }
        val keptIds = kept.mapNotNull { it.planId() }.toSet()
        return Committed(hash, snapshot.copy(triggers = plans), kept.distinctBy { it.planId() ?: it },
            conditions.states.filterKeys { it in keptIds })
    }

    /** Every call opens its own store, so the same damage is copied only once. */
    private fun keepCopy(damaged: File) {
        val bytes = damaged.readBytes()
        val copies = damaged.parentFile?.listFiles { f -> f.name.startsWith(damaged.name + ".corrupt-") }.orEmpty()
        if (copies.none { it.readBytes().contentEquals(bytes) }) DamagedFiles.quarantine(damaged, DamagedFiles.Quarantine.CopyCorrupt)
    }

    private fun readConditionSnapshot(): ConditionPlanSnapshot {
        if (!conditionFile.isFile) return ConditionPlanSnapshot()
        return runCatching {
            CONDITION_JSON.decodeFromString<ConditionPlanSnapshot>(conditionFile.readText())
        }.getOrElse {
            keepCopy(conditionFile)
            ConditionPlanSnapshot()
        }
    }

    private fun save(removed: String? = null) {
        val snapshot = memory.snapshot()
        try {
            val bytes = Json.encodeToString(snapshot.copy(triggers = snapshot.triggers.map { it.legacy() }))
                .toByteArray(Charsets.UTF_8)
            val hash = bytes.sha256()
            val previous = committed.primaryHash?.takeIf { it != hash }?.let { committed.version(it) }
            val next = Committed(hash, snapshot, committed.kept.filter { removed == null || it.planId() != removed }, committed.keptStates - setOfNotNull(removed))
            val version = next.version(hash)
            val state = ConditionPlanSnapshot(version.states, hash, previous, version.unreadable)
            // Publish both versions before switching the primary. For identical primary contents,
            // the sidecar replacement itself commits edits to the extension fields.
            writeAtomic(conditionFile, CONDITION_JSON.encodeToString(state).toByteArray(Charsets.UTF_8))
            if (committed.primaryHash != hash) writeAtomic(file, bytes)
            committed = next
        } catch (e: Exception) {
            memory = PlanBook(committed.snapshot)
            throw e
        }
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        AtomicFiles.write(target, bytes, durable = true, move = AtomicFiles.Move.Atomic)
    }
}
